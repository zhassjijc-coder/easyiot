import type { ComponentDefinition, SceneComponent, SceneDocument } from './types'
import { createId } from '@/utils/id'

export const EMPTY_SCENE: SceneDocument = { version: 1, width: 1440, height: 900, background: '#f5f8ff', showGrid: true, components: [] }

export function constrainComponent(component: SceneComponent, document: SceneDocument): SceneComponent {
  const width = Math.min(document.width, Math.max(32, Math.round(component.width)))
  const height = Math.min(document.height, Math.max(24, Math.round(component.height)))
  return { ...component, width, height, x: Math.max(0, Math.min(document.width - width, Math.round(component.x))), y: Math.max(0, Math.min(document.height - height, Math.round(component.y))) }
}

export function makeComponent(definition: ComponentDefinition, document: SceneDocument, x = 60, y = 60): SceneComponent {
  return constrainComponent({ id: createId(), type: definition.type, title: definition.title, x, y, width: definition.width, height: definition.height, color: '#2563eb', min: 0, max: 100, precision: 1, demoValue: 65, text: definition.title }, document)
}

export interface EditorHistory { past: SceneDocument[]; present: SceneDocument; future: SceneDocument[] }
export type EditorAction =
  | { type: 'replace' | 'edit' | 'transient'; document: SceneDocument }
  | { type: 'finish'; before: SceneDocument }
  | { type: 'undo' | 'redo' }

export function historyReducer(state: EditorHistory, action: EditorAction): EditorHistory {
  switch (action.type) {
    case 'replace': return { past: [], present: action.document, future: [] }
    case 'transient': return { ...state, present: action.document }
    case 'edit':
      if (JSON.stringify(state.present) === JSON.stringify(action.document)) return state
      return { past: [...state.past, state.present].slice(-50), present: action.document, future: [] }
    case 'finish':
      if (JSON.stringify(state.present) === JSON.stringify(action.before)) return state
      return { past: [...state.past, action.before].slice(-50), present: state.present, future: [] }
    case 'undo':
      if (!state.past.length) return state
      return { past: state.past.slice(0, -1), present: state.past[state.past.length - 1], future: [state.present, ...state.future] }
    case 'redo':
      if (!state.future.length) return state
      return { past: [...state.past, state.present].slice(-50), present: state.future[0], future: state.future.slice(1) }
  }
}

export function parseSceneDocument(input: unknown, supportedTypes: string[]): SceneDocument {
  if (!input || typeof input !== 'object') throw new Error('组态文件必须是 JSON 对象')
  const doc = input as SceneDocument
  if (doc.version !== 1 || !Number.isInteger(doc.width) || !Number.isInteger(doc.height) || doc.width < 320 || doc.height < 320 || doc.width > 4096 || doc.height > 4096 || !Array.isArray(doc.components) || doc.components.length > 200) throw new Error('画布尺寸须为 320–4096，组件数量不超过 200')
  if (typeof doc.background !== 'string' || !/^#[0-9a-f]{6}$/i.test(doc.background)) throw new Error('画布背景须为十六进制颜色')
  if (typeof doc.showGrid !== 'boolean') throw new Error('网格设置须为布尔值')
  if (doc.showDemoData !== undefined && typeof doc.showDemoData !== 'boolean') throw new Error('示例数据显示设置须为布尔值')
  const ids = new Set<string>()
  for (const component of doc.components) {
    if (!component || typeof component.id !== 'string' || !component.id || ids.has(component.id) || !supportedTypes.includes(component.type)) throw new Error('组件类型或 ID 无效，ID 不能重复')
    ids.add(component.id)
    if (typeof component.title !== 'string' || ![component.x, component.y, component.width, component.height].every(Number.isFinite) || component.x < 0 || component.y < 0 || component.width < 32 || component.height < 24 || component.x + component.width > doc.width || component.y + component.height > doc.height) throw new Error('组件位置和尺寸超出画布范围')
    for (const field of ['min', 'max', 'demoValue', 'rotation'] as const) {
      if (component[field] != null && (!Number.isFinite(component[field]) || Math.abs(component[field]!) > 1e12)) throw new Error(`${component.title}：${field} 须为有限数值`)
    }
    if (component.min != null && component.max != null && component.min >= component.max) throw new Error(`${component.title}：最小值须小于最大值`)
    if (component.precision != null && (!Number.isInteger(component.precision) || component.precision < 0 || component.precision > 8)) throw new Error(`${component.title}：小数位须为 0–8 的整数`)
    if (component.deviceId != null && (!Number.isSafeInteger(component.deviceId) || component.deviceId < 1)) throw new Error('绑定设备 ID 无效')
    for (const [field, limit] of Object.entries({ title: 128, propertyKey: 128, color: 128, unit: 32, text: 4096, imageUrl: 8192, command: 128 })) {
      const value = (component as unknown as Record<string, unknown>)[field]
      if (value != null && (typeof value !== 'string' || value.length > limit)) throw new Error(`${component.title}：${field} 文本无效或过长`)
    }
    if (component.commandValue != null && !['number', 'boolean', 'string'].includes(typeof component.commandValue)) throw new Error('命令值须为数字、布尔值或文本')
    if (typeof component.commandValue === 'number' && !Number.isFinite(component.commandValue)) throw new Error('命令值须为有限数值')
  }
  return { ...doc }
}
