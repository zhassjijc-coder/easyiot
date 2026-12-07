import { useEffect, useState } from 'react'
import { Button, Card, Col, Form, Input, Modal, Popconfirm, Row, Select, Space, Table, Typography, message } from 'antd'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import { useNavigate } from 'react-router-dom'
import { dashboardApi } from '@/api'
import { cloudSceneApi } from '@/scada/api'
import { EMPTY_SCENE } from '@/scada/editor'
import { factoryTemplate, waterStationTemplate } from '@/scada/templates'
import { fmtTime } from '@/utils/format'

export interface VisualizationSummary {
  id: number
  name: string
  description?: string
  updatedAt?: number
}

interface Fields {
  name: string
  description?: string
  template?: 'empty' | 'water' | 'factory'
}

const dashboard = {
  title: '数据看板', noun: '看板', path: '/dashboard',
  list: dashboardApi.summaries, remove: dashboardApi.remove,
  create: ({ name, description }: Fields) => dashboardApi.create({ name, description, widgets: [] }),
}
const scada = {
  title: '云组态', noun: '场景', path: '/scada',
  list: cloudSceneApi.summaries, remove: cloudSceneApi.remove,
  create: ({ name, description, template }: Fields) => cloudSceneApi.create({
    name, description,
    document: template === 'water' ? waterStationTemplate() : template === 'factory' ? factoryTemplate() : EMPTY_SCENE,
  }),
}

export default function VisualizationList({ kind }: { kind: 'dashboard' | 'scada' }) {
  const config = kind === 'dashboard' ? dashboard : scada
  const navigate = useNavigate()
  const [form] = Form.useForm<Fields>()
  const [rows, setRows] = useState<VisualizationSummary[]>([])
  const [loading, setLoading] = useState(true)
  const [failed, setFailed] = useState(false)
  const [refresh, setRefresh] = useState(0)
  const [open, setOpen] = useState(false)
  const [saving, setSaving] = useState(false)

  useEffect(() => {
    let active = true
    setLoading(true)
    setFailed(false)
    config.list().then(data => { if (active) setRows(data) })
      .catch(() => { if (active) setFailed(true) })
      .finally(() => { if (active) setLoading(false) })
    return () => { active = false }
  }, [config, refresh])

  async function create(values: Fields) {
    setSaving(true)
    try {
      await config.create({ ...values, name: values.name.trim() })
      message.success(`${config.noun}已创建`)
      setOpen(false)
      setRefresh(value => value + 1)
    } catch { /* API displays the error. */ }
    finally { setSaving(false) }
  }

  async function remove(row: VisualizationSummary) {
    await config.remove(row.id)
    message.success(`${config.noun}已删除`)
    setRefresh(value => value + 1)
  }

  return <div>
    <Typography.Title level={4} style={{ marginTop: 0 }}>{config.title}</Typography.Title>
    <Card className="entity-list-card">
      <Row className="entity-list-toolbar" justify="space-between" gutter={[12, 12]}>
        <Col><Button icon={<ReloadOutlined />} aria-label="刷新列表" onClick={() => setRefresh(value => value + 1)} /></Col>
        <Col><Button type="primary" icon={<PlusOutlined />} onClick={() => setOpen(true)}>新建{config.noun}</Button></Col>
      </Row>
      <Table rowKey="id" dataSource={failed ? [] : rows} loading={loading} tableLayout="fixed"
        pagination={{ showSizeChanger: true, showTotal: total => `共 ${total} 条` }}
        locale={{ emptyText: failed ? '列表加载失败，请刷新重试' : `暂无${config.noun}` }}
        columns={[
          { title: '名称', dataIndex: 'name', width: '24%', className: 'entity-list-name' },
          { title: '描述', dataIndex: 'description', render: value => value || '—' },
          { title: '更新时间', dataIndex: 'updatedAt', width: '24%', render: value => fmtTime(value) },
          { title: '操作', width: '24%', className: 'entity-list-actions', render: (_, row) => <Space size={4} wrap>
            <Button type="link" size="small" onClick={() => navigate(`${config.path}/${row.id}/edit`)}>编辑</Button>
            <Button type="link" size="small" href={`${config.path}/${row.id}/preview`} target="_blank" rel="noopener noreferrer">预览</Button>
            <Popconfirm title={`删除${config.noun}“${row.name}”？`} okText="删除" cancelText="取消"
              okButtonProps={{ danger: true }} onConfirm={() => remove(row)}>
              <Button type="link" size="small" danger>删除</Button>
            </Popconfirm>
          </Space> },
        ]} />
    </Card>
    <Modal title={`新建${config.noun}`} open={open} onCancel={() => { if (!saving) setOpen(false) }}
      onOk={() => form.submit()} confirmLoading={saving} destroyOnHidden>
      <Form form={form} layout="vertical" preserve={false} initialValues={{ template: 'empty' }} onFinish={create}>
        <Form.Item name="name" label="名称" rules={[{ required: true, whitespace: true, max: 100, message: '请输入 1 至 100 个字符的名称' }]}>
          <Input maxLength={100} />
        </Form.Item>
        <Form.Item name="description" label="描述"><Input.TextArea rows={2} maxLength={255} /></Form.Item>
        {kind === 'scada' && <Form.Item name="template" label="场景模板">
          <Select options={[
            { value: 'empty', label: '空白画布' },
            { value: 'water', label: '智慧泵站' },
            { value: 'factory', label: '智能制造' },
          ]} />
        </Form.Item>}
      </Form>
    </Modal>
  </div>
}
