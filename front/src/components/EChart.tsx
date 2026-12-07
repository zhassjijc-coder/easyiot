import { useEffect, useRef } from 'react'
import type { CSSProperties } from 'react'
import * as echarts from 'echarts/core'
import { LineChart, GaugeChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, LegendComponent, TitleComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { EChartsOption } from 'echarts'

echarts.use([LineChart, GaugeChart, GridComponent, TooltipComponent, LegendComponent, TitleComponent, CanvasRenderer])

interface EChartProps {
  option: EChartsOption
  height?: number | string
  style?: CSSProperties
}

/** ECharts 通用封装:自动 init/dispose/resize,option 变更增量更新 */
export default function EChart({ option, height = 300, style }: EChartProps) {
  const containerRef = useRef<HTMLDivElement | null>(null)
  const chartRef = useRef<echarts.ECharts | null>(null)

  useEffect(() => {
    if (!containerRef.current) return
    const chart = echarts.init(containerRef.current, {
      color: ['#2463eb', '#16a38b', '#7a7ee8', '#e99a20', '#ed5c70'],
      textStyle: { color: '#7b879c', fontFamily: 'Inter, Segoe UI, Microsoft YaHei, sans-serif' },
      title: { textStyle: { color: '#18243b' } },
      legend: { textStyle: { color: '#7b879c' } },
      categoryAxis: { axisLine: { lineStyle: { color: '#dfe6f0' } }, axisLabel: { color: '#7b879c' }, splitLine: { lineStyle: { color: '#edf1f7' } } },
      valueAxis: { axisLabel: { color: '#7b879c' }, splitLine: { lineStyle: { color: '#edf1f7', type: 'dashed' } } },
      timeAxis: { axisLine: { lineStyle: { color: '#dfe6f0' } }, axisLabel: { color: '#7b879c' }, splitLine: { lineStyle: { color: '#edf1f7' } } },
      tooltip: { backgroundColor: '#ffffff', borderColor: '#e9eef5', textStyle: { color: '#18243b' }, extraCssText: 'border-radius:10px;box-shadow:0 8px 32px rgba(24,36,59,.08)' },
    })
    chartRef.current = chart
    const observer = new ResizeObserver(() => chart.resize())
    observer.observe(containerRef.current)
    return () => {
      observer.disconnect()
      chart.dispose()
      chartRef.current = null
    }
  }, [])

  useEffect(() => {
    chartRef.current?.setOption({ backgroundColor: 'transparent', ...option })
  }, [option])

  return <div ref={containerRef} style={{ width: '100%', height, ...style }} />
}
