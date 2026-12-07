import { memo, useEffect, useId, useMemo, useState, type CSSProperties, type ReactNode } from 'react'
import { Popconfirm, message } from 'antd'
import { alarmApi, deviceApi } from '@/api'
import { useRealtime } from '@/store/realtime'
import { realtime } from '@/websocket/realtime'
import type { AlarmRecord, TelemetryPoint, TelemetryValue } from '@/types'
import type { SceneComponent } from './types'
import { mergeSeriesPoints, numericTelemetryValue } from '@/utils/data'
import './components.css'

interface RendererProps { component: SceneComponent; preview?: boolean; demo?: boolean }
const chartTypes = new Set(['line', 'bar', 'area'])
const MAX_POINTS = 50
const clamp = (v: number, min = 0, max = 1) => Math.max(min, Math.min(max, v))

function useReading(component: SceneComponent, demo: boolean) {
  const bound = !!component.deviceId && !!component.propertyKey
  const live = useRealtime((state) => component.deviceId ? state.telemetry[component.deviceId]?.[component.propertyKey || ''] : undefined)
  const value = bound ? live : demo ? component.demoValue ?? 68 : undefined
  const present = value !== undefined && value !== null && !(typeof value === 'number' && !Number.isFinite(value))
  const number = typeof value === 'boolean' ? Number(value) : numericTelemetryValue(value)
  const min = Number.isFinite(component.min) ? component.min! : 0
  const max = Number.isFinite(component.max) && component.max! > min ? component.max! : min + 100
  const ratio = number === undefined ? 0 : clamp((number - min) / (max - min))
  const active = number !== undefined ? number > 0 : undefined
  const formatted = !present ? '—' : number !== undefined ? number.toFixed(clamp(component.precision ?? 1, 0, 6)) : String(value)
  const source = bound ? present ? component.propertyKey! : '等待设备数据' : demo ? '演示数据' : '请绑定设备与属性'
  return { bound, present, value, number, min, max, ratio, active, formatted, source }
}
type Reading = ReturnType<typeof useReading>

function Frame({ component, children, className = '', meta }: { component: SceneComponent; children: ReactNode; className?: string; meta?: string }) {
  return <div className={`scene-widget ${className}`} style={{ '--scada-accent': component.color || '#2563eb' } as CSSProperties}>
    <div className="scene-widget-heading"><span title={component.title}>{component.title}</span>{meta && <span className="scene-widget-meta">{meta}</span>}</div>
    <div className="scene-widget-content">{children}</div>
  </div>
}

function EmptyData({ text = '等待设备数据' }: { text?: string }) {
  return <div className="scene-empty"><svg viewBox="0 0 48 40" aria-hidden="true"><path d="M9 28V15l15-8 15 8v13l-15 8Z"/><path d="m9 15 15 8 15-8M24 23v13"/><path d="m18 13 12 6"/></svg><span>{text}</span></div>
}

function Source({ reading }: { reading: Reading }) {
  return <div className="scene-source"><i className={reading.present ? 'has-data' : ''}/>{reading.source}</div>
}

function Value({ reading, unit }: { reading: Reading; unit?: string }) {
  return <div className="scene-value">{reading.formatted}{unit && <small>{unit}</small>}</div>
}

function Gauge({ component, reading, ring = false }: { component: SceneComponent; reading: Reading; ring?: boolean }) {
  const radius = 68, circumference = Math.PI * 2 * radius, length = circumference * (ring ? 1 : 0.75)
  return <div className={`scene-gauge ${ring ? 'is-ring' : ''}`}>
    <svg viewBox={ring ? '0 0 190 190' : '0 0 190 166'} role="img" aria-label={`${component.title}: ${reading.formatted} ${component.unit || ''}`}>
      {!ring && Array.from({ length: 13 }, (_, i) => <line key={i} x1="95" y1="14" x2="95" y2={i % 3 === 0 ? 21 : 18} transform={`rotate(${135 + i * 22.5} 95 95)`} stroke="#b9cde8" strokeWidth={i % 3 === 0 ? 2 : 1}/>)}
      <circle cx="95" cy="95" r={radius} fill="none" stroke="#eaf0f9" strokeWidth={ring ? 12 : 11} strokeDasharray={`${length} ${circumference}`} transform={`rotate(${ring ? -90 : 135} 95 95)`}/>
      <circle cx="95" cy="95" r={radius} fill="none" stroke="var(--scada-accent)" strokeWidth={ring ? 12 : 11} strokeLinecap="round" strokeDasharray={`${reading.ratio * length} ${circumference}`} transform={`rotate(${ring ? -90 : 135} 95 95)`} className="scene-gauge-progress"/>
      <text x="95" y="100" textAnchor="middle" className="scene-svg-number">{reading.formatted}</text>
      <text x="95" y="121" textAnchor="middle" className="scene-svg-label">{component.unit || (ring ? '完成进度' : '实时测量')}</text>
      {!ring && <><text x="27" y="157" className="scene-svg-label">{reading.min}</text><text x="164" y="157" textAnchor="end" className="scene-svg-label">{reading.max}</text></>}
    </svg><Source reading={reading}/>
  </div>
}

function Thermometer({ component, reading }: { component: SceneComponent; reading: Reading }) {
  const uid = useId().replace(/:/g, '')
  return <div className="scene-vertical-meter"><svg viewBox="0 0 150 200" role="img" aria-label={`${component.title}: ${reading.formatted}`}>
    <defs><linearGradient id={`${uid}-heat`} x1="0" y1="1" x2="0" y2="0"><stop stopColor="var(--scada-accent)"/><stop offset="1" stopColor="#76b8ff"/></linearGradient></defs>
    <rect x="49" y="9" width="28" height="139" rx="14" fill="#f4f8ff" stroke="#c4d6ee" strokeWidth="2"/>
    <circle cx="63" cy="156" r="25" fill="#f4f8ff" stroke="#c4d6ee" strokeWidth="2"/>
    <rect x="58" y="21" width="10" height="135" rx="5" fill="#e3ecf9"/>
    {reading.present && <><rect x="58" y={143 - reading.ratio * 116} width="10" height={13 + reading.ratio * 116} rx="5" fill={`url(#${uid}-heat)`} className="scene-liquid"/><circle cx="63" cy="156" r="17" fill="var(--scada-accent)"/><circle cx="58" cy="151" r="5" fill="white" opacity=".2"/></>}
    {Array.from({ length: 9 }, (_, i) => <g key={i}><line x1="84" y1={27 + i * 14} x2={i % 2 ? 90 : 97} y2={27 + i * 14} stroke="#a7bdd9"/>{i % 2 === 0 && <text x="103" y={31 + i * 14} className="scene-svg-label">{Math.round(reading.max - (reading.max - reading.min) * i / 8)}</text>}</g>)}
  </svg><Value reading={reading} unit={component.unit || '°C'}/><Source reading={reading}/></div>
}

function Level({ component, reading }: { component: SceneComponent; reading: Reading }) {
  const uid = useId().replace(/:/g, ''), top = 148 - reading.ratio * 110
  return <div className="scene-vertical-meter"><svg viewBox="0 0 190 195" role="img" aria-label={`${component.title}: ${reading.formatted}`}>
    <defs><linearGradient id={`${uid}-tank`}><stop stopColor="#f3f8ff"/><stop offset=".5" stopColor="#fff"/><stop offset="1" stopColor="#e4eefb"/></linearGradient><linearGradient id={`${uid}-water`} x1="0" y1="0" x2="0" y2="1"><stop stopColor="#74b7fd" stopOpacity=".7"/><stop offset="1" stopColor="var(--scada-accent)" stopOpacity=".85"/></linearGradient><clipPath id={`${uid}-clip`}><path d="M42 35c0-11 96-11 96 0v115c0 19-96 19-96 0Z"/></clipPath></defs>
    <path d="M42 35c0-11 96-11 96 0v115c0 19-96 19-96 0Z" fill={`url(#${uid}-tank)`} stroke="#bed1ec" strokeWidth="2"/>
    <g clipPath={`url(#${uid}-clip)`}>{reading.present && <><rect x="42" y={top} width="96" height={170 - top} fill={`url(#${uid}-water)`} className="scene-liquid"/><path d={`M30 ${top}q16-6 32 0t32 0t32 0t32 0v12H30Z`} fill="var(--scada-accent)" opacity=".3" className="scene-wave"/><ellipse cx="90" cy={top} rx="48" ry="8" fill="#a9d4ff" opacity=".55"/></>}<path d="M53 44v103" stroke="white" strokeWidth="6" opacity=".6"/></g>
    <ellipse cx="90" cy="35" rx="48" ry="11" fill="#f1f7ff" stroke="#bed1ec" strokeWidth="2"/><ellipse cx="90" cy="35" rx="36" ry="5" fill="#e0ebf9"/>
    <path d="M54 166v12h14v-10m44-2v12h14v-12" fill="#c6d8ee"/><path d="M138 136h17v14h-17" fill="#d9e6f6" stroke="#acc3df"/>
    {[0, 25, 50, 75, 100].map(v => <g key={v}><line x1="145" y1={148 - v * 1.1} x2="151" y2={148 - v * 1.1} stroke="#b9cce4"/><text x="156" y={152 - v * 1.1} className="scene-svg-label">{v}%</text></g>)}
  </svg><Value reading={reading} unit={component.unit || '%'}/><Source reading={reading}/></div>
}

function smoothPath(points: { x: number; y: number }[]) {
  if (!points.length) return ''
  return points.slice(1).reduce((path, point, i) => {
    const previous = points[i], mid = (previous.x + point.x) / 2
    return `${path} C ${mid} ${previous.y}, ${mid} ${point.y}, ${point.x} ${point.y}`
  }, `M ${points[0].x} ${points[0].y}`)
}

function TrendChart({ component, demo }: RendererProps) {
  const uid = useId().replace(/:/g, ''), [history, setHistory] = useState<TelemetryPoint[]>([]), [loading, setLoading] = useState(false), [failed, setFailed] = useState(false)
  const { deviceId, propertyKey } = component
  const bound = !!deviceId && !!propertyKey
  useEffect(() => {
    setHistory([]); setFailed(false); setLoading(false)
    if (!deviceId || !propertyKey) return
    let disposed = false
    setLoading(true)
    const end = Date.now()
    deviceApi.telemetry(deviceId, propertyKey, end - 30 * 60 * 1000, end).then(points => {
      if (disposed) return
      setHistory(current => mergeSeriesPoints(points, current, MAX_POINTS).map(point => ({ ...point, propertyKey })))
    }).catch(() => { if (!disposed) setFailed(true) }).finally(() => { if (!disposed) setLoading(false) })
    const unsubscribe = realtime.subscribe(msg => {
      if (disposed || msg.type !== 'telemetry' || msg.deviceId !== deviceId) return
      const value = numericTelemetryValue(msg.values[propertyKey])
      if (value !== undefined) setHistory(current => mergeSeriesPoints(current, [{ value, ts: msg.ts }], MAX_POINTS).map(point => ({ ...point, propertyKey })))
    })
    return () => { disposed = true; unsubscribe() }
  }, [deviceId, propertyKey])
  const points = useMemo(() => bound ? history : demo ? Array.from({ length: 24 }, (_, i) => ({ propertyKey: 'demo', ts: Date.now() - (23 - i) * 60000, value: 42 + Math.sin(i * .53) * 12 + Math.cos(i * 1.13) * 6 + i * .45 })) : [], [history, bound, demo])
  const min = component.min ?? Math.floor(Math.min(...points.map(p => p.value), 0)), rawMax = component.max ?? Math.ceil(Math.max(...points.map(p => p.value), min + 10) * 1.15), max = rawMax > min ? rawMax : min + 100
  const coords = points.map((p, i) => ({ x: 42 + (points.length <= 1 ? 0 : i / (points.length - 1)) * 338, y: 150 - clamp((p.value - min) / (max - min)) * 125 }))
  const path = smoothPath(coords), precision = clamp(component.precision ?? 1, 0, 6)
  const latest = points[points.length - 1]
  const timeLabel = (ts: number) => new Date(ts).toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit', timeZone: 'Asia/Shanghai' })
  return <Frame component={component} className="scene-trend" meta={bound ? '最近 30 分钟' : demo ? '演示趋势' : '实时趋势'}>
    {points.length ? <><div className="scene-trend-summary"><b>{latest?.value.toFixed(precision)}<small>{component.unit}</small></b><span>{points.length} 个采样点</span></div><svg viewBox="0 0 400 180" role="img" aria-label={`${component.title}，${points.length} 个趋势点`} preserveAspectRatio="none">
      <defs><linearGradient id={`${uid}-area`} x1="0" y1="0" x2="0" y2="1"><stop stopColor="var(--scada-accent)" stopOpacity=".22"/><stop offset="1" stopColor="var(--scada-accent)" stopOpacity=".01"/></linearGradient></defs>
      {[0, 1, 2, 3].map(i => <g key={i}><line x1="42" y1={25 + i * 125 / 3} x2="385" y2={25 + i * 125 / 3} stroke="#e7eef8" strokeDasharray="3 4"/><text x="33" y={29 + i * 125 / 3} textAnchor="end" className="scene-svg-label">{(max - (max - min) * i / 3).toFixed(0)}</text></g>)}
      {component.type === 'bar' ? coords.map((p, i) => <rect key={i} x={p.x - 5} y={p.y} width={Math.max(2, Math.min(14, 250 / coords.length))} height={150 - p.y} rx="3" fill="var(--scada-accent)" opacity={.45 + i / coords.length * .5}><title>{`${timeLabel(points[i].ts)}: ${points[i].value.toFixed(precision)} ${component.unit || ''}`}</title></rect>) : <>{component.type === 'area' && <path d={`${path} L ${coords[coords.length - 1].x} 150 L ${coords[0].x} 150 Z`} fill={`url(#${uid}-area)`}/>}<path d={path} fill="none" stroke="var(--scada-accent)" strokeWidth="2.5" vectorEffect="non-scaling-stroke"/>{coords.map((p, i) => <circle key={i} cx={p.x} cy={p.y} r={i === coords.length - 1 ? 4 : 2} fill="var(--scada-accent)" opacity={i === coords.length - 1 ? 1 : .5}><title>{`${timeLabel(points[i].ts)}: ${points[i].value.toFixed(precision)} ${component.unit || ''}`}</title></circle>)}</>}
      <text x="42" y="174" className="scene-svg-label">{timeLabel(points[0].ts)}</text><text x="380" y="174" textAnchor="end" className="scene-svg-label">{timeLabel(latest.ts)}</text>
    </svg></> : <EmptyData text={!bound ? '请绑定设备与属性' : loading ? '正在加载历史数据…' : failed ? '历史数据加载失败，等待实时数据' : '暂无历史数据，等待实时采样'}/>}
  </Frame>
}

function Industrial({ component, reading }: { component: SceneComponent; reading: Reading }) {
  const uid = useId().replace(/:/g, ''), accent = reading.active ? 'var(--scada-accent)' : '#a9bcd4'
  const defs = <defs><linearGradient id={`${uid}-metal`} x1="0" y1="0" x2="0" y2="1"><stop stopColor="#f4f9ff"/><stop offset=".48" stopColor="#d9e7f8"/><stop offset="1" stopColor="#bed2eb"/></linearGradient><linearGradient id={`${uid}-blue`}><stop stopColor={accent}/><stop offset="1" stopColor="#77aef2"/></linearGradient></defs>
  const metal = `url(#${uid}-metal)`, blue = `url(#${uid}-blue)`
  const rotation = reading.active ? 'scene-rotate' : ''
  let drawing: ReactNode
  switch (component.type) {
    case 'pump': drawing = <><path d="M22 149h196v11H22Z" fill="#e6eef9"/><path d="M42 137v13h18v-13m118-22v35h18v-35" fill="#c6d7ed"/><path d="M64 101H22V84h42M103 63V24h25v57" fill={metal} stroke="#a7c1e0" strokeWidth="2"/><path d="M22 79v28m-7-23v17m83-77h35m-30-9v9m25-9v9" stroke="#a7c1e0" strokeWidth="4"/><circle cx="91" cy="105" r="38" fill={metal} stroke="#aac4e4" strokeWidth="2"/><circle cx="91" cy="105" r="27" fill="#f3f8ff" stroke={accent} strokeWidth="2"/><g className={rotation} style={{ transformOrigin: '91px 105px' }}>{[0, 120, 240].map(n => <path key={n} d="M91 104c-22-23-28 11-4 11Z" fill={accent} opacity=".7" transform={`rotate(${n} 91 105)`}/>)}</g><circle cx="91" cy="105" r="6" fill={accent}/><path d="M128 92h18v28h-18" fill="#b2cbe8"/><rect x="145" y="77" width="65" height="56" rx="12" fill={blue}/>{[155, 166, 177, 188, 199].map(x => <path key={x} d={`M${x} 86v39`} stroke="white" opacity=".28" strokeWidth="3"/>)}<rect x="158" y="64" width="25" height="14" rx="3" fill="#bfd3ed"/></>; break
    case 'valve': drawing = <><path d="M19 105h202v28H19Z" fill={metal} stroke="#b8cde7" strokeWidth="2"/><path d="M55 93v52m132-52v52" stroke="#adc4e2" strokeWidth="9"/><path d="m72 91 47 28-47 28Zm94 0-47 28 47 28Z" fill={blue} stroke={accent} strokeWidth="2"/><rect x="111" y="64" width="16" height="43" rx="3" fill={metal} stroke="#afc6e3"/><g transform={reading.active ? 'rotate(0 119 55)' : 'rotate(32 119 55)'}><ellipse cx="119" cy="55" rx="40" ry="10" fill="none" stroke={accent} strokeWidth="6"/><path d="M80 55h78m-39-8v16" stroke={accent} strokeWidth="3"/></g><rect x="105" y="64" width="28" height="9" rx="3" fill="#b7cde8"/></>; break
    case 'fan': drawing = <><path d="M105 136v24h30v-24" fill={metal} stroke="#b8cde7"/><path d="M82 161h76l13 8H69Z" fill="#d4e2f4"/><circle cx="120" cy="81" r="66" fill={metal} stroke="#b8cde7" strokeWidth="2"/><circle cx="120" cy="81" r="54" fill="#f8fbff" stroke="#c8d8ef"/><g className={rotation} style={{ transformOrigin: '120px 81px' }}>{[0, 90, 180, 270].map(n => <path key={n} d="M120 78c-17-38 30-50 28-26-1 19-16 33-28 31Z" transform={`rotate(${n} 120 81)`} fill={blue}/>)}</g>{[18, 36, 54].map(r => <circle key={r} cx="120" cy="81" r={r} fill="none" stroke="#aec5e3" strokeWidth="1" opacity=".65"/>)}<path d="M120 27v108M66 81h108M82 43l76 76m-76 0 76-76" stroke="#abc3e2" opacity=".45"/><circle cx="120" cy="81" r="11" fill={accent} stroke="white" strokeWidth="3"/></>; break
    case 'motor': drawing = <><path d="M30 149h182" stroke="#e1eaf6" strokeWidth="9" strokeLinecap="round"/><path d="M52 128v18h20v-18m89 0v18h20v-18" fill="#c0d4ed"/><rect x="35" y="52" width="150" height="82" rx="20" fill={blue}/>{[57, 72, 87, 102, 117, 132, 147, 162].map(x => <path key={x} d={`M${x} 63v60`} stroke="white" opacity=".3" strokeWidth="5" strokeLinecap="round"/>)}<rect x="185" y="78" width="38" height="27" rx="3" fill={metal} stroke="#afc5e1"/><circle cx="40" cy="93" r="29" fill={metal} stroke="#abc4e3" strokeWidth="2"/><circle cx="40" cy="93" r="19" fill="#f4f8fd" stroke="#a9c3e2"/><g className={rotation} style={{ transformOrigin: '40px 93px' }}><path d="M25 93h30M40 78v30" stroke={accent} strokeWidth="5" strokeLinecap="round"/></g><circle cx="40" cy="93" r="5" fill={accent}/><rect x="91" y="34" width="45" height="19" rx="5" fill="#c7daf0" stroke="#afc7e5"/></>; break
    case 'conveyor': drawing = <><path d="M35 125v32m167-32v32" stroke="#bed1e9" strokeWidth="10"/><path d="M22 157h27m139 0h27" stroke="#d8e5f5" strokeWidth="7" strokeLinecap="round"/><rect x="14" y="91" width="212" height="43" rx="21" fill={metal} stroke="#b8cde7" strokeWidth="2"/><rect x="24" y="100" width="192" height="25" rx="12" fill="#f7faff" stroke={accent} strokeWidth="2"/>{Array.from({ length: 8 }, (_, i) => <circle key={i} cx={36 + i * 24} cy="112" r="8" fill="#e3edfa" stroke="#b0c7e3"/>)}<path d="M34 112h172" fill="none" stroke={accent} strokeWidth="3" strokeDasharray="5 16" className={reading.active ? 'scene-flow' : ''}/><path d="M63 87V53l23-12 26 13v33Z" fill="#dceafa" stroke="#b3cbe8" strokeWidth="2"/><path d="m63 53 24 13 25-12M87 66v21" stroke="#b3cbe8" fill="none"/><path d="M145 87V60l18-9 21 10v26Z" fill="#c3dcff" stroke="#9fbee6" strokeWidth="2"/><path d="m145 60 19 11 20-10M164 71v16" stroke="#9fbee6" fill="none"/></>; break
    case 'pipe': drawing = <><rect x="7" y="69" width="226" height="42" rx="5" fill={metal} stroke="#bdd0e8" strokeWidth="2"/><rect x="15" y="80" width="210" height="20" rx="3" fill="#fff" opacity=".75"/><path d="M18 90h204" stroke={accent} strokeWidth="5" strokeDasharray="9 15" strokeLinecap="round" className={reading.active ? 'scene-flow' : ''}/><path d="M25 64v53m188-53v53" stroke="#adc5e2" strokeWidth="9"/><path d="m118 83 12 7-12 7" fill="none" stroke={accent} strokeWidth="3" strokeLinecap="round" strokeLinejoin="round"/></>; break
    default: drawing = null
  }
  if (component.type === 'pipe') return <div className="scene-pipeline" style={{ '--scada-accent': component.color || '#2563eb' } as CSSProperties}>
    <svg viewBox="0 56 240 72" role="img" aria-label={`${component.title} · ${reading.source}`} preserveAspectRatio="none"><title>{`${component.title} · ${reading.source}`}</title>{defs}{drawing}</svg>
    {!reading.present && <span className="scene-pipeline-empty">{reading.source}</span>}
  </div>
  return <Frame component={component} className={`scene-industrial scene-industrial-${component.type}`}>
    <svg viewBox="0 0 240 180" role="img" aria-label={`${component.title}: ${reading.active === undefined ? '暂无数据' : reading.active ? '运行' : '停止'}`}>{defs}{drawing}</svg>
    <div className={`scene-machine-state ${reading.active ? 'is-running' : ''}`}><i/>{reading.active === undefined ? reading.source : reading.active ? component.type === 'valve' ? '阀门开启' : '正在运行' : component.type === 'valve' ? '阀门关闭' : '已停止'}<span>{reading.present && `${reading.formatted} ${component.unit || ''}`}</span></div>
  </Frame>
}

function Status({ component, reading, demo }: { component: SceneComponent; reading: Reading; demo: boolean }) {
  const deviceStatus = useRealtime(s => component.deviceId ? s.deviceStatus[component.deviceId] : undefined)
  const propertyMode = !!component.propertyKey
  const known = propertyMode ? reading.active !== undefined : !!deviceStatus || (!component.deviceId && demo)
  const active = propertyMode ? reading.active : component.deviceId ? deviceStatus === 'ONLINE' : demo && reading.active
  const label = !known ? '等待数据' : propertyMode ? active ? '运行中' : '已停止' : active ? '设备在线' : deviceStatus === 'DISABLED' ? '已禁用' : '设备离线'
  return <Frame component={component} className="scene-status">
    {component.type === 'indicator' ? <><div className={`scene-indicator-light ${active ? 'is-on' : ''}`}><span/></div><b>{label}</b></> : <><div className={`scene-status-icon ${active ? 'is-on' : ''}`}><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 4 4L19 6" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"/></svg></div><div><b>{label}</b><span>{component.deviceId ? `设备 #${component.deviceId}` : demo ? '演示设备' : '请配置设备'}</span></div></>}
  </Frame>
}

function AlarmList({ component, demo }: RendererProps) {
  const live = useRealtime(s => s.alarms), [initial, setInitial] = useState<AlarmRecord[]>([])
  useEffect(() => {
    setInitial([])
    if (demo && !component.deviceId) return
    let disposed = false
    alarmApi.pageRecords({ page: 1, size: 20, deviceId: component.deviceId || undefined, status: 'ACTIVE' }).then(result => { if (!disposed) setInitial(result.records) }).catch(() => undefined)
    return () => { disposed = true }
  }, [component.deviceId, demo])
  const alarms = [...live, ...initial].filter((item, index, all) => (!component.deviceId || item.deviceId === component.deviceId) && item.status === 'ACTIVE' && all.findIndex(a => a.id === item.id) === index)
  const rows = demo && !component.deviceId ? [
    { id: 1, deviceId: 1, deviceName: '循环水泵 A', propertyKey: 'pressure', value: 7.8, level: 'WARN', status: 'ACTIVE', ruleName: '出口压力高于上限' },
    { id: 2, deviceId: 2, deviceName: '储水罐 B', propertyKey: 'level', value: 18, level: 'INFO', status: 'ACTIVE', ruleName: '液位接近预警值' },
  ] as AlarmRecord[] : alarms.slice(0, 10)
  return <Frame component={component} className="scene-alarm" meta={demo && !component.deviceId ? '演示事件' : `${alarms.length} 条活动告警`}>
    {rows.length ? <div className="scene-alarm-items">{rows.map(row => <div className="scene-alarm-row" key={row.id}><i className={`alarm-${row.level.toLowerCase()}`}>!</i><div><b>{row.ruleName || `${row.propertyKey} = ${row.value}`}</b><span>{row.deviceName || `设备 #${row.deviceId}`} · {row.propertyKey} = {row.value}</span></div><em className={`alarm-${row.level.toLowerCase()}`}>{row.level === 'CRITICAL' ? '严重' : row.level === 'WARN' ? '预警' : '提示'}</em></div>)}</div> : <EmptyData text="暂无活动告警"/>}
  </Frame>
}

function DataTable({ component, demo }: RendererProps) {
  const values = useRealtime(s => component.deviceId ? s.telemetry[component.deviceId] : undefined)
  const rows: [string, TelemetryValue][] = values ? Object.entries(values).filter(([key]) => !component.propertyKey || key === component.propertyKey) : demo && !component.deviceId ? [['temperature', 26.8], ['pressure', 4.6], ['flowRate', 128.4], ['running', true]] : []
  return <Frame component={component} className="scene-table" meta={component.deviceId ? `设备 #${component.deviceId}` : demo ? '演示数据' : '实时点位'}>
    {rows.length ? <div className="scene-table-scroll"><table><thead><tr><th>属性点位</th><th>实时值</th><th>数据</th></tr></thead><tbody>{rows.map(([key, value]) => <tr key={key}><td>{key}</td><td>{value === null ? '—' : typeof value === 'boolean' ? value ? 'true' : 'false' : String(value)}</td><td><span className={`scene-table-dot ${value === null ? 'is-empty' : ''}`}/>{value === null ? '暂无' : '已接收'}</td></tr>)}</tbody></table></div> : <EmptyData text={component.deviceId ? '等待设备上报点位' : '请绑定设备'}/>}
  </Frame>
}

function Clock({ component }: { component: SceneComponent }) {
  const [now, setNow] = useState(new Date())
  useEffect(() => { const timer = window.setInterval(() => setNow(new Date()), 1000); return () => window.clearInterval(timer) }, [])
  return <Frame component={component} className={`scene-clock${component.height < 100 ? ' scene-clock-compact' : ''}`} meta="北京时间"><time dateTime={now.toISOString()}>{now.toLocaleTimeString('zh-CN', { hour12: false, timeZone: 'Asia/Shanghai' })}</time><span>{now.toLocaleDateString('zh-CN', { year: 'numeric', month: '2-digit', day: '2-digit', weekday: 'long', timeZone: 'Asia/Shanghai' })}</span></Frame>
}

function Control({ component, reading, preview }: { component: SceneComponent; reading: Reading; preview: boolean }) {
  const [sending, setSending] = useState(false)
  const [lastCommand, setLastCommand] = useState('')
  const isSwitch = component.type === 'switch'
  const disabled = !preview || !reading.bound || !reading.present || sending
  const commandValue = isSwitch ? typeof reading.value === 'boolean' ? !reading.value : reading.active ? 0 : 1 : component.commandValue ?? true
  const submit = async () => {
    if (disabled || !component.deviceId || !component.propertyKey) return
    setSending(true)
    try {
      const result = await deviceApi.sendCommand(component.deviceId, { command: component.command || 'setProperty', params: { [component.propertyKey]: commandValue } })
      setLastCommand(result.messageId)
      message.success('指令已下发，等待设备状态反馈')
    } catch { /* the API interceptor reports the actual error */ }
    finally { setSending(false) }
  }
  const hint = !reading.bound ? '请绑定设备与属性' : !reading.present ? '等待设备数据后可操作' : !preview ? '进入预览后可下发指令' : sending ? '正在下发…' : lastCommand ? '指令已下发 · 等待设备反馈' : '操作前需要确认'
  const trigger = <button type="button" className={isSwitch ? `scene-control-switch ${reading.active ? 'is-on' : ''}` : 'scene-control-button'} disabled={disabled} aria-label={`${component.title}${isSwitch ? `，当前${reading.active ? '开启' : '关闭'}` : ''}`} aria-pressed={isSwitch ? !!reading.active : undefined} title={hint}>
    {isSwitch ? <><span/><b>{reading.active ? 'ON' : 'OFF'}</b></> : <><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3v9M6.5 6.5a8 8 0 1 0 11 0" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"/></svg>{sending ? '下发中…' : component.text || '执行指令'}</>}
  </button>
  return <Frame component={component} className="scene-control"><Popconfirm title="确认向设备下发指令？" description={`设备 #${component.deviceId} · ${component.propertyKey || '未配置'} → ${String(commandValue)}`} onConfirm={submit} disabled={disabled} okText="确认下发" cancelText="取消">{trigger}</Popconfirm><span className="scene-control-hint" title={lastCommand ? `messageId: ${lastCommand}` : hint}>{hint}</span></Frame>
}

function ImagePanel({ component }: { component: SceneComponent }) {
  const [failed, setFailed] = useState(false)
  useEffect(() => setFailed(false), [component.imageUrl])
  return <Frame component={component} className="scene-image">{component.imageUrl && !failed ? <img src={component.imageUrl} alt={component.title} onError={() => setFailed(true)}/> : <div className="scene-image-placeholder"><svg viewBox="0 0 100 72" aria-hidden="true"><rect x="9" y="8" width="82" height="56" rx="8" fill="#edf4ff" stroke="#b7d1f5" strokeWidth="2"/><circle cx="68" cy="25" r="7" fill="#b8d7ff"/><path d="m10 57 25-27 24 22 13-14 19 22" fill="#c1dbff" stroke="#91baf2" strokeWidth="2" strokeLinejoin="round"/></svg><span>{failed ? '图片无法加载' : '配置图片地址以展示内容'}</span></div>}</Frame>
}

function SceneRenderer({ component, preview = false, demo = false }: RendererProps) {
  const reading = useReading(component, demo)
  if (chartTypes.has(component.type)) return <TrendChart component={component} demo={demo}/>
  switch (component.type) {
    case 'metric': return <Frame component={component} className="scene-metric"><Value reading={reading} unit={component.unit}/><Source reading={reading}/>{demo && !reading.bound && <div className="scene-metric-spark" aria-hidden="true"><svg viewBox="0 0 130 35"><path d="M0 31h130M0 16h130M0 1h130" stroke="#edf2fa" strokeWidth="1"/><path d="m0 29 16-8 15 3 17-14 17 9 18-15 16 7 16-8 15-2" fill="none" stroke="var(--scada-accent)" strokeWidth="2" opacity=".3"/></svg></div>}</Frame>
    case 'gauge': return <Frame component={component}><Gauge component={component} reading={reading}/></Frame>
    case 'ring': return <Frame component={component}><Gauge component={component} reading={reading} ring/></Frame>
    case 'thermometer': return <Frame component={component}><Thermometer component={component} reading={reading}/></Frame>
    case 'level': return <Frame component={component}><Level component={component} reading={reading}/></Frame>
    case 'pump': case 'valve': case 'fan': case 'motor': case 'conveyor': case 'pipe': return <Industrial component={component} reading={reading}/>
    case 'status': case 'indicator': return <Status component={component} reading={reading} demo={demo}/>
    case 'alarmList': return <AlarmList component={component} demo={demo}/>
    case 'dataTable': return <DataTable component={component} demo={demo}/>
    case 'clock': return <Clock component={component}/>
    case 'switch': case 'button': return <Control component={component} reading={reading} preview={preview}/>
    case 'image': return <ImagePanel component={component}/>
    case 'text': return <div className="scene-text" style={{ color: component.color || '#163764' }}><span>{component.text || component.title}</span></div>
    case 'rectangle': return <div className="scene-region" style={{ '--scada-accent': component.color || '#2563eb' } as CSSProperties}><span>{component.text || component.title}</span><i/><i/><i/><i/></div>
    default: return <EmptyData text="未知组件类型"/>
  }
}

export default memo(SceneRenderer)
