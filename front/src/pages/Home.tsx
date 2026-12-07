import { useCallback, useEffect, useState } from 'react'
import type { CSSProperties, ReactNode } from 'react'
import { Alert, Button, Card, Col, Empty, Row, Space, Table, Tag, Typography } from 'antd'
import {
  AlertOutlined, ApiOutlined, AppstoreOutlined, ArrowRightOutlined, DisconnectOutlined,
  LinkOutlined, PartitionOutlined, ReloadOutlined, ThunderboltOutlined,
} from '@ant-design/icons'
import { useNavigate } from 'react-router-dom'
import { alarmApi, statsApi } from '@/api'
import type { AlarmRecord, StatsOverview } from '@/types'
import { ALARM_LEVEL_COLOR, ALARM_LEVEL_TEXT, fmtTime } from '@/utils/format'

function StatCard(props: { title: string; value: number | undefined; icon: ReactNode; accent: string; description: string }) {
  return (
    <Card className="stat-card overview-stat" style={{ '--accent': props.accent } as CSSProperties}>
      <div className="stat-card-heading"><span>{props.title}</span><span className="stat-icon">{props.icon}</span></div>
      <div className="stat-value">{props.value === undefined ? '—' : props.value.toLocaleString()}<span>台</span></div>
      <div className="stat-description">{props.description}</div>
    </Card>
  )
}

export default function Home() {
  const navigate = useNavigate()
  const [stats, setStats] = useState<StatsOverview | null>(null)
  const [alarms, setAlarms] = useState<AlarmRecord[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(false)
  const [updatedAt, setUpdatedAt] = useState<number | null>(null)

  const load = useCallback(async (background = false) => {
    if (!background) setLoading(true)
    try {
      const [overview, alarmPage] = await Promise.all([
        statsApi.overview(), alarmApi.pageRecords({ page: 1, size: 6 }),
      ])
      setStats(overview)
      setAlarms(alarmPage.records || [])
      setUpdatedAt(Date.now())
      setError(false)
    } catch { setError(true) }
    finally { if (!background) setLoading(false) }
  }, [])

  useEffect(() => {
    void load()
    const timer = window.setInterval(() => void load(true), 15000)
    return () => window.clearInterval(timer)
  }, [load])

  const onlineRate = stats && stats.deviceTotal > 0 ? Math.round(stats.deviceOnline / stats.deviceTotal * 100) : 0
  const otherDevices = stats ? Math.max(0, stats.deviceTotal - stats.deviceOnline - stats.deviceOffline) : 0

  return (
    <div className="overview-page">
      <div className="page-heading">
        <div><span className="page-eyebrow">PLATFORM OVERVIEW</span><h1>物联运行总览</h1><p>设备状态、数据采集与告警动态，尽在掌握。</p></div>
        <Space><span className="last-updated">{updatedAt ? `更新于 ${fmtTime(updatedAt, false)}` : '每 15 秒自动刷新'}</span><Button icon={<ReloadOutlined />} loading={loading} onClick={() => void load()}>刷新</Button></Space>
      </div>
      {error && <Alert type="warning" showIcon message={stats ? '数据刷新失败，当前显示上次获取的结果。' : '暂时无法获取运行数据，请稍后刷新。'} style={{ marginBottom: 20 }} />}
      <div className="overview-banner">
        <div className="overview-banner-copy"><span className="banner-label"><ThunderboltOutlined /> 全域设备管理</span><h2>每一次连接，都清晰可见。</h2><p>以数据洞察设备，以组态呈现现场。</p></div>
        <div className="banner-summary"><div><AppstoreOutlined /><span>产品模型<strong>{stats?.productCount ?? '—'} <small>种</small></strong></span></div><div><ThunderboltOutlined /><span>24 小时遥测<strong>{stats?.telemetryCount24h.toLocaleString() ?? '—'} <small>条</small></strong></span></div></div>
      </div>
      <Row gutter={[18, 18]}>
        <Col xs={24} sm={12} xl={6}><StatCard title="设备总数" value={stats?.deviceTotal} icon={<ApiOutlined />} accent="#2463eb" description="已接入平台的所有设备" /></Col>
        <Col xs={24} sm={12} xl={6}><StatCard title="在线设备" value={stats?.deviceOnline} icon={<LinkOutlined />} accent="#16a38b" description="当前保持在线的设备" /></Col>
        <Col xs={24} sm={12} xl={6}><StatCard title="离线设备" value={stats?.deviceOffline} icon={<DisconnectOutlined />} accent="#8594ab" description="当前离线的设备" /></Col>
        <Col xs={24} sm={12} xl={6}><Card className="stat-card overview-stat" style={{ '--accent': '#ed5c70' } as CSSProperties}><div className="stat-card-heading"><span>活跃告警</span><span className="stat-icon"><AlertOutlined /></span></div><div className="stat-value">{stats?.alarmActive ?? '—'}<span>条</span></div><div className="stat-description">需要关注的设备告警</div></Card></Col>
      </Row>
      <Row gutter={[18, 18]} style={{ marginTop: 22 }}>
        <Col xs={24} xl={12}>
          <Card className="connection-overview-card" title="设备连接状态" extra={<span className="card-eyebrow">CONNECTIONS</span>}>
            <div className="connection-summary">
              <div className="online-ring" style={{ '--online-rate': `${onlineRate * 3.6}deg` } as CSSProperties}>
                <div className="online-ring-inner"><strong>{stats ? `${onlineRate}%` : '—'}</strong><span>设备在线率</span></div>
              </div>
              <div className="connection-legend">
                <div><i style={{ background: '#2463eb' }} /><span>在线设备</span><strong>{stats?.deviceOnline ?? '—'}</strong></div>
                <div><i style={{ background: '#c6d3e8' }} /><span>离线设备</span><strong>{stats?.deviceOffline ?? '—'}</strong></div>
                <div><i style={{ background: '#e9eef6' }} /><span>其他状态</span><strong>{stats ? otherDevices : '—'}</strong></div>
                <Button type="link" onClick={() => navigate('/devices')}>查看所有设备 <ArrowRightOutlined /></Button>
              </div>
            </div>
          </Card>
        </Col>
        <Col xs={24} xl={12}>
          <div className="scada-promo">
            <div className="scada-promo-copy"><span className="banner-label"><PartitionOutlined /> CLOUD SCADA</span><h2>让现场，跃然屏上。</h2><p>丰富的工业组件，自由拖拽布局。<br />为设备与工艺流程构建专属视图。</p><Button type="primary" onClick={() => navigate('/scada')}>打开云组态 <ArrowRightOutlined /></Button></div>
            <div className="scada-promo-visual" aria-hidden="true">
              <svg viewBox="0 0 252 190" fill="none"><path d="M44 72H105V142H180V76H228" stroke="#cedbfa" strokeWidth="9" strokeLinejoin="round" /><path d="M44 72H105V142H180V76H228" stroke="#2463eb" strokeWidth="2" strokeDasharray="5 5" /><rect x="13" y="26" width="63" height="84" rx="14" fill="white" stroke="#b7cafa" /><rect x="20" y="63" width="49" height="39" rx="8" fill="#dbe7ff" /><path d="M28 39H60M28 46H46" stroke="#7d9fde" strokeWidth="3" strokeLinecap="round" /><rect x="126" y="22" width="92" height="78" rx="13" fill="white" stroke="#b7cafa" /><circle cx="172" cy="61" r="25" stroke="#e8effe" strokeWidth="8" /><path d="M147 61a25 25 0 0 1 48-10" stroke="#2463eb" strokeWidth="8" strokeLinecap="round" /><path d="M172 61l12-13" stroke="#7999d5" strokeWidth="3" strokeLinecap="round" /><circle cx="172" cy="61" r="4" fill="#2463eb" /><rect x="82" y="123" width="45" height="37" rx="10" fill="white" stroke="#b7cafa" /><circle cx="105" cy="142" r="10" fill="#edf3ff" stroke="#2463eb" /><path d="M101 136l9 6-9 6v-12Z" fill="#2463eb" /></svg>
              <span>可视化 · 实时绑定 · 自由编排</span>
            </div>
          </div>
        </Col>
      </Row>
      <Card className="recent-alarms-card" title={<Space><span>最新告警</span><Tag bordered={false} color="blue">最近 6 条</Tag></Space>}
        extra={<Button type="link" onClick={() => navigate('/alarms')}>告警中心 <ArrowRightOutlined /></Button>} styles={{ body: { padding: 0 } }}>
        <Table<AlarmRecord> loading={loading && !stats} dataSource={alarms} rowKey="id" pagination={false} size="middle" scroll={{ x: 640 }}
          locale={{ emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={error && !stats ? '数据暂未加载' : '暂无告警，设备运行状态良好'} /> }}
          columns={[
            { title: '设备 / 属性', key: 'device', render: (_, item) => <div className="alarm-device"><strong>{item.deviceName || `设备 #${item.deviceId}`}</strong><span>{item.propertyKey} = {item.value}{item.operator && item.threshold !== undefined ? ` ${item.operator} ${item.threshold}` : ''}</span></div> },
            { title: '告警等级', dataIndex: 'level', width: 126, render: (level: AlarmRecord['level']) => <Tag bordered={false} color={ALARM_LEVEL_COLOR[level]}>{ALARM_LEVEL_TEXT[level]}</Tag> },
            { title: '处理状态', dataIndex: 'status', width: 126, render: (status: AlarmRecord['status']) => <span className={`alarm-status ${status === 'ACTIVE' ? 'active' : ''}`}><i />{status === 'ACTIVE' ? '待处理' : '已处理'}</span> },
            { title: '发生时间', dataIndex: 'createdAt', width: 180, render: (time: number) => <span className="alarm-time">{fmtTime(time)}</span> },
          ]} />
      </Card>
    </div>
  )
}
