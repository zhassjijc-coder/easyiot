import { createContext, useCallback, useContext, useMemo, useRef, useState, useEffect, type ReactNode } from 'react'
import { Capacitor, CapacitorHttp } from '@capacitor/core'
import { ApiClient, fetchTransport, normalizeServer, type Session, type Transport } from './client'

const nativeTransport: Transport = async (url, options) => {
  const response = await CapacitorHttp.request({ url, method: options.method || 'GET', headers: options.headers as Record<string, string>, data: options.body ? JSON.parse(String(options.body)) : undefined, connectTimeout: 10000, readTimeout: 55000 })
  return { status: response.status, body: response.data }
}
const transport = Capacitor.isNativePlatform() ? nativeTransport : fetchTransport
function readSession(): Session | null { try { const s = JSON.parse(sessionStorage.getItem('easyiot_app_session') || 'null'); return typeof s?.token === 'string' && s.user?.id && normalizeServer(s.server) === s.server ? s : null } catch { return null } }
export function savedServer() { try { return normalizeServer(localStorage.getItem('easyiot_app_server') || '') } catch { return '' } }
const Context = createContext<{ session: Session | null; api: ApiClient; login: (server: string, username: string, password: string) => Promise<void>; logout: () => void }>(null!)
export const useApi = () => useContext(Context)
export function ApiProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState(readSession)
  const sessionRef = useRef(session)
  const save = useCallback((next: Session | null) => {
    sessionRef.current = next; setSession(next)
    try { if (next) sessionStorage.setItem('easyiot_app_session', JSON.stringify(next)); else sessionStorage.removeItem('easyiot_app_session') } catch { /* Memory session remains usable. */ }
  }, [])
  const logout = useCallback(() => save(null), [save])
  const api = useMemo(() => new ApiClient(session?.server || '', () => sessionRef.current, logout, transport), [session?.server, session?.token, logout])
  const login = async (input: string, username: string, password: string) => {
    const server = normalizeServer(input)
    if (Capacitor.isNativePlatform() && !server) throw new Error('Android 应用需要填写实际服务器地址')
    const client = new ApiClient(server, () => null, () => {}, transport)
    const data = await client.request<Omit<Session, 'server'>>('/auth/login', { method: 'POST', data: { username, password }, anonymous: true })
    if (!data.token || !data.user?.id) throw new Error('登录响应无效')
    try { localStorage.setItem('easyiot_app_server', server) } catch { /* Optional preference. */ }
    save({ ...data, server })
  }
  return <Context.Provider value={{ session, api, login, logout }}>{children}</Context.Provider>
}

export function useResource<T>(path: string | null, interval = 0) {
  const { api } = useApi()
  const [revision, setRevision] = useState(0)
  const [state, setState] = useState<{ path: string | null; api: ApiClient; data?: T; error?: string; loading: boolean; updated?: number }>({ path, api, loading: true })
  useEffect(() => {
    if (!path) return
    let active = true, timer: ReturnType<typeof setTimeout> | undefined
    const controller = new AbortController()
    setState({ path, api, loading: true })
    const tick = () => {
      if (!active) return
      if (document.hidden) timer = setTimeout(tick, interval)
      else void load()
    }
    const load = async () => {
      try {
        const data = await api.request<T>(path, { signal: controller.signal })
        if (active) setState({ path, api, data, loading: false, updated: Date.now() })
      } catch (e) {
        if (active) setState(previous => ({ ...previous, path, api, loading: false, error: e instanceof Error ? e.message : '网络异常' }))
      } finally { if (active && interval) timer = setTimeout(tick, interval) }
    }
    void load()
    return () => { active = false; controller.abort(); clearTimeout(timer) }
  }, [api, path, interval, revision])
  const current = state.api === api && state.path === path ? state : { loading: true, data: undefined, error: undefined, updated: undefined }
  return { ...current, reload: () => setRevision(n => n + 1) }
}
