import fs from 'node:fs/promises'
import path from 'node:path'
import { createHash } from 'node:crypto'

const identifier = /^[a-zA-Z_][a-zA-Z0-9_]{0,63}$/
const integer = /^(?:0|[1-9][0-9]*)$/
const signedInteger = /^-?(?:0|[1-9][0-9]*)$/
const double = /^-?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?$/

export function migrationConfig(env = process.env) {
  const database = env.MYSQL_DB || 'easyiot'
  const tdengineDatabase = env.IOT_TDENGINE_DATABASE || 'easyiot_ts'
  if (!identifier.test(database) || !identifier.test(tdengineDatabase)) throw new Error('MySQL and TDengine database names must be identifiers of at most 64 characters')
  const mysqlPort = env.MYSQL_PORT || '3306'
  if (!integer.test(mysqlPort) || Number(mysqlPort) < 1 || Number(mysqlPort) > 65535) throw new Error('MYSQL_PORT must be an integer from 1 to 65535')
  let url
  try { url = new URL(env.IOT_TDENGINE_URL || 'http://127.0.0.1:6041') } catch { throw new Error('IOT_TDENGINE_URL must be an HTTP(S) origin') }
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password || url.pathname !== '/' || url.search || url.hash) throw new Error('IOT_TDENGINE_URL must be an HTTP(S) origin without credentials, path or query')
  const keepDays = env.IOT_TDENGINE_KEEP_DAYS || '365'
  if (!integer.test(keepDays) || Number(keepDays) < 1 || Number(keepDays) > 365000) throw new Error('IOT_TDENGINE_KEEP_DAYS must be 1 to 365000')
  const timeoutMs = env.IOT_TDENGINE_TIMEOUT_MS || '5000'
  if (!integer.test(timeoutMs) || Number(timeoutMs) < 100 || Number(timeoutMs) > 300000) throw new Error('IOT_TDENGINE_TIMEOUT_MS must be 100 to 300000')
  return {
    mysqlHost: env.MYSQL_HOST || '127.0.0.1', mysqlPort,
    mysqlDatabase: database, mysqlUsername: env.MYSQL_USERNAME || 'root', mysqlPassword: env.MYSQL_PASSWORD ?? '',
    mysqlClient: env.EASYIOT_MYSQL_CLIENT || 'mysql',
    tdengineUrl: url.origin, tdengineDatabase,
    tdengineUsername: env.IOT_TDENGINE_USERNAME || 'root', tdenginePassword: env.IOT_TDENGINE_PASSWORD ?? 'taosdata',
    keepDays: Number(keepDays), timeoutMs: Number(timeoutMs),
  }
}

export function sourceQuery(afterId, maxId, batchSize) {
  if (!integer.test(String(afterId)) || !integer.test(String(maxId)) || !Number.isInteger(batchSize) || batchSize < 1 || batchSize > 1000) throw new Error('Invalid source page bounds')
  // JSON_OBJECT escapes tabs/newlines and preserves Unicode; CAST avoids losing
  // 64-bit ids/timestamps through JavaScript JSON numbers.
  return `SELECT JSON_OBJECT('id',CAST(id AS CHAR),'deviceId',CAST(device_id AS CHAR),'propertyKey',property_key,'value',CAST(value AS CHAR),'valueStr',value_str,'ts',CAST(ts AS CHAR)) FROM iot_telemetry WHERE id>${afterId} AND id<=${maxId} ORDER BY id ASC LIMIT ${batchSize}`
}

export function tdString(value) {
  if (typeof value !== 'string') throw new Error('Expected a string')
  if (value.includes('\0')) throw new Error('TDengine strings cannot contain NUL; clean this source row explicitly before retrying')
  return `'${value.replaceAll('\\', '\\\\').replaceAll("'", "\\'").replaceAll('"', '\\"').replaceAll('\n', '\\n').replaceAll('\r', '\\r').replaceAll('\t', '\\t')}'`
}

function int64(value, positive = false) {
  if (typeof value !== 'string' || !(positive ? integer : signedInteger).test(value)) throw new Error('Invalid 64-bit integer in source row')
  const parsed = BigInt(value)
  if (parsed < (positive ? 1n : -9223372036854775808n) || parsed > 9223372036854775807n) throw new Error('Source integer is outside signed 64-bit range')
  return value
}

export function rowSql(row, database) {
  if (!identifier.test(database)) throw new Error('Invalid TDengine database')
  int64(row.id, true); int64(row.deviceId); int64(row.ts)
  if (typeof row.propertyKey !== 'string' || [...row.propertyKey].length > 64) throw new Error(`Invalid property key at source id ${row.id}`)
  if (row.valueStr !== null && (typeof row.valueStr !== 'string' || [...row.valueStr].length > 255)) throw new Error(`Invalid string value at source id ${row.id}`)
  if (row.propertyKey.includes('\0') || row.valueStr?.includes('\0')) throw new Error(`NUL is unsupported by TDengine at source id ${row.id}; clean this source row explicitly before retrying`)
  if (row.value !== null && (typeof row.value !== 'string' || !double.test(row.value) || !Number.isFinite(Number(row.value)))) throw new Error(`Invalid numeric value at source id ${row.id}`)
  const table = `t_${createHash('sha256').update(`${row.deviceId}:${row.propertyKey}`, 'utf8').digest('hex')}`
  return `INSERT INTO \`${database}\`.\`${table}\` USING \`${database}\`.\`telemetry\` TAGS (${row.deviceId},${tdString(row.propertyKey)}) VALUES (${row.ts},${row.value ?? 'NULL'},${row.valueStr === null ? 'NULL' : tdString(row.valueStr)})`
}

export function migrationScope(config) {
  return {
    mysqlHost: config.mysqlHost, mysqlPort: String(config.mysqlPort), mysqlDatabase: config.mysqlDatabase,
    mysqlContainer: config.mysqlContainer || null,
    mysqlUsername: config.mysqlUsername, tdengineUrl: config.tdengineUrl, tdengineDatabase: config.tdengineDatabase,
    tdengineUsername: config.tdengineUsername, schemaVersion: 1,
  }
}

export async function tdSql(config, sql) {
  let response, result
  try {
    response = await fetch(`${config.tdengineUrl}/rest/sql`, {
      method: 'POST', headers: {
        Authorization: `Basic ${Buffer.from(`${config.tdengineUsername}:${config.tdenginePassword}`, 'utf8').toString('base64')}`,
        'Content-Type': 'text/plain; charset=utf-8',
      }, body: sql, signal: AbortSignal.timeout(config.timeoutMs),
    })
    if (!response.ok) throw new Error(`HTTP ${response.status}`)
    result = await response.json()
  } catch (error) { throw new Error(`TDengine request failed${/^HTTP \d+$/.test(error.message) ? ` (${error.message})` : ''}; check adapter access, credentials and timeout; checkpoint is retained`) }
  if (result.code !== 0) throw new Error(`TDengine SQL failed (code ${Number.isInteger(result.code) ? result.code : 'unknown'}); check schema/retention and server logs; checkpoint is retained`)
  return result
}

async function writeCheckpoint(filename, state) {
  const temporary = `${filename}.${process.pid}.tmp`
  await fs.writeFile(temporary, `${JSON.stringify(state, null, 2)}\n`, { mode: 0o600 })
  await fs.rename(temporary, filename)
}

// Source MySQL is read-only. A failed/partially accepted batch can be replayed:
// TDengine identifies a sample by child table + timestamp and replaces its value.
export async function migrateTelemetry({ config, checkpoint, batchSize = 100, dryRun = false, resume = false, readMysql, executeTd = sql => tdSql(config, sql), log = console.log }) {
  if (!Number.isInteger(batchSize) || batchSize < 1 || batchSize > 1000) throw new Error('Batch size must be 1 to 1000')
  const scope = migrationScope(config)
  let state
  if (resume) {
    state = JSON.parse(await fs.readFile(checkpoint, 'utf8'))
    if (state.version !== 1 || JSON.stringify(state.scope) !== JSON.stringify(scope) || !integer.test(state.lastId) || !integer.test(state.maxId) || BigInt(state.lastId) > BigInt(state.maxId) || !Number.isSafeInteger(state.rows) || state.rows < 0) throw new Error('Checkpoint does not match this source/target or has invalid progress; use the original configuration')
  } else {
    if (!dryRun) {
      try { await fs.access(checkpoint); throw new Error('Checkpoint exists; use --resume or choose another --checkpoint path') } catch (error) { if (error.code !== 'ENOENT') throw error }
    }
    const maxLines = await readMysql('SELECT CAST(COALESCE(MAX(id),0) AS CHAR) FROM iot_telemetry')
    const maxId = maxLines.trim()
    if (!integer.test(maxId)) throw new Error('MySQL returned an invalid snapshot id')
    state = { version: 1, scope, maxId, lastId: '0', rows: 0, complete: false }
  }
  if (!dryRun) {
    await executeTd(`CREATE DATABASE IF NOT EXISTS \`${config.tdengineDatabase}\` PRECISION 'ms' KEEP ${config.keepDays}${config.keepDays < 10 ? ' DURATION 1' : ''} VGROUPS 1 BUFFER 16`)
    const precision = await executeTd(`SELECT \`precision\`,\`keep\` FROM information_schema.ins_databases WHERE name=${tdString(config.tdengineDatabase)}`)
    if (String(precision.data?.[0]?.[0]).toLowerCase() !== 'ms') throw new Error('TDengine target must use millisecond precision; select a new database with PRECISION ms')
    const actualKeep = precision.data?.[0]?.[1]
    let longestKeepMs = 0
    if (typeof actualKeep !== 'string') throw new Error('Cannot verify TDengine actual KEEP; inspect the target database retention before retrying')
    for (const part of actualKeep.split(',')) {
      const match = /^([0-9]+)([dhm]?)$/i.exec(part.trim())
      if (!match) throw new Error('Cannot parse TDengine actual KEEP; inspect the target database retention before retrying')
      const multiplier = match[2].toLowerCase() === 'h' ? 3600000 : match[2].toLowerCase() === 'm' ? 60000 : 86400000
      const duration = Number(match[1]) * multiplier
      if (!Number.isSafeInteger(duration)) throw new Error('TDengine actual KEEP is out of range')
      longestKeepMs = Math.max(longestKeepMs, duration)
    }
    if (longestKeepMs < config.keepDays * 86400000) throw new Error('TDengine actual KEEP is shorter than IOT_TDENGINE_KEEP_DAYS; align retention or ALTER DATABASE before retrying')
    await executeTd(`CREATE STABLE IF NOT EXISTS \`${config.tdengineDatabase}\`.\`telemetry\` (\`ts\` TIMESTAMP,\`value\` DOUBLE,\`value_str\` NCHAR(255)) TAGS (\`device_id\` BIGINT,\`property_key\` NCHAR(64))`)
    await fs.mkdir(path.dirname(checkpoint), { recursive: true })
    await writeCheckpoint(checkpoint, state)
  }
  let minTs = null, maxTs = null
  while (BigInt(state.lastId) < BigInt(state.maxId)) {
    const raw = await readMysql(sourceQuery(state.lastId, state.maxId, batchSize))
    const lines = raw.split(/\r?\n/).filter(line => line.length)
    if (!lines.length) { state.lastId = state.maxId; break }
    if (lines.length > batchSize) throw new Error('MySQL returned more than the requested page')
    let previousId = BigInt(state.lastId)
    const rows = lines.map(line => {
      let row
      try { row = JSON.parse(line) } catch { throw new Error('MySQL returned invalid JSON; use the MySQL 8 client with UTF-8 support') }
      const sql = rowSql(row, config.tdengineDatabase)
      const id = BigInt(row.id)
      if (id <= previousId || id > BigInt(state.maxId)) throw new Error('MySQL source rows are not ordered within the snapshot')
      previousId = id
      const ts = BigInt(row.ts)
      if (minTs === null || ts < minTs) minTs = ts
      if (maxTs === null || ts > maxTs) maxTs = ts
      return { row, sql }
    })
    if (!dryRun) {
      // Serial writes preserve the newest MySQL id for duplicate series/ts,
      // including when the duplicate straddles two checkpoint batches.
      for (const { sql } of rows) await executeTd(sql)
    }
    state.lastId = rows.at(-1).row.id
    state.rows += rows.length
    if (!dryRun) await writeCheckpoint(checkpoint, state)
    if (state.rows % 10000 === 0) log(`${dryRun ? 'Validated' : 'Migrated'} ${state.rows} source rows; last id ${state.lastId}/${state.maxId}`)
  }
  state.complete = true
  if (!dryRun) await writeCheckpoint(checkpoint, state)
  return { ...state, minTs: minTs?.toString() ?? null, maxTs: maxTs?.toString() ?? null }
}
