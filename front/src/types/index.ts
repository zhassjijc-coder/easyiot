/** 统一响应结构 */
export interface Result<T> {
  code: number
  message: string
  data: T
}

/** 分页响应 */
export interface PageData<T> {
  records: T[]
  total: number
  page: number
  size: number
}

export type DeviceStatus = 'ONLINE' | 'OFFLINE' | 'DISABLED'
export type AlarmLevel = 'INFO' | 'WARN' | 'CRITICAL'
export type AlarmStatus = 'ACTIVE' | 'HANDLED'
export type DataType = 'NUMBER' | 'BOOLEAN' | 'STRING' | 'ENUM'
export type AlarmOperator = '>' | '<' | '>=' | '<=' | '==' | '!='

/** 产品接入协议 */
export type ProductProtocol = 'MQTT' | 'MODBUS_TCP' | 'MODBUS_TCP_SERVER'
/** Modbus 功能码(采集读) */
export type ModbusFunctionCode = 1 | 2 | 3 | 4
/** Modbus 数据类型 */
export type ModbusDataTypeName =
  | 'INT16'
  | 'UINT16'
  | 'INT32'
  | 'UINT32'
  | 'FLOAT32'
  | 'INT64'
  | 'UINT64'
  | 'BOOL'
  | 'BIT'
  | 'STRING'
/** Modbus 字节序(32/64 位类型生效) */
export type ModbusByteOrderName = 'ABCD' | 'CDAB' | 'BADC' | 'DCBA'

export interface UserInfo {
  id: number
  username: string
  realName: string
  role: 'ADMIN' | 'USER'
}

export interface LoginResult {
  token: string
  user: UserInfo
}

/** 产品物模型属性 */
export interface ProductProperty {
  propertyKey: string
  name: string
  dataType: DataType
  unit?: string
  min?: number | null
  max?: number | null
  enumValues?: string[]
  /** ===== 以下为 Modbus TCP 采集点位映射(protocol=MODBUS_TCP 时使用,可选) ===== */
  /** 功能码:1 读线圈 / 2 读离散输入 / 3 读保持寄存器 / 4 读输入寄存器 */
  functionCode?: ModbusFunctionCode
  /** 寄存器/线圈起始地址 */
  registerAddress?: number
  /** 寄存器字数(默认按数据类型推算) */
  registerLength?: number
  modbusDataType?: ModbusDataTypeName
  /** 字节序,32/64 位类型生效,默认 ABCD */
  byteOrder?: ModbusByteOrderName
  /** BIT 类型:寄存器内位序号(0 = LSB) */
  bitIndex?: number
  /** 可选:解码后 value = raw × scale(编码写入时反向 ÷scale) */
  scale?: number
}

export interface Product {
  id: number
  name: string
  code: string
  category?: string
  description?: string
  /** 接入协议,默认 MQTT */
  protocol?: ProductProtocol
  properties: ProductProperty[]
  createdAt?: number
}

export interface Device {
  id: number
  name: string
  sn: string
  productId: number
  status: DeviceStatus
  enabled?: boolean
  description?: string
  lastOnlineTime?: number | null
  createdAt?: number
  product?: Product
  /** 所属网关名(通道 deviceSn 反查,未接入网关为空) */
  gatewayName?: string | null
  /** ===== Modbus TCP 接入参数(product.protocol=MODBUS_TCP 时使用) ===== */
  modbusHost?: string | null
  modbusPort?: number | null
  unitId?: number | null
  pollIntervalMs?: number | null
}

export interface AlarmRule {
  id: number
  name: string
  productId: number
  propertyKey: string
  operator: AlarmOperator
  threshold: number
  level: AlarmLevel
  enabled: boolean
  description?: string
}

export interface AlarmRecord {
  id: number
  ruleId?: number
  ruleName?: string
  deviceId: number
  deviceName?: string
  productName?: string
  propertyKey: string
  value: number
  operator?: AlarmOperator
  threshold?: number
  level: AlarmLevel
  status: AlarmStatus
  createdAt?: number
  handledAt?: number | null
}

export type WidgetType = 'valueCard' | 'lineChart' | 'gauge' | 'deviceStatus' | 'alarmList'

/** 看板 Widget(契约定义) */
export interface Widget {
  i: string
  type: WidgetType
  title: string
  deviceId?: number | null
  propertyKey?: string | null
  x: number
  y: number
  w: number
  h: number
}

export interface Dashboard {
  id: number
  name: string
  description?: string
  widgets: Widget[]
  ownerUserId?: number
  createdAt?: number
  updatedAt?: number
}

export interface StatsOverview {
  deviceTotal: number
  deviceOnline: number
  deviceOffline: number
  alarmActive: number
  productCount: number
  telemetryCount24h: number
}

export type TelemetryValue = number | boolean | string | null

/** GET /api/devices/{id}/telemetry 返回项 */
export interface TelemetryPoint {
  propertyKey: string
  value: number
  ts: number
}

/** GET /api/devices/{id}/realtime 返回结构 */
export interface RealtimeData {
  deviceId: number
  sn: string
  status: DeviceStatus
  values: Record<string, TelemetryValue>
  lastOnlineTime?: number | null
}

export interface CommandResult {
  messageId: string
}

/** ===================== 网关 / 通道三层接入 ===================== */

/** 网关运行状态 */
export type GatewayStatus = 'STOPPED' | 'RUNNING' | 'ERROR'

/** MODBUS_TCP 网关协议配置 */
export interface ModbusGatewayConfig {
  heartbeat?: string
  heartbeatFormat?: 'TEXT' | 'HEX'
  heartbeatTimeoutSec?: number
  host: string
  port: number
  unitId: number
  pollIntervalMs?: number
  timeoutMs?: number
}

/** MQTT 网关协议配置 */
export interface MqttGatewayConfig {
  brokerHost: string
  brokerPort: number
  username?: string
  password?: string
  clientId?: string
  subscribeTopics: string[]
  qos?: number
}

/** 网关(接入层:协议 + 协议配置) */
export interface IotGateway {
  id: number
  name: string
  protocol: ProductProtocol
  connection?: GatewayConnection
  config: Partial<ModbusGatewayConfig & MqttGatewayConfig>
  status?: GatewayStatus
  lastError?: string | null
  enabled: boolean
  createdAt?: number
  updatedAt?: number
}

/** MODBUS_TCP 通道点位 */
export interface ModbusChannelPoint {
  propertyKey: string
  functionCode: ModbusFunctionCode
  registerAddress: number
  registerLength?: number
  modbusDataType: ModbusDataTypeName
  byteOrder?: ModbusByteOrderName
  bitIndex?: number | null
  scale?: number
}

/** MQTT 通道点位(JSON 路径提取) */
export interface MqttChannelPoint {
  propertyKey: string
  path: string
  dataType: DataType
}

/** 通道(采集层:绑定 SN + 自定义点位) */
export interface IotChannel {
  id: number
  gatewayId: number
  name: string
  deviceSn: string
  points: (ModbusChannelPoint | MqttChannelPoint)[]
  enabled: boolean
  createdAt?: number
  updatedAt?: number
}

/** 通道运行信息(runtime 接口) */
export interface GatewayRuntimeChannel {
  id: number
  name: string
  deviceSn: string
  lastValue: Record<string, TelemetryValue>
}

export interface GatewayConnection {
  listenPort?: number
  connected?: boolean
  remoteIp?: string
  remotePort?: number
  connectedAt?: number
  lastHeartbeatAt?: number
}

/** GET /api/gateways/{id}/runtime */
export interface GatewayRuntimeInfo {
  status: GatewayStatus
  lastError?: string | null
  runtimeInfo: GatewayConnection & {
    lastPollAt?: number | null
    successCount: number
    failCount: number
    channels: GatewayRuntimeChannel[]
  }
}
