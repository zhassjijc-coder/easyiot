#!/usr/bin/env node
import path from 'node:path'
import fs from 'node:fs/promises'
import { spawn } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { migrateTelemetry, migrationConfig } from './lib/telemetry-migration.mjs'

const help = `Usage: node tools/telemetry-migrate.mjs --dry-run|--run [--resume] [--batch-size 100] [--checkpoint PATH] [--mysql-container NAME]
Read-only MySQL iot_telemetry -> TDengine. Requires Node.js 22.12+ and a MySQL 8 client, or Docker + --mysql-container.
Load your deployment env first (Node --env-file=backend/.env is supported); passwords never enter process arguments.
Source: MYSQL_HOST/PORT/DB/USERNAME/PASSWORD; EASYIOT_MYSQL_CLIENT optionally selects a mysql executable.
Target: IOT_TDENGINE_URL/DATABASE/USERNAME/PASSWORD/KEEP_DAYS/TIMEOUT_MS.
Stop telemetry collection before the real migration. Source data is never deleted.
--dry-run validates source pages without writing TDengine or checkpoints; --run writes, --resume replays an interrupted batch safely.
TDengine retains one value per device/property/timestamp; duplicate MySQL rows resolve to the greatest source id.
Data older than TDengine KEEP may be rejected: increase retention before migrating old history. See docs/TDENGINE.md.`

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
let lockFile, lockOwned = false
async function main() {
  const args = process.argv.slice(2)
  if (args.includes('--help')) { console.log(help); return }
  let mode, resume = false, batchSize = 100, checkpoint, container
  while (args.length) {
    const arg = args.shift()
    if (arg === '--dry-run' || arg === '--run') { if (mode) throw new Error('Choose exactly one of --dry-run or --run'); mode = arg }
    else if (arg === '--resume') resume = true
    else if (['--checkpoint', '--batch-size', '--mysql-container'].includes(arg)) {
      const value = args.shift()
      if (!value || value.startsWith('--')) throw new Error(`${arg} requires a value`)
      if (arg === '--checkpoint') checkpoint = path.resolve(value)
      if (arg === '--mysql-container') { if (!/^[a-zA-Z0-9][a-zA-Z0-9_.-]*$/.test(value)) throw new Error('Invalid MySQL container name'); container = value }
      if (arg === '--batch-size') { if (!/^\d+$/.test(value)) throw new Error('Batch size must be 1 to 1000'); batchSize = Number(value) }
    } else throw new Error(`Unknown option: ${arg}`)
  }
  if (!mode) throw new Error('Choose --dry-run or --run; use --help for configuration')
  const config = migrationConfig()
  config.mysqlContainer = container || null
  checkpoint ||= path.join(root, 'deploy/.cache/migration', `${config.mysqlDatabase}-to-${config.tdengineDatabase}.json`)
  const readMysql = sql => new Promise((resolve, reject) => {
    const mysqlArgs = ['--no-defaults', '--batch', '--raw', '--skip-column-names', '--default-character-set=utf8mb4',
      '--protocol=TCP', '--host', container ? '127.0.0.1' : config.mysqlHost, '--port', container ? '3306' : config.mysqlPort,
      '--user', config.mysqlUsername, '--database', config.mysqlDatabase, '--execute', sql]
    const executable = container ? 'docker' : config.mysqlClient
    const childArgs = container ? ['exec', '-i', '-e', 'MYSQL_PWD', container, 'mysql', ...mysqlArgs] : mysqlArgs
    const child = spawn(executable, childArgs, { env: { ...process.env, MYSQL_PWD: config.mysqlPassword }, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] })
    let output = '', failed = false
    const timeout = setTimeout(() => { failed = true; child.kill(); reject(new Error('MySQL query timed out; checkpoint is retained')) }, 60000)
    child.stdout.setEncoding('utf8')
    child.stdout.on('data', chunk => {
      output += chunk
      if (Buffer.byteLength(output, 'utf8') > 16 * 1024 * 1024) { failed = true; child.kill(); reject(new Error('MySQL output exceeded limit; reduce --batch-size')) }
    })
    // Drain stderr but never print SQL, credentials or connection details from it.
    child.stderr.resume()
    child.once('error', () => { clearTimeout(timeout); if (!failed) reject(new Error(`Cannot run ${container ? 'docker/mysql' : 'MySQL client'}; install the client or select --mysql-container`)) })
    child.once('close', code => { clearTimeout(timeout); if (!failed) code === 0 ? resolve(output) : reject(new Error(`MySQL read failed (exit ${code}); check source credentials/schema/client; checkpoint is retained`)) })
  })
  if (mode === '--run') {
    await fs.mkdir(path.dirname(checkpoint), { recursive: true })
    lockFile = `${checkpoint}.lock`
    try {
      const existing = JSON.parse(await fs.readFile(lockFile, 'utf8'))
      if (!Number.isSafeInteger(existing.pid) || existing.pid < 1) throw new Error('Invalid migration lock; inspect the checkpoint lock file')
      let alive = true
      try { process.kill(existing.pid, 0) } catch (error) { if (error.code === 'ESRCH') alive = false }
      if (alive) throw new Error('Another migration may be running for this checkpoint')
      await fs.unlink(lockFile)
    } catch (error) { if (error.code !== 'ENOENT') throw error }
    await fs.writeFile(lockFile, JSON.stringify({ pid: process.pid }), { flag: 'wx', mode: 0o600 })
    lockOwned = true
  }
  console.log(`${mode === '--dry-run' ? 'Validating' : 'Migrating'} ${config.mysqlDatabase}.iot_telemetry -> ${config.tdengineDatabase}.telemetry; source rows are retained`)
  const result = await migrateTelemetry({ config, checkpoint, batchSize, dryRun: mode === '--dry-run', resume, readMysql })
  console.log(`${mode === '--dry-run' ? 'Validation' : 'Migration'} complete: ${result.rows} source rows; snapshot max id ${result.maxId}${result.minTs ? `; timestamp range ${result.minTs}..${result.maxTs} ms` : ''}`)
  if (mode === '--run') console.log(`Checkpoint: ${checkpoint}. Restart the backend with IOT_TELEMETRY_STORE=tdengine and verify historical charts.`)
  else console.log('No TDengine data or checkpoint was written. TDengine compatibility/retention is verified during --run.')
}
try { await main() } catch (error) { console.error(`FAIL ${error.message}`); process.exitCode = 1 }
finally { if (lockOwned) await fs.unlink(lockFile).catch(() => {}) }
