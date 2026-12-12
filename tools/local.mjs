#!/usr/bin/env node
import fs from 'node:fs'
import path from 'node:path'
import net from 'node:net'
import { fileURLToPath } from 'node:url'
import { randomBytes } from 'node:crypto'
import { spawn, spawnSync } from 'node:child_process'
import { localConfig, localEnvironment } from './lib/local-config.mjs'
import { checkLocalTdengine } from './lib/local-tdengine.mjs'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const cache = path.join(root, 'deploy/.cache/local')
const args = process.argv.slice(2)
const help = 'Usage: node tools/local.mjs [doctor|start|check] [--offline] [--skip-build]\nstart: install dependencies, test/build, start Java + Vite + Modbus; Ctrl+C stops owned children.\n--offline: use existing Maven/npm caches; --skip-build: reuse prepared JAR/dependencies without regression/build.\nConfig: EASYIOT_LOCAL_DB, EASYIOT_LOCAL_MYSQL_HOST/PORT/USERNAME/PASSWORD, EASYIOT_LOCAL_HTTP_PORT/WEB_PORT/MQTT_PORT.\nTelemetry: EASYIOT_LOCAL_TELEMETRY_STORE=mysql (local compatibility default) or tdengine.\nTDengine: EASYIOT_LOCAL_TDENGINE_URL/DATABASE/USERNAME/PASSWORD (default http://127.0.0.1:6041, easyiot_local_ts, root/taosdata).\nDefaults: easyiot_local, MySQL 127.0.0.1:3306 root/root, HTTP 8080, Web 5173, MQTT 1883, Modbus simulator 15020, Modbus server 15021 (EASYIOT_LOCAL_MODBUS_SERVER_PORT).'
if (args.includes('--help')) { console.log(help); process.exit(0) }
const command = args[0] && !args[0].startsWith('-') ? args.shift() : 'start'
if (!['doctor', 'start', 'check'].includes(command) || args.some(a => !['--offline', '--skip-build'].includes(a))) {
  console.error(help); process.exit(2)
}
const windows = process.platform === 'win32'
const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', windows ? 'java.exe' : 'java') : 'java'
const children = new Map()
let stopping = false, lockOwned = false
const lock = path.join(cache, 'session.json')
const delay = ms => new Promise(resolve => setTimeout(resolve, ms))

function tool(name, toolArgs, options = {}) {
  // On Windows these are constant commands; no credentials, user paths or untrusted arguments enter cmd.exe.
  if (windows && ['mvn', 'npm'].includes(name)) {
    if (toolArgs.some(a => !/^[-A-Za-z0-9=./]+$/.test(a))) throw new Error('Unexpected shell argument in build command')
    return { executable: process.env.ComSpec || 'cmd.exe', args: ['/d', '/s', '/c', `${name}.cmd ${toolArgs.join(' ')}`], options }
  }
  return { executable: name, args: toolArgs, options }
}
function version(name, toolArgs) {
  const t = tool(name, toolArgs)
  const result = spawnSync(t.executable, t.args, { cwd: root, encoding: 'utf8', timeout: 15000, windowsHide: true })
  if (result.error || result.status !== 0) throw new Error(`${name} is missing or failed (check JAVA_HOME/PATH). ${result.error?.code || ''}`)
  return `${result.stdout || ''}\n${result.stderr || ''}`.trim()
}
async function tcpOpen(host, port) {
  return new Promise(resolve => {
    const socket = net.createConnection({ host, port })
    let done = false
    const finish = value => { if (!done) { done = true; socket.destroy(); resolve(value) } }
    socket.setTimeout(3000, () => finish(false))
    socket.once('connect', () => finish(true)); socket.once('error', () => finish(false))
  })
}
async function freePort(port) {
  return new Promise((resolve, reject) => {
    const server = net.createServer()
    server.once('error', () => reject(new Error(`Port ${port} is occupied or unavailable. No existing process was stopped.`)))
    // Probe the same address as our services. Windows may allow a wildcard probe
    // beside an occupied loopback listener, giving a misleading success.
    server.listen({ port, host: '127.0.0.1', exclusive: true }, () => server.close(resolve))
  })
}
async function preflight(config) {
  const [nodeMajor, nodeMinor] = process.versions.node.split('.').map(Number)
  if (nodeMajor < 22 || (nodeMajor === 22 && nodeMinor < 12) || typeof WebSocket !== 'function') throw new Error('Node.js 22.12+ with native WebSocket is required')
  const javaVersion = version(java, ['-version'])
  if (!/version\s+"17[.\-"]/i.test(javaVersion)) throw new Error('Use JDK 17; set JAVA_HOME to the JDK 17 installation')
  console.log(`PASS Java 17 (${java})`)
  if (!args.includes('--skip-build')) version('mvn', ['-version'])
  version('npm', ['--version'])
  console.log(`PASS build tools and Node.js ${process.versions.node}`)
  if (!await tcpOpen(config.mysqlHost, config.mysqlPort)) throw new Error(`MySQL is unavailable at ${config.mysqlHost}:${config.mysqlPort}. Start MySQL or set EASYIOT_LOCAL_MYSQL_HOST/PORT`)
  console.log(`PASS MySQL TCP ${config.mysqlHost}:${config.mysqlPort} (account/schema verified at startup)`)
  if (config.telemetryStore === 'tdengine') {
    await checkLocalTdengine(config)
    console.log(`PASS TDengine REST authentication; telemetry database: ${config.tdengineDatabase}`)
  }
  console.log(`Telemetry store: ${config.telemetryStore}${config.telemetryStore === 'mysql' ? ' (local compatibility mode; Compose uses TDengine by default)' : ' (MySQL business data + TDengine telemetry)'}`)
  for (const port of [config.httpPort, config.webPort, config.mqttPort, config.modbusPort, config.modbusServerPort]) await freePort(port)
  console.log('PASS HTTP, Web, MQTT and Modbus ports are available')
  console.log(`Local database: ${config.database}; existing databases are never reset or deleted`)
}
function acquireLock(config) {
  fs.mkdirSync(cache, { recursive: true })
  if (fs.existsSync(lock)) {
    let old
    try { old = JSON.parse(fs.readFileSync(lock, 'utf8')) } catch { throw new Error(`Invalid session record: inspect ${lock} before removing that file`) }
    if (!Number.isSafeInteger(old.pid) || old.pid <= 0) throw new Error(`Invalid session PID: inspect ${lock} before removing that file`)
    let alive = true
    try { process.kill(old.pid, 0) } catch (error) { if (error.code === 'ESRCH') alive = false }
    if (alive) throw new Error('A local runner may already be active. Stop it with Ctrl+C before starting another session')
    fs.unlinkSync(lock)
  }
  fs.writeFileSync(lock, JSON.stringify({ pid: process.pid, database: config.database, webPort: config.webPort, httpPort: config.httpPort }, null, 2), { flag: 'wx', mode: 0o600 })
  lockOwned = true
}
async function run(name, toolArgs, cwd, env) {
  const t = tool(name, toolArgs)
  await new Promise((resolve, reject) => {
    const child = spawn(t.executable, t.args, { cwd, env, stdio: 'inherit', windowsHide: true, detached: !windows })
    children.set(child, 'build')
    child.once('error', reject)
    child.once('exit', code => { children.delete(child); code === 0 ? resolve() : reject(new Error(`${name} failed (${code}); see the output above`)) })
  })
}
function service(name, executable, serviceArgs, cwd, env) {
  const logPath = path.join(cache, `${name}.log`)
  const log = fs.openSync(logPath, 'w', 0o600)
  const child = spawn(executable, serviceArgs, { cwd, env, stdio: ['ignore', log, log], windowsHide: true, detached: !windows })
  fs.closeSync(log)
  children.set(child, name)
  child.once('error', error => { console.error(`${name}: ${error.message}`); void stop(1) })
  child.once('exit', code => {
    children.delete(child)
    if (!stopping) { console.error(`${name} exited (${code}). Inspect ${logPath}`); void stop(1) }
  })
  return child
}
async function ready(url, status, child, timeout = 120000) {
  const end = Date.now() + timeout
  while (Date.now() < end && !stopping) {
    if (child.exitCode !== null || child.signalCode !== null) throw new Error('Service exited during startup; see deploy/.cache/local/*.log')
    try { if ((await fetch(url, { signal: AbortSignal.timeout(2000) })).status === status) return } catch { /* still starting */ }
    await delay(500)
  }
  throw new Error(`Startup timed out at ${url}. Check MySQL credentials and deploy/.cache/local/*.log`)
}
async function stop(code = 0) {
  if (stopping) return
  stopping = true
  const active = [...children.keys()]
  for (const child of active) if (child.exitCode === null && child.pid) {
    // cmd/npm/Maven can have grandchildren. Terminate only the tree spawned in this session.
    if (windows) spawnSync('taskkill.exe', ['/PID', String(child.pid), '/T', '/F'], { stdio: 'ignore', windowsHide: true })
    else { try { process.kill(-child.pid, 'SIGTERM') } catch { child.kill('SIGTERM') } }
  }
  const end = Date.now() + 5000
  while (children.size && Date.now() < end) await delay(100)
  for (const child of active) if (child.pid) {
    if (!windows) { try { process.kill(-child.pid, 'SIGKILL') } catch { /* group already exited */ } }
    else if (child.exitCode === null) child.kill('SIGKILL')
  }
  if (lockOwned) { try { fs.unlinkSync(lock) } catch { /* already removed */ } }
  if (active.length || lockOwned) console.log('Local services stopped. MySQL and local database data were retained.')
  process.exitCode = code
}
process.once('SIGINT', () => { void stop(0) })
process.once('SIGTERM', () => { void stop(0) })

try {
  const config = localConfig()
  if (command === 'check') {
    await run(process.execPath, [path.join(root, 'tools/deployment-smoke.mjs'), '--url', `http://127.0.0.1:${config.webPort}`, '--dev'], root, process.env)
  } else {
    await preflight(config)
    if (command === 'start') {
      acquireLock(config)
      // Isolate build processes too: inherited production JVM/Spring options must not leak into the local app.
      const env = localEnvironment(config, root, randomBytes(48).toString('base64'))
      const vite = path.join(root, 'front/node_modules/vite/bin/vite.js')
      if (!args.includes('--skip-build') || !fs.existsSync(vite)) await run('npm', ['ci', ...(args.includes('--offline') ? ['--offline'] : [])], path.join(root, 'front'), env)
      const jar = path.join(root, 'backend/target/easy-iot-backend-1.0.0.jar')
      if (!args.includes('--skip-build')) {
        const mvn = ['-B', ...(args.includes('--offline') ? ['-o'] : [])]
        if (fs.existsSync(path.join(root, 'backend/.cache/maven-repository'))) mvn.push('-Dmaven.repo.local=.cache/maven-repository')
        await run('mvn', [...mvn, 'package'], path.join(root, 'backend'), env)
        await run('npm', ['test'], path.join(root, 'front'), env)
        await run('npm', ['run', 'build'], path.join(root, 'front'), env)
      }
      if (!fs.existsSync(jar) || !fs.existsSync(vite)) throw new Error('JAR or frontend dependencies missing; start without --skip-build to prepare them')
      service('modbus', process.execPath, [path.join(root, 'backend/tools/modbus-slave-sim.mjs'), String(config.modbusPort)], root, env)
      const backend = service('backend', java, ['-jar', jar], root, env)
      await ready(`http://127.0.0.1:${config.httpPort}/api/auth/me`, 401, backend)
      // A 401 only proves HTTP readiness. Smoke also verifies schema, login, API and WebSocket.
      await run(process.execPath, [path.join(root, 'tools/deployment-smoke.mjs'), '--url', `http://127.0.0.1:${config.httpPort}`, '--skip-web'], root, env)
      const web = service('web', process.execPath, [vite, '--host', '127.0.0.1', '--port', String(config.webPort), '--strictPort'], path.join(root, 'front'), env)
      await ready(`http://127.0.0.1:${config.webPort}/`, 200, web, 30000)
      console.log(`\nEasyIoT ready: http://127.0.0.1:${config.webPort}\nLogin: admin / admin123 (or your existing local credentials)\nBusiness database: ${config.database}; telemetry: ${config.telemetryStore}${config.telemetryStore === 'tdengine' ? ` (${config.tdengineDatabase})` : ' (compatibility mode)'}\nSimulator and Modbus slave enabled\nLogs: ${cache}\nAnother terminal: node tools/local.mjs check\nKeep this terminal open. Ctrl+C stops only this session's children.`)
    }
  }
} catch (error) {
  if (!stopping) console.error(`FAIL ${error.message}`)
  await stop(1)
}
