import { Suspense, useEffect, useState } from 'react'
import { Avatar, Badge, Breadcrumb, Button, Dropdown, Layout, Menu, Space, Spin } from 'antd'
import {
  AlertOutlined, AppstoreOutlined, ApiOutlined, ClusterOutlined, DashboardOutlined,
  DownOutlined, HomeOutlined, LogoutOutlined, MenuFoldOutlined, MenuUnfoldOutlined,
  PartitionOutlined, TeamOutlined, ThunderboltFilled, UserOutlined, VideoCameraOutlined,
} from '@ant-design/icons'
import { Outlet, useLocation, useNavigate } from 'react-router-dom'
import { useAuth } from '@/store/auth'
import { useRealtime } from '@/store/realtime'
import { realtime } from '@/websocket/realtime'
import { useFeatures } from '@/store/features'

const { Header, Sider, Content } = Layout
const NAV_ITEMS = [
  { key: '/', icon: <HomeOutlined />, label: '平台概览' },
  { key: '/products', icon: <AppstoreOutlined />, label: '产品管理' },
  { key: '/gateways', icon: <ClusterOutlined />, label: '网关管理' },
  { key: '/devices', icon: <ApiOutlined />, label: '设备管理' },
  { key: '/alarms', icon: <AlertOutlined />, label: '告警中心' },
  { key: '/dashboard', icon: <DashboardOutlined />, label: '数据看板' },
  { key: '/scada', icon: <PartitionOutlined />, label: '云组态' },
  { key: '/videos', icon: <VideoCameraOutlined />, label: '视频监控' },
  { key: '/users', icon: <TeamOutlined />, label: '用户管理' },
]

function selectedKey(pathname: string): string {
  return NAV_ITEMS.find((item) => item.key !== '/' && pathname.startsWith(item.key))?.key || '/'
}

export default function MainLayout() {
  const navigate = useNavigate()
  const location = useLocation()
  const token = useAuth((s) => s.token)
  const user = useAuth((s) => s.user)
  const logout = useAuth((s) => s.logout)
  const connected = useRealtime((s) => s.connected)
  const [collapsed, setCollapsed] = useState(false)
  const { video } = useFeatures()
  const currentKey = selectedKey(location.pathname)
  const currentTitle = NAV_ITEMS.find((item) => item.key === currentKey)?.label || '平台概览'
  const detailPage = location.pathname !== currentKey && currentKey !== '/'

  useEffect(() => {
    if (token) realtime.connect(token)
    return () => realtime.disconnect()
  }, [token])

  const userMenu = {
    items: [
      { key: 'role', label: `角色：${user?.role === 'ADMIN' ? '管理员' : '普通用户'}`, disabled: true },
      { type: 'divider' as const },
      { key: 'logout', icon: <LogoutOutlined />, label: '退出登录', danger: true },
    ],
    onClick: ({ key }: { key: string }) => {
      if (key === 'logout') {
        logout()
        navigate('/login', { replace: true })
      }
    },
  }

  return (
    <Layout className="app-layout">
      <Sider className="app-sidebar" width={224} collapsedWidth={76} theme="light" collapsed={collapsed}
        breakpoint="lg" onBreakpoint={setCollapsed}>
        <button className={`brand ${collapsed ? 'brand-collapsed' : ''}`} onClick={() => navigate('/')} aria-label="EasyIoT 平台概览">
          <span className="brand-mark"><ThunderboltFilled /></span>
          {!collapsed && <span className="brand-wordmark">EasyIoT<span>物联网云平台</span></span>}
        </button>
        {!collapsed && <div className="sidebar-section-label">WORKSPACE / 工作空间</div>}
        <Menu className="app-menu" theme="light" mode="inline" selectedKeys={[currentKey]}
          items={NAV_ITEMS.filter(item => (item.key !== '/videos' || video) && (item.key !== '/users' || user?.role === 'ADMIN'))}
          onClick={({ key }) => navigate(key)} />
        {!collapsed && <div className="sidebar-footer">
          <span className="sidebar-footer-icon"><PartitionOutlined /></span>
          <div><strong>Device to Cloud</strong><span>连接 · 洞察 · 控制</span></div>
        </div>}
      </Sider>
      <Layout className="app-main">
        <Header className="app-header">
          <div className="header-location">
            <Button type="text" className="sidebar-toggle" icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
              onClick={() => setCollapsed(!collapsed)} aria-label={collapsed ? '展开导航' : '收起导航'} />
            <div>
              <div className="header-page-title">{currentTitle}</div>
              <Breadcrumb className="header-breadcrumb" items={[
                { title: '工作空间' },
                { title: detailPage ? <span onClick={() => navigate(currentKey)} style={{ cursor: 'pointer' }}>{currentTitle}</span> : currentTitle },
                ...(detailPage ? [{ title: '详情' }] : []),
              ]} />
            </div>
          </div>
          <Space size={22}>
            <div className={`connection-badge ${connected ? 'is-connected' : ''}`}>
              <Badge status={connected ? 'success' : 'warning'} />
              <span>实时通道{connected ? '已连接' : '未连接'}</span>
            </div>
            <Dropdown menu={userMenu} placement="bottomRight">
              <button className="user-trigger">
                <Avatar size={34} icon={<UserOutlined />} style={{ backgroundColor: '#edf3ff', color: '#2463eb' }} />
                <span className="user-name">{user?.realName || user?.username || '-'}<small>{user?.role === 'ADMIN' ? '管理员' : '普通用户'}</small></span>
                <DownOutlined className="user-chevron" />
              </button>
            </Dropdown>
          </Space>
        </Header>
        <Content className="app-content">
          <Suspense fallback={<div className="page-loading"><Spin size="large" /></div>}>
            <Outlet />
          </Suspense>
        </Content>
      </Layout>
    </Layout>
  )
}
