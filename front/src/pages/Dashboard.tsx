import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import {
  Button,
  Card,
  Col,
  Empty,
  Input,
  Popconfirm,
  Row,
  Select,
  Space,
  Tag,
  Typography,
  message,
} from 'antd'
import {
  AppstoreOutlined,
  DragOutlined,
  ArrowLeftOutlined,
  ExportOutlined,
  LineChartOutlined,
  SaveOutlined,
  DashboardOutlined,
  ThunderboltOutlined,
  WarningOutlined,
} from '@ant-design/icons'
import ReactGridLayout, { WidthProvider } from 'react-grid-layout'
import type { Layout } from 'react-grid-layout'
import 'react-grid-layout/css/styles.css'
import 'react-resizable/css/styles.css'
import { dashboardApi, deviceApi, productApi } from '@/api'
import type { Dashboard, Device, ProductProperty, Widget, WidgetType } from '@/types'
import WidgetRenderer from '@/widgets/WidgetRenderer'
import { useRealtime } from '@/store/realtime'
import { createId } from '@/utils/id'
import { Link } from 'react-router-dom'
import { useUnsavedChanges } from '@/utils/useUnsavedChanges'

const GridLayout = WidthProvider(ReactGridLayout)
const GRID_ROW_HEIGHT = 28
const GRID_GAP = 8

interface WidgetDef {
  type: WidgetType
  label: string
  icon: ReactNode
  w: number
  h: number
  desc: string
}

const WIDGET_DEFS: WidgetDef[] = [
  { type: 'valueCard', label: '数值卡', icon: <ThunderboltOutlined />, w: 6, h: 6, desc: '单属性实时值' },
  { type: 'lineChart', label: '实时折线', icon: <LineChartOutlined />, w: 12, h: 6, desc: '滚动 50 点曲线' },
  { type: 'gauge', label: '仪表盘', icon: <DashboardOutlined />, w: 6, h: 5, desc: '数值仪表盘' },
  { type: 'deviceStatus', label: '设备状态', icon: <AppstoreOutlined />, w: 6, h: 3, desc: '在线/离线状态' },
  { type: 'alarmList', label: '告警列表', icon: <WarningOutlined />, w: 8, h: 5, desc: '实时告警推送' },
]

const defOf = (type: WidgetType) => WIDGET_DEFS.find((d) => d.type === type)!

/** 组件库拖拽时暂存的 widget 类型 */
let pendingDragType: WidgetType | null = null

export default function DashboardPage({ id, preview }: { id: number; preview: boolean }) {
  const [current, setCurrent] = useState<Dashboard | null>(null)
  const [widgets, setWidgets] = useState<Widget[]>([])
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)
  const [savedWidgets, setSavedWidgets] = useState('[]')
  const [saving, setSaving] = useState(false)
  const [previewHeight, setPreviewHeight] = useState(0)
  const savingRef = useRef(false)
  const canvasRef = useRef<HTMLDivElement>(null)
  const dirty = current !== null && JSON.stringify(widgets) !== savedWidgets
  const editing = !preview && current !== null
  useUnsavedChanges(dirty, saving)

  const [devices, setDevices] = useState<Device[]>([])
  const [propOptionsCache, setPropOptionsCache] = useState<Record<number, ProductProperty[]>>({})

  const widgetsRef = useRef(widgets)
  widgetsRef.current = widgets
  const rowCount = widgets.reduce((bottom, widget) => Math.max(bottom, widget.y + widget.h), 0)
  const rowHeight = preview && rowCount > 0
    ? Math.max(GRID_ROW_HEIGHT, Math.floor(previewHeight - (rowCount + 1) * GRID_GAP) / rowCount)
    : GRID_ROW_HEIGHT

  useEffect(() => {
    if (!preview || loading || !canvasRef.current) return
    const observer = new ResizeObserver(([entry]) => setPreviewHeight(entry.contentRect.height))
    observer.observe(canvasRef.current)
    return () => observer.disconnect()
  }, [preview, loading])

  useEffect(() => {
    let active = true
    dashboardApi.detail(id).then(dashboard => {
      if (!active) return
      setCurrent(dashboard)
      setWidgets(dashboard.widgets || [])
      setSavedWidgets(JSON.stringify(dashboard.widgets || []))
    }).catch(() => undefined).finally(() => { if (active) setLoading(false) })
    deviceApi.listAll().then(data => {
      if (active) setDevices(data.records || [])
    }).catch(() => undefined)
    return () => { active = false }
  }, [id])

  const bindingIds = [...new Set(widgets.map(widget => widget.deviceId).filter((id): id is number => !!id))].sort((a, b) => a - b).join(',')
  useEffect(() => {
    let active = true
    for (const id of bindingIds.split(',').filter(Boolean).map(Number)) {
      const version = useRealtime.getState().captureSnapshot(id)
      void deviceApi.realtime(id).then(snapshot => {
        if (!active) return
        useRealtime.getState().applySnapshot(id, snapshot, version)
      }).catch(() => undefined)
    }
    return () => { active = false }
  }, [bindingIds])

  const deviceName = (id?: number | null) => devices.find((d) => d.id === id)?.name

  // 属性下拉选项(按设备缓存,来自产品物模型)
  useEffect(() => {
    const needed = new Set<number>()
    widgets.forEach((w) => {
      const device = devices.find((d) => d.id === w.deviceId)
      if (device && !propOptionsCache[device.productId]) {
        if (device.product) setPropOptionsCache(previous => ({ ...previous, [device.productId]: device.product!.properties || [] }))
        else needed.add(device.productId)
      }
    })
    needed.forEach((productId) => {
      setPropOptionsCache((prev) => ({ ...prev, [productId]: [] }))
      void productApi
        .detail(productId)
        .then((p) => setPropOptionsCache((prev) => ({ ...prev, [productId]: p.properties || [] })))
        .catch(() => setPropOptionsCache(previous => {
          const next = { ...previous }; delete next[productId]; return next
        }))
    })
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [widgets, devices])

  const selected = widgets.find((w) => w.i === selectedId) || null

  const layout: Layout[] = useMemo(
    () =>
      widgets.map((w) => ({
        i: w.i,
        x: w.x,
        y: w.y,
        w: w.w,
        h: w.h,
        minW: w.type === 'valueCard' ? 3 : 4,
        minH: 2,
      })),
    [widgets],
  )

  const handleLayoutChange = (next: Layout[]) => {
    if (!editing || savingRef.current) return
    setWidgets((prev) =>
      prev.map((w) => {
        const item = next.find((li) => li.i === w.i)
        return item ? { ...w, x: item.x, y: item.y, w: item.w, h: item.h } : w
      }),
    )
  }

  const handleDrop = (_layout: Layout[], item: Layout) => {
    const type = pendingDragType
    pendingDragType = null
    if (!type || !editing || savingRef.current) return
    const def = defOf(type)
    const widget: Widget = {
      i: createId(),
      type,
      title: def.label,
      deviceId: null,
      propertyKey: null,
      x: Math.max(0, Math.min(24 - def.w, item.x || 0)),
      y: Math.max(0, item.y || 0),
      w: def.w,
      h: def.h,
    }
    setWidgets((prev) => [...prev, widget])
    setSelectedId(widget.i)
  }

  const addToCanvas = (type: WidgetType) => {
    if (!editing || savingRef.current) return
    const def = defOf(type)
    const maxY = widgets.reduce((m, w) => Math.max(m, w.y + w.h), 0)
    const widget: Widget = {
      i: createId(),
      type,
      title: def.label,
      deviceId: null,
      propertyKey: null,
      x: 0,
      y: maxY,
      w: def.w,
      h: def.h,
    }
    setWidgets((prev) => [...prev, widget])
    setSelectedId(widget.i)
  }

  const removeWidget = (id: string) => {
    if (savingRef.current) return
    setWidgets((prev) => prev.filter((w) => w.i !== id))
    if (selectedId === id) setSelectedId(null)
  }

  const updateSelected = (patch: Partial<Widget>) => {
    if (!selectedId || savingRef.current) return
    setWidgets((prev) => prev.map((w) => (w.i === selectedId ? { ...w, ...patch } : w)))
  }

  const saveDashboard = async () => {
    if (!editing || !current || savingRef.current) return
    const snapshot = widgetsRef.current
    savingRef.current = true
    setSaving(true)
    try {
      await dashboardApi.update(id, {
        name: current.name,
        description: current.description,
        widgets: snapshot,
      })
      setSavedWidgets(JSON.stringify(snapshot))
      message.success('看板已保存')
    } catch { /* 保留修改供重试。 */ } finally {
      savingRef.current = false
      setSaving(false)
    }
  }

  const renderWidget = (w: Widget, isEdit: boolean) => (
    <div
      key={w.i}
      className={`widget${selectedId === w.i && isEdit ? ' widget-selected' : ''}`}
      onClick={() => isEdit && setSelectedId(w.i)}
    >
      <div className="widget-drag-handle">
        <Space size={6}>
          <DragOutlined style={{ color: '#2463eb' }} />
          <span>{w.title}</span>
          {w.deviceId ? (
            <Typography.Text type="secondary" style={{ fontSize: 11 }}>
              {deviceName(w.deviceId) || `#${w.deviceId}`}
            </Typography.Text>
          ) : null}
        </Space>
        {isEdit && selectedId === w.i ? (
          <Popconfirm title="删除该组件?" onConfirm={(e) => { e?.stopPropagation(); removeWidget(w.i) }} onCancel={(e) => e?.stopPropagation()}>
            <Button
              type="text"
              size="small"
              danger
              onClick={(e) => e.stopPropagation()}
              style={{ height: 20, padding: '0 4px' }}
            >
              删除
            </Button>
          </Popconfirm>
        ) : null}
      </div>
      <div className="widget-body">
        <WidgetRenderer widget={w} />
      </div>
    </div>
  )

  return (
    <div className={preview ? 'dashboard-preview' : undefined}>
      {loading ? <Card loading /> : !current ? (
        <Card><Empty description="无法读取看板，请确认看板存在且有访问权限"><Link to="/dashboard">返回看板列表</Link></Empty></Card>
      ) : <>
        <Row justify="space-between" align="middle" gutter={[12, 12]} style={{ marginBottom: 16 }}>
          <Col><Space wrap>
            <Typography.Title level={4} style={{ margin: 0 }}>{current.name}</Typography.Title>
            <Tag color="blue">{widgets.length} 个组件{dirty ? ' · 未保存' : ''}</Tag>
          </Space></Col>
          <Col><Space wrap>
            {!preview && <>
              <Link to="/dashboard"><ArrowLeftOutlined /> 返回列表</Link>
              <Button icon={<ExportOutlined />} href={`/dashboard/${id}/preview`} target="_blank" rel="noopener noreferrer" title="在新标签页打开已保存的版本">预览</Button>
              <Button type="primary" icon={<SaveOutlined />} loading={saving} onClick={() => void saveDashboard()}>保存</Button>
            </>}
          </Space></Col>
        </Row>
        <Row gutter={preview ? 0 : 16} className={preview ? 'dashboard-preview-row' : undefined}>
          {/* 左侧组件库(编辑模式) */}
          {editing && (
            <Col xs={24} lg={4}>
              <Card size="small" title={<span style={{ fontSize: 13 }}>组件库</span>} styles={{ body: { padding: 12 } }}>
                <Space direction="vertical" style={{ width: '100%' }} size={8}>
                  {WIDGET_DEFS.map((def) => (
                    <div
                      key={def.type}
                      className="palette-item"
                      draggable
                      onDragStart={(event) => {
                        pendingDragType = def.type
                        event.dataTransfer.setData('text/plain', def.type)
                      }}
                      onDragEnd={() => { pendingDragType = null }}
                      onClick={() => addToCanvas(def.type)}
                      title={`${def.desc}(可拖拽到画布或点击添加)`}
                    >
                      <span style={{ color: '#2463eb' }}>{def.icon}</span>
                      <div style={{ lineHeight: 1.3 }}>
                        <div style={{ fontSize: 13 }}>{def.label}</div>
                        <Typography.Text type="secondary" style={{ fontSize: 11 }}>
                          {def.desc}
                        </Typography.Text>
                      </div>
                    </div>
                  ))}
                </Space>
                <Typography.Paragraph type="secondary" style={{ fontSize: 11, marginTop: 12, marginBottom: 0 }}>
                  拖拽组件到右侧画布,或点击直接添加;拖动标题栏调整位置,拖右下角调整大小。
                </Typography.Paragraph>
              </Card>
            </Col>
          )}

          {/* 中间画布 */}
          <Col xs={24} lg={editing ? 14 : 24}>
            <Card size="small" className={preview ? 'dashboard-preview-card' : undefined} styles={{ body: { padding: 12 } }}>
              <div ref={canvasRef} className="dashboard-canvas" style={{ padding: 8 }}>
                {widgets.length === 0 && !editing ? (
                  <div style={{ padding: '60px 0' }}>
                    <Empty
                      image={Empty.PRESENTED_IMAGE_SIMPLE}
                      description={
                        <Typography.Text type="secondary">
                          {'看板暂无组件'}
                        </Typography.Text>
                      }
                    />
                  </div>
                ) : (
                  <GridLayout
                    style={preview ? undefined : { minHeight: 320 }}
                    layout={layout}
                    cols={24}
                    rowHeight={rowHeight}
                    margin={[GRID_GAP, GRID_GAP]}
                    compactType={preview ? null : 'vertical'}
                    isDraggable={editing && !saving}
                    isResizable={editing && !saving}
                    isDroppable={editing && !saving}
                    draggableHandle=".widget-drag-handle"
                    onLayoutChange={handleLayoutChange}
                    onDrop={handleDrop}
                  >
                    {widgets.map((w) => renderWidget(w, editing))}
                  </GridLayout>
                )}
              </div>
            </Card>
          </Col>

          {/* 右侧属性面板(编辑模式) */}
          {editing && (
            <Col xs={24} lg={6}>
              <Card size="small" title={<span style={{ fontSize: 13 }}>属性面板</span>} styles={{ body: { padding: 12 } }}>
                {!selected ? (
                  <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={<Typography.Text type="secondary" style={{ fontSize: 12 }}>点击画布中的组件进行配置</Typography.Text>} />
                ) : (
                  <Space direction="vertical" style={{ width: '100%' }} size={12}>
                    <div>
                      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                        组件类型
                      </Typography.Text>
                      <div>
                        <Tag color="cyan">{defOf(selected.type).label}</Tag>
                      </div>
                    </div>
                    <div>
                      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                        标题
                      </Typography.Text>
                      <Input value={selected.title} onChange={(e) => updateSelected({ title: e.target.value })} />
                    </div>
                    <div>
                      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                        设备
                      </Typography.Text>
                      <Select<number | null>
                        allowClear
                        showSearch
                        optionFilterProp="label"
                        style={{ width: '100%' }}
                        placeholder="选择设备"
                        value={selected.deviceId ?? null}
                        onChange={(v) => updateSelected({ deviceId: v, propertyKey: null })}
                        options={devices.map((d) => ({ value: d.id, label: `${d.name} (${d.sn})` }))}
                      />
                    </div>
                    {selected.type !== 'deviceStatus' && selected.type !== 'alarmList' && (
                      <div>
                        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                          属性
                        </Typography.Text>
                        <Select<string | null>
                          allowClear
                          style={{ width: '100%' }}
                          placeholder="选择属性"
                          value={selected.propertyKey ?? null}
                          onChange={(v) => updateSelected({ propertyKey: v })}
                          options={
                            (selected.deviceId
                              ? propOptionsCache[devices.find((d) => d.id === selected.deviceId)?.productId ?? -1] || []
                              : []
                            ).map((p) => ({ value: p.propertyKey, label: `${p.name} (${p.propertyKey})` }))
                          }
                        />
                      </div>
                    )}
                    <Button block danger onClick={() => removeWidget(selected.i)}>
                      删除该组件
                    </Button>
                  </Space>
                )}
              </Card>
            </Col>
          )}
        </Row>
      </>}
    </div>
  )
}
