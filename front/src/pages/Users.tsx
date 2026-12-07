import { useEffect, useState } from 'react'
import { Button, Card, Col, Form, Input, Modal, Popconfirm, Row, Space, Table, Typography, message } from 'antd'
import { PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons'
import { del, get, post, put } from '@/api/http'
import { fmtTime } from '@/utils/format'

interface UserRow {
  id: number
  username: string
  realName?: string
  createdAt?: number
}

interface UserFields {
  username: string
  realName?: string
  password?: string
}

export default function Users() {
  const [rows, setRows] = useState<UserRow[]>([])
  const [search, setSearch] = useState('')
  const [loading, setLoading] = useState(true)
  const [failed, setFailed] = useState(false)
  const [refresh, setRefresh] = useState(0)
  const [editing, setEditing] = useState<UserRow | null>(null)
  const [open, setOpen] = useState(false)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm<UserFields>()

  useEffect(() => {
    let active = true
    setLoading(true)
    setFailed(false)
    get<UserRow[]>('/users').then(data => { if (active) setRows(data) })
      .catch(() => { if (active) setFailed(true) })
      .finally(() => { if (active) setLoading(false) })
    return () => { active = false }
  }, [refresh])

  function openForm(row: UserRow | null) {
    setEditing(row)
    form.setFieldsValue({ username: row?.username ?? '', realName: row?.realName ?? '', password: '' })
    setOpen(true)
  }

  async function save(values: UserFields) {
    setSaving(true)
    try {
      if (editing) await put(`/users/${editing.id}`, values)
      else await post('/users', values)
      message.success(editing ? '用户已更新' : '用户已创建')
      setOpen(false)
      form.resetFields()
      setRefresh(value => value + 1)
    } catch { /* API displays the error. */ }
    finally { setSaving(false) }
  }

  async function remove(row: UserRow) {
    await del(`/users/${row.id}`)
    message.success('用户已删除')
    setRefresh(value => value + 1)
  }

  const query = search.trim().toLowerCase()
  const filtered = rows.filter(row => [row.username, row.realName].some(value => value?.toLowerCase().includes(query)))
  return <div>
    <Typography.Title level={4} style={{ marginTop: 0 }}>用户管理</Typography.Title>
    <Card className="entity-list-card">
      <Row className="entity-list-toolbar" justify="space-between" gutter={[12, 12]}>
        <Col><Space wrap>
          <Input aria-label="搜索用户" placeholder="搜索用户名或显示名称" prefix={<SearchOutlined />} allowClear
            value={search} onChange={event => setSearch(event.target.value)} />
          <Button icon={<ReloadOutlined />} aria-label="刷新列表" onClick={() => setRefresh(value => value + 1)} />
        </Space></Col>
        <Col><Button type="primary" icon={<PlusOutlined />} onClick={() => openForm(null)}>新增用户</Button></Col>
      </Row>
      <Table rowKey="id" dataSource={failed ? [] : filtered} loading={loading} tableLayout="fixed"
        pagination={{ showSizeChanger: true, showTotal: total => `共 ${total} 条` }}
        locale={{ emptyText: failed ? <Button onClick={() => setRefresh(value => value + 1)}>加载失败，点击重试</Button> : '没有匹配的用户' }}
        columns={[
          { title: '用户名', dataIndex: 'username', className: 'entity-list-name' },
          { title: '显示名称', dataIndex: 'realName', render: value => value || '—' },
          { title: '创建时间', dataIndex: 'createdAt', width: '24%', render: value => fmtTime(value) },
          { title: '操作', width: '20%', className: 'entity-list-actions', render: (_, row) => <Space size={4} wrap>
            <Button type="link" size="small" onClick={() => openForm(row)}>编辑</Button>
            <Popconfirm title={`删除用户“${row.username}”？`} description="该账号将退出登录，已创建的看板和场景会保留。"
              okText="删除" cancelText="取消" okButtonProps={{ danger: true }} onConfirm={() => remove(row)}>
              <Button type="link" size="small" danger>删除</Button>
            </Popconfirm>
          </Space> },
        ]} />
    </Card>
    <Modal title={editing ? '编辑用户' : '新增用户'} open={open} confirmLoading={saving} forceRender
      onOk={() => form.submit()} onCancel={() => { if (!saving) { setOpen(false); form.resetFields() } }}>
      <Form form={form} layout="vertical" onFinish={save} disabled={saving}>
        <Form.Item name="username" label="用户名" rules={[{ required: true, whitespace: true, max: 64 }]}>
          <Input maxLength={64} autoComplete="off" />
        </Form.Item>
        <Form.Item name="realName" label="显示名称"><Input maxLength={64} /></Form.Item>
        <Form.Item name="password" label={editing ? '新密码' : '密码'}
          extra={editing ? '留空保留原密码。设置新密码后，该用户需要重新登录。' : '至少 8 个字符，UTF-8 编码后最多 72 字节。'}
          rules={[{ validator: async (_, value: string | undefined) => {
            if (editing && !value) return
            if (!value?.trim() || value.length < 8 || new TextEncoder().encode(value).length > 72) {
              throw new Error('密码至少 8 个字符，UTF-8 编码后最多 72 字节')
            }
          } }]}>
          <Input.Password autoComplete="new-password" />
        </Form.Item>
      </Form>
    </Modal>
  </div>
}
