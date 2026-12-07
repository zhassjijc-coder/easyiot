import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { Link, Navigate, Route, Routes, useLocation, useParams, useSearchParams } from 'react-router-dom'
import { savedServer, useApi, useResource } from './api'
import { formatValue } from './format'
import { startVideo } from '../../front/src/video/player'

interface Page<T> { records: T[]; total: number }
interface Device { id: number; name: string; sn: string; status: string; product?: { name: string; properties?: { propertyKey: string; name: string; unit?: string }[] } }
interface Binding { id: number; name: string; deviceId: number; deviceName: string; enabled: boolean }
interface Alarm { id: number; deviceId: number; deviceName: string; ruleName: string; propertyKey: string; value: unknown; level: string; status: string; createdAt: number }
const stateName = (status: string) => ({ ONLINE: '在线', OFFLINE: '离线', DISABLED: '已禁用' }[status] || status)
const time = (value?: number) => value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—'
function Icon({ name }: { name: string }) {
  const paths: Record<string, ReactNode> = {
    home: <><path d="m3 11 9-8 9 8"/><path d="M5 10v11h5v-7h4v7h5V10"/></>,
    devices: <><rect x="5" y="5" width="14" height="14" rx="3"/><path d="M9 1v4m6-4v4M9 19v4m6-4v4M1 9h4m-4 6h4m14-6h4m-4 6h4"/></>,
    alarms: <><path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9"/><path d="M9 21h6"/></>,
    videos: <><rect x="2" y="5" width="14" height="14" rx="3"/><path d="m16 10 6-4v12l-6-4"/></>,
    user: <><circle cx="12" cy="7" r="4"/><path d="M4 22v-3a8 8 0 0 1 16 0v3"/></>,
  }
  return <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">{paths[name] || paths.devices}</svg>
}
function Feedback({ loading, error, reload, empty }: { loading: boolean; error?: string; reload: () => void; empty?: boolean }) {
  return error ? <div className="notice" role="alert"><strong>暂时无法获取数据</strong><p>{error}</p><button onClick={reload}>重试</button></div>
    : loading ? <div className="empty" role="status">正在读取数据…</div> : empty ? <div className="empty">暂无数据</div> : null
}
function Pager({ page, total, size, setPage }: { page: number; total: number; size: number; setPage: (value: number) => void }) {
  if (total <= size && page === 1) return null
  return <div className="pager"><button disabled={page <= 1} onClick={() => setPage(page - 1)}>上一页</button><span>{page} / {Math.max(1, Math.ceil(total / size))}</span><button disabled={page * size >= total} onClick={() => setPage(page + 1)}>下一页</button></div>
}
function Login() {
  const { login } = useApi()
  const [server, setServer] = useState(savedServer), [username, setUsername] = useState(''), [password, setPassword] = useState('')
  const [error, setError] = useState(''), [busy, setBusy] = useState(false)
  const submit = async (event: FormEvent) => {
    event.preventDefault(); setBusy(true); setError('')
    try { await login(server, username.trim(), password); setPassword('') } catch (e) { setError(e instanceof Error ? e.message : '连接失败') } finally { setBusy(false) }
  }
  return <div className="login"><div className="logo"><Icon name="devices" /></div><span className="eyebrow">CONNECTED, EVERYWHERE</span><h1>掌握每一处现场</h1><p className="muted">EasyIoT 移动工作台</p><form onSubmit={submit}>
    <label>服务器地址<input aria-label="服务器地址" type="url" placeholder="网页可留空；Android 填写 https://服务器" value={server} onChange={e => setServer(e.target.value)} disabled={busy}/></label>
    <label>账号<input aria-label="账号" autoComplete="username" required maxLength={64} value={username} onChange={e => setUsername(e.target.value)} disabled={busy}/></label>
    <label>密码<input aria-label="密码" autoComplete="current-password" type="password" required value={password} onChange={e => setPassword(e.target.value)} disabled={busy}/></label>
    {error && <p role="alert" className="error">{error}</p>}<button className="primary" disabled={busy}>{busy ? '正在连接…' : '登录工作台'}</button>
  </form><p className="footnote">使用平台账号登录 · 密码不会保存在设备中</p></div>
}
function Home({ video }: { video: boolean }) {
  const { session } = useApi()
  const data = useResource<{ deviceTotal: number; deviceOnline: number; alarmActive: number; productCount: number }>('/stats/overview', 10000)
  return <><section className="hero"><span className="eyebrow">YOUR CONNECTED WORLD</span><h1>你好，{session?.user.username}</h1><p>现场动态，尽在掌握。</p><div className="hero-orbit"><Icon name="devices" /></div></section>
    <div className="section-title"><h2>运行概况</h2><button className="text-button" onClick={data.reload}>刷新</button></div><Feedback {...data}/>
    {data.data && <div className="metrics">{[['设备总数', data.data.deviceTotal, 'devices'], ['在线设备', data.data.deviceOnline, 'devices'], ['活动告警', data.data.alarmActive, 'alarms'], ['产品类型', data.data.productCount, 'home']].map(([label, value, icon]) => <div className="metric" key={label}><Icon name={String(icon)}/><span>{label}</span><strong>{value}</strong></div>)}</div>}
    <p className="updated">更新于 {time(data.updated)} · 每 10 秒刷新</p>
    <h2>快捷巡检</h2><Link className="quick-link" to="/devices"><span className="tile-icon"><Icon name="devices"/></span><div><strong>设备中心</strong><p>状态、点位与实时数据</p></div><span>›</span></Link>
    {video && <Link className="quick-link" to="/videos"><span className="tile-icon"><Icon name="videos"/></span><div><strong>视频巡检</strong><p>查看设备关联的现场画面</p></div><span>›</span></Link>}
  </>
}
function Devices() {
  const [search, setSearch] = useState(''), [keyword, setKeyword] = useState(''), [page, setPage] = useState(1)
  const data = useResource<Page<Device>>(`/devices?page=${page}&size=12&keyword=${encodeURIComponent(keyword)}`, 10000)
  return <><h1>设备中心</h1><p className="muted">{data.data?.total ?? '—'} 台设备 · 轻触查看详情</p><form className="search" onSubmit={e => { e.preventDefault(); setPage(1); setKeyword(search.trim()) }}><input aria-label="搜索设备" placeholder="搜索设备名称或 SN" value={search} onChange={e => setSearch(e.target.value)}/><button>搜索</button></form><Feedback {...data} empty={!data.data?.records.length}/>
    {data.data?.records.map(d => <Link className="device-card" to={`/devices/${d.id}`} key={d.id}><span className="tile-icon"><Icon name="devices"/></span><div className="grow"><strong>{d.name}</strong><p>{d.product?.name || 'IoT 设备'}<small>{d.sn}</small></p></div><span className={`status ${d.status.toLowerCase()}`}>{stateName(d.status)}</span></Link>)}<Pager page={page} total={data.data?.total || 0} size={12} setPage={setPage}/>
  </>
}
function Detail({ video }: { video: boolean }) {
  const { id } = useParams()
  const device = useResource<Device>(`/devices/${id}`)
  const data = useResource<{ status: string; values: Record<string, unknown> }>(`/devices/${id}/realtime`, 5000)
  return <><Link className="back" to="/devices">‹ 设备中心</Link><h1>{device.data?.name || '设备详情'}</h1><p className="muted">{device.data?.sn}</p><Feedback {...device}/><Feedback {...data}/>
    {data.data && <><div className="section-title"><h2>实时点位</h2><span className={`status ${data.data.status.toLowerCase()}`}>{stateName(data.data.status)}</span></div><div className="values">{Object.entries(data.data.values || {}).map(([key, value]) => { const prop = device.data?.product?.properties?.find(p => p.propertyKey === key); return <div className="value" key={key}><span>{prop?.name || key}</span><strong>{formatValue(value)}<small>{prop?.unit}</small></strong></div> })}</div>{!Object.keys(data.data.values || {}).length && <div className="empty">尚未收到遥测数据</div>}<p className="updated">更新于 {time(data.updated)} · 每 5 秒刷新</p></>}
    <div className="actions"><Link className="button" to={`/alarms?deviceId=${id}`}>查看告警</Link>{video && <Link className="button primary" to={`/videos?deviceId=${id}`}>查看关联视频</Link>}</div>
  </>
}
function Alarms() {
  const { api } = useApi(), [params] = useSearchParams()
  const [status, setStatus] = useState('ACTIVE'), [page, setPage] = useState(1), [pending, setPending] = useState<number | null>(null), [error, setError] = useState('')
  const deviceId = Number(params.get('deviceId')) || undefined
  const data = useResource<Page<Alarm>>(`/alarms?page=${page}&size=12&status=${status}${deviceId ? `&deviceId=${deviceId}` : ''}`, 10000)
  const handle = async (id: number) => { setPending(id); setError(''); try { await api.request(`/alarms/${id}/handle`, { method: 'PUT' }); data.reload() } catch (e) { setError(e instanceof Error ? e.message : '处理失败') } finally { setPending(null) } }
  return <><h1>告警中心</h1><p className="muted">{deviceId ? '当前设备的告警记录' : '及时关注设备异常'}</p><div className="segments">{[['ACTIVE', '待处理'], ['HANDLED', '已处理']].map(([value, label]) => <button key={value} className={status === value ? 'selected' : ''} onClick={() => { setStatus(value); setPage(1) }}>{label}</button>)}</div>{error && <p role="alert" className="error">{error}</p>}<Feedback {...data} empty={!data.data?.records.length}/>
    {data.data?.records.map(a => <article className="alarm-card" key={a.id}><div className="section-title"><strong>{a.ruleName || a.propertyKey}</strong><span className="severity">{{ CRITICAL: '严重', WARN: '警告', INFO: '提示' }[a.level] || a.level}</span></div><Link to={`/devices/${a.deviceId}`}>{a.deviceName || `设备 #${a.deviceId}`}</Link><p>{a.propertyKey}：{formatValue(a.value)}</p><div className="section-title"><time>{time(a.createdAt)}</time>{a.status === 'ACTIVE' && <button disabled={pending !== null} onClick={() => void handle(a.id)}>{pending === a.id ? '处理中…' : '标记已处理'}</button>}</div></article>)}<Pager page={page} total={data.data?.total || 0} size={12} setPage={setPage}/>
  </>
}
function Player({ binding }: { binding: Binding }) {
  const { api } = useApi(), ref = useRef<HTMLVideoElement>(null)
  const [attempt, setAttempt] = useState(0), [state, setState] = useState('idle'), [error, setError] = useState('')
  useEffect(() => {
    if (!attempt || !binding.enabled || !ref.current) { setState('idle'); setError(''); if (!binding.enabled) setAttempt(0); return }
    if (!window.isSecureContext || !window.RTCPeerConnection) { setState('error'); setError('请使用 HTTPS 或 localhost 播放视频'); return }
    let active = true
    const close = startVideo(ref.current, (sdp, signal) => api.request(`/video/bindings/${binding.id}/offer`, { method: 'POST', data: { sdp }, signal, timeout: 55000 }), (next, reason) => { if (active) { setState(next); setError(reason || '') } })
    const hidden = () => { if (document.hidden) setAttempt(0) }
    document.addEventListener('visibilitychange', hidden)
    return () => { active = false; close(); document.removeEventListener('visibilitychange', hidden) }
  }, [api, binding.id, binding.enabled, attempt])
  return <div className="player"><video ref={ref} muted autoPlay playsInline controls={state === 'playing'} aria-label={binding.name}/>{state !== 'playing' && <div className="player-placeholder"><Icon name="videos"/><strong>{!binding.enabled ? '关联已禁用' : state === 'connecting' ? '正在连接…' : '实时监控'}</strong>{error && <p role="alert">{error}</p>}{binding.enabled && state !== 'connecting' && <button className="primary" onClick={() => setAttempt(n => n + 1)}>{state === 'error' ? '重新连接' : '播放视频'}</button>}</div>}{['playing', 'connecting'].includes(state) && <button className="stop" onClick={() => { setError(''); setAttempt(0) }}>停止观看</button>}</div>
}
function Videos() {
  const [params] = useSearchParams(), [page, setPage] = useState(1)
  const id = Number(params.get('deviceId')) || undefined
  const data = useResource<Page<Binding>>(`/video/bindings?page=${page}&size=6${id ? `&deviceId=${id}` : ''}`)
  return <><h1>视频巡检</h1><p className="muted">{id ? '当前设备关联的监控点' : '连接现场，随时查看'} · 按需播放</p><button className="text-button" onClick={data.reload}>刷新监控点</button><Feedback {...data} empty={!data.data?.records.length}/>{data.data?.records.map(b => <article className="monitor-card" key={b.id}><div className="section-title"><strong>{b.name}</strong><span className="status">{b.enabled ? '可观看' : '已禁用'}</span></div><Player binding={b}/><Link to={`/devices/${b.deviceId}`}>{b.deviceName || `设备 #${b.deviceId}`} ›</Link></article>)}<Pager page={page} total={data.data?.total || 0} size={6} setPage={setPage}/><p className="footnote">在电脑端维护视频关联；进入后台将停止当前观看。</p></>
}
function Account() {
  const { session, logout } = useApi()
  return <><h1>我的工作台</h1><div className="account-card"><span className="avatar"><Icon name="user"/></span><h2>{session?.user.username}</h2><p>{session?.user.role === 'ADMIN' ? '管理员' : '普通用户'}</p></div><article className="info-card"><h3>当前服务器</h3><p className="server-address">{session?.server || location.origin}</p><p className="muted">更换服务器请退出后重新填写地址。</p></article><article className="info-card"><h3>EasyIoT Mobile 1.0</h3><p className="muted">设备巡检 · 告警处理 · 视频监控<br/>会话结束后重新登录，业务数据不离线缓存。</p></article><button className="logout" onClick={logout}>退出登录</button></>
}
export default function App() {
  const { session } = useApi(), location = useLocation()
  const features = useResource<{ video: boolean }>(session ? '/features' : null)
  const [online, setOnline] = useState(navigator.onLine)
  useEffect(() => { const update = () => setOnline(navigator.onLine); window.addEventListener('online', update); window.addEventListener('offline', update); return () => { window.removeEventListener('online', update); window.removeEventListener('offline', update) } }, [])
  useEffect(() => { window.scrollTo(0, 0) }, [location.pathname])
  if (!session) return <Login/>
  const video = features.data?.video === true
  return <div className="shell"><header className="topbar"><Link to="/" className="brand">Easy<span>IoT</span><small>MOBILE</small></Link><Link to="/account" className="user-badge">{session.user.username.slice(0, 1).toUpperCase()}</Link></header>
    <main key={session.token}>{!online && <div className="notice" role="alert">网络已断开，显示的数据可能不是最新状态。</div>}{features.error && <Feedback {...features}/>}<Routes>
      <Route path="/" element={<Home video={video}/>}/><Route path="/devices" element={<Devices/>}/><Route path="/devices/:id" element={<Detail key={location.pathname} video={video}/>}/><Route path="/alarms" element={<Alarms key={location.search}/>}/><Route path="/videos" element={features.loading ? <div className="empty">正在读取模块配置…</div> : video ? <Videos key={location.search}/> : <div className="empty">视频模块未启用</div>}/><Route path="/account" element={<Account/>}/><Route path="*" element={<Navigate to="/" replace/>}/>
    </Routes></main><nav className="bottom-nav" aria-label="移动端导航">{[['/', 'home', '概览'], ['/devices', 'devices', '设备'], ['/alarms', 'alarms', '告警'], ...(video ? [['/videos', 'videos', '视频']] : []), ['/account', 'user', '我的']].map(([path, icon, title]) => <Link key={path} to={path} className={(path === '/' ? location.pathname === '/' : location.pathname.startsWith(path)) ? 'active' : ''}><Icon name={icon}/><span>{title}</span></Link>)}</nav>
  </div>
}
