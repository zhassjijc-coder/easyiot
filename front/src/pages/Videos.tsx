import { useCallback, useEffect, useRef, useState } from 'react'
import { Alert, Button, Card, Col, Empty, Form, Input, Modal, Pagination, Popconfirm, Row, Select, Space, Spin, Switch, Table, Tag, Typography, message } from 'antd'
import { Link, useSearchParams } from 'react-router-dom'
import { LinkOutlined, PlusOutlined, ReloadOutlined, VideoCameraOutlined } from '@ant-design/icons'
import { deviceApi } from '@/api'
import { videoApi, type VideoBinding, type VideoBindingInput, type VideoChannel } from '@/api/video'
import { useAuth } from '@/store/auth'
import { useFeatures } from '@/store/features'
import VideoPlayer from '@/components/VideoPlayer'
import type { Device } from '@/types'
import './videos.css'

export default function Videos() {
  const features = useFeatures()
  const admin = useAuth(s => s.user?.role === 'ADMIN')
  const [params, setParams] = useSearchParams()
  const deviceId = Number(params.get('deviceId')) || undefined
  const [rows, setRows] = useState<VideoBinding[]>([])
  const [page, setPage] = useState(1)
  const [total, setTotal] = useState(0)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [devices, setDevices] = useState<Device[]>([])
  const [editing, setEditing] = useState<VideoBinding | 'new' | null>(null)
  const [saving, setSaving] = useState(false)
  const [channels, setChannels] = useState<VideoChannel[]>([])
  const [channelPage, setChannelPage] = useState(1)
  const [channelTotal, setChannelTotal] = useState(0)
  const [channelLoading, setChannelLoading] = useState(false)
  const [channelError, setChannelError] = useState('')
  const [keyword, setKeyword] = useState('')
  const [form] = Form.useForm<VideoBindingInput>()
  const bindingRequest = useRef(0)
  const channelRequest = useRef(0)
  const load = useCallback(async () => {
    const request = ++bindingRequest.current
    setLoading(true); setError('')
    try {
      const data = await videoApi.bindings(page, deviceId)
      if (request !== bindingRequest.current) return
      if (!data.records.length && page > 1) { setPage(p => p - 1); return }
      setRows(data.records); setTotal(data.total)
    } catch { if (request === bindingRequest.current) { setRows([]); setError('视频关联加载失败，请重试') } }
    finally { if (request === bindingRequest.current) setLoading(false) }
  }, [page, deviceId])
  useEffect(() => { if (features.video) void load(); return () => { bindingRequest.current++ } }, [features.video, load])
  useEffect(() => {
    let active = true
    if (features.video) deviceApi.listAll().then(data => { if (active) setDevices(data.records) }).catch(() => {})
    return () => { active = false }
  }, [features.video])
  const loadChannels = useCallback(async () => {
    const request = ++channelRequest.current
    setChannelLoading(true); setChannelError('')
    try {
      const data = await videoApi.channels(channelPage, keyword)
      if (request === channelRequest.current) { setChannels(data.records); setChannelTotal(data.total) }
    } catch (err) { if (request === channelRequest.current) { setChannels([]); setChannelError(err instanceof Error ? err.message : '视频平台连接失败') } }
    finally { if (request === channelRequest.current) setChannelLoading(false) }
  }, [channelPage, keyword])
  useEffect(() => { if (editing === 'new') void loadChannels(); return () => { channelRequest.current++ } }, [editing, loadChannels])
  const open = (binding?: VideoBinding) => {
    form.resetFields(); form.setFieldsValue(binding || { deviceId, enabled: true })
    setChannelPage(1); setKeyword(''); setEditing(binding || 'new')
  }
  const save = async () => {
    let body: VideoBindingInput
    try { body = await form.validateFields() } catch { return }
    setSaving(true)
    try {
      if (editing === 'new') await videoApi.create(body)
      else if (editing) await videoApi.update(editing.id, body)
      setEditing(null); message.success('视频关联已保存'); void load()
    } catch { /* API feedback retains the form for retry. */ }
    finally { setSaving(false) }
  }
  if (features.loading) return <Spin />
  if (features.error) return <Alert type="error" message={features.error} action={<Button onClick={features.reload}>重试</Button>} />
  if (!features.video) return <Empty description="视频模块未启用。需要使用时按视频部署指南开启即可。" />
  return <div className="video-page">
    <div className="video-hero"><div><span className="video-eyebrow">VISUAL OPERATIONS</span><Typography.Title level={2}>视频监控</Typography.Title><Typography.Text type="secondary">让设备数据与现场画面连接，按需查看每个监控点。</Typography.Text></div><div className="video-hero-icon"><VideoCameraOutlined /></div></div>
    <Card className="video-toolbar"><Space wrap>
      <Select allowClear showSearch optionFilterProp="label" style={{ minWidth: 240 }} placeholder="全部 IoT 设备" value={deviceId} options={devices.map(d => ({ value: d.id, label: d.name }))} onChange={id => { setRows([]); setPage(1); setParams(id ? { deviceId: String(id) } : {}) }} />
      <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>刷新</Button>
      <Tag color="blue">{total} 个监控点</Tag>
      {admin && <Button type="primary" icon={<PlusOutlined />} onClick={() => open()}>关联视频通道</Button>}
    </Space></Card>
    {error ? <Alert type="error" showIcon message={error} /> : <Spin spinning={loading}><Row gutter={[20, 20]}>
      {rows.map(binding => <Col xs={24} xl={12} key={binding.id}><Card className="video-card" title={<Space><VideoCameraOutlined /><span>{binding.name}</span></Space>} extra={<Tag color={binding.enabled ? 'blue' : 'default'}>{binding.enabled ? '可观看' : '已禁用'}</Tag>}>
        <VideoPlayer binding={binding} />
        <div className="video-card-footer"><Link to={`/devices/${binding.deviceId}`}><LinkOutlined /> {binding.deviceName || `设备 #${binding.deviceId}`}</Link><Space>{admin && <><Button type="text" size="small" onClick={() => open(binding)}>设置</Button><Popconfirm title="解除此视频关联？" description="摄像头和视频平台通道会保留。" onConfirm={async () => { await videoApi.remove(binding.id); void load() }}><Button danger type="text" size="small">解除</Button></Popconfirm></>}</Space></div>
      </Card></Col>)}
    </Row>{!rows.length && <Card><Empty description="还没有关联视频通道" /></Card>}</Spin>}
    <Pagination current={page} total={total} pageSize={12} showSizeChanger={false} onChange={p => { setRows([]); setPage(p) }} style={{ marginTop: 24, textAlign: 'right' }} />
    <Modal title={editing === 'new' ? '关联视频通道' : '监控点设置'} width={780} open={!!editing} onCancel={() => { if (!saving) setEditing(null) }} onOk={() => void save()} confirmLoading={saving} okText="保存关联" forceRender>
      <Form form={form} layout="vertical" style={{ marginTop: 20 }}>
        <Row gutter={16}><Col span={12}><Form.Item name="name" label="监控名称" rules={[{ required: true, whitespace: true, max: 128 }]}><Input maxLength={128} placeholder="例如：一号泵站入口" /></Form.Item></Col><Col span={12}><Form.Item name="deviceId" label="关联 IoT 设备" rules={[{ required: true }]}><Select showSearch optionFilterProp="label" options={devices.map(d => ({ value: d.id, label: d.name }))} /></Form.Item></Col></Row>
        <Form.Item name="channelId" label="视频通道 ID" rules={[{ required: true }]}><Input readOnly placeholder="从下方通道列表选择" /></Form.Item>
        <Form.Item name="enabled" label="允许观看" valuePropName="checked"><Switch /></Form.Item>
      </Form>
      {editing === 'new' && <><Space style={{ marginBottom: 12 }}><Input.Search placeholder="搜索视频通道名称 / 编码" onSearch={text => { setChannelPage(1); setKeyword(text) }} allowClear /><Button icon={<ReloadOutlined />} onClick={() => void loadChannels()} loading={channelLoading} /></Space>
        {channelError && <Alert showIcon type="error" message={channelError} style={{ marginBottom: 12 }} />}
        <Table rowKey="id" size="small" dataSource={channels} loading={channelLoading} pagination={{ current: channelPage, total: channelTotal, pageSize: 12, showSizeChanger: false, onChange: setChannelPage }} columns={[
          { title: '视频通道', dataIndex: 'name' }, { title: '协议', dataIndex: 'type' },
          { title: '状态', dataIndex: 'online', render: online => <Tag color={online ? 'success' : 'default'}>{online ? '在线' : '离线'}</Tag> },
          { title: '', key: 'select', render: (_, channel) => <Button size="small" onClick={() => form.setFieldsValue({ channelId: channel.id, ...(!form.getFieldValue('name') ? { name: channel.name } : {}) })}>选择</Button> },
        ]} />
        <Typography.Text type="secondary">摄像头注册、RTSP/ONVIF 接入在 GoWVP 平台完成，这里选择已有通道。</Typography.Text></>}
    </Modal>
  </div>
}
