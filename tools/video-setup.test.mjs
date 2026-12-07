import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
for (const native of [false, true]) test(`video setup generates matching credentials and ports, refuses overwrite (${native ? 'native' : 'docker'})`, () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'easyiot-video-test-'))
  try {
    fs.mkdirSync(path.join(root, 'tools'))
    const script = path.join(root, 'tools/video-setup.mjs')
    fs.copyFileSync(fileURLToPath(new URL('./video-setup.mjs', import.meta.url)), script)
    const args = [script, '--host', '192.168.1.10', ...(native ? ['--native'] : [])]
    const first = spawnSync(process.execPath, args, { encoding: 'utf8' })
    assert.equal(first.status, 0, first.stderr)
    const config = fs.readFileSync(path.join(root, 'deploy/video/data/config.toml'), 'utf8')
    const ini = fs.readFileSync(path.join(root, 'deploy/video/data/zlm.ini'), 'utf8')
    const env = fs.readFileSync(path.join(root, 'deploy/video/video.env'), 'utf8')
    const password = env.match(/IOT_VIDEO_PASSWORD=(\w+)/)[1]
    const secret = config.match(/^Secret = '(\w+)'/m)[1]
    assert.ok(config.includes(`Password = '${password}'`)); assert.ok(ini.includes(`secret=${secret}`))
    assert.ok(config.includes(`HTTPPort = ${native ? 18089 : 8080}`)); assert.ok(ini.includes(`port=${native ? 18089 : 8080}`))
    assert.ok(!first.stdout.includes(password)); assert.ok(!first.stdout.includes(secret))
    assert.notEqual(spawnSync(process.execPath, args, { encoding: 'utf8' }).status, 0)
    assert.equal(fs.readFileSync(path.join(root, 'deploy/video/video.env'), 'utf8'), env)
  } finally {
    assert.equal(path.dirname(root), path.resolve(os.tmpdir()))
    assert.ok(path.basename(root).startsWith('easyiot-video-test-'))
    fs.rmSync(root, { recursive: true, force: true })
  }
})
test('invalid camera host is rejected before configuration is written', () => {
  for (const host of ['127.0.0.1', 'localhost', "192.168.1.1'\nPassword='bad", '0.0.0.0']) {
    const result = spawnSync(process.execPath, [fileURLToPath(new URL('./video-setup.mjs', import.meta.url)), '--host', host], { encoding: 'utf8' })
    assert.notEqual(result.status, 0)
    assert.match(result.stderr, /--host must/)
  }
})
