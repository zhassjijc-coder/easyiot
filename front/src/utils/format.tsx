import dayjs from 'dayjs'

export function fmtTime(ts?: number | null, withDate = true): string {
  if (ts === undefined || ts === null) return '-'
  return withDate ? dayjs(ts).format('YYYY-MM-DD HH:mm:ss') : dayjs(ts).format('HH:mm:ss')
}

// Limit display noise from float32 telemetry; keep the original value in storage and charts.
export function fmtTelemetry(value: unknown): string {
  if (value === null || value === undefined) return '--'
  if (typeof value !== 'number') return String(value)
  if (!Number.isFinite(value)) return '--'
  if (value !== 0 && Math.abs(value) < 0.0001) return value.toExponential(3)
  return new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 4, useGrouping: false }).format(value)
}

export const ALARM_LEVEL_COLOR: Record<string, string> = {
  INFO: 'blue',
  WARN: 'orange',
  CRITICAL: 'red',
}

export const ALARM_LEVEL_TEXT: Record<string, string> = {
  INFO: '提示',
  WARN: '警告',
  CRITICAL: '严重',
}

export const ALARM_STATUS_COLOR: Record<string, string> = {
  ACTIVE: 'error',
  HANDLED: 'success',
}

export const ALARM_STATUS_TEXT: Record<string, string> = {
  ACTIVE: '活跃',
  HANDLED: '已处理',
}

export const DATA_TYPE_TEXT: Record<string, string> = {
  NUMBER: '数值',
  BOOLEAN: '布尔',
  STRING: '字符串',
  ENUM: '枚举',
}

export const OPERATOR_TEXT: Record<string, string> = {
  '>': '大于',
  '<': '小于',
  '>=': '大于等于',
  '<=': '小于等于',
  '==': '等于',
  '!=': '不等于',
}
