import { del, get, post, put } from './http'
import { collectPages } from '@/utils/pagination'
import type {
  AlarmRecord,
  AlarmRule,
  CommandResult,
  Dashboard,
  Device,
  IotChannel,
  IotGateway,
  GatewayRuntimeInfo,
  LoginResult,
  PageData,
  Product,
  ProductProtocol,
  ProductProperty,
  RealtimeData,
  StatsOverview,
  TelemetryPoint,
  UserInfo,
  Widget,
} from '@/types'

export interface DeviceQuery {
  page?: number
  size?: number
  productId?: number
  keyword?: string
  status?: string
}

/** 设备创建/更新 payload(含 Modbus TCP 接入参数) */
export interface DevicePayload {
  name: string
  sn: string
  productId: number
  description?: string
  modbusHost?: string
  modbusPort?: number
  unitId?: number
  pollIntervalMs?: number
}

export interface ProductPayload {
  name: string
  code: string
  category?: string
  description?: string
  protocol?: ProductProtocol
}

export const authApi = {
  login: (data: { username: string; password: string }) =>
    post<LoginResult>('/auth/login', data),
  me: () => get<UserInfo>('/auth/me'),
}

export const statsApi = {
  overview: () => get<StatsOverview>('/stats/overview'),
}

export const productApi = {
  listAll: () => collectPages<Product>((page, size) => get<PageData<Product>>('/products', { page, size })),
  page: (params: { page?: number; size?: number; keyword?: string }) =>
    get<PageData<Product>>('/products', params),
  detail: (id: number) => get<Product>(`/products/${id}`),
  create: (data: ProductPayload) => post<Product>('/products', data),
  update: (id: number, data: ProductPayload) => put<Product>(`/products/${id}`, data),
  remove: (id: number) => del<void>(`/products/${id}`),
  saveProperties: (id: number, properties: ProductProperty[]) =>
    put<Product>(`/products/${id}/properties`, properties),
}

export const deviceApi = {
  page: (params: DeviceQuery) => get<PageData<Device>>('/devices', params),
  listAll: () => collectPages<Device>((page, size) => get<PageData<Device>>('/devices', { page, size })),
  detail: (id: number) => get<Device>(`/devices/${id}`),
  create: (data: DevicePayload) => post<Device>('/devices', data),
  update: (id: number, data: DevicePayload) => put<Device>(`/devices/${id}`, data),
  remove: (id: number) => del<void>(`/devices/${id}`),
  realtime: (id: number) => get<RealtimeData>(`/devices/${id}/realtime`),
  telemetry: (id: number, propertyKey: string, start: number, end: number) =>
    get<TelemetryPoint[]>(`/devices/${id}/telemetry`, { propertyKey, start, end }),
  sendCommand: (id: number, data: { command: string; params: Record<string, unknown> }) =>
    post<CommandResult>(`/devices/${id}/commands`, data),
}

export const alarmApi = {
  pageRecords: (params: { page?: number; size?: number; deviceId?: number; status?: string }) =>
    get<PageData<AlarmRecord>>('/alarms', params),
  handle: (id: number) => put<AlarmRecord>(`/alarms/${id}/handle`),
  pageRules: (params: { page?: number; size?: number }) =>
    get<PageData<AlarmRule>>('/alarm-rules', params),
  createRule: (data: Omit<AlarmRule, 'id'>) => post<AlarmRule>('/alarm-rules', data),
  updateRule: (id: number, data: Omit<AlarmRule, 'id'>) => put<AlarmRule>(`/alarm-rules/${id}`, data),
  removeRule: (id: number) => del<void>(`/alarm-rules/${id}`),
}

export const dashboardApi = {
  summaries: () => get<Omit<Dashboard, 'widgets'>[]>('/dashboards/summaries'),
  list: () => get<Dashboard[]>('/dashboards'),
  detail: (id: number) => get<Dashboard>(`/dashboards/${id}`),
  create: (data: { name: string; description?: string; widgets: Widget[] }) =>
    post<Dashboard>('/dashboards', data),
  update: (id: number, data: { name: string; description?: string; widgets: Widget[] }) =>
    put<Dashboard>(`/dashboards/${id}`, data),
  remove: (id: number) => del<void>(`/dashboards/${id}`),
}

/** ===================== 网关 / 通道 ===================== */

export const gatewayApi = {
  page: (params: { page?: number; size?: number; keyword?: string }) =>
    get<PageData<IotGateway>>('/gateways', params),
  listAll: () => get<IotGateway[]>('/gateways/all'),
  detail: (id: number) => get<IotGateway>(`/gateways/${id}`),
  create: (data: Partial<IotGateway>) => post<IotGateway>('/gateways', data),
  update: (id: number, data: Partial<IotGateway>) => put<IotGateway>(`/gateways/${id}`, data),
  remove: (id: number) => del<void>(`/gateways/${id}`),
  start: (id: number) => post<IotGateway>(`/gateways/${id}/start`),
  stop: (id: number) => post<IotGateway>(`/gateways/${id}/stop`),
  runtime: (id: number) => get<GatewayRuntimeInfo>(`/gateways/${id}/runtime`),
}

export const channelApi = {
  listByGateway: (gatewayId: number) => get<IotChannel[]>(`/gateways/${gatewayId}/channels`),
  create: (gatewayId: number, data: Partial<IotChannel>) =>
    post<IotChannel>(`/gateways/${gatewayId}/channels`, data),
  detail: (id: number) => get<IotChannel>(`/channels/${id}`),
  update: (id: number, data: Partial<IotChannel>) => put<IotChannel>(`/channels/${id}`, data),
  remove: (id: number) => del<void>(`/channels/${id}`),
}
