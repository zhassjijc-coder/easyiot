export function formatValue(value: unknown): string {
  if (value === null || value === undefined) return '—'
  if (typeof value === 'boolean') return value ? '是' : '否'
  if (typeof value === 'number') {
    if (!Number.isFinite(value)) return '—'
    if (value !== 0 && Math.abs(value) < 0.0001) return value.toExponential(3)
    return new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 4, useGrouping: false }).format(value)
  }
  return typeof value === 'object' ? JSON.stringify(value) : String(value)
}
