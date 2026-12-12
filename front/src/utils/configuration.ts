import type { ProductProtocol, IotChannel, ModbusChannelPoint, ProductProperty } from '@/types'

export const PROTOCOL_OPTIONS: { value: ProductProtocol; label: string }[] = [
  { value: 'MQTT', label: 'MQTT' },
  { value: 'MODBUS_TCP_SERVER', label: 'Modbus TCP（系统作为服务端）' },
  { value: 'MODBUS_TCP', label: 'Modbus TCP（系统作为客户端）' },
]

export function isModbusProtocol(protocol?: string) {
  return protocol === 'MODBUS_TCP' || protocol === 'MODBUS_TCP_SERVER'
}

export function protocolLabel(protocol?: string) {
  return protocol === 'MODBUS_TCP_SERVER' ? 'Modbus 服务端' : protocol === 'MODBUS_TCP' ? 'Modbus 客户端' : 'MQTT'
}

export function validHeartbeat(value: string, format: 'TEXT' | 'HEX' = 'TEXT') {
  if (format === 'HEX') return /^(?:[0-9a-f]{2}){2,128}$/i.test(value.replace(/ /g, ''))
  const length = new TextEncoder().encode(value).length
  return !!value.trim() && length >= 2 && length <= 128
}

function validateModbus(point: Partial<ModbusChannelPoint>) {
  if (![1, 2, 3, 4].includes(point.functionCode!) || !Number.isInteger(point.registerAddress)
    || point.registerAddress! < 0 || point.registerAddress! > 65535) throw new Error('Modbus 点位需要有效功能码和整数地址（0–65535）')
  if (point.registerLength != null && (!Number.isInteger(point.registerLength) || point.registerLength < 1 || point.registerLength > 125)) throw new Error('寄存器长度须为 1–125 的整数')
  if (point.bitIndex != null && (!Number.isInteger(point.bitIndex) || point.bitIndex < 0 || point.bitIndex > 15)) throw new Error('BIT 位序须为 0–15 的整数')
  if (point.scale != null && !Number.isFinite(point.scale)) throw new Error('点位倍率须为有限数值')
}

export function normalizeProductProperties(properties: ProductProperty[]): ProductProperty[] {
  if (properties.length > 200) throw new Error('物模型最多支持 200 个属性')
  const keys = new Set<string>()
  return properties.map(property => {
    const key = property.propertyKey.trim(), name = property.name.trim()
    if (!key || key.length > 64 || !name || name.length > 128) throw new Error('属性 Key 与名称不能为空，且长度分别不能超过 64/128')
    if (keys.has(key)) throw new Error(`属性 Key 重复：${key}`)
    keys.add(key)
    if (![property.min, property.max].every(value => value == null || Number.isFinite(value))) throw new Error(`${name}：量程必须为有限数值`)
    if (property.dataType === 'NUMBER' && (property.min ?? 0) >= (property.max ?? 100)) throw new Error(`${name}：最小值须小于最大值（未填写时默认 0–100）`)
    if (property.functionCode != null || property.registerAddress != null) validateModbus(property)
    return { ...property, propertyKey: key, name, unit: property.unit?.trim() }
  })
}

export function normalizeChannelPoints(points: IotChannel['points'], protocol: ProductProtocol): IotChannel['points'] {
  const keys = new Set<string>()
  return points.map(point => {
    const key = point.propertyKey.trim()
    if (!key || key.length > 64) throw new Error('点位属性 Key 不能为空且不能超过 64 个字符')
    if (keys.has(key)) throw new Error(`点位属性 Key 重复：${key}`)
    keys.add(key)
    if (isModbusProtocol(protocol)) {
      validateModbus(point as ModbusChannelPoint)
      return { ...point, propertyKey: key }
    }
    if (!('path' in point) || !point.path.trim() || point.path.trim().endsWith('.')) throw new Error('MQTT 点位必须填写完整 JSON 路径，例如 data.temperature')
    return { ...point, propertyKey: key, path: point.path.trim() }
  })
}
