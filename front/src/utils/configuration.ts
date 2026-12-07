import type { IotChannel, ModbusChannelPoint, ProductProperty } from '@/types'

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

export function normalizeChannelPoints(points: IotChannel['points'], protocol: 'MQTT' | 'MODBUS_TCP'): IotChannel['points'] {
  const keys = new Set<string>()
  return points.map(point => {
    const key = point.propertyKey.trim()
    if (!key || key.length > 64) throw new Error('点位属性 Key 不能为空且不能超过 64 个字符')
    if (keys.has(key)) throw new Error(`点位属性 Key 重复：${key}`)
    keys.add(key)
    if (protocol === 'MODBUS_TCP') {
      validateModbus(point as ModbusChannelPoint)
      return { ...point, propertyKey: key }
    }
    if (!('path' in point) || !point.path.trim() || point.path.trim().endsWith('.')) throw new Error('MQTT 点位必须填写完整 JSON 路径，例如 data.temperature')
    return { ...point, propertyKey: key, path: point.path.trim() }
  })
}
