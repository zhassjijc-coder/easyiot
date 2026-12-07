import http, { get, post, put, del } from './http'
import type { PageData } from '@/types'

export interface VideoChannel { id: string; name: string; channelCode: string; type: string; online: boolean }
export interface VideoBinding { id: number; deviceId: number; deviceName?: string; channelId: string; name: string; enabled: boolean; createdAt: number }
export type VideoBindingInput = Pick<VideoBinding, 'deviceId' | 'channelId' | 'name' | 'enabled'>
export const videoApi = {
  channels: (page = 1, keyword = '') => get<PageData<VideoChannel>>('/video/channels', { page, size: 12, keyword }),
  bindings: (page = 1, deviceId?: number) => get<PageData<VideoBinding>>('/video/bindings', { page, size: 12, deviceId }),
  create: (body: VideoBindingInput) => post<VideoBinding>('/video/bindings', body),
  update: (id: number, body: VideoBindingInput) => put<VideoBinding>(`/video/bindings/${id}`, body),
  remove: (id: number) => del<void>(`/video/bindings/${id}`),
  offer: (id: number, sdp: string, signal: AbortSignal) => http.post(`/video/bindings/${id}/offer`, { sdp }, { signal, timeout: 55000 }) as unknown as Promise<{ sdp: string }>,
}
