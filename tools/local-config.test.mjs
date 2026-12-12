import test from 'node:test'
import assert from 'node:assert/strict'
import http from 'node:http'
import { localConfig, localEnvironment } from './lib/local-config.mjs'

test('local demo fixtures opt in explicitly and can be disabled independently of simulator', () => {
  const config = localConfig({})
  assert.equal(localEnvironment(config, 'E:/workspace', 'test', { IOT_DEMO_DATA_ENABLED: 'false' }).IOT_DEMO_DATA_ENABLED, 'true')
  const disabled = localEnvironment(config, 'E:/workspace', 'test', { EASYIOT_LOCAL_DEMO_DATA_ENABLED: 'false', IOT_DEMO_DATA_ENABLED: 'true' })
  assert.equal(disabled.IOT_DEMO_DATA_ENABLED, 'false')
  assert.equal(disabled.IOT_SIMULATOR_ENABLED, 'true')
})
import { checkLocalTdengine } from './lib/local-tdengine.mjs'

test('local runner cannot select a business database through inherited or explicit database settings', () => {
  assert.equal(localConfig({ MYSQL_DB: 'production' }).database, 'easyiot_local')
  assert.throws(() => localConfig({ EASYIOT_LOCAL_DB: 'production' }), /easyiot_local/)
  assert.throws(() => localConfig({ EASYIOT_LOCAL_DB: 'easyiot_local;DROP DATABASE easyiot' }), /easyiot_local/)
  assert.equal(localConfig({ EASYIOT_LOCAL_DB: 'easyiot_local_QA17' }).database, 'easyiot_local_QA17')
})
test('local runner rejects invalid and conflicting service ports before starting any process', () => {
  for (const value of ['0', '1023', '65536', '8080x', '8080.1']) assert.throws(() => localConfig({ EASYIOT_LOCAL_HTTP_PORT: value }))
  assert.throws(() => localConfig({ EASYIOT_LOCAL_WEB_PORT: '8080' }), /different/)
  assert.throws(() => localConfig({ EASYIOT_LOCAL_MODBUS_SERVER_PORT: '15020' }), /different/)
  const env = localEnvironment(localConfig({}), '.', 'secret', { IOT_MODBUS_SERVER_HOST: '0.0.0.0' })
  assert.equal(env.IOT_MODBUS_SERVER_HOST, '127.0.0.1')
  assert.equal(env.IOT_MODBUS_SERVER_PORT, '15021')
  assert.throws(() => localConfig({ EASYIOT_LOCAL_MQTT_PORT: '15020' }), /different/)
})

test('local video requires an explicit local switch and never inherits production video credentials', () => {
  const base = { IOT_VIDEO_ENABLED: 'true', IOT_VIDEO_API_SECRET: 'production', IOT_VIDEO_PASSWORD: 'production' }
  const disabled = localEnvironment(localConfig({}), 'E:/workspace', 'test', base)
  assert.equal(disabled.IOT_VIDEO_ENABLED, 'false'); assert.equal(disabled.IOT_VIDEO_API_SECRET, ''); assert.equal(disabled.IOT_VIDEO_PASSWORD, '')
  const enabled = localEnvironment(localConfig({}), 'E:/workspace', 'test', { ...base, EASYIOT_LOCAL_VIDEO_ENABLED: 'true', EASYIOT_LOCAL_VIDEO_API_SECRET: 'fixture' })
  assert.equal(enabled.IOT_VIDEO_ENABLED, 'true'); assert.equal(enabled.IOT_VIDEO_API_SECRET, 'fixture')
})
test('production Spring/JVM settings cannot override isolated database and local listener configuration', () => {
  const env = localEnvironment(localConfig({}), 'E:/workspace with spaces', 'test-secret', {
    JAVA_HOME: 'E:/jdk17', SPRING_APPLICATION_JSON: '{"spring":{"datasource":{"url":"production"}}}',
    SPRING_CONFIG_LOCATION: 'production.yml', SPRING_PROFILES_ACTIVE: 'production', JAVA_TOOL_OPTIONS: '-Dspring.datasource.url=production',
    SPRING_DATASOURCE_URL: 'production', MYSQL_DB: 'business', SERVER_ADDRESS: '0.0.0.0',
  })
  for (const name of ['SPRING_APPLICATION_JSON', 'SPRING_CONFIG_LOCATION', 'SPRING_PROFILES_ACTIVE', 'JAVA_TOOL_OPTIONS']) assert.equal(env[name], undefined)
  assert.match(env.SPRING_DATASOURCE_URL, /\/easyiot_local\?/)
  assert.equal(env.MYSQL_DB, 'easyiot_local'); assert.equal(env.SERVER_ADDRESS, '127.0.0.1')
  assert.equal(env.JAVA_HOME, 'E:/jdk17'); assert.equal(env.IOT_SIMULATOR_ENABLED, 'true')
  assert.match(env.IOT_MQTT_DATA_PATH.replaceAll('\\', '/'), /deploy\/\.cache\/local\/easyiot_local\/mqtt$/)
})

test('local telemetry defaults to MySQL and isolates inherited production TDengine settings', () => {
  const env = localEnvironment(localConfig({ IOT_TELEMETRY_STORE: 'tdengine', IOT_TDENGINE_DATABASE: 'production' }), 'E:/workspace', 'test', {
    IOT_TELEMETRY_STORE: 'tdengine', IOT_TDENGINE_URL: 'https://production.example',
    IOT_TDENGINE_DATABASE: 'production', IOT_TDENGINE_PASSWORD: 'production', IOT_TDENGINE_KEEP_DAYS: '1',
    IOT_TDENGINE_UNRECOGNIZED_OVERRIDE: 'production',
  })
  assert.equal(env.IOT_TELEMETRY_STORE, 'mysql')
  assert.equal(env.IOT_TDENGINE_URL, 'http://127.0.0.1:6041')
  assert.equal(env.IOT_TDENGINE_DATABASE, 'easyiot_local_ts')
  assert.equal(env.IOT_TDENGINE_PASSWORD, 'taosdata')
  assert.equal(env.IOT_TDENGINE_KEEP_DAYS, '365')
  assert.equal(env.IOT_TDENGINE_UNRECOGNIZED_OVERRIDE, undefined)
})

test('explicit local TDengine mode accepts isolated targets and rejects unsafe configuration', () => {
  const config = localConfig({ EASYIOT_LOCAL_TELEMETRY_STORE: 'tdengine', EASYIOT_LOCAL_TDENGINE_URL: 'http://localhost:16041/',
    EASYIOT_LOCAL_TDENGINE_DATABASE: 'easyiot_local_ts_QA1', EASYIOT_LOCAL_TDENGINE_USERNAME: 'demo', EASYIOT_LOCAL_TDENGINE_PASSWORD: 'local-secret' })
  const env = localEnvironment(config, 'E:/workspace', 'test', {})
  assert.equal(env.IOT_TELEMETRY_STORE, 'tdengine')
  assert.equal(env.IOT_TDENGINE_URL, 'http://localhost:16041')
  assert.equal(env.IOT_TDENGINE_DATABASE, 'easyiot_local_ts_QA1')
  assert.equal(env.IOT_TDENGINE_USERNAME, 'demo')
  assert.equal(env.IOT_TDENGINE_PASSWORD, 'local-secret')
  assert.throws(() => localConfig({ EASYIOT_LOCAL_TELEMETRY_STORE: 'other' }), /mysql or tdengine/)
  for (const value of ['production', 'easyiot_local_ts;drop', 'easyiot_local_ts_' + 'x'.repeat(60)]) assert.throws(() => localConfig({ EASYIOT_LOCAL_TDENGINE_DATABASE: value }), /easyiot_local_ts/)
  for (const value of ['invalid', 'file:///tmp/test', 'http://user:password@localhost:6041', 'http://localhost:6041/rest/sql', 'http://localhost:6041/?token=secret']) assert.throws(() => localConfig({ EASYIOT_LOCAL_TDENGINE_URL: value }), /HTTP\(S\) origin/)
})

test('local TDengine preflight verifies SQL authentication and redacts server error details', async () => {
  let mode = 'ok'
  const server = http.createServer(async (request, response) => {
    assert.equal(request.url, '/rest/sql')
    assert.equal(request.method, 'POST')
    assert.equal(request.headers.authorization, `Basic ${Buffer.from('demo:密码').toString('base64')}`)
    let body = ''
    for await (const chunk of request) body += chunk
    assert.equal(body, 'SELECT SERVER_VERSION()')
    if (mode === 'unauthorized') { response.writeHead(401).end('sensitive server details'); return }
    response.setHeader('Content-Type', 'application/json')
    response.end(mode === 'sqlerror' ? JSON.stringify({ code: 1, desc: 'sensitive server details' }) : JSON.stringify({ code: 0, data: [['3.3.6.0']] }))
  })
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
  try {
    const config = { tdengineUrl: `http://127.0.0.1:${server.address().port}`, tdengineUsername: 'demo', tdenginePassword: '密码' }
    await checkLocalTdengine(config)
    mode = 'unauthorized'
    await assert.rejects(checkLocalTdengine(config), error => /HTTP 401/.test(error.message) && !/sensitive|密码/.test(error.message))
    mode = 'sqlerror'
    await assert.rejects(checkLocalTdengine(config), error => /SQL check failed/.test(error.message) && !/sensitive|密码/.test(error.message))
  } finally { server.closeAllConnections(); await new Promise(resolve => server.close(resolve)) }
})
