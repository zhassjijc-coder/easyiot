import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import {
  Alert,
  Button,
  Switch,
  Card,
  Col,
  Descriptions,
  Drawer,
  Empty,
  Form,
  Input,
  InputNumber,
  Modal,
  Popconfirm,
  Row,
  Select,
  Space,
  Spin,
  Table,
  Tag,
  Typography,
  message,
} from 'antd'
import {
  DeleteOutlined,
  NodeIndexOutlined,
  PlusOutlined,
  ReloadOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons'
import { channelApi, gatewayApi } from '@/api'
import type {
  DataType,
  GatewayRuntimeInfo,
  IotChannel,
  IotGateway,
  ModbusByteOrderName,
  ModbusChannelPoint,
  ModbusDataTypeName,
  ModbusFunctionCode,
  MqttChannelPoint,
} from '@/types'
import { fmtTime } from '@/utils/format'
import { normalizeChannelPoints, isModbusProtocol, PROTOCOL_OPTIONS, protocolLabel, validHeartbeat } from '@/utils/configuration'

const MODBUS_FC_OPTIONS: { value: ModbusFunctionCode; label: string }[] = [
  { value: 1, label: 'FC01 读线圈' },
  { value: 2, label: 'FC02 读离散输入' },
  { value: 3, label: 'FC03 读保持寄存器' },
  { value: 4, label: 'FC04 读输入寄存器' },
]

const MODBUS_DATA_TYPE_OPTIONS: { value: ModbusDataTypeName; label: string }[] = [
  { value: 'INT16', label: 'INT16' },
  { value: 'UINT16', label: 'UINT16' },
  { value: 'INT32', label: 'INT32' },
  { value: 'UINT32', label: 'UINT32' },
  { value: 'FLOAT32', label: 'FLOAT32' },
  { value: 'INT64', label: 'INT64' },
  { value: 'UINT64', label: 'UINT64' },
  { value: 'BOOL', label: 'BOOL' },
  { value: 'BIT', label: 'BIT' },
  { value: 'STRING', label: 'STRING' },
]

const MODBUS_BYTE_ORDER_OPTIONS: { value: ModbusByteOrderName; label: string }[] = [
  { value: 'ABCD', label: 'ABCD (大端)' },
  { value: 'CDAB', label: 'CDAB (字交换)' },
  { value: 'BADC', label: 'BADC (字内交换)' },
  { value: 'DCBA', label: 'DCBA (全小端)' },
]

const DATA_TYPE_OPTIONS: { value: DataType; label: string }[] = [
  { value: 'NUMBER', label: '数值 (NUMBER)' },
  { value: 'BOOLEAN', label: '布尔 (BOOLEAN)' },
  { value: 'STRING', label: '字符串 (STRING)' },
  { value: 'ENUM', label: '枚举 (ENUM)' },
]

const STATUS_TAG: Record<string, { color: string; text: string }> = {
  STOPPED: { color: 'default', text: '已停止' },
  RUNNING: { color: 'success', text: '运行中' },
  ERROR: { color: 'error', text: '错误' },
}

function isModbusGateway(gw: IotGateway | null) {
  return isModbusProtocol(gw?.protocol)
}

function isModbusPoint(point: ModbusChannelPoint | MqttChannelPoint): point is ModbusChannelPoint {
  return 'registerAddress' in point || !('path' in point)
}

/** 配置摘要 */
function configSummary(gw: IotGateway): string {
  if (gw.protocol === 'MODBUS_TCP_SERVER') {
    const peer = gw.connection
    const address = peer?.connected ? `${peer.remoteIp}:${peer.remotePort}` : '未连接'
    return `${address} · 从站${gw.config.unitId ?? 1} · 轮询 ${gw.config.pollIntervalMs ?? 3000}ms`
  }
  if (gw.protocol === 'MODBUS_TCP') {
    const c = gw.config
    return `${c.host ?? '-'}:${c.port ?? '-'} · 从站${c.unitId ?? 1} · 轮询 ${c.pollIntervalMs ?? 3000}ms`
  }
  const topics = gw.config.subscribeTopics ?? []
  return `${gw.config.brokerHost ?? '-'}:${gw.config.brokerPort ?? '-'} · ${topics.length ? topics.join(', ') : '无订阅'}`
}

interface GatewayForm {
  name: string
  protocol: IotGateway['protocol']
  enabled: boolean
  heartbeat?: string
  heartbeatFormat?: 'TEXT' | 'HEX'
  heartbeatTimeoutSec?: number
  timeoutMs?: number
  host?: string
  port?: number
  unitId?: number
  pollIntervalMs?: number
  brokerHost?: string
  brokerPort?: number
  username?: string
  password?: string
  clientId?: string
  subscribeTopics?: string
  qos?: number
}

function toFormValues(gw: IotGateway): GatewayForm {
  if (isModbusGateway(gw)) {
    return {
      enabled: gw.enabled,
      heartbeat: gw.config.heartbeat,
      heartbeatFormat: gw.config.heartbeatFormat ?? 'TEXT',
      heartbeatTimeoutSec: gw.config.heartbeatTimeoutSec ?? 90,
      timeoutMs: gw.config.timeoutMs ?? 2500,
      name: gw.name,
      protocol: gw.protocol,
      host: gw.config.host,
      port: gw.config.port ?? 502,
      unitId: gw.config.unitId ?? 1,
      pollIntervalMs: gw.config.pollIntervalMs ?? 3000,
    }
  }
  return {
    name: gw.name,
    protocol: gw.protocol,
    enabled: gw.enabled,
    brokerHost: gw.config.brokerHost,
    brokerPort: gw.config.brokerPort ?? 1883,
    username: gw.config.username ?? '',
    password: gw.config.password ?? '',
    clientId: gw.config.clientId ?? '',
    subscribeTopics: (gw.config.subscribeTopics ?? []).join('\n'),
    qos: gw.config.qos ?? 1,
  }
}

export default function Gateways() {
  const [loading, setLoading] = useState(false)
  const [records, setRecords] = useState<IotGateway[]>([])

  // 网关新建/编辑
  const [modalOpen, setModalOpen] = useState(false)
  const [editing, setEditing] = useState<IotGateway | null>(null)
  const [saving, setSaving] = useState(false)
  const savingRef = useRef(false)
  const [form] = Form.useForm<GatewayForm>()
  const watchedProtocol = Form.useWatch('protocol', form)
  const formProtocol: IotGateway['protocol'] = watchedProtocol ?? 'MODBUS_TCP'

  const heartbeatFormat = Form.useWatch('heartbeatFormat', form) ?? 'TEXT'

  // 通道抽屉
  const [channelDrawerOpen, setChannelDrawerOpen] = useState(false)
  const [channelGateway, setChannelGateway] = useState<IotGateway | null>(null)
  const [channels, setChannels] = useState<IotChannel[]>([])
  const [channelLoading, setChannelLoading] = useState(false)
  const [channelRuntime, setChannelRuntime] = useState<GatewayRuntimeInfo | null>(null)
  const [channelModalOpen, setChannelModalOpen] = useState(false)
  const [editingChannel, setEditingChannel] = useState<IotChannel | null>(null)
  const [channelSaving, setChannelSaving] = useState(false)
  const channelSavingRef = useRef(false)
  const [channelForm] = Form.useForm<{ name: string; deviceSn: string }>()
  const [points, setPoints] = useState<(ModbusChannelPoint | MqttChannelPoint)[]>([])

  // 运行状态
  const [runtimeOpen, setRuntimeOpen] = useState(false)
  const [runtimeGateway, setRuntimeGateway] = useState<IotGateway | null>(null)
  const [runtime, setRuntime] = useState<GatewayRuntimeInfo | null>(null)
  const [runtimeLoading, setRuntimeLoading] = useState(false)
  const channelRequest = useRef(0)
  const runtimeRequest = useRef(0)
  const listRequest = useRef(0)
  const [busyGateways, setBusyGateways] = useState<number[]>([])

  const load = useCallback(async (silent = false) => {
    const request = ++listRequest.current
    if (!silent) setLoading(true)
    try {
      const data = await gatewayApi.listAll()
      if (request === listRequest.current) setRecords(data || [])
    } catch { /* 接口错误由统一拦截器显示。 */ } finally {
      if (request === listRequest.current) setLoading(false)
    }
  }, [])

  useEffect(() => {
    void load()
    return () => { listRequest.current++; channelRequest.current++; runtimeRequest.current++ }
  }, [load])

  const watchConnections = records.some(gw => gw.protocol === 'MODBUS_TCP_SERVER' && gw.status !== 'STOPPED')
  useEffect(() => {
    if (!watchConnections || loading || modalOpen || runtimeOpen || busyGateways.length) return
    const timer = window.setInterval(() => { if (!document.hidden) void load(true) }, 5000)
    return () => window.clearInterval(timer)
  }, [watchConnections, loading, modalOpen, runtimeOpen, busyGateways.length, load])

  // ============ 网关 CRUD ============

  const openCreate = () => {
    setEditing(null)
    form.resetFields()
    form.setFieldsValue({
      protocol: 'MODBUS_TCP',
      enabled: true,
      heartbeatFormat: 'TEXT',
      heartbeatTimeoutSec: 90,
      timeoutMs: 2500,
      host: '127.0.0.1',
      port: 502,
      unitId: 1,
      pollIntervalMs: 3000,
      brokerHost: '127.0.0.1',
      brokerPort: 1883,
      qos: 1,
      username: '',
      password: '',
      clientId: '',
      subscribeTopics: 'iot/device/+/data',
    })
    setModalOpen(true)
  }

  const openEdit = (gw: IotGateway) => {
    setEditing(gw)
    form.resetFields()
    form.setFieldsValue(toFormValues(gw))
    setModalOpen(true)
  }

  const submit = async () => {
    if (savingRef.current) return
    savingRef.current = true; setSaving(true)
    try {
      const values = await form.validateFields()
      const config: IotGateway['config'] =
        isModbusProtocol(values.protocol)
          ? {
              ...(values.protocol === 'MODBUS_TCP_SERVER'
                ? { heartbeat: values.heartbeat, heartbeatFormat: values.heartbeatFormat ?? 'TEXT', heartbeatTimeoutSec: values.heartbeatTimeoutSec ?? 90 }
                : { host: values.host?.trim(), port: values.port }),
              timeoutMs: values.timeoutMs ?? editing?.config.timeoutMs ?? 2500,
              unitId: values.unitId ?? 1,
              pollIntervalMs: values.pollIntervalMs ?? 3000,
            }
          : {
              brokerHost: values.brokerHost,
              brokerPort: values.brokerPort ?? 1883,
              username: values.username ?? '',
              password: values.password ?? '',
              clientId: values.clientId ?? '',
              subscribeTopics: (values.subscribeTopics ?? '')
                .split('\n')
                .map((t) => t.trim())
                .filter(Boolean),
              qos: values.qos ?? 1,
            }
      const payload = { name: values.name.trim(), protocol: values.protocol, config: { ...editing?.config, ...config }, enabled: values.enabled }
      if (editing) {
        const updated = await gatewayApi.update(editing.id, payload)
        if (updated.status === 'ERROR') message.warning(updated.lastError || '网关启动失败')
        else message.success('网关配置已更新')
      } else {
        const created = await gatewayApi.create(payload)
        if (created.status === 'ERROR') message.warning(created.lastError || '网关启动失败')
        else message.success('网关已创建，运行状态请查看列表')
      }
      setModalOpen(false)
      void load()
    } finally {
      savingRef.current = false
      setSaving(false)
    }
  }

  const toggleStart = async (gw: IotGateway) => {
    if (busyGateways.includes(gw.id)) return
    setBusyGateways(previous => [...previous, gw.id])
    try {
      listRequest.current++
      const updated = gw.status === 'RUNNING' ? await gatewayApi.stop(gw.id) : await gatewayApi.start(gw.id)
      setRecords(previous => previous.map(record => record.id === updated.id ? updated : record))
      if (updated.status === 'ERROR') message.warning(updated.lastError || '网关启动失败，请查看运行状态')
      else message.success(updated.status === 'RUNNING' ? '已启动' : '已停止')
    } catch { /* 接口错误由统一拦截器显示。 */ }
    finally { setBusyGateways(previous => previous.filter(id => id !== gw.id)) }
  }

  const remove = async (id: number) => {
    await gatewayApi.remove(id)
    message.success('删除成功')
    void load()
  }

  // ============ 通道 ============

  const openChannels = async (gw: IotGateway) => {
    setChannelGateway(gw)
    setChannels([])
    setChannelRuntime(null)
    setChannelDrawerOpen(true)
    await reloadChannels(gw)
  }

  const reloadChannels = async (gw: IotGateway) => {
    const request = ++channelRequest.current
    setChannelLoading(true)
    try {
      const [list, snapshot] = await Promise.allSettled([channelApi.listByGateway(gw.id), gatewayApi.runtime(gw.id)])
      if (request !== channelRequest.current) return
      if (list.status === 'fulfilled') setChannels(list.value || [])
      if (snapshot.status === 'fulfilled') setChannelRuntime(snapshot.value)
    } finally {
      if (request === channelRequest.current) setChannelLoading(false)
    }
  }

  const openChannelCreate = () => {
    setEditingChannel(null)
    channelForm.resetFields()
    setPoints(isModbusGateway(channelGateway) ? [{ propertyKey: '', functionCode: 3, registerAddress: 0, modbusDataType: 'UINT16' }] : [])
    setChannelModalOpen(true)
  }

  const openChannelEdit = (channel: IotChannel) => {
    setEditingChannel(channel)
    channelForm.setFieldsValue({ name: channel.name, deviceSn: channel.deviceSn })
    setPoints(channel.points || [])
    setChannelModalOpen(true)
  }

  const submitChannel = async () => {
    if (!channelGateway || channelLoading || channelSavingRef.current) return
    channelSavingRef.current = true; setChannelSaving(true)
    try {
    const values = await channelForm.validateFields()
    let normalized: IotChannel['points']
    try { normalized = normalizeChannelPoints(points, channelGateway.protocol) }
    catch (error) { message.warning(error instanceof Error ? error.message : '通道点位配置无效'); return }
      const payload = { name: values.name.trim(), deviceSn: values.deviceSn.trim(), points: normalized }
      if (editingChannel) {
        await channelApi.update(editingChannel.id, payload)
        message.success('通道已更新,下次采集生效')
      } else {
        await channelApi.create(channelGateway.id, payload)
        message.success('通道已创建，下次采集生效')
      }
      setChannelModalOpen(false)
      await reloadChannels(channelGateway)
    } finally {
      channelSavingRef.current = false
      setChannelSaving(false)
    }
  }

  const removeChannel = async (id: number) => {
    await channelApi.remove(id)
    message.success('删除成功')
    if (channelGateway) await reloadChannels(channelGateway)
  }

  const updatePoint = (index: number, patch: Partial<ModbusChannelPoint & MqttChannelPoint>) => {
    if (channelSavingRef.current) return
    setPoints((prev) => prev.map((p, i) => (i === index ? { ...p, ...patch } : p)))
  }

  // ============ 运行状态 ============

  const openRuntime = async (gw: IotGateway) => {
    const request = ++runtimeRequest.current
    setRuntimeGateway(gw)
    setRuntime(null)
    setRuntimeOpen(true)
    setRuntimeLoading(true)
    try {
      const snapshot = await gatewayApi.runtime(gw.id)
      if (request === runtimeRequest.current) setRuntime(snapshot)
    } catch { /* 接口错误由统一拦截器显示。 */ } finally {
      if (request === runtimeRequest.current) setRuntimeLoading(false)
    }
  }

  useEffect(() => {
    if (!runtimeOpen || runtimeGateway?.protocol !== 'MODBUS_TCP_SERVER') return
    const request = runtimeRequest.current
    const timer = window.setInterval(async () => {
      if (document.hidden) return
      try {
        const snapshot = await gatewayApi.runtime(runtimeGateway.id)
        if (request === runtimeRequest.current) setRuntime(snapshot)
      } catch { window.clearInterval(timer) }
    }, 3000)
    return () => window.clearInterval(timer)
  }, [runtimeOpen, runtimeGateway])

  /** 通道最新值(runtime 接口按通道 id 取) */
  const channelLastValues = useMemo(() => {
    const map = new Map<number, Record<string, unknown>>()
    channelRuntime?.runtimeInfo.channels.forEach((c) => map.set(c.id, c.lastValue || {}))
    return map
  }, [channelRuntime])

  // ============ 表格列 ============

  const columns = [
    { title: 'ID', dataIndex: 'id', width: 70 },
    { title: '网关名称', dataIndex: 'name' },
    {
      title: '协议',
      dataIndex: 'protocol',
      width: 136,
      render: (v: string) => <Tag color={v === 'MODBUS_TCP_SERVER' ? 'cyan' : isModbusProtocol(v) ? 'orange' : 'blue'}>{protocolLabel(v)}</Tag>,
    },
    {
      title: '配置摘要',
      dataIndex: 'config',
      render: (_: unknown, record: IotGateway) => <span className="mono">{configSummary(record)}</span>,
    },
    {
      title: '运行状态',
      dataIndex: 'status',
      width: 110,
      render: (v: string, record: IotGateway) => {
        const tag = v === 'RUNNING' && record.protocol === 'MODBUS_TCP_SERVER'
          ? record.connection?.connected ? { color: 'success', text: '已连接' } : { color: 'processing', text: '等待心跳' }
          : STATUS_TAG[v] || { color: 'default', text: v || 'STOPPED' }
        return (
          <Button type="link" size="small" style={{ padding: 0 }} onClick={() => void openRuntime(record)}>
            <Tag color={tag.color} style={{ marginRight: 0 }}>
              {tag.text}
            </Tag>
          </Button>
        )
      },
    },
    {
      title: '最近错误',
      dataIndex: 'lastError',
      ellipsis: true,
      render: (v?: string | null) => (v ? <Typography.Text type="danger">{v}</Typography.Text> : '-'),
    },
    {
      title: '操作',
      width: 260,
      render: (_: unknown, record: IotGateway) => (
        <Space>
          <Button type="link" size="small" loading={busyGateways.includes(record.id)} onClick={() => void toggleStart(record)}>
            {record.status === 'RUNNING' ? '停止' : '启动'}
          </Button>
          <Button type="link" size="small" icon={<NodeIndexOutlined />} onClick={() => void openChannels(record)}>
            通道
          </Button>
          <Button type="link" size="small" onClick={() => openEdit(record)}>
            编辑
          </Button>
          <Popconfirm title="确认删除该网关?其通道将一并删除" onConfirm={() => void remove(record.id)}>
            <Button type="link" size="small" danger>
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ]

  const channelColumns = [
    { title: 'ID', dataIndex: 'id', width: 60 },
    { title: '通道名称', dataIndex: 'name' },
    { title: '绑定 SN', dataIndex: 'deviceSn', render: (v: string) => <span className="mono">{v}</span> },
    {
      title: '点位数',
      dataIndex: 'points',
      width: 80,
      render: (points: IotChannel['points']) => (points?.length ? `${points.length} 项` : '透传'),
    },
    {
      title: '最新值',
      dataIndex: 'lastValue',
      render: (_: unknown, record: IotChannel) => {
        const values = channelLastValues.get(record.id)
        if (!values || Object.keys(values).length === 0) return '-'
        return (
          <span className="mono" style={{ fontSize: 12 }}>
            {Object.entries(values)
              .map(([k, v]) => `${k}=${typeof v === 'number' ? Math.round(v * 100) / 100 : v}`)
              .join('  ')}
          </span>
        )
      },
    },
    {
      title: '操作',
      width: 140,
      render: (_: unknown, record: IotChannel) => (
        <Space>
          <Button type="link" size="small" onClick={() => openChannelEdit(record)}>
            编辑
          </Button>
          <Popconfirm title="确认删除该通道?" onConfirm={() => void removeChannel(record.id)}>
            <Button type="link" size="small" danger>
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ]

  return (
    <div>
      <Typography.Title level={4} style={{ marginTop: 0 }}>
        网关管理
      </Typography.Title>
      <Card>
        <Row justify="space-between" style={{ marginBottom: 16 }}>
          <Col>
            <Space>
              <Button icon={<ReloadOutlined />} onClick={() => void load()}>
                刷新
              </Button>
            </Space>
          </Col>
          <Col>
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
              新建网关
            </Button>
          </Col>
        </Row>
        <Table
          rowKey="id"
          loading={loading}
          columns={columns}
          dataSource={records}
          pagination={false}
        />
      </Card>

      {/* 网关新建/编辑弹窗 */}
      <Modal
        title={editing ? '编辑网关' : '新建网关'}
        open={modalOpen}
        onOk={() => void submit().catch(() => undefined)}
        onCancel={() => { if (!savingRef.current) setModalOpen(false) }}
        confirmLoading={saving} cancelButtonProps={{ disabled: saving }} closable={!saving} maskClosable={!saving}
        forceRender
      >
        <Form<GatewayForm> form={form} disabled={saving} layout="vertical" style={{ marginTop: 12 }}>
          <Form.Item name="name" label="网关名称" rules={[{ required: true, message: '请输入网关名称' }]}>
            <Input placeholder="如:车间 1 号 Modbus 网关" />
          </Form.Item>
          <Form.Item name="protocol" label="接入协议" rules={[{ required: true }]}>
            <Select options={PROTOCOL_OPTIONS} disabled={!!editing} />
          </Form.Item>

          {formProtocol === 'MODBUS_TCP_SERVER' && (
            <>
              <Alert type="info" showIcon style={{ marginBottom: 16 }}
                message="设备主动连接平台，平台通过原连接读写寄存器"
                description="默认 TCP 端口 15021。设备连上后 10 秒内发送首次心跳，之后定期发送相同内容。请使用专网或 VPN。" />
              <Row gutter={12}>
                <Col span={8}>
                  <Form.Item name="heartbeatFormat" label="心跳格式">
                    <Select options={[{ value: 'TEXT', label: '文本 UTF-8' }, { value: 'HEX', label: '十六进制 HEX' }]} />
                  </Form.Item>
                </Col>
                <Col span={16}>
                  <Form.Item name="heartbeat" label="设备心跳内容" dependencies={['heartbeatFormat']}
                    rules={[{ required: true, message: '请输入设备唯一心跳' }, {
                      validator: (_, value) => !value || validHeartbeat(value, form.getFieldValue('heartbeatFormat'))
                        ? Promise.resolve() : Promise.reject(new Error('请输入 2–128 字节有效心跳')),
                    }]}
                    extra={heartbeatFormat === 'HEX' ? '包含换行时，请一并填写 0D 0A 等字节' : '原样匹配，不自动添加换行。各网关心跳不可互为前缀。'}>
                    <Input placeholder={heartbeatFormat === 'HEX' ? '47 57 30 31' : '例如 GW01'} />
                  </Form.Item>
                </Col>
              </Row>
              <Row gutter={12}>
                <Col span={12}>
                  <Form.Item name="heartbeatTimeoutSec" label="心跳超时（秒）">
                    <InputNumber style={{ width: '100%' }} precision={0} min={5} max={3600} />
                  </Form.Item>
                </Col>
                <Col span={12}>
                  <Form.Item name="timeoutMs" label="读写超时（毫秒）">
                    <InputNumber style={{ width: '100%' }} precision={0} min={1} max={60000} />
                  </Form.Item>
                </Col>
              </Row>
            </>
          )}
          {formProtocol === 'MODBUS_TCP' && (
              <Row gutter={12}>
                <Col span={12}>
                  <Form.Item
                    name="host"
                    label="设备 IP / 主机名"
                    rules={[{ required: true, message: '请输入从站 IP/主机名' }]}
                  >
                    <Input placeholder="如:192.168.1.100" />
                  </Form.Item>
                </Col>
                <Col span={12}>
                  <Form.Item name="port" label="设备端口" rules={[{ required: true, message: '请输入端口' }]}>
                    <InputNumber style={{ width: '100%' }} min={1} max={65535} precision={0} />
                  </Form.Item>
                </Col>
              </Row>
          )}
          {isModbusProtocol(formProtocol) && (
              <Row gutter={12}>
                <Col span={12}>
                  <Form.Item name="unitId" label="从站号 (Unit ID)" initialValue={1}>
                    <InputNumber style={{ width: '100%' }} min={1} max={255} />
                  </Form.Item>
                </Col>
                <Col span={12}>
                  <Form.Item name="pollIntervalMs" label="轮询周期 (ms)" initialValue={3000}>
                    <InputNumber style={{ width: '100%' }} min={500} step={500} />
                  </Form.Item>
                </Col>
              </Row>
          )}

          {formProtocol === 'MQTT' && (
            <>
              <Row gutter={12}>
                <Col span={12}>
                  <Form.Item
                    name="brokerHost"
                    label="Broker 地址"
                    rules={[{ required: true, message: '请输入 Broker 地址' }]}
                  >
                    <Input placeholder="如:127.0.0.1 或 broker.emqx.io" />
                  </Form.Item>
                </Col>
                <Col span={12}>
                  <Form.Item name="brokerPort" label="端口" initialValue={1883}>
                    <InputNumber style={{ width: '100%' }} min={1} max={65535} />
                  </Form.Item>
                </Col>
              </Row>
              <Row gutter={12}>
                <Col span={12}>
                  <Form.Item name="username" label="用户名">
                    <Input placeholder="可选" />
                  </Form.Item>
                </Col>
                <Col span={12}>
                  <Form.Item name="password" label="密码">
                    <Input.Password placeholder="可选" />
                  </Form.Item>
                </Col>
              </Row>
              <Form.Item name="clientId" label="Client ID">
                <Input placeholder="留空自动生成 easy-iot-gw-{id}" />
              </Form.Item>
              <Form.Item
                name="subscribeTopics"
                label="订阅 Topics(每行一个,支持 +/# 通配)"
                rules={[{ required: true, message: '至少填写一个订阅主题' }]}
              >
                <Input.TextArea rows={3} placeholder={'iot/device/+/data\ndemo/+/data'} />
              </Form.Item>
              <Form.Item name="qos" label="QoS" initialValue={1}>
                <Select
                  options={[
                    { value: 0, label: '0 - 至多一次' },
                    { value: 1, label: '1 - 至少一次' },
                    { value: 2, label: '2 - 恰好一次' },
                  ]}
                />
              </Form.Item>
            </>
          )}
          <Form.Item name="enabled" label="启用网关" valuePropName="checked" style={{ marginBottom: 0 }}>
            <Switch />
          </Form.Item>
        </Form>
      </Modal>

      {/* 通道抽屉 */}
      <Drawer
        title={
          <Space>
            <span>通道管理</span>
            <Typography.Text type="secondary">{channelGateway?.name}</Typography.Text>
            {channelGateway && (
              <Tag color={isModbusGateway(channelGateway) ? 'orange' : 'blue'}>
                {protocolLabel(channelGateway.protocol)}
              </Tag>
            )}
          </Space>
        }
        width={900}
        open={channelDrawerOpen}
        onClose={() => { if (!channelSaving) { channelRequest.current++; setChannelDrawerOpen(false); setChannelModalOpen(false) } }}
        extra={
          <Button
            icon={<ReloadOutlined />}
            onClick={() => channelGateway && void reloadChannels(channelGateway)}
          >
            刷新
          </Button>
        }
      >
        <div style={{ marginBottom: 12 }}>
          <Typography.Text type="secondary">
            通道绑定设备 SN(数据归属),点位为该设备的自定义采集点。
            {isModbusGateway(channelGateway)
              ? 'Modbus 点位:功能码 + 寄存器地址 + 数据类型,同功能码连续地址自动合并批量读。'
              : 'MQTT 点位:通过点分 JSON 路径从上报 payload 提取;未定义点位的通道将整体透传 payload.data。'}
          </Typography.Text>
        </div>
        <Table
          rowKey="id"
          loading={channelLoading}
          columns={channelColumns}
          dataSource={channels}
          pagination={false}
          locale={{ emptyText: <Empty description="暂无通道" /> }}
          footer={() => (
            <Button type="primary" ghost disabled={channelLoading} icon={<PlusOutlined />} onClick={openChannelCreate}>
              新建通道
            </Button>
          )}
        />
      </Drawer>

      {/* 通道新建/编辑弹窗 */}
      <Modal
        title={editingChannel ? '编辑通道' : '新建通道'}
        zIndex={1200}
        open={channelModalOpen}
        onOk={() => void submitChannel().catch(() => undefined)}
        onCancel={() => { if (!channelSavingRef.current) setChannelModalOpen(false) }}
        confirmLoading={channelSaving} cancelButtonProps={{ disabled: channelSaving }} closable={!channelSaving} maskClosable={!channelSaving}
        width={isModbusGateway(channelGateway) ? 860 : 640}
        forceRender
      >
        <Form form={channelForm} disabled={channelSaving} layout="vertical" style={{ marginTop: 12 }}>
          <Row gutter={12}>
            <Col span={12}>
              <Form.Item name="name" label="通道名称" rules={[{ required: true, message: '请输入通道名称' }]}>
                <Input placeholder="如:1 号温湿度采集" />
              </Form.Item>
            </Col>
            <Col span={12}>
              <Form.Item
                name="deviceSn"
                label="绑定设备 SN"
                rules={[{ required: true, message: '请输入设备 SN' }]}
              >
                <Input placeholder="如:MB-SIM-001" />
              </Form.Item>
            </Col>
          </Row>
        </Form>

        <Typography.Paragraph type="secondary" style={{ marginBottom: 8 }}>
          点位定义(points 随通道整体保存)
        </Typography.Paragraph>
        {points.length === 0 ? (
          <Empty
            description={isModbusGateway(channelGateway) ? '暂无采集点位，请添加 Modbus 点位' : '未定义点位：MQTT 上报将整体透传 payload.data'}
            image={Empty.PRESENTED_IMAGE_SIMPLE}
            style={{ margin: '12px 0' }}
          />
        ) : (
          <>
            {isModbusGateway(channelGateway) ? (
              <div>
                {points.map((point, index) => {
                  const mp = point as ModbusChannelPoint
                  return (
                    <Row key={index} gutter={8} align="middle" style={{ marginBottom: 8 }}>
                      <Col span={4}>
                        <Input
                          placeholder="属性 Key"
                          value={mp.propertyKey}
                          onChange={(e) => updatePoint(index, { propertyKey: e.target.value })}
                        />
                      </Col>
                      <Col span={4}>
                        <Select<ModbusFunctionCode>
                          style={{ width: '100%' }}
                          options={MODBUS_FC_OPTIONS}
                          value={mp.functionCode}
                          onChange={(v) => updatePoint(index, { functionCode: v })}
                        />
                      </Col>
                      <Col span={3}>
                        <InputNumber
                          style={{ width: '100%' }}
                          placeholder="寄存器地址"
                          min={0}
                          max={65535}
                          value={mp.registerAddress}
                          onChange={(v) => updatePoint(index, { registerAddress: v ?? 0 })}
                        />
                      </Col>
                      <Col span={3}>
                        <InputNumber
                          style={{ width: '100%' }}
                          placeholder="字数"
                          min={1}
                          max={125}
                          value={mp.registerLength}
                          onChange={(v) => updatePoint(index, { registerLength: v ?? undefined })}
                        />
                      </Col>
                      <Col span={4}>
                        <Select<ModbusDataTypeName>
                          style={{ width: '100%' }}
                          options={MODBUS_DATA_TYPE_OPTIONS}
                          value={mp.modbusDataType}
                          onChange={(v) =>
                            updatePoint(index, {
                              modbusDataType: v,
                              byteOrder: ['INT32', 'UINT32', 'FLOAT32', 'INT64', 'UINT64'].includes(v)
                                ? (mp.byteOrder ?? 'ABCD')
                                : mp.byteOrder,
                            })
                          }
                        />
                      </Col>
                      <Col span={2}>
                        <Select<ModbusByteOrderName>
                          style={{ width: '100%' }}
                          options={MODBUS_BYTE_ORDER_OPTIONS}
                          value={mp.byteOrder ?? 'ABCD'}
                          onChange={(v) => updatePoint(index, { byteOrder: v })}
                        />
                      </Col>
                      <Col span={2}>
                        <InputNumber
                          style={{ width: '100%' }}
                          placeholder="倍率"
                          step={0.1}
                          value={mp.scale}
                          onChange={(v) => updatePoint(index, { scale: v ?? undefined })}
                        />
                        {mp.modbusDataType === 'BIT' && <InputNumber style={{ width: '100%', marginTop: 4 }} placeholder="BIT 位序" min={0} max={15} precision={0} value={mp.bitIndex ?? 0} onChange={value => updatePoint(index, { bitIndex: value ?? 0 })} />}
                      </Col>
                      <Col span={2} style={{ textAlign: 'center' }}>
                        <Button
                          type="text"
                          danger
                          icon={<DeleteOutlined />}
                          onClick={() => setPoints((prev) => prev.filter((_, i) => i !== index))}
                        />
                      </Col>
                    </Row>
                  )
                })}
              </div>
            ) : (
              <div>
                {points.map((point, index) => {
                  const mqp = point as MqttChannelPoint
                  return (
                    <Row key={index} gutter={8} align="middle" style={{ marginBottom: 8 }}>
                      <Col span={7}>
                        <Input
                          placeholder="属性 Key"
                          value={mqp.propertyKey}
                          onChange={(e) => updatePoint(index, { propertyKey: e.target.value })}
                        />
                      </Col>
                      <Col span={8}>
                        <Input
                          placeholder="JSON 路径,如 data.temperature"
                          value={mqp.path}
                          onChange={(e) => updatePoint(index, { path: e.target.value })}
                        />
                      </Col>
                      <Col span={7}>
                        <Select<DataType>
                          style={{ width: '100%' }}
                          options={DATA_TYPE_OPTIONS}
                          value={mqp.dataType ?? 'NUMBER'}
                          onChange={(v) => updatePoint(index, { dataType: v })}
                        />
                      </Col>
                      <Col span={2} style={{ textAlign: 'center' }}>
                        <Button
                          type="text"
                          danger
                          icon={<DeleteOutlined />}
                          onClick={() => setPoints((prev) => prev.filter((_, i) => i !== index))}
                        />
                      </Col>
                    </Row>
                  )
                })}
              </div>
            )}
          </>
        )}
        <Button
          block
          type="dashed"
          icon={<PlusOutlined />}
          style={{ marginTop: 8 }}
          onClick={() =>
            setPoints((prev) =>
              isModbusGateway(channelGateway)
                ? [
                    ...prev,
                    { propertyKey: '', functionCode: 3, registerAddress: 0, modbusDataType: 'UINT16' } as ModbusChannelPoint,
                  ]
                : [...prev, { propertyKey: '', path: 'data.', dataType: 'NUMBER' } as MqttChannelPoint],
            )
          }
        >
          添加点位
        </Button>
      </Modal>

      {/* 运行状态弹窗 */}
      <Modal
        title={
          <Space>
            <ThunderboltOutlined />
            <span>网关运行状态</span>
            <Typography.Text type="secondary">{runtimeGateway?.name}</Typography.Text>
          </Space>
        }
        open={runtimeOpen}
        footer={null}
        onCancel={() => { runtimeRequest.current++; setRuntimeOpen(false) }}
        width={720}
      >
        <Spin spinning={runtimeLoading}>
        {runtime && runtime.lastError && (
          <Typography.Paragraph type="danger">
            最近错误:{runtime.lastError}
          </Typography.Paragraph>
        )}
        {runtime && runtimeGateway?.protocol === 'MODBUS_TCP_SERVER' && (
          <Descriptions size="small" column={2} bordered items={[
            { key: 'connected', label: '设备连接', children: <Tag color={runtime.runtimeInfo.connected ? 'success' : 'default'}>{runtime.runtimeInfo.connected ? '在线' : '未连接'}</Tag> },
            { key: 'listenPort', label: '服务监听端口', children: runtime.runtimeInfo.listenPort },
            { key: 'remote', label: '来源 IP', children: runtime.runtimeInfo.remoteIp ?? '-' },
            { key: 'port', label: '来源端口', children: runtime.runtimeInfo.remotePort ?? '-' },
            { key: 'since', label: '连接时间', children: fmtTime(runtime.runtimeInfo.connectedAt) },
            { key: 'heartbeat', label: '最近心跳', children: fmtTime(runtime.runtimeInfo.lastHeartbeatAt) },
          ]} />
        )}
        <Descriptions
          size="small"
          column={3}
          bordered
          style={{ marginTop: 8 }}
          items={[
            {
              key: 'lastPollAt',
              label: '最近采集时间',
              children: runtime ? fmtTime(runtime.runtimeInfo.lastPollAt) : '-',
            },
            {
              key: 'success',
              label: '成功次数',
              children: runtime?.runtimeInfo.successCount ?? 0,
            },
            {
              key: 'fail',
              label: '失败次数',
              children: runtime?.runtimeInfo.failCount ?? 0,
            },
          ]}
        />
        <Typography.Title level={5} style={{ marginTop: 16 }}>
          通道最新值
        </Typography.Title>
        {runtime?.runtimeInfo.channels?.length ? (
          runtime.runtimeInfo.channels.map((c) => (
            <Card key={c.id} size="small" style={{ marginBottom: 8 }} title={`#${c.id} ${c.name} · SN: ${c.deviceSn}`}>
              {Object.keys(c.lastValue || {}).length === 0 ? (
                <Typography.Text type="secondary">暂无数据</Typography.Text>
              ) : (
                <span className="mono" style={{ fontSize: 13 }}>
                  {Object.entries(c.lastValue)
                    .map(([k, v]) => `${k} = ${typeof v === 'number' ? Math.round(v * 100) / 100 : v}`)
                    .join('   ')}
                </span>
              )}
            </Card>
          ))
        ) : (
          <Typography.Text type="secondary">暂无通道运行数据</Typography.Text>
        )}
        </Spin>
      </Modal>
    </div>
  )
}
