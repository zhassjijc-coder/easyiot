#!/usr/bin/env node
// Local contract fixture only. No real camera/video is generated.
import http from 'node:http'
const secret = 'local_video_fixture'
const channels = [
  { id: 'rtsp_demo_entrance', name: '园区入口 · 接口演示', channel_id: 'DEMO-01', type: 'RTSP', is_online: true },
  { id: 'gb_demo_workshop', name: '生产车间 · 接口演示', channel_id: '34010000001320000002', type: 'GB28181', is_online: false },
  { id: 'onvif_demo_pump', name: '泵站巡检 · 接口演示', channel_id: 'DEMO-03', type: 'ONVIF', is_online: true },
]
http.createServer((req, res) => {
  res.setHeader('Content-Type', 'application/json; charset=utf-8')
  if (req.headers.authorization !== `Bearer ${secret}`) { res.writeHead(401).end('{}'); return }
  const url = new URL(req.url, 'http://127.0.0.1')
  if (url.pathname === '/channels') {
    const key = url.searchParams.get('key') || ''
    const matches = channels.filter(c => c.id === key || c.name.includes(key) || c.channel_id.includes(key))
    const size = Number(url.searchParams.get('size') || 12), page = Number(url.searchParams.get('page') || 1)
    res.end(JSON.stringify({ items: matches.slice((page - 1) * size, page * size), total: matches.length }))
  } else { res.writeHead(503).end(JSON.stringify({ msg: '接口演示没有真实视频，请连接实际 GoWVP 和摄像头' })) }
}).listen(15123, '127.0.0.1', () => console.log('Video API fixture at 127.0.0.1:15123; no real video. Ctrl+C stops it.'))
