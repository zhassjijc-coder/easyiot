import { useRealtime } from '@/store/realtime'
import type { AlarmRecord, DeviceStatus, TelemetryValue } from '@/types'

/** 服务端推送消息(契约) */
export type RTMessage =
  | { type: 'telemetry'; deviceId: number; sn: string; values: Record<string, TelemetryValue>; ts: number }
  | { type: 'status'; deviceId: number; sn: string; status: DeviceStatus; ts: number }
  | { type: 'alarm'; alarm: AlarmRecord; ts: number }
  | { type: 'pong' }

type Handler = (msg: RTMessage) => void

const PING_INTERVAL = 30000
const MAX_BACKOFF = 30000

/**
 * 实时通道封装:
 * - 指数退避自动重连
 * - 30s 心跳 ping 保活
 * - 消息分发到 zustand realtime store + 本地订阅者
 */
export class RealtimeClient {
  private ws: WebSocket | null = null
  private handlers = new Set<Handler>()
  private pingTimer: number | null = null
  private retryTimer: number | null = null
  private retry = 0
  private token = ''
  private stopped = true

  connect(token: string): void {
    if (!token) {
      this.disconnect()
      return
    }
    if (!this.stopped && this.token === token && (this.ws || this.retryTimer !== null)) return
    this.disconnect()
    this.token = token
    this.retry = 0
    this.stopped = false
    this.open()
  }

  disconnect(): void {
    this.stopped = true
    this.clearTimers()
    if (this.ws) {
      this.ws.onopen = null
      this.ws.onmessage = null
      this.ws.onclose = null
      this.ws.onerror = null
      try {
        this.ws.close()
      } catch {
        /* ignore */
      }
      this.ws = null
    }
    useRealtime.getState().setConnected(false)
    useRealtime.getState().reset()
  }

  /** 订阅原始消息,返回取消订阅函数 */
  subscribe(handler: Handler): () => void {
    this.handlers.add(handler)
    return () => {
      this.handlers.delete(handler)
    }
  }

  private clearTimers(): void {
    if (this.pingTimer !== null) {
      window.clearInterval(this.pingTimer)
      this.pingTimer = null
    }
    if (this.retryTimer !== null) {
      window.clearTimeout(this.retryTimer)
      this.retryTimer = null
    }
  }

  private scheduleReconnect(): void {
    if (this.stopped || this.retryTimer !== null) return
    const delay = Math.min(1000 * 2 ** this.retry, MAX_BACKOFF)
    this.retry += 1
    this.retryTimer = window.setTimeout(() => { this.retryTimer = null; this.open() }, delay)
  }

  private open(): void {
    if (this.stopped) return
    const proto = window.location.protocol === 'https:' ? 'wss' : 'ws'
    const url = `${proto}://${window.location.host}/ws/realtime?token=${encodeURIComponent(this.token)}`
    let ws: WebSocket
    try { ws = new WebSocket(url) }
    catch { useRealtime.getState().setConnected(false); this.scheduleReconnect(); return }
    this.ws = ws
    let lastReceived = Date.now()
    const fail = () => {
      if (this.ws !== ws) return
      this.ws = null
      ws.onopen = null; ws.onmessage = null; ws.onclose = null; ws.onerror = null
      try { ws.close() } catch { /* Retry also covers a socket that cannot be closed cleanly. */ }
      useRealtime.getState().setConnected(false)
      if (this.pingTimer !== null) { window.clearInterval(this.pingTimer); this.pingTimer = null }
      this.scheduleReconnect()
    }

    ws.onopen = () => {
      if (this.ws !== ws || this.stopped) return
      this.retry = 0
      lastReceived = Date.now()
      useRealtime.getState().setConnected(true)
      this.pingTimer = window.setInterval(() => {
        if (Date.now() - lastReceived > PING_INTERVAL * 2) { fail(); return }
        if (ws.readyState === WebSocket.OPEN) {
          try { ws.send(JSON.stringify({ type: 'ping' })) } catch { fail() }
        }
      }, PING_INTERVAL)
    }

    ws.onmessage = (ev: MessageEvent) => {
      if (this.ws !== ws || this.stopped) return
      lastReceived = Date.now()
      try {
        this.dispatch(JSON.parse(ev.data as string) as RTMessage)
      } catch {
        /* 非 JSON 消息忽略 */
      }
    }

    ws.onclose = fail
    ws.onerror = fail
  }

  private dispatch(msg: RTMessage): void {
    const store = useRealtime.getState()
    switch (msg.type) {
      case 'telemetry':
        store.pushTelemetry(msg.deviceId, msg.values)
        break
      case 'status':
        store.pushStatus(msg.deviceId, msg.status)
        break
      case 'alarm':
        store.pushAlarm(msg.alarm)
        break
      case 'pong':
        break
    }
    this.handlers.forEach((handler) => {
      try {
        handler(msg)
      } catch (error) {
        console.error('Realtime subscriber failed', error)
      }
    })
  }
}

export const realtime = new RealtimeClient()
