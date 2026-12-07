import { test } from 'node:test'
import assert from 'node:assert/strict'
import { webcrypto } from 'node:crypto'
import { build } from 'esbuild'

globalThis.crypto ??= webcrypto
const compiled = await build({ stdin: { contents: `export * from './src/scada/editor'; export * from './src/scada/templates'; export * from './src/scada/catalog'`, resolveDir: process.cwd(), loader: 'ts' }, bundle: true, write: false, format: 'esm', platform: 'node', tsconfig: 'tsconfig.json' })
const { EMPTY_SCENE, COMPONENT_DEFINITIONS, constrainComponent, makeComponent, historyReducer, parseSceneDocument, waterStationTemplate, factoryTemplate } = await import(`data:text/javascript;base64,${Buffer.from(compiled.outputFiles[0].text).toString('base64')}`)
const types = COMPONENT_DEFINITIONS.map(d => d.type)
const validate = d => parseSceneDocument(d, types)
const initial = () => ({ past: [], present: structuredClone(EMPTY_SCENE), future: [] })

test('two templates have valid bounds, fresh component identities and survive JSON round-trip', () => {
  for (const template of [waterStationTemplate, factoryTemplate]) {
    const scene = template(), second = template()
    assert.deepEqual(validate(JSON.parse(JSON.stringify(scene))), scene)
    assert.ok(scene.components.length >= 14)
    assert.equal(new Set([...scene.components, ...second.components].map(c => c.id)).size, scene.components.length * 2)
  }
})

test('all 24 library components fit at canvas edges and when canvas shrinks', () => {
  assert.equal(new Set(types).size, 24)
  for (const definition of COMPONENT_DEFINITIONS) {
    const component = makeComponent(definition, EMPTY_SCENE, 9000, -20)
    assert.ok(component.x + component.width <= EMPTY_SCENE.width)
    assert.equal(component.y, 0)
    const small = { ...EMPTY_SCENE, width: 320, height: 320 }
    const resized = constrainComponent({ ...component, width: 9000, height: -20 }, small)
    validate({ ...small, components: [resized] })
    assert.equal(resized.width, 320)
    assert.equal(resized.height, 24)
  }
})

test('dragging many pointer steps creates one undo entry and redo restores final position', () => {
  let state = initial()
  const before = state.present
  for (let i = 1; i <= 30; i++) state = historyReducer(state, { type: 'transient', document: { ...before, height: 900 + i } })
  assert.equal(state.past.length, 0)
  state = historyReducer(state, { type: 'finish', before })
  assert.equal(state.past.length, 1)
  state = historyReducer(state, { type: 'undo' })
  assert.deepEqual(state.present, before)
  state = historyReducer(state, { type: 'redo' })
  assert.equal(state.present.height, 930)
})

test('new edit after undo drops redo, loading another scene clears history, and history is capped', () => {
  let state = initial()
  for (let i = 1; i <= 70; i++) state = historyReducer(state, { type: 'edit', document: { ...state.present, width: 1440 + i } })
  assert.equal(state.past.length, 50)
  state = historyReducer(state, { type: 'undo' })
  assert.equal(state.future.length, 1)
  state = historyReducer(state, { type: 'edit', document: { ...state.present, width: 1800 } })
  assert.equal(state.future.length, 0)
  state = historyReducer(state, { type: 'replace', document: EMPTY_SCENE })
  assert.equal(state.past.length, 0)
  assert.equal(state.future.length, 0)
  assert.equal(historyReducer(state, { type: 'undo' }), state)
})

test('malformed imports cannot introduce duplicate ids, unsupported types, bad data or off-canvas components', () => {
  const good = waterStationTemplate()
  for (const change of [
    d => { d.version = 2 }, d => { d.showGrid = 'false' }, d => { d.width = 9000 },
    d => { d.components.push({ ...d.components[0] }) }, d => { d.components[0].type = 'script' },
    d => { d.components[0].x = -1 }, d => { d.components[0].width = 9000 },
    d => { d.components[0].demoValue = NaN }, d => { d.components[0].precision = 1.5 },
    d => { d.components[0].min = 100; d.components[0].max = 10 },
    d => { d.components[0].deviceId = -2 }, d => { d.components[0].text = {} },
    d => { d.components[0].commandValue = Infinity },
  ]) {
    const bad = structuredClone(good); change(bad)
    assert.throws(() => validate(bad))
  }
  assert.throws(() => validate({ ...good, components: Array.from({ length: 201 }, (_, i) => ({ ...good.components[0], id: `id-${i}` })) }))
})

test('device property binding and command configuration are preserved through export / import', () => {
  const scene = waterStationTemplate()
  scene.components[2] = { ...scene.components[2], deviceId: 8, propertyKey: 'pressure', unit: 'MPa', min: 0, max: 10, precision: 2, command: 'setProperty', commandValue: 3.5 }
  assert.deepEqual(validate(JSON.parse(JSON.stringify(scene))).components[2], scene.components[2])
})

test('templates and all catalog components work on HTTP origins without crypto.randomUUID', () => {
  const originalCrypto = Object.getOwnPropertyDescriptor(globalThis, 'crypto')
  Object.defineProperty(globalThis, 'crypto', { configurable: true, value: { getRandomValues: array => webcrypto.getRandomValues(array) } })
  try {
    const scene = waterStationTemplate()
    const second = factoryTemplate()
    const components = COMPONENT_DEFINITIONS.map(definition => makeComponent(definition, EMPTY_SCENE))
    const ids = [...scene.components, ...second.components, ...components].map(component => component.id)
    assert.equal(new Set(ids).size, ids.length)
    ids.forEach(id => assert.match(id, /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/))
    validate(scene)
    validate(second)
  } finally {
    if (originalCrypto) Object.defineProperty(globalThis, 'crypto', originalCrypto)
    else delete globalThis.crypto
  }
})
