#!/usr/bin/env node
// 部署后只读验收：登录获取临时 token，检查静态页面、API 与 WebSocket 心跳。
import assert from 'node:assert/strict'

const args = process.argv.slice(2)
if (args.includes('--help')) {
  console.log('Usage: node tools/deployment-smoke.mjs --url http://127.0.0.1:8088 [--skip-web] [--dev] [--mobile]')
  console.log('Requires Node.js 22.12+. Credentials: EASYIOT_TEST_USERNAME / EASYIOT_TEST_PASSWORD (default admin / admin123).')
  process.exit(0)
}
let address = 'http://127.0.0.1:8088', skipWeb = false, dev = false, mobile = false
for (let i = 0; i < args.length; i++) {
  if (args[i] === '--url' && args[i + 1]) address = args[++i]
  else if (args[i] === '--skip-web') skipWeb = true
  else if (args[i] === '--dev') dev = true
  else if (args[i] === '--mobile') mobile = true
  else throw new Error(`Unknown or incomplete option: ${args[i]}`)
}
const base = new URL(address)
assert.ok(['http:', 'https:'].includes(base.protocol), 'URL must use HTTP or HTTPS')
assert.equal(base.pathname, '/', 'EasyIoT is deployed at the domain root; omit a URL subpath')
assert.ok(!base.username && !base.password && !base.search && !base.hash, 'Do not embed credentials or query parameters in --url')
assert.ok(typeof WebSocket === 'function', 'This smoke test requires Node.js 22.12+ with WebSocket support')
const username = process.env.EASYIOT_TEST_USERNAME || 'admin'
const password = process.env.EASYIOT_TEST_PASSWORD || 'admin123'
let passed = 0
function pass(label) { passed++; console.log(`PASS ${label}`) }
async function response(path, options = {}) {
  return fetch(new URL(path, base), { ...options, signal: AbortSignal.timeout(15000) })
}
async function api(path, token, body) {
  const headers = { Accept: 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) }
  if (body) headers['Content-Type'] = 'application/json'
  const res = await response(`/api${path}`, { headers, ...(body ? { method: 'POST', body: JSON.stringify(body) } : {}) })
  assert.equal(res.status, 200, `${path}: HTTP ${res.status}`)
  assert.match(res.headers.get('content-type') || '', /application\/json/i, `${path}: received HTML instead of API JSON; check the proxy`)
  const result = await res.json()
  assert.equal(result.code, 200, `${path}: API code ${result.code}; ${result.message || ''}`)
  return result.data
}
function websocketHeartbeat(token) {
  return new Promise((resolve, reject) => {
    const url = new URL('/ws/realtime', base)
    url.protocol = base.protocol === 'https:' ? 'wss:' : 'ws:'
    url.searchParams.set('token', token)
    const socket = new WebSocket(url)
    let complete = false
    const finish = error => {
      if (complete) return
      complete = true; clearTimeout(timer); socket.close()
      if (error) reject(error); else resolve()
    }
    const timer = setTimeout(() => finish(new Error('WebSocket heartbeat timed out; check /ws/realtime Upgrade proxy and token')), 15000)
    socket.addEventListener('open', () => socket.send(JSON.stringify({ type: 'ping' })))
    socket.addEventListener('message', event => {
      try { if (JSON.parse(String(event.data)).type === 'pong') finish() } catch { /* Other realtime frames do not satisfy the heartbeat. */ }
    })
    socket.addEventListener('error', () => finish(new Error('WebSocket connection failed; check proxy, protocol and certificate')))
    socket.addEventListener('close', () => { if (!complete) finish(new Error('WebSocket closed before pong')) })
  })
}

try {
  if (!skipWeb) {
    let script
    for (const path of ['/', '/devices', '/dashboard', '/scada']) {
      const res = await response(path)
      assert.equal(res.status, 200, `${path}: frontend HTTP ${res.status}`)
      const html = await res.text()
      assert.match(html, /id=["']root["']/, `${path}: missing React root; check SPA fallback`)
      const match = html.match(/<script\b[^>]*\bsrc=["']([^"']+)["']/i)
      assert.ok(match, `${path}: missing frontend entry script`)
      if (script) assert.equal(match[1], script, `${path}: should return the same SPA entry`)
      script = match[1]
      pass(`frontend ${path}`)
    }
    const asset = await response(script)
    assert.equal(asset.status, 200, 'Frontend JavaScript asset unavailable')
    assert.match(asset.headers.get('content-type') || '', /javascript/i, 'Asset URL returned HTML; check static-file routing')
    pass('frontend entry asset')
    if (!dev) {
      const missing = await response('/assets/__easyiot_deployment_missing__.js')
      assert.equal(missing.status, 404, 'Missing asset must return 404 instead of SPA HTML')
      pass('missing asset returns 404')
    }
  }
  if (mobile) {
    const entry = await response('/app/')
    assert.equal(entry.status, 200, 'Mobile /app/ entry unavailable')
    const html = await entry.text()
    const script = html.match(/<script\b[^>]*\bsrc=["']([^"']+)["']/i)?.[1]
    assert.ok(script, 'Mobile entry script missing')
    const scriptUrl = new URL(script, new URL('/app/', base))
    assert.equal(scriptUrl.origin, base.origin, 'Mobile script must be local')
    assert.ok(scriptUrl.pathname.startsWith('/app/assets/'), 'Mobile entry must load its own /app/assets/ bundle')
    pass('mobile /app/ entry')
    assert.match(entry.headers.get('cache-control') || '', /no-store/i, 'Mobile entry must not remain cached after upgrades')
    pass('mobile entry cache control')
    const asset = await response(scriptUrl.pathname)
    assert.equal(asset.status, 200, 'Mobile entry asset missing')
    assert.match(asset.headers.get('content-type') || '', /javascript/i, 'Mobile asset returned HTML')
    assert.match(asset.headers.get('cache-control') || '', /immutable/i, 'Hashed mobile asset should be cached')
    pass('mobile entry asset and cache control')
    assert.equal((await response('/app/assets/__easyiot_deployment_missing__.js')).status, 404, 'Missing mobile asset must return 404')
    pass('missing mobile asset returns 404')
  }
  const unauthorized = await response('/api/stats/overview')
  assert.equal(unauthorized.status, 401, 'Protected API must reject unauthenticated requests')
  pass('API authentication boundary')
  const login = await api('/auth/login', undefined, { username, password })
  assert.ok(login?.token, 'Login did not return a token')
  const token = login.token
  pass('login')
  await api('/auth/me', token); pass('current user')
  await api('/stats/overview', token); pass('overview statistics')
  for (const path of ['/products?size=1', '/devices?size=1', '/alarm-rules?size=1', '/alarms?size=1', '/gateways?size=1']) {
    const page = await api(path, token)
    assert.ok(Array.isArray(page?.records), `${path}: invalid paginated data`)
    pass(path.split('?')[0])
  }
  for (const path of ['/dashboards', '/cloud-scenes']) {
    assert.ok(Array.isArray(await api(path, token)), `${path}: expected list data`)
    pass(path)
  }
  await websocketHeartbeat(token); pass('WebSocket authenticated ping/pong')
  console.log(`Deployment smoke passed: ${passed} checks. No business data was created, updated or deleted.`)
} catch (error) {
  console.error(`FAIL ${error.message}`)
  process.exitCode = 1
}
