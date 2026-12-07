import { useRef, useState } from 'react'
import { Button, Form, Input, Typography } from 'antd'
import { ArrowRightOutlined, CloudOutlined, ClusterOutlined, LockOutlined, SafetyCertificateOutlined, ThunderboltFilled, UserOutlined } from '@ant-design/icons'
import { useNavigate } from 'react-router-dom'
import { authApi } from '@/api'
import { useAuth } from '@/store/auth'

interface LoginForm { username: string; password: string }

export default function Login() {
  const navigate = useNavigate()
  const setAuth = useAuth((s) => s.setAuth)
  const [loading, setLoading] = useState(false)
  const inFlight = useRef(false)

  const onFinish = async (values: LoginForm) => {
    if (inFlight.current) return
    inFlight.current = true
    setLoading(true)
    try {
      const result = await authApi.login(values)
      setAuth(result.token, result.user)
      navigate('/', { replace: true })
    } catch { /* The HTTP interceptor displays login errors; keep the form available to retry. */ }
    finally { inFlight.current = false; setLoading(false) }
  }

  return (
    <div className="login-page">
      <section className="login-story">
        <div className="login-brand"><span className="brand-mark"><ThunderboltFilled /></span><strong>EasyIoT</strong></div>
        <div className="login-story-content">
          <span className="login-eyebrow">DEVICE TO CLOUD</span>
          <h1>连接设备。<br />感知未来。</h1>
          <p>让设备、数据与业务在云端相遇。<br />从实时监测到可视化组态，掌握每一次变化。</p>
          <div className="login-network" aria-hidden="true">
            <div className="network-orbit network-orbit-one" /><div className="network-orbit network-orbit-two" />
            <div className="network-core"><CloudOutlined /><span>EasyIoT Cloud</span></div>
            <div className="network-node node-device"><ThunderboltFilled /><span>智能设备</span></div>
            <div className="network-node node-gateway"><ClusterOutlined /><span>边缘网关</span></div>
            <div className="network-node node-data"><span className="network-bars"><i /><i /><i /><i /></span><span>实时数据</span></div>
            <span className="network-point point-one" /><span className="network-point point-two" /><span className="network-point point-three" />
          </div>
        </div>
        <div className="login-story-footer"><span>MQTT / MODBUS TCP</span><span>轻量连接，无限可能</span></div>
      </section>
      <section className="login-form-section">
        <div className="login-form-card">
          <span className="login-form-eyebrow">欢迎回来</span>
          <Typography.Title level={2}>登录工作空间</Typography.Title>
          <Typography.Paragraph type="secondary" className="login-description">连接你的设备，开启更直观的物联管理。</Typography.Paragraph>
          <Form<LoginForm> disabled={loading} layout="vertical" size="large" onFinish={onFinish} initialValues={{ username: '', password: '' }}>
            <Form.Item label="用户名" name="username" rules={[{ required: true, message: '请输入用户名' }]}>
              <Input prefix={<UserOutlined />} placeholder="请输入用户名" autoComplete="username" />
            </Form.Item>
            <Form.Item label="密码" name="password" rules={[{ required: true, message: '请输入密码' }]}>
              <Input.Password prefix={<LockOutlined />} placeholder="请输入密码" autoComplete="current-password" />
            </Form.Item>
            <Form.Item style={{ marginTop: 32, marginBottom: 22 }}>
              <Button type="primary" htmlType="submit" block loading={loading} className="login-submit">
                进入平台 <ArrowRightOutlined />
              </Button>
            </Form.Item>
          </Form>
          <div className="login-demo-accounts"><span>默认体验账号</span><div><strong>管理员</strong> admin / admin123</div><div><strong>普通用户</strong> user / user123</div></div>
          <div className="login-security"><SafetyCertificateOutlined /> 统一身份认证 · 安全连接工作空间</div>
        </div>
        <div className="login-form-footer">EasyIoT · 轻量级物联网云平台</div>
      </section>
    </div>
  )
}
