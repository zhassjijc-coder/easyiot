import axios from 'axios'
import { message } from 'antd'
import { useAuth } from '@/store/auth'
import { shouldExpireSession } from '@/utils/session'

export const TOKEN_KEY = 'easyiot_token'

/** 统一处理 Result{code,message,data},非 200 视为失败,401 跳转登录 */
const http = axios.create({
  baseURL: '/api',
  timeout: 15000,
})

http.interceptors.request.use((config) => {
  const token = useAuth.getState().token
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

function gotoLogin(config?: { headers?: { Authorization?: unknown }; url?: string }): void {
  if (!shouldExpireSession(config?.headers?.Authorization, useAuth.getState().token, config?.url)) return
  useAuth.getState().logout()
  if (!window.location.pathname.startsWith('/login')) {
    window.location.href = '/login'
  }
}

http.interceptors.response.use(
  (response) => {
    const body = response.data
    if (body && typeof body === 'object' && 'code' in body) {
      if (body.code === 200) {
        return body.data
      }
      if (body.code === 401) {
        gotoLogin(response.config)
      }
      message.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message || '请求失败'))
    }
    return body
  },
  (error) => {
    if (axios.isCancel(error)) return Promise.reject(error)
    const status = error?.response?.status
    if (status === 401) {
      gotoLogin(error.config)
    }
    const msg = error?.response?.data?.message || error?.message || '网络异常'
    message.error(msg)
    return Promise.reject(error)
  },
)

/** 拦截器已解包 Result.data,这里直接返回业务数据 */
export function get<T = unknown>(url: string, params?: object): Promise<T> {
  return http.get(url, { params }) as unknown as Promise<T>
}

export function post<T = unknown>(url: string, data?: unknown): Promise<T> {
  return http.post(url, data) as unknown as Promise<T>
}

export function put<T = unknown>(url: string, data?: unknown): Promise<T> {
  return http.put(url, data) as unknown as Promise<T>
}

export function del<T = unknown>(url: string): Promise<T> {
  return http.delete(url) as unknown as Promise<T>
}

export default http
