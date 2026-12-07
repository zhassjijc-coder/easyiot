import { beforeEach, afterEach, test } from 'node:test'
import assert from 'node:assert/strict'
import { build } from 'esbuild'

// 用项目构建器编译真实 TypeScript 实现,不维护另一份待测逻辑。
const compiled = await build({
  stdin: {
    contents: `export { RealtimeClient } from './src/websocket/realtime'; export { useRealtime } from './src/store/realtime'`,
    resolveDir: process.cwd(), loader: 'ts',
  },
  bundle: true, write: false, format: 'esm', platform: 'browser', tsconfig: 'tsconfig.json',
})
const { RealtimeClient, useRealtime } = await import(`data:text/javascript;base64,${Buffer.from(compiled.outputFiles[0].text).toString('base64')}`)
let client
let timeouts
let intervals
let nextId
const previousWindow = globalThis.window
const previousSocket = globalThis.WebSocket

class FakeSocket {
  static OPEN = 1
  static instances = []
  static failConstruction = false
  readyState = 0
  closed = false
  sent = []
  constructor(url) { if (FakeSocket.failConstruction) throw new Error('WebSocket denied'); this.url = url; FakeSocket.instances.push(this) }
  open() { this.readyState = 1; this.onopen?.() }
  close() { this.closed = true; this.readyState = 3; this.onclose?.() }
  send(message) { this.sent.push(message) }
  message(payload) { this.onmessage?.({ data: JSON.stringify(payload) }) }
}

beforeEach(() => {
  nextId = 1; timeouts = new Map(); intervals = new Map(); FakeSocket.instances = []; FakeSocket.failConstruction = false
  globalThis.WebSocket = FakeSocket
  globalThis.window = {
    location: { protocol: 'http:', host: 'localhost:5173' },
    setTimeout: (fn, delay) => { const id = nextId++; timeouts.set(id, { fn, delay }); return id },
    clearTimeout: (id) => timeouts.delete(id),
    setInterval: (fn) => { const id = nextId++; intervals.set(id, fn); return id },
    clearInterval: (id) => intervals.delete(id),
  }
  useRealtime.getState().reset()
  client = new RealtimeClient()
})

afterEach(() => {
  client.disconnect()
  globalThis.window = previousWindow
  globalThis.WebSocket = previousSocket
})

test('同一告警的处理推送替换活动记录，避免重复和过期状态', () => {
  client.connect('alarm-token')
  const socket = FakeSocket.instances[0]
  socket.open()
  socket.message({ type: 'alarm', alarm: { id: 9, status: 'ACTIVE', value: 31 }, ts: 1 })
  socket.message({ type: 'alarm', alarm: { id: 10, status: 'ACTIVE', value: 32 }, ts: 2 })
  socket.message({ type: 'alarm', alarm: { id: 9, status: 'HANDLED', value: 31, handledAt: 3 }, ts: 3 })
  socket.message({ type: 'alarm', alarm: { id: 9, status: 'ACTIVE', value: 31 }, ts: 1 })
  const alarms = useRealtime.getState().alarms
  assert.equal(alarms.length, 2)
  assert.deepEqual(alarms.find(alarm => alarm.id === 9), { id: 9, status: 'HANDLED', value: 31, handledAt: 3 })
  assert.equal(alarms.filter(alarm => alarm.status === 'ACTIVE').length, 1)
})

function retry() {
  const [id, timer] = timeouts.entries().next().value
  timeouts.delete(id); timer.fn()
}

test('禁用状态清除该设备实时缓存，同时保留其他设备数据', () => {
  client.connect('status-token')
  const socket = FakeSocket.instances[0]
  socket.message({ type: 'telemetry', deviceId: 1, values: { t: 23 } })
  socket.message({ type: 'telemetry', deviceId: 2, values: { t: 24 } })
  socket.message({ type: 'status', deviceId: 1, status: 'DISABLED' })
  socket.message({ type: 'telemetry', deviceId: 1, values: { t: 99 } })
  assert.equal(useRealtime.getState().deviceStatus[1], 'DISABLED')
  assert.equal(useRealtime.getState().telemetry[1], undefined)
  assert.deepEqual(useRealtime.getState().telemetry[2], { t: 24 })
  socket.message({ type: 'status', deviceId: 1, status: 'OFFLINE' })
  socket.message({ type: 'telemetry', deviceId: 1, values: { t: 25 } })
  assert.equal(useRealtime.getState().telemetry[1].t, 25)
})

test('重复 connect 不会创建连接或绕过退避等待', () => {
  client.connect('a'); client.connect('a')
  assert.equal(FakeSocket.instances.length, 1)
  FakeSocket.instances[0].close()
  client.connect('a')
  assert.equal(FakeSocket.instances.length, 1)
  assert.equal(timeouts.size, 1)
  retry()
  assert.equal(FakeSocket.instances.length, 2)
})

test('连续失败按指数退避并限制到 30 秒', () => {
  client.connect('a')
  for (const delay of [1000, 2000, 4000, 8000, 16000, 30000, 30000]) {
    FakeSocket.instances.at(-1).close()
    assert.equal(timeouts.values().next().value.delay, delay)
    retry()
  }
  FakeSocket.instances.at(-1).open()
  FakeSocket.instances.at(-1).close()
  assert.equal(timeouts.values().next().value.delay, 1000)
})

test('切换 token 后旧连接回调不能污染新会话', () => {
  client.connect('a')
  const old = FakeSocket.instances[0]
  const lateOpen = old.onopen
  const lateMessage = old.onmessage
  client.connect('b')
  assert.equal(old.closed, true)
  assert.match(FakeSocket.instances[1].url, /token=b$/)
  lateOpen()
  lateMessage({ data: JSON.stringify({ type: 'telemetry', deviceId: 1, values: { t: 99 } }) })
  assert.equal(useRealtime.getState().connected, false)
  assert.deepEqual(useRealtime.getState().telemetry, {})
  assert.equal(intervals.size, 0)
})

test('退出清理心跳、重连任务和实时数据', () => {
  client.connect('a')
  const socket = FakeSocket.instances[0]
  socket.open(); socket.message({ type: 'telemetry', deviceId: 1, values: { t: 23 } })
  assert.equal(useRealtime.getState().telemetry[1].t, 23)
  assert.equal(intervals.size, 1)
  socket.close()
  const lateRetry = timeouts.values().next().value.fn
  client.disconnect(); lateRetry()
  assert.equal(timeouts.size, 0)
  assert.equal(intervals.size, 0)
  assert.equal(FakeSocket.instances.length, 1)
  assert.deepEqual(useRealtime.getState().telemetry, {})
})

test('单个订阅者异常不阻断其余订阅者和数据更新', () => {
  const messages = []
  const previousError = console.error
  console.error = () => {}
  try {
    client.subscribe(() => { throw new Error('subscriber failed') })
    client.subscribe((message) => messages.push(message))
    client.connect('a')
    FakeSocket.instances[0].message({ type: 'status', deviceId: 1, status: 'ONLINE' })
    assert.equal(messages.length, 1)
    assert.equal(useRealtime.getState().deviceStatus[1], 'ONLINE')
  } finally { console.error = previousError }
})

test('HTTPS 使用 WSS 且心跳正常发送', () => {
  window.location.protocol = 'https:'
  client.connect('a+b')
  const socket = FakeSocket.instances[0]; socket.open()
  assert.equal(socket.url, 'wss://localhost:5173/ws/realtime?token=a%2Bb')
  intervals.values().next().value()
  assert.deepEqual(socket.sent, ['{"type":"ping"}'])
})

const snapshot = (values, status = 'OFFLINE') => ({ deviceId: 1, sn: 'SN-1', values, status })

test('HTTP snapshot preserves newer WS fields but refreshes fields unchanged during the request', () => {
  const store = useRealtime.getState()
  store.pushTelemetry(1, { temperature: 10, humidity: 20 })
  store.pushStatus(1, 'OFFLINE')
  const version = store.captureSnapshot(1)
  store.pushTelemetry(1, { temperature: 30 })
  store.pushStatus(1, 'ONLINE')
  store.applySnapshot(1, snapshot({ temperature: 25, humidity: 60 }), version)
  assert.deepEqual(useRealtime.getState().telemetry[1], { temperature: 30, humidity: 60 })
  assert.equal(useRealtime.getState().deviceStatus[1], 'ONLINE')
})

test('a status returning to its original value is still newer than the HTTP snapshot', () => {
  const store = useRealtime.getState()
  store.pushStatus(1, 'ONLINE')
  const version = store.captureSnapshot(1)
  store.pushStatus(1, 'OFFLINE')
  store.pushStatus(1, 'ONLINE')
  store.applySnapshot(1, snapshot({ temperature: 25 }, 'OFFLINE'), version)
  assert.equal(useRealtime.getState().deviceStatus[1], 'ONLINE')
})

test('late HTTP data cannot re-enable a disabled device or resurrect values across disable/enable', () => {
  const store = useRealtime.getState()
  const first = store.captureSnapshot(1)
  store.pushStatus(1, 'DISABLED')
  store.applySnapshot(1, snapshot({ temperature: 25 }, 'ONLINE'), first)
  assert.equal(useRealtime.getState().telemetry[1], undefined)
  assert.equal(useRealtime.getState().deviceStatus[1], 'DISABLED')
  store.pushStatus(1, 'ONLINE')
  const second = store.captureSnapshot(1)
  store.pushStatus(1, 'DISABLED')
  store.pushStatus(1, 'OFFLINE')
  store.pushTelemetry(1, { humidity: 61 })
  store.applySnapshot(1, snapshot({ temperature: 99, humidity: 20 }, 'ONLINE'), second)
  assert.deepEqual(useRealtime.getState().telemetry[1], { humidity: 61 })
  assert.equal(useRealtime.getState().deviceStatus[1], 'OFFLINE')
})

test('superseded snapshots and responses from a logged-out session are ignored', () => {
  const store = useRealtime.getState()
  const old = store.captureSnapshot(1)
  const latest = store.captureSnapshot(1)
  store.applySnapshot(1, snapshot({ temperature: 20 }), latest)
  store.applySnapshot(1, snapshot({ temperature: 99 }), old)
  assert.equal(useRealtime.getState().telemetry[1].temperature, 20)
  store.reset()
  store.applySnapshot(1, snapshot({ temperature: 99 }), latest)
  assert.deepEqual(useRealtime.getState().telemetry, {})
})

test('WebSocket constructor failures retry without throwing into the application', () => {
  FakeSocket.failConstruction = true
  assert.doesNotThrow(() => client.connect('a'))
  assert.equal(useRealtime.getState().connected, false)
  assert.equal(timeouts.size, 1)
  FakeSocket.failConstruction = false
  retry()
  assert.equal(FakeSocket.instances.length, 1)
})

test('a silent connection and failed heartbeat send both close and retry', () => {
  const originalNow = Date.now
  let now = originalNow()
  Date.now = () => now
  try {
    client.connect('a')
    const socket = FakeSocket.instances[0]
    socket.open()
    now += 65000
    intervals.values().next().value()
    assert.equal(socket.closed, true)
    assert.equal(useRealtime.getState().connected, false)
    assert.equal(intervals.size, 0)
    assert.equal(timeouts.size, 1)
    retry()
    const second = FakeSocket.instances[1]
    second.open()
    second.send = () => { throw new Error('Transport closed') }
    assert.doesNotThrow(() => intervals.values().next().value())
    assert.equal(second.closed, true)
    assert.equal(timeouts.size, 1)
  } finally { Date.now = originalNow }
})
