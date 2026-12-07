import { useEffect, useMemo, useState } from 'react'
import { Empty, List, Tag, Typography } from 'antd'
import * as echarts from 'echarts'
import EChart from '@/components/EChart'
import { alarmApi, deviceApi } from '@/api'
import type { Widget } from '@/types'
import { ALARM_LEVEL_COLOR, ALARM_LEVEL_TEXT, fmtTime } from '@/utils/format'
import { realtime } from '@/websocket/realtime'
import { useRealtime } from '@/store/realtime'
import { mergeSeriesPoints, numericTelemetryValue } from '@/utils/data'

const MAX_POINTS = 50

function NoConfig({ text = '请在编辑模式配置设备与属性' }: { text?: string }) {
  return (
    <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'center', height: '100%' }}>
      <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={<Typography.Text type="secondary" style={{ fontSize: 12 }}>{text}</Typography.Text>} />
    </div>
  )
}

/** 数值卡:显示某设备某属性的最新实时值 */
function ValueCardView({ widget }: { widget: Widget }) {
  const value = useRealtime((s) =>
    widget.deviceId ? s.telemetry[widget.deviceId]?.[widget.propertyKey || ''] : undefined,
  )
  if (!widget.deviceId || !widget.propertyKey) return <NoConfig />
  return (
    <div style={{ display: 'flex', flexDirection: 'column', justifyContent: 'center', height: '100%', paddingLeft: 8 }}>
      <div className="value-glow" style={{ fontSize: 32, fontWeight: 600 }}>
        {value === undefined || value === null ? '--' : String(value)}
      </div>
      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
        {widget.propertyKey} · 实时
      </Typography.Text>
    </div>
  )
}

/** 折线图:滚动保留最近 50 点 */
function LineChartView({ widget }: { widget: Widget }) {
  const [points, setPoints] = useState<{ ts: number; value: number }[]>([])
  const deviceId = widget.deviceId
  const propertyKey = widget.propertyKey || ''

  useEffect(() => {
    setPoints([])
    if (!deviceId || !propertyKey) return
    let active = true
    // 预加载最近 30 分钟历史
    const end = Date.now()
    const start = end - 30 * 60 * 1000
    deviceApi
      .telemetry(deviceId, propertyKey, start, end)
      .then((list) => {
        if (active) setPoints(previous => mergeSeriesPoints(list || [], previous, MAX_POINTS))
      })
      .catch(() => undefined)
    const off = realtime.subscribe((msg) => {
      if (msg.type !== 'telemetry' || msg.deviceId !== deviceId) return
      const value = numericTelemetryValue(msg.values[propertyKey])
      if (value === undefined) return
      setPoints(previous => mergeSeriesPoints(previous, [{ ts: msg.ts, value }], MAX_POINTS))
    })
    return () => { active = false; off() }
  }, [deviceId, propertyKey])

  const option = useMemo<echarts.EChartsOption>(
    () => ({
      tooltip: { trigger: 'axis' },
      grid: { left: 46, right: 12, top: 14, bottom: 24 },
      xAxis: { type: 'time', axisLabel: { fontSize: 10, formatter: (v: number) => fmtTime(v, false) } },
      yAxis: { type: 'value', scale: true, axisLabel: { fontSize: 10 } },
      series: [
        {
          type: 'line',
          showSymbol: false,
          smooth: true,
          data: points.map((p) => [p.ts, p.value]),
          lineStyle: { width: 2, color: '#2463eb', shadowColor: 'rgba(36,99,235,.12)', shadowBlur: 6 },
          areaStyle: { color: 'rgba(36,99,235,.06)' },
        },
      ],
    }),
    [points],
  )

  if (!deviceId || !propertyKey) return <NoConfig />
  return <EChart option={option} height="100%" style={{ height: '100%' }} />
}

/** 仪表盘:显示最新值 */
function GaugeView({ widget }: { widget: Widget }) {
  const value = useRealtime((s) =>
    widget.deviceId ? s.telemetry[widget.deviceId]?.[widget.propertyKey || ''] : undefined,
  )
  const num = numericTelemetryValue(value)

  const option = useMemo<echarts.EChartsOption>(
    () => ({
      series: [
        {
          type: 'gauge',
          min: 0,
          max: 100,
          startAngle: 210,
          endAngle: -30,
          progress: { show: true, width: 10, itemStyle: { color: '#2463eb' } },
          axisLine: { lineStyle: { width: 10, color: [[1, '#e9effa']] } },
          axisTick: { show: false },
          splitLine: { show: false },
          axisLabel: { show: false },
          pointer: { show: false },
          detail: {
            valueAnimation: true,
            fontSize: 24,
            offsetCenter: [0, 0],
            color: '#2463eb',
            formatter: num === undefined ? '--' : '{value}',
          },
          data: [{ value: num ?? 0 }],
        },
      ],
    }),
    [num],
  )

  if (!widget.deviceId || !widget.propertyKey) return <NoConfig />
  return <EChart option={option} height="100%" style={{ height: '100%' }} />
}

/** 设备状态卡 */
function DeviceStatusView({ widget }: { widget: Widget }) {
  const status = useRealtime((s) => (widget.deviceId ? s.deviceStatus[widget.deviceId] : undefined))
  if (!widget.deviceId) return <NoConfig />
  const online = status === 'ONLINE'
  return (
    <div
      style={{
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        gap: 14,
        height: '100%',
      }}
    >
      <Tag
        color={online ? 'success' : status === 'DISABLED' ? 'warning' : 'default'}
        style={{
          fontSize: 16,
          padding: '6px 18px',
          boxShadow: online ? '0 2px 8px rgba(22,163,139,.08)' : 'none',
        }}
      >
        {online ? 'ONLINE' : (status || 'OFFLINE')}
      </Tag>
      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
        设备 #{widget.deviceId}
      </Typography.Text>
    </div>
  )
}

/** 告警列表(全局实时告警) */
function AlarmListView() {
  const live = useRealtime((s) => s.alarms)
  const [initial, setInitial] = useState<import('@/types').AlarmRecord[]>([])
  useEffect(() => {
    let active = true
    void alarmApi.pageRecords({ page: 1, size: 10, status: 'ACTIVE' }).then(page => { if (active) setInitial(page.records || []) }).catch(() => undefined)
    return () => { active = false }
  }, [])
  const alarms = [...live, ...initial].filter((alarm, index, all) => all.findIndex(item => item.id === alarm.id) === index && alarm.status === 'ACTIVE')
  if (alarms.length === 0) return <NoConfig text="暂无实时告警推送" />
  return (
    <List
      size="small"
      style={{ height: '100%', overflow: 'auto' }}
      dataSource={alarms.slice(0, 10)}
      renderItem={(item) => (
        <List.Item style={{ padding: '4px 8px' }}>
          <div style={{ flex: 1, minWidth: 0 }}>
            <Tag color={ALARM_LEVEL_COLOR[item.level]} style={{ marginRight: 6 }}>
              {ALARM_LEVEL_TEXT[item.level]}
            </Tag>
            <span style={{ fontSize: 12 }}>
              {item.deviceName || `#${item.deviceId}`} · {item.propertyKey} = {item.value}
            </span>
          </div>
          <Typography.Text type="secondary" style={{ fontSize: 11, flexShrink: 0 }}>
            {fmtTime(item.createdAt, false)}
          </Typography.Text>
        </List.Item>
      )}
    />
  )
}

export default function WidgetRenderer({ widget }: { widget: Widget }) {
  switch (widget.type) {
    case 'valueCard':
      return <ValueCardView widget={widget} />
    case 'lineChart':
      return <LineChartView widget={widget} />
    case 'gauge':
      return <GaugeView widget={widget} />
    case 'deviceStatus':
      return <DeviceStatusView widget={widget} />
    case 'alarmList':
      return <AlarmListView />
    default:
      return <NoConfig text="未知组件类型" />
  }
}
