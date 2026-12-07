export type ComponentType =
  | 'metric' | 'gauge' | 'ring' | 'thermometer' | 'level'
  | 'line' | 'bar' | 'area' | 'status' | 'indicator' | 'alarmList' | 'dataTable'
  | 'clock' | 'text' | 'image' | 'rectangle' | 'pipe'
  | 'pump' | 'valve' | 'fan' | 'motor' | 'conveyor' | 'switch' | 'button'

export interface SceneComponent {
  id: string
  type: ComponentType
  x: number
  y: number
  width: number
  height: number
  title: string
  deviceId?: number | null
  propertyKey?: string | null
  color?: string
  unit?: string
  min?: number
  max?: number
  precision?: number
  demoValue?: number
  text?: string
  imageUrl?: string
  rotation?: number
  command?: string
  commandValue?: number | boolean | string
}

export interface SceneDocument {
  version: 1
  width: number
  height: number
  background: string
  showGrid: boolean
  showDemoData?: boolean
  components: SceneComponent[]
}

export interface CloudScene {
  id: number
  name: string
  description?: string
  document: SceneDocument
  ownerUserId?: number
  createdAt?: number
  updatedAt?: number
}

export interface ComponentDefinition {
  type: ComponentType
  title: string
  group: '数据展示' | '图表分析' | '工业设备' | '基础元素' | '交互控制'
  description: string
  width: number
  height: number
  icon: string
}
