import { lazy, Suspense, useEffect } from 'react'
import { Result, Spin } from 'antd'
import { createBrowserRouter, createRoutesFromElements, Navigate, Outlet, Route, RouterProvider, useParams } from 'react-router-dom'
import MainLayout from '@/layouts/MainLayout'
import Login from '@/pages/Login'
import { useAuth } from '@/store/auth'
import { FeatureProvider } from '@/store/features'
import { realtime } from '@/websocket/realtime'

const Home = lazy(() => import('@/pages/Home'))
const Products = lazy(() => import('@/pages/Products'))
const Gateways = lazy(() => import('@/pages/Gateways'))
const Devices = lazy(() => import('@/pages/Devices'))
const DeviceDetail = lazy(() => import('@/pages/DeviceDetail'))
const Alarms = lazy(() => import('@/pages/Alarms'))
const Dashboard = lazy(() => import('@/pages/Dashboard'))
const CloudConfiguration = lazy(() => import('@/pages/CloudConfiguration'))
const Videos = lazy(() => import('@/pages/Videos'))
const VisualizationList = lazy(() => import('@/pages/VisualizationList'))
const Users = lazy(() => import('@/pages/Users'))

/** 路由守卫:未登录跳转 /login */
function RequireAuth() {
  const token = useAuth((s) => s.token)
  if (!token) return <Navigate to="/login" replace />
  return <Outlet />
}

function RequireAdmin() {
  const role = useAuth(state => state.user?.role)
  return role === 'ADMIN' ? <Outlet /> : <Result status="403" title="仅管理员可访问用户管理" />
}

function Visualization({ kind, preview = false }: { kind: 'dashboard' | 'scada'; preview?: boolean }) {
  const id = Number(useParams().id)
  if (!Number.isSafeInteger(id) || id < 1) return <Navigate to={`/${kind}`} replace />
  const Page = kind === 'dashboard' ? Dashboard : CloudConfiguration
  return <Page key={`${kind}-${id}-${preview}`} id={id} preview={preview} />
}

function PreviewLayout() {
  const token = useAuth(state => state.token)
  useEffect(() => {
    if (token) realtime.connect(token)
    return () => realtime.disconnect()
  }, [token])
  return <main className="visualization-preview">
    <Suspense fallback={<div className="page-loading"><Spin size="large" /></div>}><Outlet /></Suspense>
  </main>
}

const router = createBrowserRouter(createRoutesFromElements(
    <>
      <Route path="/login" element={<Login />} />
      <Route element={<RequireAuth />}>
        <Route element={<PreviewLayout />}>
          <Route path="/dashboard/:id/preview" element={<Visualization kind="dashboard" preview />} />
          <Route path="/scada/:id/preview" element={<Visualization kind="scada" preview />} />
        </Route>
        <Route element={<FeatureProvider><MainLayout /></FeatureProvider>}>
          <Route path="/" element={<Home />} />
          <Route path="/products" element={<Products />} />
          <Route path="/gateways" element={<Gateways />} />
          <Route path="/devices" element={<Devices />} />
          <Route path="/devices/:id" element={<DeviceDetail />} />
          <Route path="/alarms" element={<Alarms />} />
          <Route path="/dashboard" element={<VisualizationList key="dashboard" kind="dashboard" />} />
          <Route path="/dashboard/:id/edit" element={<Visualization kind="dashboard" />} />
          <Route path="/scada" element={<VisualizationList key="scada" kind="scada" />} />
          <Route path="/scada/:id/edit" element={<Visualization kind="scada" />} />
          <Route element={<RequireAdmin />}><Route path="/users" element={<Users />} /></Route>
          <Route path="/videos" element={<Videos />} />
        </Route>
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </>,
))

export default function App() {
  return <RouterProvider router={router} />
}
