import { test } from 'node:test'
import assert from 'node:assert/strict'
import { build } from 'esbuild'
const compiled = await build({ entryPoints: ['src/video/player.ts'], bundle: true, write: false, format: 'esm' })
const { startVideo } = await import('data:text/javascript;base64,' + Buffer.from(compiled.outputFiles[0].text).toString('base64'))
const tick = () => new Promise(resolve => setImmediate(resolve))
test('unavailable peer connection returns recoverable feedback without crashing the view', () => {
  const states = []
  const stop = startVideo({}, () => {}, (...state) => states.push(state), () => { throw new Error('unsupported') })
  stop(); assert.equal(states[0][0], 'error')
})
function fixtures() {
  const video = new EventTarget()
  video.pause = () => {}; video.play = async () => {}; video.srcObject = null
  const pc = { connectionState: 'new', iceGatheringState: 'complete', closed: 0, answers: 0,
    localDescription: { sdp: 'v=0\r\nm=video 9 RTP/AVP 96\r\n' }, addTransceiver() {},
    async createOffer() { return this.localDescription }, async setLocalDescription() {},
    async setRemoteDescription() { this.answers++ }, close() { this.closed++ } }
  const states = []
  return { video, pc, states, changed: (...state) => states.push(state) }
}
test('unmount aborts pending signaling and ignores late answers', async () => {
  const { video, pc, states, changed } = fixtures()
  let resolve, signal
  const stop = startVideo(video, (_, s) => { signal = s; return new Promise(r => { resolve = r }) }, changed, () => pc)
  await tick(); stop(); stop()
  assert.equal(signal.aborted, true)
  resolve({ sdp: 'v=0' }); await tick()
  assert.equal(pc.answers, 0); assert.equal(pc.closed, 1); assert.equal(video.srcObject, null)
  assert.deepEqual(states, [['connecting']])
})
test('playing is only reported after actual media playback and cleanup releases tracks', async () => {
  const { video, pc, states, changed } = fixtures()
  const stop = startVideo(video, async () => ({ sdp: 'v=0' }), changed, () => pc)
  await tick(); assert.equal(pc.answers, 1); assert.deepEqual(states, [['connecting']])
  let stopped = 0
  const track = { stop() { stopped++ } }
  pc.ontrack({ streams: [{ getTracks: () => [track] }], track })
  video.dispatchEvent(new Event('playing'))
  assert.equal(states.at(-1)[0], 'playing')
  stop(); assert.equal(stopped, 1); assert.equal(video.srcObject, null)
})
test('failed signaling closes the connection and reports retryable error', async () => {
  const { video, pc, states, changed } = fixtures()
  startVideo(video, async () => { throw new Error('service offline') }, changed, () => pc)
  await tick()
  assert.equal(pc.closed, 1); assert.deepEqual(states.at(-1), ['error', 'service offline'])
})
test('invalid answer and failed transport cannot appear as successful playback', async () => {
  const a = fixtures()
  startVideo(a.video, async () => ({ sdp: '<html>bad</html>' }), a.changed, () => a.pc)
  await tick(); assert.equal(a.pc.answers, 0); assert.equal(a.pc.closed, 1)
  const b = fixtures()
  startVideo(b.video, async () => ({ sdp: 'v=0' }), b.changed, () => b.pc)
  await tick(); b.pc.connectionState = 'failed'; b.pc.onconnectionstatechange()
  assert.equal(b.states.at(-1)[0], 'error'); assert.equal(b.pc.closed, 1)
})
test('closing during ICE gathering prevents subsequent API requests', async () => {
  const { video, pc, changed } = fixtures(); pc.iceGatheringState = 'gathering'
  let called = 0
  const stop = startVideo(video, async () => { called++; return { sdp: 'v=0' } }, changed, () => pc)
  await tick(); stop(); await tick(); assert.equal(called, 0); assert.equal(pc.closed, 1)
})
