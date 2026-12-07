import { test } from 'node:test'
import assert from 'node:assert/strict'
import { build } from 'esbuild'
const compiled = await build({ entryPoints: ['src/client.ts'], bundle: true, write: false, format: 'esm' })
const { ApiClient, normalizeServer } = await import('data:text/javascript;base64,' + Buffer.from(compiled.outputFiles[0].text).toString('base64'))
const session = token => ({ token, server: 'https://iot.example.com', user: { id: 1, username: 'test', role: 'USER' } })
test('server accepts domain root and rejects embedded credentials, paths and non-HTTP schemes', () => {
  assert.equal(normalizeServer(''), '')
  assert.equal(normalizeServer('https://iot.example.com/'), 'https://iot.example.com')
  assert.equal(normalizeServer('http://10.0.2.2:8080'), 'http://10.0.2.2:8080')
  for (const url of ['javascript:alert(1)', 'http://user:password@host', 'https://host/api', 'https://host/?token=secret', 'https://host/#x', '//host']) assert.throws(() => normalizeServer(url))
})
test('request unwraps Result and sends the current token only to the configured server', async () => {
  let observed
  const client = new ApiClient('https://iot.example.com', () => session('token'), () => {}, async (url, options) => { observed = { url, options }; return { status: 200, body: { code: 200, data: { value: 12 } } } })
  assert.deepEqual(await client.request('/devices/1'), { value: 12 })
  assert.equal(observed.url, 'https://iot.example.com/api/devices/1'); assert.equal(observed.options.headers.Authorization, 'Bearer token')
  await assert.rejects(client.request('//evil.example/'), /无效/)
})
test('old 401 responses cannot log out a newly signed-in account', async () => {
  let current = session('old'), resolve, expired = 0
  const client = new ApiClient(current.server, () => current, () => expired++, () => new Promise(r => { resolve = r }))
  const pending = client.request('/devices'); current = session('new')
  resolve({ status: 401, body: { code: 401, message: 'expired' } })
  await assert.rejects(pending, /expired/); assert.equal(expired, 0)
})
test('current 401 expires session but bad anonymous login does not', async () => {
  let expired = 0
  const client = new ApiClient('https://iot.example.com', () => session('token'), () => expired++, async () => ({ status: 200, body: { code: 401, message: 'rejected' } }))
  await assert.rejects(client.request('/auth/login', { anonymous: true }), /rejected/); assert.equal(expired, 0)
  await assert.rejects(client.request('/devices'), /rejected/); assert.equal(expired, 1)
})
test('cancelled native requests discard late responses and avoid expiring a session', async () => {
  let resolve, expired = 0
  const client = new ApiClient('https://iot.example.com', () => session('token'), () => expired++, () => new Promise(r => { resolve = r }))
  const controller = new AbortController(), pending = client.request('/devices', { signal: controller.signal })
  controller.abort(); resolve({ status: 401, body: { code: 401 } })
  await assert.rejects(pending, { name: 'AbortError' }); assert.equal(expired, 0)
})
test('already cancelled requests make no network call and server errors retain session', async () => {
  let calls = 0, expired = 0
  const client = new ApiClient('https://iot.example.com', () => session('token'), () => expired++, async () => { calls++; return { status: 200, body: { code: 502, message: '视频服务离线' } } })
  const controller = new AbortController(); controller.abort()
  await assert.rejects(client.request('/devices', { signal: controller.signal }), { name: 'AbortError' }); assert.equal(calls, 0)
  await assert.rejects(client.request('/video/bindings'), /视频服务离线/); assert.equal(expired, 0)
})

test('an old server client never receives the new server token after switching servers', async () => {
  let called = false
  const client = new ApiClient('https://old.example.com', () => session('new-secret'), () => {}, async () => { called = true; return {} })
  await assert.rejects(client.request('/devices'), /服务器已切换/)
  assert.equal(called, false)
})

test('native request timeout releases the UI even if its transport never settles', { timeout: 1000 }, async () => {
  const client = new ApiClient('', () => null, () => {}, () => new Promise(() => {}))
  await assert.rejects(client.request('/devices', { timeout: 15 }), /请求超时/)
})

test('native cancellation releases the UI without waiting for a response', { timeout: 1000 }, async () => {
  const client = new ApiClient('', () => null, () => {}, () => new Promise(() => {}))
  const controller = new AbortController()
  const pending = client.request('/devices', { signal: controller.signal })
  controller.abort()
  await assert.rejects(pending, { name: 'AbortError' })
})
