import { useCallback, useEffect, useRef, useState } from 'react'
import {
  Button,
  Card,
  Col,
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
import { DeleteOutlined, PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons'
import { productApi } from '@/api'
import type {
  DataType,
  ModbusByteOrderName,
  ModbusDataTypeName,
  ModbusFunctionCode,
  Product,
  ProductProperty,
  ProductProtocol,
} from '@/types'
import { DATA_TYPE_TEXT, fmtTime } from '@/utils/format'
import { normalizeProductProperties } from '@/utils/configuration'

const DATA_TYPE_OPTIONS: { value: DataType; label: string }[] = [
  { value: 'NUMBER', label: '数值 (NUMBER)' },
  { value: 'BOOLEAN', label: '布尔 (BOOLEAN)' },
  { value: 'STRING', label: '字符串 (STRING)' },
  { value: 'ENUM', label: '枚举 (ENUM)' },
]

const PROTOCOL_OPTIONS: { value: ProductProtocol; label: string }[] = [
  { value: 'MQTT', label: 'MQTT' },
  { value: 'MODBUS_TCP', label: 'Modbus TCP' },
]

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
  { value: 'BADC', label: 'BADC (字内字节交换)' },
  { value: 'DCBA', label: 'DCBA (全小端)' },
]

/** 32/64 位类型才需要配置字节序 */
const MULTI_WORD_TYPES: ModbusDataTypeName[] = ['INT32', 'UINT32', 'FLOAT32', 'INT64', 'UINT64']

interface ProductForm {
  name: string
  code: string
  category?: string
  description?: string
  protocol?: ProductProtocol
}

export default function Products() {
  const [loading, setLoading] = useState(false)
  const [records, setRecords] = useState<Product[]>([])
  const [total, setTotal] = useState(0)
  const [page, setPage] = useState(1)
  const [size, setSize] = useState(10)
  const [keyword, setKeyword] = useState('')
  const [searchKeyword, setSearchKeyword] = useState('')

  const [modalOpen, setModalOpen] = useState(false)
  const [editing, setEditing] = useState<Product | null>(null)
  const [saving, setSaving] = useState(false)
  const savingRef = useRef(false)
  const [form] = Form.useForm<ProductForm>()

  // 物模型编辑
  const [propsOpen, setPropsOpen] = useState(false)
  const [propsProduct, setPropsProduct] = useState<Product | null>(null)
  const [properties, setProperties] = useState<ProductProperty[]>([])
  const [propsSaving, setPropsSaving] = useState(false)
  const [propsLoading, setPropsLoading] = useState(false)
  const [propsReady, setPropsReady] = useState(false)
  const propsRequest = useRef(0)
  const listRequest = useRef(0)

  const load = useCallback(async () => {
    const request = ++listRequest.current
    setLoading(true)
    try {
      const data = await productApi.page({ page, size, keyword: searchKeyword || undefined })
      if (request !== listRequest.current) return
      setRecords(data.records || [])
      setTotal(data.total)
    } catch { /* 接口错误由统一拦截器显示。 */ } finally {
      if (request === listRequest.current) setLoading(false)
    }
  }, [page, size, searchKeyword])

  useEffect(() => {
    void load()
    return () => { listRequest.current++ }
  }, [load])

  const openCreate = () => {
    setEditing(null)
    form.resetFields()
    form.setFieldsValue({ protocol: 'MQTT' })
    setModalOpen(true)
  }

  const openEdit = (product: Product) => {
    setEditing(product)
    form.setFieldsValue({
      name: product.name,
      code: product.code,
      category: product.category,
      description: product.description,
      protocol: product.protocol ?? 'MQTT',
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
        await productApi.update(editing.id, values)
        message.success('更新成功')
      } else {
        await productApi.create(values)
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
    await productApi.remove(id)
    message.success('删除成功')
    void load()
  }

  const openProperties = async (product: Product) => {
    const request = ++propsRequest.current
    setPropsProduct(product)
    setProperties([])
    setPropsReady(false)
    setPropsLoading(true)
    setPropsOpen(true)
    try {
      const detail = await productApi.detail(product.id)
      if (request !== propsRequest.current) return
      setProperties(detail.properties || [])
      setPropsProduct(detail)
      setPropsReady(true)
    } catch {
      if (request === propsRequest.current) setProperties([])
    } finally { if (request === propsRequest.current) setPropsLoading(false) }
  }

  const saveProperties = async () => {
    if (!propsProduct || !propsReady || propsLoading || propsSaving) return
    let normalized: ProductProperty[]
    try { normalized = normalizeProductProperties(properties) }
    catch (error) { message.warning(error instanceof Error ? error.message : '物模型配置无效'); return }
    setPropsSaving(true)
    try {
      await productApi.saveProperties(propsProduct.id, normalized)
      message.success('物模型已保存')
      setPropsOpen(false)
      void load()
    } finally {
      setPropsSaving(false)
    }
  }

  const updateProp = (index: number, patch: Partial<ProductProperty>) => {
    setProperties((prev) => prev.map((p, i) => (i === index ? { ...p, ...patch } : p)))
  }

  const isModbus = propsProduct?.protocol === 'MODBUS_TCP'

  const columns = [
    { title: 'ID', dataIndex: 'id', width: 70 },
    { title: '产品名称', dataIndex: 'name' },
    { title: '产品编码', dataIndex: 'code', render: (v: string) => <span className="mono">{v}</span> },
    { title: '分类', dataIndex: 'category', render: (v?: string) => v || '-' },
    {
      title: '接入协议',
      dataIndex: 'protocol',
      width: 110,
      render: (v?: string) =>
        v === 'MODBUS_TCP' ? <Tag color="orange">Modbus TCP</Tag> : <Tag color="blue">MQTT</Tag>,
    },
    {
      title: '物模型属性',
      dataIndex: 'properties',
      render: (props: ProductProperty[]) => (props?.length ? `${props.length} 项` : '-'),
    },
    { title: '描述', dataIndex: 'description', ellipsis: true, render: (v?: string) => v || '-' },
    { title: '创建时间', dataIndex: 'createdAt', width: 170, render: (v: number) => fmtTime(v) },
    {
      title: '操作',
      width: 220,
      render: (_: unknown, record: Product) => (
        <Space>
          <Button type="link" size="small" onClick={() => openEdit(record)}>
            编辑
          </Button>
          <Button type="link" size="small" onClick={() => void openProperties(record)}>
            物模型
          </Button>
          <Popconfirm title="确认删除该产品?" onConfirm={() => void remove(record.id)}>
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
        产品管理
      </Typography.Title>
      <Card>
        <Row justify="space-between" gutter={[12, 12]} style={{ marginBottom: 16 }}>
          <Col>
            <Space>
              <Input
                allowClear
                placeholder="搜索产品名称/编码"
                prefix={<SearchOutlined />}
                style={{ width: 260 }}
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
              新建产品
            </Button>
          </Col>
        </Row>
        <Table
          rowKey="id"
          loading={loading}
          columns={columns}
          dataSource={records}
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
        title={editing ? '编辑产品' : '新建产品'}
        open={modalOpen}
        onOk={() => void submit().catch(() => undefined)}
        onCancel={() => { if (!savingRef.current) setModalOpen(false) }}
        confirmLoading={saving} cancelButtonProps={{ disabled: saving }} closable={!saving} maskClosable={!saving}
        forceRender
      >
        <Form<ProductForm> form={form} disabled={saving} layout="vertical" style={{ marginTop: 12 }}>
          <Form.Item name="name" label="产品名称" rules={[{ required: true, message: '请输入产品名称' }]}>
            <Input placeholder="如:温湿度传感器" />
          </Form.Item>
          <Form.Item name="code" label="产品编码" rules={[{ required: true, message: '请输入唯一编码' }]}>
            <Input placeholder="如:temp-humidity-sensor" disabled={!!editing} />
          </Form.Item>
          <Form.Item name="category" label="分类">
            <Input placeholder="如:传感器 / 网关" />
          </Form.Item>
          <Form.Item name="protocol" label="接入协议" initialValue="MQTT">
            <Select<ProductProtocol> options={PROTOCOL_OPTIONS} />
          </Form.Item>
          <Form.Item name="description" label="描述">
            <Input.TextArea rows={3} placeholder="产品说明" />
          </Form.Item>
        </Form>
      </Modal>

      <Drawer
        title={
          <Space>
            <span>物模型编辑</span>
            <Typography.Text type="secondary">{propsProduct?.name}</Typography.Text>
          </Space>
        }
        width={980}
        open={propsOpen}
        onClose={() => { if (!propsSaving) { propsRequest.current++; setPropsOpen(false) } }}
        extra={
          <Button type="primary" disabled={!propsReady || propsLoading} loading={propsSaving} onClick={() => void saveProperties()}>
            保存物模型
          </Button>
        }
      >
        <Spin spinning={propsLoading || propsSaving}>
        {properties.length === 0 ? (
          <Empty description={propsReady ? '暂无属性,点击下方按钮添加' : '物模型尚未加载，请关闭后重新打开'} style={{ margin: '40px 0' }} />
        ) : (
          properties.map((prop, index) => (
            <div key={index} style={{ marginBottom: 12 }}>
              <Row gutter={8} align="middle">
                <Col span={5}>
                  <Input
                    placeholder="Key(英文)"
                    value={prop.propertyKey}
                    onChange={(e) => updateProp(index, { propertyKey: e.target.value })}
                  />
                </Col>
                <Col span={5}>
                  <Input
                    placeholder="名称"
                    value={prop.name}
                    onChange={(e) => updateProp(index, { name: e.target.value })}
                  />
                </Col>
                <Col span={5}>
                  <Select<DataType>
                    style={{ width: '100%' }}
                    options={DATA_TYPE_OPTIONS}
                    value={prop.dataType}
                    onChange={(v) => updateProp(index, { dataType: v })}
                  />
                </Col>
                <Col span={3}>
                  <Input
                    placeholder="单位"
                    value={prop.unit}
                    onChange={(e) => updateProp(index, { unit: e.target.value })}
                  />
                </Col>
                <Col span={2}>
                  <InputNumber
                    placeholder="min"
                    style={{ width: '100%' }}
                    value={prop.min ?? undefined}
                    onChange={(v) => updateProp(index, { min: v })}
                  />
                </Col>
                <Col span={2}>
                  <InputNumber
                    placeholder="max"
                    style={{ width: '100%' }}
                    value={prop.max ?? undefined}
                    onChange={(v) => updateProp(index, { max: v })}
                  />
                </Col>
                <Col span={2} style={{ textAlign: 'center' }}>
                  <Button
                    type="text"
                    danger
                    icon={<DeleteOutlined />}
                    onClick={() => setProperties((prev) => prev.filter((_, i) => i !== index))}
                  />
                </Col>
              </Row>
              {prop.dataType === 'ENUM' && <Select mode="tags" style={{ width: '100%', marginTop: 8 }} placeholder="枚举值（输入后按 Enter 添加）" value={prop.enumValues || []} onChange={values => updateProp(index, { enumValues: values })} />}
              {isModbus && (
                <Row gutter={8} align="middle" style={{ marginTop: 4 }}>
                  <Col span={5}>
                    <Select<ModbusFunctionCode>
                      style={{ width: '100%' }}
                      placeholder="功能码"
                      allowClear
                      options={MODBUS_FC_OPTIONS}
                      value={prop.functionCode}
                      onChange={(v) => updateProp(index, { functionCode: v })}
                    />
                  </Col>
                  <Col span={3}>
                    <InputNumber
                      style={{ width: '100%' }}
                      placeholder="寄存器地址"
                      min={0}
                      max={65535}
                      value={prop.registerAddress}
                      onChange={(v) => updateProp(index, { registerAddress: v ?? undefined })}
                    />
                  </Col>
                  <Col span={3}>
                    <InputNumber
                      style={{ width: '100%' }}
                      placeholder="寄存器数"
                      min={1}
                      max={125}
                      value={prop.registerLength}
                      onChange={(v) => updateProp(index, { registerLength: v ?? undefined })}
                    />
                  </Col>
                  <Col span={5}>
                    <Select<ModbusDataTypeName>
                      style={{ width: '100%' }}
                      placeholder="Modbus数据类型"
                      allowClear
                      options={MODBUS_DATA_TYPE_OPTIONS}
                      value={prop.modbusDataType}
                      onChange={(v) =>
                        updateProp(index, {
                          modbusDataType: v,
                          byteOrder: v && MULTI_WORD_TYPES.includes(v) ? (prop.byteOrder ?? 'ABCD') : undefined,
                        })
                      }
                    />
                  </Col>
                  <Col span={4}>
                    {(!prop.modbusDataType || MULTI_WORD_TYPES.includes(prop.modbusDataType)) && (
                      <Select<ModbusByteOrderName>
                        style={{ width: '100%' }}
                        placeholder="字节序"
                        options={MODBUS_BYTE_ORDER_OPTIONS}
                        value={prop.byteOrder ?? 'ABCD'}
                        onChange={(v) => updateProp(index, { byteOrder: v })}
                      />
                    )}
                  </Col>
                  <Col span={4}>
                    {prop.modbusDataType === 'BIT' && (
                      <InputNumber
                        style={{ width: '100%' }}
                        placeholder="BIT 位序(0-15)"
                        min={0}
                        max={15}
                        value={prop.bitIndex}
                        onChange={(v) => updateProp(index, { bitIndex: v ?? undefined })}
                      />
                    )}
                  </Col>
                </Row>
              )}
            </div>
          ))
        )}
        <Button
          block
          type="dashed"
          disabled={!propsReady || propsLoading || propsSaving}
          icon={<PlusOutlined />}
          style={{ marginTop: 8 }}
          onClick={() =>
            setProperties((prev) => [
              ...prev,
              { propertyKey: '', name: '', dataType: 'NUMBER', unit: '', min: null, max: null },
            ])
          }
        >
          添加属性
        </Button>
        <Typography.Paragraph type="secondary" style={{ marginTop: 16, fontSize: 12 }}>
          dataType 支持 NUMBER / BOOLEAN / STRING / ENUM;属性 Key 将用于遥测匹配与看板组件绑定。
          {isModbus && (
            <>
              <br />
              Modbus TCP 产品:为每个属性配置采集点位(功能码 / 寄存器地址 / 数据类型等),平台将按点位轮询从站;
              字节序仅对 32/64 位类型生效,BIT 类型需指定位序号(0 = LSB)。
            </>
          )}
        </Typography.Paragraph>
        </Spin>
      </Drawer>
    </div>
  )
}
