import { isModbusProtocol } from '@/utils/configuration'
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  Button,
  Card,
  Col,
  DatePicker,
  Empty,
  Input,
  Modal,
  Row,
  Select,
  Space,
  Spin,
  Tag,
  Typography,
  message,
} from 'antd'
import { ArrowLeftOutlined, CaretRightOutlined, SendOutlined } from '@ant-design/icons'
import dayjs, { type Dayjs } from 'dayjs'
import { Link, useParams } from 'react-router-dom'
import { useFeatures } from '@/store/features'
import EChart from '@/components/EChart'
import { deviceApi } from '@/api'
import type { Device, ProductProperty, TelemetryPoint, TelemetryValue } from '@/types'
import { fmtTelemetry, fmtTime } from '@/utils/format'
import { realtime, type RTMessage } from '@/websocket/realtime'
import { useRealtime } from '@/store/realtime'
import { mergeSeriesPoints, numericTelemetryValue } from '@/utils/data'

interface Point {
  ts: number
  value: number
}

const STATUS_TAG: Record<string, { color: string; text: string }> = {
  ONLINE: { color: 'success', text: '在线' },
  OFFLINE: { color: 'default', text: '离线' },
  DISABLED: { color: 'warning', text: '已禁用' },
}

const MAX_POINTS = 50

export default function DeviceDetail() {
  const params = useParams<{ id: string }>()
  const deviceId = Number(params.id)
  const { video: videoEnabled } = useFeatures()

  const [device, setDevice] = useState<Device | null>(null)
  const [loading, setLoading] = useState(true)
  const [values, setValues] = useState<Record<string, TelemetryValue>>({})
  const [chartProp, setChartProp] = useState<string>('')
  const [points, setPoints] = useState<Point[]>([])
  const [status, setStatus] = useState<string | undefined>()
  const deviceRequest = useRef(0)
  const historyRequest = useRef(0)

  // 历史查询
  const [historyProp, setHistoryProp] = useState<string>('')
  const [historyRange, setHistoryRange] = useState<[Dayjs, Dayjs]>([
    dayjs().subtract(2, 'hour'),
    dayjs(),
  ])
  const [historyData, setHistoryData] = useState<TelemetryPoint[]>([])
  const [historyLoading, setHistoryLoading] = useState(false)

  // 命令下发
  const [cmdOpen, setCmdOpen] = useState(false)
  const [cmdCommand, setCmdCommand] = useState<'reboot' | 'setProperty'>('reboot')
  const [cmdPropKey, setCmdPropKey] = useState<string>('')
  const [cmdValue, setCmdValue] = useState<string>('')
  const [cmdSending, setCmdSending] = useState(false)

  const wsStatus = useRealtime((s) => s.deviceStatus[deviceId])

  const properties: ProductProperty[] = useMemo(() => device?.product?.properties || [], [device])
  const numericProps = useMemo(() => properties.filter((p) => p.dataType === 'NUMBER'), [properties])
  const unitOf = useCallback(
    (key: string) => properties.find((p) => p.propertyKey === key)?.unit || '',
    [properties],
  )

  const loadDevice = useCallback(async () => {
    const request = ++deviceRequest.current
    setLoading(true)
    setDevice(null)
    setValues({})
    setStatus(undefined)
    setPoints([])
    setChartProp('')
    setHistoryProp('')
    setCmdOpen(false)
    setCmdPropKey('')
    setCmdValue('')
    try {
      const detail = await deviceApi.detail(deviceId)
      if (request !== deviceRequest.current) return
      setDevice(detail)
      setCmdCommand(isModbusProtocol(detail.product?.protocol) ? 'setProperty' : 'reboot')
      setStatus(detail.status)
      const snapshotVersion = useRealtime.getState().captureSnapshot(deviceId)
      try {
        const rt = await deviceApi.realtime(deviceId)
        if (request !== deviceRequest.current) return
        useRealtime.getState().applySnapshot(deviceId, rt, snapshotVersion)
        setValues(useRealtime.getState().telemetry[deviceId] || {})
      } catch { /* 保留请求期间已收到的实时值。 */ }
      if (request !== deviceRequest.current) return
      const first = (detail.product?.properties || []).find((p) => p.dataType === 'NUMBER')?.propertyKey
      setChartProp(first || '')
      setHistoryProp(first || '')
    } catch { /* 接口错误由统一拦截器显示。 */ } finally {
      if (request === deviceRequest.current) setLoading(false)
    }
  }, [deviceId])

  useEffect(() => {
    void loadDevice()
    return () => { deviceRequest.current++; historyRequest.current++ }
  }, [loadDevice])

  // WebSocket 订阅:实时刷新值 + 滚动曲线
  const chartPropRef = useRef(chartProp)
  chartPropRef.current = chartProp

  useEffect(() => {
    const off = realtime.subscribe((msg: RTMessage) => {
      if (msg.type === 'telemetry' && msg.deviceId === deviceId) {
        if (useRealtime.getState().deviceStatus[deviceId] === 'DISABLED') return
        setValues((prev) => ({ ...prev, ...msg.values }))
        const value = numericTelemetryValue(msg.values[chartPropRef.current])
        if (value !== undefined) {
          setPoints(previous => mergeSeriesPoints(previous, [{ ts: msg.ts, value }], MAX_POINTS))
        }
      } else if (msg.type === 'status' && msg.deviceId === deviceId) {
        if (msg.status === 'DISABLED') {
          setValues({})
          setPoints([])
        }
        setStatus(msg.status)
      }
    })
    return off
  }, [deviceId])

  // 清空曲线当切换属性
  useEffect(() => {
    setPoints([])
  }, [chartProp])

  useEffect(() => {
    historyRequest.current++
    setHistoryData([])
    setHistoryLoading(false)
  }, [deviceId, historyProp, historyRange])

  const liveOption = useMemo(() => {
    const name = chartProp || '-'
    return {
      title: { text: `${name} 实时曲线(最近 ${MAX_POINTS} 点)`, textStyle: { fontSize: 13, color: '#718096' }, left: 10, top: 6 },
      tooltip: { trigger: 'axis' as const },
      grid: { left: 50, right: 20, top: 48, bottom: 30 },
      xAxis: {
        type: 'time' as const,
        axisLabel: { hideOverlap: true, formatter: (v: number) => dayjs(v).format('HH:mm:ss') },
      },
      yAxis: { type: 'value' as const, scale: true },
      series: [
        {
          name,
          type: 'line' as const,
          showSymbol: false,
          smooth: true,
          data: points.map((p) => [p.ts, p.value]),
          lineStyle: { width: 2, color: '#2463eb', shadowColor: 'rgba(36,99,235,.12)', shadowBlur: 8 },
          areaStyle: { color: 'rgba(36,99,235,.07)' },
        },
      ],
    }
  }, [points, chartProp])

  const queryHistory = async () => {
    if (!historyProp) {
      message.warning('请选择属性')
      return
    }
    const request = ++historyRequest.current
    setHistoryLoading(true)
    try {
      const data = await deviceApi.telemetry(
        deviceId,
        historyProp,
        historyRange[0].valueOf(),
        historyRange[1].valueOf(),
      )
      if (request !== historyRequest.current) return
      setHistoryData((data || []).filter(point => Number.isFinite(point.ts) && Number.isFinite(point.value)))
      if (!data || data.length === 0) message.info('该时间段内没有数据')
    } catch { /* 接口错误由统一拦截器显示。 */ } finally {
      if (request === historyRequest.current) setHistoryLoading(false)
    }
  }

  const historyOption = useMemo(() => {
    return {
      title: { text: `${historyProp || '-'} 历史数据`, textStyle: { fontSize: 13, color: '#718096' }, left: 10, top: 6 },
      tooltip: { trigger: 'axis' as const },
      grid: { left: 50, right: 20, top: 48, bottom: 30 },
      xAxis: {
        type: 'time' as const,
        axisLabel: { hideOverlap: true, formatter: (v: number) => dayjs(v).format('MM-DD HH:mm') },
      },
      yAxis: { type: 'value' as const, scale: true },
      series: [
        {
          name: historyProp,
          type: 'line' as const,
          showSymbol: false,
          data: historyData.map((p) => [p.ts, p.value]),
          lineStyle: { width: 2, color: '#5890ef', shadowColor: 'rgba(88,144,239,.12)', shadowBlur: 8 },
          areaStyle: { color: 'rgba(88,144,239,.07)' },
        },
      ],
    }
  }, [historyData, historyProp])

  const sendCommand = async () => {
    if (cmdSending) return
    let cmdParams: Record<string, unknown> = {}
    if (cmdCommand === 'setProperty') {
      if (!cmdPropKey) {
        message.warning('请选择属性')
        return
      }
      const property = properties.find(item => item.propertyKey === cmdPropKey)
      let parsed: unknown = cmdValue
      if (property?.dataType === 'NUMBER') {
        parsed = numericTelemetryValue(cmdValue)
        if (parsed === undefined) { message.warning('请输入有效的有限数值'); return }
      } else if (property?.dataType === 'BOOLEAN') {
        if (!['true', 'false'].includes(cmdValue.trim())) { message.warning('布尔属性值须为 true 或 false'); return }
        parsed = cmdValue.trim() === 'true'
      } else if (property?.dataType === 'ENUM' && property.enumValues?.length && !property.enumValues.includes(cmdValue)) {
        message.warning('请选择物模型定义的枚举值'); return
      }
      cmdParams = { [cmdPropKey]: parsed }
    }
    setCmdSending(true)
    try {
      const result = await deviceApi.sendCommand(deviceId, { command: cmdCommand, params: cmdParams })
      message.success(`命令已下发,messageId=${result.messageId}`)
      setCmdOpen(false)
    } finally {
      setCmdSending(false)
    }
  }

  if (loading && !device) {
    return (
      <div style={{ textAlign: 'center', paddingTop: 120 }}>
        <Spin size="large" />
      </div>
    )
  }

  if (!device) {
    return <Empty description="设备不存在" />
  }

  const statusTag = STATUS_TAG[wsStatus || status || device.status] || { color: 'default', text: device.status }
  const displayEntries: { key: string; value: TelemetryValue }[] = []
  for (const p of properties) {
    displayEntries.push({ key: p.propertyKey, value: values[p.propertyKey] ?? null })
  }
  for (const k of Object.keys(values)) {
    if (!properties.some((p) => p.propertyKey === k)) displayEntries.push({ key: k, value: values[k] })
  }

  return (
    <div>
      <Space style={{ marginBottom: 12 }}>
        <Button icon={<ArrowLeftOutlined />} onClick={() => history.back()}>
          返回
        </Button>
        <Typography.Title level={4} style={{ margin: 0 }}>
          {device.name}
        </Typography.Title>
        <Tag color={statusTag.color}>{statusTag.text}</Tag>
        <span className="mono" style={{ color: '#8c99ad' }}>
          SN: {device.sn}
        </span>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          最后在线:{fmtTime(device.lastOnlineTime)}
        </Typography.Text>
        <Button type="primary" icon={<SendOutlined />} onClick={() => setCmdOpen(true)}>
          下发命令
        </Button>
      </Space>

      {/* 实时数据卡 */}
      <Row gutter={[16, 16]}>
        {displayEntries.length === 0 ? (
          <Col span={24}>
            <Card>
              <Empty description="暂无实时数据,等待设备上报..." />
            </Card>
          </Col>
        ) : (
          displayEntries.map((entry) => {
            const prop = properties.find((p) => p.propertyKey === entry.key)
            return (
              <Col key={entry.key} xs={12} sm={8} lg={6}>
                <Card size="small" className="stat-card" style={{ ['--accent' as string]: '#2463eb' }}>
                  <div style={{ fontSize: 12, color: '#7b879c' }}>
                    {prop?.name || entry.key}
                    <span style={{ marginLeft: 6, opacity: 0.6 }} className="mono">
                      {entry.key}
                    </span>
                  </div>
                  <div style={{ fontSize: 26, fontWeight: 600, overflowWrap: 'anywhere' }} className="value-glow" title={entry.value == null ? '' : String(entry.value)}>
                    {fmtTelemetry(entry.value)}
                    {prop?.unit ? <span style={{ fontSize: 13, marginLeft: 4, color: '#8c99ad' }}>{prop.unit}</span> : null}
                  </div>
                </Card>
              </Col>
            )
          })
        )}
      </Row>

      <Row gutter={[16, 16]} style={{ marginTop: 16 }}>
        {/* 实时折线 */}
        <Col xs={24} lg={12}>
          <Card size="small">
            <Space style={{ marginBottom: 4 }}>
              <CaretRightOutlined style={{ color: '#2463eb' }} />
              <Select
                size="small"
                style={{ width: 180 }}
                value={chartProp}
                onChange={setChartProp}
                options={numericProps.map((p) => ({ value: p.propertyKey, label: `${p.name} (${p.propertyKey})` }))}
                placeholder="选择数值属性"
              />
            </Space>
            <EChart option={liveOption} height={280} />
          </Card>
        </Col>
        {/* 历史查询 */}
        <Col xs={24} lg={12}>
          <Card size="small">
            <Space style={{ marginBottom: 4 }} wrap>
              <Select
                size="small"
                style={{ width: 160 }}
                value={historyProp || undefined}
                onChange={setHistoryProp}
                placeholder="选择属性"
                options={numericProps.map((p) => ({ value: p.propertyKey, label: `${p.name} (${p.propertyKey})` }))}
              />
              <DatePicker.RangePicker
                size="small"
                showTime
                value={historyRange}
                onChange={(range) => {
                  if (range && range[0] && range[1]) setHistoryRange([range[0], range[1]])
                }}
              />
              <Button size="small" type="primary" loading={historyLoading} onClick={() => void queryHistory()}>
                查询
              </Button>
            </Space>
            <EChart option={historyOption} height={280} />
          </Card>
        </Col>
      </Row>

      {videoEnabled && <Card style={{ marginTop: 16 }} title="关联视频"><Space><Typography.Text type="secondary">查看这个设备的现场监控画面</Typography.Text><Link to={`/videos?deviceId=${deviceId}`}><Button type="primary">查看视频</Button></Link></Space></Card>}

      <Modal
        title={`下发命令 → ${device.name}`}
        open={cmdOpen}
        onCancel={() => { if (!cmdSending) setCmdOpen(false) }}
        onOk={() => void sendCommand()}
        confirmLoading={cmdSending}
        okText="发送"
        destroyOnHidden
      >
        <Space direction="vertical" style={{ width: '100%', marginTop: 8 }} size={12}>
          <Select
            style={{ width: '100%' }}
            value={cmdCommand}
            onChange={(v) => setCmdCommand(v)}
            options={[
                  ...(isModbusProtocol(device.product?.protocol) ? [] : [{ value: 'reboot', label: 'reboot(重启)' }]),
              { value: 'setProperty', label: 'setProperty(设置属性)' },
            ]}
          />
          {cmdCommand === 'setProperty' && (
            <>
              <Select
                style={{ width: '100%' }}
                placeholder="选择属性"
                value={cmdPropKey || undefined}
                onChange={setCmdPropKey}
                options={properties.map((p) => ({ value: p.propertyKey, label: `${p.name} (${p.propertyKey})` }))}
              />
              <Input
                placeholder="属性值（按物模型数据类型解析）"
                value={cmdValue}
                onChange={(e) => setCmdValue(e.target.value)}
              />
            </>
          )}
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {isModbusProtocol(device.product?.protocol) ? '命令将通过绑定的 Modbus 网关写入设备点位。' : `命令将通过 MQTT 发布到 iot/device/${device.sn}/command`}
          </Typography.Text>
        </Space>
      </Modal>
    </div>
  )
}
