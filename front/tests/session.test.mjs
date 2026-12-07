import { test } from 'node:test'
import assert from 'node:assert/strict'
import { build } from 'esbuild'

const compiled = await build({ stdin: { contents: `export * from './src/utils/session'; export { useAuth } from './src/store/auth'`, resolveDir: process.cwd(), loader: 'ts' }, bundle: true, write: false, format: 'esm', platform: 'browser', tsconfig: 'tsconfig.json' })
const { shouldExpireSession, useAuth } = await import('data:text/javascript;base64,' + Buffer.from(compiled.outputFiles[0].text).toString('base64'))

test('a 401 expires only the session that sent the rejected request', () => {
  assert.equal(shouldExpireSession('Bearer old-token', 'new-token', '/devices'), false)
  assert.equal(shouldExpireSession('Bearer current-token', 'current-token', '/devices'), true)
  assert.equal(shouldExpireSession(undefined, 'new-token', '/devices'), false)
  assert.equal(shouldExpireSession(undefined, null, '/devices'), true)
})

test('a failed login never invalidates an existing session', () => {
  assert.equal(shouldExpireSession('Bearer current-token', 'current-token', '/auth/login'), false)
  assert.equal(shouldExpireSession(undefined, null, '/auth/login?source=form'), false)
})

test('unavailable browser storage permits login and logout in memory without crashing', () => {
  const original = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, get: () => { throw new Error('Storage unavailable') } })
  try {
    const user = { id: 1, username: 'test-user', realName: 'Test', role: 'USER' }
    useAuth.getState().setAuth('memory-token', user)
    assert.equal(useAuth.getState().token, 'memory-token')
    assert.deepEqual(useAuth.getState().user, user)
    useAuth.getState().logout()
    assert.equal(useAuth.getState().token, null)
    assert.equal(useAuth.getState().user, null)
  } finally {
    if (original) Object.defineProperty(globalThis, 'localStorage', original)
    else delete globalThis.localStorage
  }
})
