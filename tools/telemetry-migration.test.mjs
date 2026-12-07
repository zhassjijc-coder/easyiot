import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import http from 'node:http'
import { createHash } from 'node:crypto'
import { migrateTelemetry, migrationConfig, sourceQuery, rowSql, tdString, tdSql } from './lib/telemetry-migration.mjs'

const fixture = (id, overrides = {}) => ({ id: String(id), deviceId: '9007199254740993', propertyKey: '温度', value: '21.25', valueStr: null, ts: '1792368000123', ...overrides })
const reader = rows => async sql => {
  assert.match(sql, /^SELECT /, 'migration must never mutate source MySQL')
  if (sql.startsWith('SELECT CAST(COALESCE(MAX(id)')) return rows.at(-1)?.id || '0'
  const match = /WHERE id>(\d+) AND id<=(\d+) ORDER BY id ASC LIMIT (\d+)$/.exec(sql)
  assert.ok(match, 'query must page by source id with a fixed upper bound')
  return rows.filter(row => BigInt(row.id) > BigInt(match[1]) && BigInt(row.id) <= BigInt(match[2])).slice(0, Number(match[3])).map(row => JSON.stringify(row)).join('\n')
}
const target = statements => async sql => { statements.push(sql); return { code: 0, data: sql.startsWith('SELECT `precision`') ? [['ms', '365d,365d,365d']] : [] } }
async function temporary(t) {
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), 'easyiot-migration-test-'))
  t.after(async () => { assert.equal(path.dirname(directory), os.tmpdir()); await fs.rm(directory, { recursive: true, force: true }) })
  return path.join(directory, 'checkpoint.json')
}

test('migration SQL preserves 64-bit identifiers, millisecond timestamps, nulls and Unicode safely', () => {
  const row = fixture('9007199254740994', { propertyKey: "温度');DROP DATABASE x;--\\", value: '-1.23456789012345e+100', valueStr: "设备🙂 ' \\ \n\r\t" })
  const sql = rowSql(row, 'easyiot_ts')
  const hash = createHash('sha256').update(`${row.deviceId}:${row.propertyKey}`, 'utf8').digest('hex')
  assert.ok(sql.startsWith(`INSERT INTO \`easyiot_ts\`.\`t_${hash}\` USING \`easyiot_ts\`.\`telemetry\``))
  assert.ok(sql.includes('TAGS (9007199254740993,'))
  assert.ok(sql.includes('1792368000123,-1.23456789012345e+100,'))
  assert.ok(sql.includes("温度\\');DROP DATABASE x;--\\\\"))
  assert.ok(sql.includes("设备🙂 \\' \\\\ \\n\\r\\t"))
  assert.ok(rowSql(fixture('1', { value: null, valueStr: '' }), 'easyiot_ts').endsWith("VALUES (1792368000123,NULL,'')"))
  assert.ok(rowSql(fixture('1', { value: null }), 'easyiot_ts').endsWith('VALUES (1792368000123,NULL,NULL)'))
  assert.equal(tdString('\\n'), "'\\\\n'")
  assert.throws(() => rowSql(fixture('1', { value: '1);DROP DATABASE x' }), 'easyiot_ts'), /numeric/)
  assert.throws(() => rowSql(fixture('1', { propertyKey: '长'.repeat(65) }), 'easyiot_ts'), /property/)
  assert.throws(() => rowSql(fixture('1', { ts: 1792368000123 }), 'easyiot_ts'), /64-bit/)
  assert.throws(() => rowSql(fixture('1', { valueStr: 'contains\0NUL' }), 'easyiot_ts'), /NUL/)
  assert.throws(() => sourceQuery('0;DROP', '100', 100), /bounds/)
})

test('dry-run validates all source pages without TDengine writes or checkpoint files', async t => {
  const checkpoint = await temporary(t)
  const rows = [fixture('1'), fixture('2', { valueStr: '设备🙂\n第二行' }), fixture('9007199254740993', { ts: '1792368000124' })]
  const result = await migrateTelemetry({ config: migrationConfig({}), checkpoint, batchSize: 2, dryRun: true, readMysql: reader(rows), executeTd: () => assert.fail('dry-run wrote TDengine'), log: () => {} })
  assert.equal(result.rows, 3); assert.equal(result.maxId, '9007199254740993'); assert.equal(result.lastId, '9007199254740993')
  assert.equal(result.minTs, '1792368000123'); assert.equal(result.maxTs, '1792368000124')
  await assert.rejects(fs.access(checkpoint), { code: 'ENOENT' })
})

test('interrupted migration resumes from the last committed batch and replays rows in source-id order', async t => {
  const checkpoint = await temporary(t), config = migrationConfig({ MYSQL_PASSWORD: 'source-secret', IOT_TDENGINE_PASSWORD: 'target-secret' })
  const rows = [fixture('1', { value: '1' }), fixture('2', { value: '2' }), fixture('3', { value: '3' }), fixture('4', { value: '4' })]
  const statements = []; let inserts = 0, actual = null
  const executeTd = async sql => {
    if (sql.startsWith('INSERT')) {
      inserts++
      actual = /VALUES \(1792368000123,([^,]+),NULL\)$/.exec(sql)?.[1]
      if (inserts === 3) throw new Error('simulated connection loss after accepted row')
    }
    return target(statements)(sql)
  }
  await assert.rejects(migrateTelemetry({ config, checkpoint, batchSize: 2, readMysql: reader(rows), executeTd, log: () => {} }), /connection loss/)
  const saved = JSON.parse(await fs.readFile(checkpoint, 'utf8'))
  assert.equal(saved.lastId, '2'); assert.equal(saved.rows, 2); assert.equal(saved.complete, false)
  assert.ok(!JSON.stringify(saved).includes('secret'))
  const result = await migrateTelemetry({ config, checkpoint, batchSize: 2, resume: true, readMysql: reader(rows), executeTd, log: () => {} })
  assert.equal(result.lastId, '4'); assert.equal(result.rows, 4); assert.equal(result.complete, true)
  assert.equal(actual, '4', 'greatest MySQL id wins for duplicate device/property/timestamp')
  assert.equal(inserts, 5, 'uncertain row is replayed without losing later values')
  const ids = statements.filter(sql => sql.startsWith('INSERT')).map(sql => /VALUES \(1792368000123,([^,]+),NULL\)$/.exec(sql)[1])
  assert.deepEqual(ids, ['1', '2', '3', '4'])
})

test('migration rejects mismatched or reused checkpoints and non-millisecond targets', async t => {
  const checkpoint = await temporary(t), config = migrationConfig({})
  await migrateTelemetry({ config, checkpoint, readMysql: reader([]), executeTd: target([]), log: () => {} })
  await assert.rejects(migrateTelemetry({ config, checkpoint, readMysql: reader([]), executeTd: target([]) }), /Checkpoint exists/)
  await assert.rejects(migrateTelemetry({ config: { ...config, tdengineDatabase: 'other' }, checkpoint, resume: true, readMysql: reader([]), executeTd: () => assert.fail('mismatched checkpoint wrote target') }), /does not match/)
  await assert.rejects(migrateTelemetry({ config, checkpoint: checkpoint + '.new', readMysql: reader([]), executeTd: async sql => ({ code: 0, data: sql.startsWith('SELECT `precision`') ? [['us', '365d,365d,365d']] : [] }) }), /millisecond precision/)
})

test('migration validates actual retention before checkpoint/data writes and supports short KEEP databases', async t => {
  const checkpoint = await temporary(t), config = migrationConfig({ IOT_TDENGINE_KEEP_DAYS: '7' })
  const statements = []
  await migrateTelemetry({ config, checkpoint, readMysql: reader([]), executeTd: async sql => { statements.push(sql); return { code: 0, data: sql.startsWith('SELECT `precision`') ? [['ms', '7d,7d,7d']] : [] } } })
  assert.match(statements[0], /KEEP 7 DURATION 1 VGROUPS 1 BUFFER 16/)
  for (const actual of ['6d,6d,6d', '1h,1h,1h', 'bad-format', null, '9007199254740992d']) {
    const failedCheckpoint = checkpoint + String(actual).replaceAll(/[^a-zA-Z0-9]/g, '')
    const written = []
    await assert.rejects(migrateTelemetry({ config, checkpoint: failedCheckpoint, readMysql: reader([]), executeTd: async sql => { written.push(sql); return { code: 0, data: sql.startsWith('SELECT `precision`') ? [['ms', actual]] : [] } } }), /KEEP/)
    assert.ok(!written.some(sql => sql.startsWith('INSERT') || sql.startsWith('CREATE STABLE')))
    await assert.rejects(fs.access(failedCheckpoint), { code: 'ENOENT' })
  }
})

test('migration rejects unsafe database origins, names, bounds and out-of-order source pages', async t => {
  const checkpoint = await temporary(t)
  for (const MYSQL_DB of ['easyiot;DROP', 'x'.repeat(65)]) assert.throws(() => migrationConfig({ MYSQL_DB }), /identifiers/)
  for (const IOT_TDENGINE_URL of ['http://user:secret@localhost:6041', 'http://localhost:6041/?token=secret', 'file:///tmp/file']) assert.throws(() => migrationConfig({ IOT_TDENGINE_URL }), /HTTP\(S\) origin/)
  assert.throws(() => migrationConfig({ IOT_TDENGINE_KEEP_DAYS: '0' }), /KEEP_DAYS/)
  const readMysql = async sql => sql.startsWith('SELECT CAST(COALESCE(MAX(id)') ? '2' : [fixture('2'), fixture('1')].map(row => JSON.stringify(row)).join('\n')
  await assert.rejects(migrateTelemetry({ config: migrationConfig({}), checkpoint, dryRun: true, readMysql }), /not ordered/)
})

test('TDengine REST sends UTF-8 SQL and authentication while keeping error bodies private', async () => {
  let mode = 'ok'
  const server = http.createServer(async (request, response) => {
    assert.equal(request.headers.authorization, `Basic ${Buffer.from('root:local-secret').toString('base64')}`)
    let body = ''; for await (const chunk of request) body += chunk
    assert.equal(body, "SELECT '温度🙂'")
    response.setHeader('Content-Type', 'application/json')
    if (mode === 'unauthorized') { response.writeHead(401).end('local-secret'); return }
    response.end(JSON.stringify(mode === 'ok' ? { code: 0, data: [['温度🙂']] } : { code: 123, desc: 'local-secret' }))
  })
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
  try {
    const config = migrationConfig({ IOT_TDENGINE_URL: `http://127.0.0.1:${server.address().port}`, IOT_TDENGINE_PASSWORD: 'local-secret' })
    assert.deepEqual((await tdSql(config, "SELECT '温度🙂'")).data, [['温度🙂']])
    mode = 'unauthorized'
    await assert.rejects(tdSql(config, "SELECT '温度🙂'"), error => /HTTP 401/.test(error.message) && !/local-secret/.test(error.message))
    mode = 'sqlerror'
    await assert.rejects(tdSql(config, "SELECT '温度🙂'"), error => /code 123/.test(error.message) && !/local-secret/.test(error.message))
  } finally { server.closeAllConnections(); await new Promise(resolve => server.close(resolve)) }
})
