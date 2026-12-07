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
  Switch,
  Table,
  Tabs,
  Tag,
  Typography,
  message,
} from 'antd'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import { alarmApi, productApi } from '@/api'
import type { AlarmLevel, AlarmOperator, AlarmRecord, AlarmRule, Product, ProductProperty } from '@/types'
import {
  ALARM_LEVEL_COLOR,
  ALARM_LEVEL_TEXT,
  ALARM_STATUS_COLOR,
  ALARM_STATUS_TEXT,
  OPERATOR_TEXT,
  fmtTime,
} from '@/utils/format'

const OPERATORS: AlarmOperator[] = ['>', '<', '>=', '<=', '==', '!=']
const LEVELS: AlarmLevel[] = ['INFO', 'WARN', 'CRITICAL']

interface RuleForm {
  name: string
  productId: number
  propertyKey: string
  operator: AlarmOperator
  threshold: number
  level: AlarmLevel
  enabled: boolean
  description?: string
}

export default function Alarms() {
  return (
    <div>
      <Typography.Title level={4} style={{ marginTop: 0 }}>
        告警中心
      </Typography.Title>
      <Card>
        <Tabs
          defaultActiveKey="records"
          items={[
            { key: 'records', label: '告警记录', children: <AlarmRecords /> },
            { key: 'rules', label: '告警规则', children: <AlarmRules /> },
          ]}
        />
      </Card>
    </div>
  )
}

function AlarmRecords() {
  const [loading, setLoading] = useState(false)
  const [records, setRecords] = useState<AlarmRecord[]>([])
  const [total, setTotal] = useState(0)
  const [page, setPage] = useState(1)
  const [size, setSize] = useState(10)
  const [statusFilter, setStatusFilter] = useState<string | undefined>()
  const listRequest = useRef(0)
  const [handlingIds, setHandlingIds] = useState<number[]>([])

  const load = useCallback(async () => {
    const request = ++listRequest.current
    setLoading(true)
    try {
      const data = await alarmApi.pageRecords({ page, size, status: statusFilter })
      if (request !== listRequest.current) return
      setRecords(data.records || [])
      setTotal(data.total)
    } catch { /* 接口错误由统一拦截器显示。 */ } finally {
      if (request === listRequest.current) setLoading(false)
    }
  }, [page, size, statusFilter])

  useEffect(() => {
    void load()
    return () => { listRequest.current++ }
  }, [load])

  const handle = async (id: number) => {
    if (handlingIds.includes(id)) return
    setHandlingIds(previous => [...previous, id])
    try {
      await alarmApi.handle(id)
      message.success('已标记为已处理')
      void load()
    } catch { /* 接口错误由统一拦截器显示。 */ }
    finally { setHandlingIds(previous => previous.filter(item => item !== id)) }
  }

  const columns = [
    { title: 'ID', dataIndex: 'id', width: 70 },
    { title: '规则', dataIndex: 'ruleName' },
    { title: '设备', dataIndex: 'deviceName' },
    { title: '产品', dataIndex: 'productName' },
    { title: '属性', dataIndex: 'propertyKey', render: (v: string) => <span className="mono">{v}</span> },
    {
      title: '触发值',
      render: (_: unknown, record: AlarmRecord) => (
        <span className="mono">
          {record.value} {record.operator} {record.threshold}
        </span>
      ),
    },
    {
      title: '级别',
      dataIndex: 'level',
      width: 90,
      render: (v: AlarmLevel) => <Tag color={ALARM_LEVEL_COLOR[v]}>{ALARM_LEVEL_TEXT[v]}</Tag>,
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 90,
      render: (v: string) => <Tag color={ALARM_STATUS_COLOR[v]}>{ALARM_STATUS_TEXT[v] || v}</Tag>,
    },
    { title: '触发时间', dataIndex: 'createdAt', width: 170, render: (v: number) => fmtTime(v) },
    { title: '处理时间', dataIndex: 'handledAt', width: 170, render: (v?: number | null) => fmtTime(v) },
    {
      title: '操作',
      width: 110,
      render: (_: unknown, record: AlarmRecord) =>
        record.status === 'ACTIVE' ? (
          <Button type="link" size="small" loading={handlingIds.includes(record.id)} onClick={() => void handle(record.id)}>
            标记已处理
          </Button>
        ) : null,
    },
  ]

  return (
    <div>
      <Row justify="space-between" style={{ marginBottom: 16 }}>
        <Col>
          <Space>
            <Select<string | undefined>
              allowClear
              placeholder="按状态筛选"
              style={{ width: 140 }}
              value={statusFilter}
              onChange={(v) => {
                setPage(1)
                setStatusFilter(v)
              }}
              options={[
                { value: 'ACTIVE', label: '活跃' },
                { value: 'HANDLED', label: '已处理' },
              ]}
            />
            <Button icon={<ReloadOutlined />} onClick={() => void load()} />
          </Space>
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
    </div>
  )
}

function AlarmRules() {
  const [loading, setLoading] = useState(false)
  const [rules, setRules] = useState<AlarmRule[]>([])
  const [total, setTotal] = useState(0)
  const [page, setPage] = useState(1)
  const [size, setSize] = useState(10)
  const [products, setProducts] = useState<Product[]>([])
  const [modalOpen, setModalOpen] = useState(false)
  const [editing, setEditing] = useState<AlarmRule | null>(null)
  const [saving, setSaving] = useState(false)
  const savingRef = useRef(false)
  const [propOptions, setPropOptions] = useState<ProductProperty[]>([])
  const [propsLoading, setPropsLoading] = useState(false)
  const [propsReady, setPropsReady] = useState(false)
  const propsRequest = useRef(0)
  const listRequest = useRef(0)
  const [form] = Form.useForm<RuleForm>()

  const load = useCallback(async () => {
    const request = ++listRequest.current
    setLoading(true)
    try {
      const data = await alarmApi.pageRules({ page, size })
      if (request !== listRequest.current) return
      setRules(data.records || [])
      setTotal(data.total)
    } catch { /* 接口错误由统一拦截器显示。 */ } finally {
      if (request === listRequest.current) setLoading(false)
    }
  }, [page, size])

  useEffect(() => {
    void load()
    return () => { listRequest.current++ }
  }, [load])

  useEffect(() => {
    void productApi
      .listAll()
      .then((data) => setProducts(data.records || []))
      .catch(() => undefined)
  }, [])

  const onProductChange = async (productId: number) => {
    const request = ++propsRequest.current
    form.setFieldValue('propertyKey', undefined)
    setPropOptions([])
    setPropsLoading(true)
    setPropsReady(false)
    try {
      const detail = await productApi.detail(productId)
      if (request !== propsRequest.current) return
      setPropOptions((detail.properties || []).filter(property => property.dataType === 'NUMBER'))
      setPropsReady(true)
    } catch {
      if (request === propsRequest.current) setPropOptions([])
    } finally { if (request === propsRequest.current) setPropsLoading(false) }
  }

  const openCreate = () => {
    propsRequest.current++
    setPropsReady(false)
    setPropsLoading(false)
    setEditing(null)
    setPropOptions([])
    form.resetFields()
    setModalOpen(true)
  }

  const openEdit = async (rule: AlarmRule) => {
    const request = ++propsRequest.current
    setPropsReady(false)
    setPropsLoading(true)
    setPropOptions([])
    setEditing(rule)
    form.setFieldsValue({
      name: rule.name,
      productId: rule.productId,
      propertyKey: rule.propertyKey,
      operator: rule.operator,
      threshold: rule.threshold,
      level: rule.level,
      enabled: rule.enabled,
      description: rule.description,
    })
    setModalOpen(true)
    try {
      const detail = await productApi.detail(rule.productId)
      if (request !== propsRequest.current) return
      setPropOptions((detail.properties || []).filter(property => property.dataType === 'NUMBER'))
      setPropsReady(true)
    } catch {
      if (request === propsRequest.current) setPropOptions([])
    } finally { if (request === propsRequest.current) setPropsLoading(false) }
  }

  const submit = async () => {
    if (savingRef.current || propsLoading || !propsReady) return
    savingRef.current = true; setSaving(true)
    try {
    const values = await form.validateFields()
    if (!propOptions.some(property => property.propertyKey === values.propertyKey)) { message.warning('请选择产品的数值属性'); return }
    if (!Number.isFinite(values.threshold)) { message.warning('阈值须为有效有限数值'); return }
      if (editing) {
        await alarmApi.updateRule(editing.id, values)
        message.success('更新成功')
      } else {
        await alarmApi.createRule(values)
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
    await alarmApi.removeRule(id)
    message.success('删除成功')
    void load()
  }

  const productName = (productId: number) => products.find((p) => p.id === productId)?.name || `#${productId}`

  const columns = [
    { title: 'ID', dataIndex: 'id', width: 70 },
    { title: '规则名称', dataIndex: 'name' },
    { title: '产品', dataIndex: 'productId', render: (v: number) => productName(v) },
    { title: '属性', dataIndex: 'propertyKey', render: (v: string) => <span className="mono">{v}</span> },
    {
      title: '条件',
      render: (_: unknown, record: AlarmRule) => (
        <span className="mono">
          {record.operator} {record.threshold}
        </span>
      ),
    },
    {
      title: '级别',
      dataIndex: 'level',
      width: 90,
      render: (v: AlarmLevel) => <Tag color={ALARM_LEVEL_COLOR[v]}>{ALARM_LEVEL_TEXT[v]}</Tag>,
    },
    {
      title: '启用',
      dataIndex: 'enabled',
      width: 80,
      render: (v: boolean) => <Tag color={v ? 'cyan' : 'default'}>{v ? '启用' : '停用'}</Tag>,
    },
    { title: '描述', dataIndex: 'description', ellipsis: true },
    {
      title: '操作',
      width: 160,
      render: (_: unknown, record: AlarmRule) => (
        <Space>
          <Button type="link" size="small" onClick={() => void openEdit(record)}>
            编辑
          </Button>
          <Popconfirm title="确认删除该规则?" onConfirm={() => void remove(record.id)}>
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
      <Row justify="end" style={{ marginBottom: 16 }}>
        <Col>
          <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
            新建规则
          </Button>
        </Col>
      </Row>
      <Table
        rowKey="id"
        loading={loading}
        columns={columns}
        dataSource={rules}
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
      <Modal
        title={editing ? '编辑告警规则' : '新建告警规则'}
        open={modalOpen}
        onOk={() => void submit().catch(() => undefined)}
        onCancel={() => { if (!savingRef.current) { propsRequest.current++; setModalOpen(false) } }}
        confirmLoading={saving} cancelButtonProps={{ disabled: saving }} closable={!saving} maskClosable={!saving}
        okButtonProps={{ disabled: propsLoading || !propsReady }}
        forceRender
      >
        <Form<RuleForm> form={form} disabled={saving} layout="vertical" style={{ marginTop: 12 }} initialValues={{ level: 'WARN', enabled: true }}>
          <Form.Item name="name" label="规则名称" rules={[{ required: true, message: '请输入规则名称' }]}>
            <Input placeholder="如:温度过高告警" />
          </Form.Item>
          <Form.Item name="productId" label="产品" rules={[{ required: true, message: '请选择产品' }]}>
            <Select
              placeholder="选择产品"
              options={products.map((p) => ({ value: p.id, label: p.name }))}
              onChange={(v) => void onProductChange(v)}
            />
          </Form.Item>
          <Form.Item name="propertyKey" label="数值属性" rules={[{ required: true, message: '请选择数值属性' }]}>
              <Select
                loading={propsLoading}
                disabled={!propsReady || propsLoading}
                placeholder={propsLoading ? '正在加载属性' : '选择产品数值属性'}
                options={propOptions.map((p) => ({ value: p.propertyKey, label: `${p.name} (${p.propertyKey})` }))}
                notFoundContent="产品暂无数值属性"
              />
          </Form.Item>
          <Row gutter={12}>
            <Col span={8}>
              <Form.Item name="operator" label="操作符" rules={[{ required: true }]}>
                <Select options={OPERATORS.map((op) => ({ value: op, label: `${op} ${OPERATOR_TEXT[op]}` }))} />
              </Form.Item>
            </Col>
            <Col span={8}>
              <Form.Item name="threshold" label="阈值" rules={[{ required: true, message: '请输入阈值' }]}>
                <InputNumber style={{ width: '100%' }} />
              </Form.Item>
            </Col>
            <Col span={8}>
              <Form.Item name="level" label="级别" rules={[{ required: true }]}>
                <Select options={LEVELS.map((lv) => ({ value: lv, label: ALARM_LEVEL_TEXT[lv] }))} />
              </Form.Item>
            </Col>
          </Row>
          <Form.Item name="enabled" label="是否启用" valuePropName="checked">
            <Switch />
          </Form.Item>
          <Form.Item name="description" label="描述">
            <Input.TextArea rows={2} />
          </Form.Item>
        </Form>
      </Modal>
    </div>
  )
}
