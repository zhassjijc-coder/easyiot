export interface Session { token: string; user: { id: number; username: string; role: string }; server: string }
export type Transport = (url: string, options: RequestInit) => Promise<{ status: number; body: unknown }>

export function normalizeServer(input: string): string {
  if (!input.trim()) return ''
  let url: URL
  try { url = new URL(input.trim()) } catch { throw new Error('请输入完整服务器地址，例如 https://iot.example.com') }
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password || url.search || url.hash || url.pathname !== '/')
    throw new Error('服务器地址仅填写 http(s)://主机:端口，不含 /api、账号或参数')
  return url.origin
}
export const fetchTransport: Transport = async (url, options) => {
  const response = await fetch(url, options)
  const body = await response.json().catch(() => { throw new Error('服务返回了网页而非接口数据，请检查服务器地址与 /api 代理') })
  return { status: response.status, body }
}

export class ApiClient {
  constructor(readonly server: string, private current: () => Session | null, private expire: () => void, private transport: Transport = fetchTransport) {}
  async request<T>(path: string, options: { method?: string; data?: unknown; signal?: AbortSignal; timeout?: number; anonymous?: boolean } = {}): Promise<T> {
    if (!path.startsWith('/') || path.startsWith('//')) throw new Error('无效的接口路径')
    const snapshot = options.anonymous ? null : this.current()
    if (snapshot && snapshot.server !== this.server) throw new Error('服务器已切换，请重新打开页面')
    const controller = new AbortController()
    const aborted = () => controller.abort()
    if (options.signal?.aborted) controller.abort()
    options.signal?.addEventListener('abort', aborted, { once: true })
    const timer = setTimeout(aborted, options.timeout || 15000)
    let rejectOnAbort: (() => void) | undefined
    try {
      if (controller.signal.aborted) throw new DOMException('Aborted', 'AbortError')
      // Native HTTP cannot abort its socket; still release the UI promptly and ignore its late result.
      const cancelled = new Promise<never>((_, reject) => {
        rejectOnAbort = () => reject(new DOMException('Aborted', 'AbortError'))
        controller.signal.addEventListener('abort', rejectOnAbort, { once: true })
      })
      const request = this.transport(`${this.server}/api${path}`, {
        method: options.method || 'GET', signal: controller.signal,
        headers: { 'Content-Type': 'application/json', ...(snapshot ? { Authorization: `Bearer ${snapshot.token}` } : {}) },
        body: options.data === undefined ? undefined : JSON.stringify(options.data),
      })
      const response = await Promise.race([request, cancelled])
      if (controller.signal.aborted) throw new DOMException('Aborted', 'AbortError')
      const result = response.body as { code?: number; message?: string; data?: T }
      if (response.status === 401 || result?.code === 401) {
        const current = this.current()
        if (snapshot && current?.token === snapshot.token && current?.server === snapshot.server) this.expire()
      }
      if (response.status < 200 || response.status >= 300 || result?.code !== 200) throw new Error(result?.message || `请求失败 (${response.status})`)
      return result.data as T
    } catch (error) {
      if (controller.signal.aborted && !options.signal?.aborted) throw new Error('请求超时，请检查网络或服务器状态')
      throw error
    } finally {
      clearTimeout(timer); options.signal?.removeEventListener('abort', aborted)
      if (rejectOnAbort) controller.signal.removeEventListener('abort', rejectOnAbort)
    }
  }
}
