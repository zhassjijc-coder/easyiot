/** Owns one viewer connection. Closing a viewer must never stop a shared upstream channel. */
export function startVideo(
  video: HTMLVideoElement,
  offer: (sdp: string, signal: AbortSignal) => Promise<{ sdp: string }>,
  onState: (state: 'connecting' | 'playing' | 'error', message?: string) => void,
  createPeer = () => new RTCPeerConnection(),
) {
  const controller = new AbortController()
  let pc: RTCPeerConnection
  try { pc = createPeer() } catch { onState('error', '无法初始化 WebRTC，请检查浏览器支持'); return () => {} }
  let closed = false
  let iceTimer: ReturnType<typeof setTimeout> | undefined
  let disconnectTimer: ReturnType<typeof setTimeout> | undefined
  let finishIce = () => {}
  let stream: MediaStream | null = null
  const close = () => {
    if (closed) return
    closed = true
    controller.abort()
    clearTimeout(deadline)
    clearTimeout(iceTimer)
    clearTimeout(disconnectTimer)
    finishIce()
    pc.ontrack = null
    pc.onconnectionstatechange = null
    pc.onicegatheringstatechange = null
    pc.close()
    stream?.getTracks().forEach(track => track.stop())
    video.removeEventListener('playing', playing)
    video.pause()
    video.srcObject = null
  }
  const fail = (message: string) => {
    if (closed) return
    close()
    onState('error', message)
  }
  const playing = () => {
    if (!closed) { clearTimeout(deadline); onState('playing') }
  }
  const deadline = setTimeout(() => fail('连接超时，请检查摄像头、媒体端口和浏览器网络'), 60000)
  video.addEventListener('playing', playing)
  pc.ontrack = event => {
    if (closed) return
    if (!stream) stream = event.streams[0] || new MediaStream()
    if (!stream.getTracks().includes(event.track)) stream.addTrack(event.track)
    video.srcObject = stream
    video.play().catch(() => fail('浏览器未允许播放，请点击重试'))
  }
  pc.onconnectionstatechange = () => {
    clearTimeout(disconnectTimer)
    if (pc.connectionState === 'failed') fail('视频连接失败，请检查流媒体 SDP 地址及 UDP/TCP 端口')
    else if (pc.connectionState === 'disconnected') disconnectTimer = setTimeout(() => fail('视频连接已断开，请重试'), 8000)
  }
  onState('connecting')
  void (async () => {
    pc.addTransceiver('video', { direction: 'recvonly' })
    pc.addTransceiver('audio', { direction: 'recvonly' })
    const local = await pc.createOffer()
    if (closed) return
    await pc.setLocalDescription(local)
    if (closed) return
    if (pc.iceGatheringState !== 'complete') await new Promise<void>(resolve => {
      finishIce = resolve
      iceTimer = setTimeout(resolve, 4000)
      pc.onicegatheringstatechange = () => { if (pc.iceGatheringState === 'complete') resolve() }
    })
    clearTimeout(iceTimer)
    pc.onicegatheringstatechange = null
    if (closed) return
    const answer = await offer(pc.localDescription?.sdp || local.sdp || '', controller.signal)
    if (closed) return
    if (!answer.sdp?.startsWith('v=0')) throw new Error('视频平台返回了无效播放信息')
    await pc.setRemoteDescription({ type: 'answer', sdp: answer.sdp })
  })().catch(error => { if (!closed) fail(error instanceof Error ? error.message : '视频播放失败') })
  return close
}
