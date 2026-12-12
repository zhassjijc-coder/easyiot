import { test } from 'node:test'
import assert from 'node:assert/strict'
import { build } from 'esbuild'

const compiled = await build({ stdin: { contents: `export * from './src/utils/data'; export * from './src/utils/configuration'; export * from './src/utils/pagination'`, resolveDir: process.cwd(), loader: 'ts' }, bundle: true, write: false, format: 'esm', platform: 'node', tsconfig: 'tsconfig.json' })
const { validHeartbeat, PROTOCOL_OPTIONS, numericTelemetryValue, mergeSeriesPoints, normalizeProductProperties, normalizeChannelPoints, collectPages } = await import(`data:text/javascript;base64,${Buffer.from(compiled.outputFiles[0].text).toString('base64')}`)

test('charts reject empty, boolean and non-finite telemetry while preserving zero and numeric strings', () => {
  for (const value of [null, undefined, '', '  ', true, false, NaN, Infinity, 'Infinity', '-Infinity', 'abc']) assert.equal(numericTelemetryValue(value), undefined)
  for (const [value, expected] of [[0, 0], ['0', 0], [' -12.5 ', -12.5], [12.5, 12.5]]) assert.equal(numericTelemetryValue(value), expected)
})

test('late history keeps newly received realtime points, replaces duplicates and limits a sorted window', () => {
  const live = [{ ts: 30, value: 9 }, { ts: 40, value: 4 }]
  const history = [{ ts: 30, value: 3 }, { ts: 10, value: 1 }, { ts: 20, value: 2 }, { ts: 50, value: Infinity }]
  assert.deepEqual(mergeSeriesPoints(history, live, 3), [{ ts: 20, value: 2 }, { ts: 30, value: 9 }, { ts: 40, value: 4 }])
})

test('product properties normalize keys and reject duplicate, blank and invalid numeric ranges', () => {
  const property = { propertyKey: ' temp ', name: ' 温度 ', dataType: 'NUMBER', min: -20, max: 80 }
  assert.deepEqual(normalizeProductProperties([property])[0].propertyKey, 'temp')
  assert.equal(property.propertyKey, ' temp ')
  assert.throws(() => normalizeProductProperties([property, { ...property, propertyKey: 'temp' }]), /重复/)
  for (const patch of [{ propertyKey: ' ' }, { name: ' ' }, { min: 100, max: null }, { min: NaN }, { max: Infinity }]) assert.throws(() => normalizeProductProperties([{ ...property, ...patch }]))
})

test('Modbus channel points reject duplicate keys, fractional addresses and invalid BIT positions', () => {
  const point = { propertyKey: ' running ', functionCode: 3, registerAddress: 10, modbusDataType: 'BIT', bitIndex: 15 }
  assert.equal(normalizeChannelPoints([point], 'MODBUS_TCP')[0].propertyKey, 'running')
  for (const patch of [{ registerAddress: .5 }, { registerAddress: 65536 }, { bitIndex: 16 }, { registerLength: 0 }, { functionCode: 6 }, { scale: Infinity }]) assert.throws(() => normalizeChannelPoints([{ ...point, ...patch }], 'MODBUS_TCP'))
  assert.throws(() => normalizeChannelPoints([point, point], 'MODBUS_TCP'), /重复/)
})

test('three gateway modes and exact text or HEX heartbeat validation', () => {
  assert.deepEqual(PROTOCOL_OPTIONS.map(p => p.value), ['MQTT', 'MODBUS_TCP_SERVER', 'MODBUS_TCP'])
  for (const value of ['GW01', '设备01', 'A'.repeat(128)]) assert.ok(validHeartbeat(value, 'TEXT'))
  for (const value of ['', ' ', 'A', '汉'.repeat(43)]) assert.ok(!validHeartbeat(value, 'TEXT'))
  assert.ok(validHeartbeat('00 01 0D 0a', 'HEX'))
  for (const value of ['00', 'AAA', '0x1234', '123G', 'AB'.repeat(129)]) assert.ok(!validHeartbeat(value, 'HEX'))
  const point = { propertyKey: ' temp ', functionCode: 3, registerAddress: 0, modbusDataType: 'UINT16' }
  assert.equal(normalizeChannelPoints([point], 'MODBUS_TCP_SERVER')[0].propertyKey, 'temp')
  assert.throws(() => normalizeChannelPoints([{ ...point, registerAddress: -1 }], 'MODBUS_TCP_SERVER'))
})

test('MQTT points trim JSON paths and reject the unfinished default data path', () => {
  const point = { propertyKey: ' temperature ', path: ' data.temperature ', dataType: 'NUMBER' }
  assert.equal(normalizeChannelPoints([point], 'MQTT')[0].path, 'data.temperature')
  assert.throws(() => normalizeChannelPoints([{ ...point, path: 'data.' }], 'MQTT'), /完整/)
})

test('device and product selectors include options beyond the first page and stop on an empty page', async () => {
  const all = Array.from({ length: 401 }, (_, id) => ({ id: id + 1 }))
  const requests = []
  const result = await collectPages(async (page, size) => { requests.push(page); return { page, size, total: all.length, records: all.slice((page - 1) * size, page * size) } })
  assert.deepEqual(requests, [1, 2, 3])
  assert.deepEqual(result.records, all)
  let calls = 0
  const shortened = await collectPages(async (page, size) => { calls++; return { page, size, total: 1000, records: page === 1 ? all.slice(0, 200) : [] } })
  assert.equal(calls, 2)
  assert.equal(shortened.records.length, 200)
})
