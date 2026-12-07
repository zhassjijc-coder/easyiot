import { useEffect, useRef, useState } from 'react'
import { Button, Space, Spin, Typography } from 'antd'
import { PlayCircleOutlined, ReloadOutlined, StopOutlined, VideoCameraOutlined } from '@ant-design/icons'
import { startVideo } from '@/video/player'
import { videoApi, type VideoBinding } from '@/api/video'

export default function VideoPlayer({ binding }: { binding: VideoBinding }) {
  const video = useRef<HTMLVideoElement>(null)
  const [attempt, setAttempt] = useState(0)
  const [state, setState] = useState('idle')
  const [error, setError] = useState('')
  useEffect(() => {
    if (!attempt || !binding.enabled || !video.current) { setState('idle'); setError(''); if (!binding.enabled) setAttempt(0); return }
    if (!window.isSecureContext || !window.RTCPeerConnection) {
      setState('error'); setError('视频播放需要 HTTPS 或 localhost，以及支持 WebRTC 的浏览器'); return
    }
    let active = true
    const stop = startVideo(video.current, (sdp, signal) => videoApi.offer(binding.id, sdp, signal), (next, reason) => {
      if (active) { setState(next); setError(reason || '') }
    })
    const hidden = () => { if (document.hidden) setAttempt(0) }
    document.addEventListener('visibilitychange', hidden)
    return () => { active = false; stop(); document.removeEventListener('visibilitychange', hidden) }
  }, [binding.id, binding.enabled, attempt])
  return <div className="video-viewer">
    <video ref={video} muted autoPlay playsInline controls={state === 'playing'} aria-label={binding.name} />
    {state !== 'playing' && <div className="video-placeholder">
      {state === 'connecting' ? <Spin /> : <VideoCameraOutlined />}
      <strong>{!binding.enabled ? '关联已禁用' : state === 'connecting' ? '正在连接视频…' : state === 'error' ? '暂时无法播放' : '实时视频'}</strong>
      <Typography.Text type="secondary">{error || '按需播放 · 低延迟 WebRTC'}</Typography.Text>
      <Space>{binding.enabled && state !== 'connecting' && <Button type="primary" icon={state === 'error' ? <ReloadOutlined /> : <PlayCircleOutlined />} onClick={() => setAttempt(n => n + 1)}>{state === 'error' ? '重试' : '播放'}</Button>}</Space>
    </div>}
    {(state === 'playing' || state === 'connecting') && <Button className="video-stop" size="small" icon={<StopOutlined />} onClick={() => { setError(''); setAttempt(0) }}>停止观看</Button>}
  </div>
}
