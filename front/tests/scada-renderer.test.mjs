import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile, rm } from 'node:fs/promises'
import { createRequire } from 'node:module'
import { resolve } from 'node:path'
import { build } from 'esbuild'
import React from 'react'
import { renderToStaticMarkup } from 'react-dom/server'

const bundlePath = resolve('.test-build/scada-renderer-tests.cjs')
await build({
  stdin: {
    contents: `export { default as SceneRenderer } from './src/scada/SceneRenderer'; export { COMPONENT_DEFINITIONS } from './src/scada/catalog'`,
    resolveDir: process.cwd(), loader: 'tsx',
  },
  bundle: true, platform: 'node', format: 'cjs', packages: 'external',
  tsconfig: 'tsconfig.json', loader: { '.css': 'empty' }, outfile: bundlePath,
  plugins: [{
    name: 'initial-realtime-fixture',
    setup(builder) {
      // Zustand's server renderer reads the initial snapshot. Seed the real store
      // initializer so SSR can exercise bound readings without a DOM or network.
      builder.onLoad({ filter: /store[\\/]realtime\.ts$/ }, async ({ path }) => ({
        contents: (await readFile(path, 'utf8')).replace('telemetry: {},', `telemetry: { 6: { temperature: 26.83, running: false, missing: null } },`),
        loader: 'ts',
      }))
    },
  }],
})
after(() => rm(bundlePath, { force: true }))
const { SceneRenderer, COMPONENT_DEFINITIONS } = createRequire(import.meta.url)(bundlePath)

function render(type, overrides = {}, options = {}) {
  return renderToStaticMarkup(React.createElement(SceneRenderer, {
    component: { id: `test-${type}`, type, title: `测试 ${type}`, x: 0, y: 0, width: 240, height: 200, demoValue: 68, ...overrides },
    ...options,
  }))
}

test('all 24 catalog types render an accessible component without React warnings', () => {
  assert.equal(COMPONENT_DEFINITIONS.length, 24)
  assert.equal(new Set(COMPONENT_DEFINITIONS.map(({ type }) => type)).size, 24)
  const warnings = [], originalError = console.error
  console.error = (...args) => warnings.push(args.join(' '))
  try {
    for (const { type } of COMPONENT_DEFINITIONS) {
      const markup = render(type, {}, { demo: true })
      assert.ok(markup.length > 30, `${type} should render content`)
      assert.ok(markup.includes(`测试 ${type}`), `${type} should expose its configured title`)
    }
    assert.deepEqual(warnings, [])
  } finally { console.error = originalError }
})

test('unbound demo values are displayed only when demo mode is explicitly enabled', () => {
  assert.match(render('metric', {}, { demo: true }), /68\.0/)
  const live = render('metric')
  assert.doesNotMatch(live, /68\.0/)
  assert.match(live, /请绑定设备与属性/)
  assert.doesNotMatch(render('line'), /演示趋势|42\.0/)
})

test('bound telemetry takes priority over demo values and honors numeric precision and units', () => {
  const markup = render('metric', { deviceId: 6, propertyKey: 'temperature', precision: 2, unit: '°C' }, { demo: true })
  assert.match(markup, /26\.83/)
  assert.match(markup, /°C/)
  assert.doesNotMatch(markup, /68\.0|演示数据/)
})

test('missing bound data and null telemetry stay empty instead of falling back to a demo value', () => {
  for (const binding of [{ deviceId: 7, propertyKey: 'temperature' }, { deviceId: 6, propertyKey: 'missing' }]) {
    const markup = render('metric', binding, { demo: true })
    assert.match(markup, /等待设备数据/)
    assert.match(markup, /—/)
    assert.doesNotMatch(markup, /68\.0|演示数据/)
  }
})

test('control buttons remain disabled until preview has a complete binding and actual telemetry', () => {
  for (const type of ['switch', 'button']) {
    for (const [binding, options] of [
      [{}, { preview: true, demo: true }],
      [{ deviceId: 6 }, { preview: true }],
      [{ deviceId: 7, propertyKey: 'running' }, { preview: true, demo: true }],
      [{ deviceId: 6, propertyKey: 'running' }, { preview: false }],
    ]) assert.match(render(type, binding, options), /disabled=""/)
    // A false device value is valid telemetry, and must not disable the control.
    const enabled = render(type, { deviceId: 6, propertyKey: 'running' }, { preview: true })
    assert.doesNotMatch(enabled, /disabled=""/)
    assert.match(enabled, /操作前需要确认/)
  }
})

test('data tables show bound properties and never fill a missing device with demo rows', () => {
  const bound = render('dataTable', { deviceId: 6 }, { demo: true })
  assert.match(bound, /temperature/)
  assert.match(bound, /26\.83/)
  assert.match(bound, /false/)
  assert.doesNotMatch(bound, /128\.4|演示数据/)
  const missing = render('dataTable', { deviceId: 7 }, { demo: true })
  assert.match(missing, /等待设备上报点位/)
  assert.doesNotMatch(missing, /128\.4|演示数据/)
})
