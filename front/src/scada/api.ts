import { del, get, post, put } from '@/api/http'
import type { CloudScene, SceneDocument } from './types'

export const cloudSceneApi = {
  summaries: () => get<Omit<CloudScene, 'document'>[]>('/cloud-scenes/summaries'),
  list: () => get<CloudScene[]>('/cloud-scenes'),
  detail: (id: number) => get<CloudScene>(`/cloud-scenes/${id}`),
  create: (body: { name: string; description?: string; document: SceneDocument }) => post<CloudScene>('/cloud-scenes', body),
  update: (id: number, body: { name?: string; description?: string; document?: SceneDocument }) => put<CloudScene>(`/cloud-scenes/${id}`, body),
  remove: (id: number) => del<void>(`/cloud-scenes/${id}`),
}
