import { isModbusProtocol, protocolLabel } from '@/utils/configuration'
import { useCallback, useEffect, useRef, useState } from 'react'
import {
  Button,
  Card,
  Col,
  Form,
  Input,
  InputNumber,
  Modal,
  Popconfirm,
  Row,
  Select,
  Space,
  Table,
  Tag,
  Typography,
  message,
} from 'antd'
import { PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons'
import { useNavigate } from 'react-router-dom'
import { deviceApi, productApi } from '@/api'
import type { Device, Product } from '@/types'
import { fmtTime } from '@/utils/format'

interface DeviceForm {
  name: string
  sn: string
  productId: number
  description?: string
}

const STATUS_TAG: Record<string, { color: string; text: string }> = {
  ONLINE: { color: 'success', text: '在线' },
  OFFLINE: { color: 'default', text: '离线' },
  DISABLED: { color: 'warning', text: '已禁用' },
}

export default function Devices() {
  const navigate = useNavigate()
  const [loading, setLoading] = useState(false)
  const [records, setRecords] = useState<Device[]>([])
  const [total, setTotal] = useState(0)
  const [page, setPage] = useState(1)
  const [size, setSize] = useState(10)
  const [products, setProducts] = useState<Product[]>([])
  const [filterProductId, setFilterProductId] = useState<number | undefined>()
  const [filterStatus, setFilterStatus] = useState<string | undefined>()
  const [keyword, setKeyword] = useState('')
  const [searchKeyword, setSearchKeyword] = useState('')

  const [modalOpen, setModalOpen] = useState(false)
  const [editing, setEditing] = useState<Device | null>(null)
  const [saving, setSaving] = useState(false)
  const savingRef = useRef(false)
  const [form] = Form.useForm<DeviceForm>()
  const listRequest = useRef(0)

  useEffect(() => {
    void productApi
      .listAll()
      .then((data) => setProducts(data.records || []))
      .catch(() => undefined)
  }, [])

  const load = useCallback(async () => {
    const request = ++listRequest.current
    setLoading(true)
    try {
      const data = await deviceApi.page({
        page,
        size,
        productId: filterProductId,
        status: filterStatus,
        keyword: searchKeyword || undefined,
      })
      if (request !== listRequest.current) return
      setRecords(data.records || [])
      setTotal(data.total)
    } catch { /* 接口错误由统一拦截器显示。 */ } finally {
      if (request === listRequest.current) setLoading(false)
    }
  }, [page, size, filterProductId, filterStatus, searchKeyword])

  useEffect(() => {
    void load()
    return () => { listRequest.current++ }
  }, [load])

  const productName = (productId: number) => products.find((p) => p.id === productId)?.name || `#${productId}`

  const openCreate = () => {
    setEditing(null)
    form.resetFields()
    setModalOpen(true)
  }

  const openEdit = (device: Device) => {
    setEditing(device)
    form.setFieldsValue({
      name: device.name,
      sn: device.sn,
      productId: device.productId,
      description: device.description,
    })
    setModalOpen(true)
  }

  const submit = async () => {
    if (savingRef.current) return
    savingRef.current = true
    setSaving(true)
    try {
      const values = await form.validateFields()
      if (editing) {
        await deviceApi.update(editing.id, values)
        message.success('更新成功')
      } else {
        await deviceApi.create(values)
        message.success('创建成功')
      }
      setModalOpen(false)
      void load()
    } finally {
      savingRef.current = false
      setSaving(false)
    }
  }

  const remove = async (id: number) => {
    await deviceApi.remove(id)
    message.success('删除成功')
    void load()
  }

  const columns = [
    { title: 'ID', dataIndex: 'id', width: 70 },
    { title: '设备名称', dataIndex: 'name' },
    { title: 'SN', dataIndex: 'sn', render: (v: string) => <span className="mono">{v}</span> },
    {
      title: '所属产品',
      dataIndex: 'productId',
      render: (v: number, record: Device) => (
        <Space size={4}>
          <span>{productName(v)}</span>
          {isModbusProtocol(record.product?.protocol) ? (
            <Tag color="orange">{protocolLabel(record.product?.protocol)}</Tag>
          ) : (
            <Tag color="blue">MQTT</Tag>
          )}
        </Space>
      ),
    },
    {
      title: '网关',
      dataIndex: 'gatewayName',
      width: 140,
      render: (v?: string | null) => (v ? <Tag color="geekblue">{v}</Tag> : '-'),
    },
    {
      title: '在线状态',
      dataIndex: 'status',
      width: 100,
      render: (v: string) => {
        const tag = STATUS_TAG[v] || { color: 'default', text: v }
        return <Tag color={tag.color}>{tag.text}</Tag>
      },
    },
    {
      title: '最后在线时间',
      dataIndex: 'lastOnlineTime',
      width: 170,
      render: (v?: number | null) => fmtTime(v),
    },
    {
      title: '操作',
      width: 200,
      render: (_: unknown, record: Device) => (
        <Space>
          <Button type="link" size="small" onClick={() => navigate(`/devices/${record.id}`)}>
            详情
          </Button>
          <Button type="link" size="small" onClick={() => openEdit(record)}>
            编辑
          </Button>
          <Popconfirm title="确认删除该设备?" onConfirm={() => void remove(record.id)}>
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
        设备管理
      </Typography.Title>
      <Card>
        <Row justify="space-between" gutter={[12, 12]} style={{ marginBottom: 16 }}>
          <Col>
            <Space wrap>
              <Select<number | undefined>
                allowClear
                placeholder="按产品筛选"
                style={{ width: 180 }}
                value={filterProductId}
                onChange={(v) => {
                  setPage(1)
                  setFilterProductId(v)
                }}
                options={products.map((p) => ({ value: p.id, label: p.name }))}
              />
              <Select<string | undefined>
                allowClear
                placeholder="按状态筛选"
                style={{ width: 130 }}
                value={filterStatus}
                onChange={(v) => {
                  setPage(1)
                  setFilterStatus(v)
                }}
                options={[
                  { value: 'ONLINE', label: '在线' },
                  { value: 'OFFLINE', label: '离线' },
                ]}
              />
              <Input
                allowClear
                placeholder="搜索名称/SN"
                prefix={<SearchOutlined />}
                style={{ width: 200 }}
                value={keyword}
                onChange={(e) => setKeyword(e.target.value)}
                onPressEnter={() => {
                  setPage(1)
                  setSearchKeyword(keyword)
                }}
              />
              <Button
                icon={<SearchOutlined />}
                onClick={() => {
                  setPage(1)
                  setSearchKeyword(keyword)
                }}
              >
                搜索
              </Button>
              <Button icon={<ReloadOutlined />} onClick={() => void load()} />
            </Space>
          </Col>
          <Col>
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
              新建设备
            </Button>
          </Col>
        </Row>
        <Table
          rowKey="id"
          loading={loading}
          columns={columns}
          dataSource={records}
          onRow={(record) => ({ onClick: () => navigate(`/devices/${record.id}`), style: { cursor: 'pointer' } })}
          pagination={{
            current: page,
            pageSize: size,
            total,
            showSizeChanger: true,
            showTotal: (t) => `共 ${t} 条`,
            onChange: (p, s) => {
              setPage(p)
              setSize(s)
            },
          }}
        />
      </Card>

      <Modal
        title={editing ? '编辑设备' : '新建设备'}
        open={modalOpen}
        onOk={() => void submit().catch(() => undefined)}
        onCancel={() => { if (!savingRef.current) setModalOpen(false) }}
        confirmLoading={saving} cancelButtonProps={{ disabled: saving }} closable={!saving} maskClosable={!saving}
        forceRender
      >
        <Form<DeviceForm> form={form} disabled={saving} layout="vertical" style={{ marginTop: 12 }}>
          <Form.Item name="name" label="设备名称" rules={[{ required: true, message: '请输入设备名称' }]}>
            <Input placeholder="如:1号温室传感器" />
          </Form.Item>
          <Form.Item name="sn" label="设备 SN" rules={[{ required: true, message: '请输入唯一 SN' }]}>
            <Input placeholder="如:SN-20240601-0001" disabled={!!editing} />
          </Form.Item>
          <Form.Item name="productId" label="所属产品" rules={[{ required: true, message: '请选择产品' }]}>
            <Select
              placeholder="选择产品"
              options={products.map((p) => ({ value: p.id, label: p.name }))}
            />
          </Form.Item>
          <Form.Item name="description" label="描述">
            <Input.TextArea rows={3} placeholder="设备说明" />
          </Form.Item>
          <Typography.Paragraph type="secondary" style={{ marginBottom: 0, fontSize: 12 }}>
            提示:Modbus / MQTT 接入协议与连接配置请到「网关管理」配置网关,并通过通道绑定本设备 SN。
          </Typography.Paragraph>
        </Form>
      </Modal>
    </div>
  )
}
