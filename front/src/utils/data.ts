/** 数值遥测允许数字字符串，但空值、布尔值和非有限数不能进入图表。 */
export function numericTelemetryValue(value: unknown): number | undefined {
  if (typeof value !== 'number' && (typeof value !== 'string' || !value.trim())) return undefined
  const number = Number(value)
  return Number.isFinite(number) ? number : undefined
}

export interface SeriesPoint { ts: number; value: number }

/** 历史请求可能晚于实时推送返回；同一时间戳以实时值优先，按时间排序并限制窗口。 */
export function mergeSeriesPoints(history: SeriesPoint[], realtime: SeriesPoint[], limit = 50): SeriesPoint[] {
  const points = new Map<number, SeriesPoint>()
  for (const point of [...history, ...realtime]) {
    if (Number.isFinite(point.ts) && Number.isFinite(point.value)) points.set(point.ts, point)
  }
  return [...points.values()].sort((a, b) => a.ts - b.ts).slice(-limit)
}
