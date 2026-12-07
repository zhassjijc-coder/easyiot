import { useEffect, useReducer, useRef, useState } from 'react'
import type { CSSProperties, PointerEvent as ReactPointerEvent } from 'react'
import { Button, Card, ColorPicker, Dropdown, Empty, Input, InputNumber, Modal, Select, Space, Switch, Tag, Tooltip, message } from 'antd'
import { AppstoreOutlined, ArrowLeftOutlined, ArrowDownOutlined, ArrowUpOutlined, BorderOutlined, CheckCircleOutlined, CloudOutlined, CopyOutlined, DeleteOutlined, DownloadOutlined, ExpandOutlined, EyeOutlined, FullscreenExitOutlined, FullscreenOutlined, LinkOutlined, PlusOutlined, RedoOutlined, SaveOutlined, SearchOutlined, SettingOutlined, UndoOutlined, UploadOutlined } from '@ant-design/icons'
import { Link } from 'react-router-dom'
import { useUnsavedChanges } from '@/utils/useUnsavedChanges'
import { deviceApi } from '@/api'
import type { Device } from '@/types'
import { useRealtime } from '@/store/realtime'
import { createId } from '@/utils/id'
import { cloudSceneApi } from '@/scada/api'
import { COMPONENT_DEFINITIONS } from '@/scada/catalog'
import { constrainComponent, EMPTY_SCENE, historyReducer, makeComponent, parseSceneDocument } from '@/scada/editor'
import SceneRenderer from '@/scada/SceneRenderer'
import { factoryTemplate, waterStationTemplate } from '@/scada/templates'
import type { CloudScene, ComponentType, SceneComponent, SceneDocument } from '@/scada/types'
import '@/scada/editor.css'

const GROUPS = ['全部', '数据展示', '图表分析', '工业设备', '基础元素', '交互控制']
const fingerprint = (name: string, document: SceneDocument) => JSON.stringify({ name, document })

export default function CloudConfiguration({ id, preview }: { id: number; preview: boolean }) {
  const [history, dispatch] = useReducer(historyReducer, { past: [], present: EMPTY_SCENE, future: [] })
  const document = history.present
  const documentRef = useRef(document)
  documentRef.current = document
  const [sceneName, setSceneName] = useState('')
  const [loaded, setLoaded] = useState(false)
  const [savedFingerprint, setSavedFingerprint] = useState(fingerprint(sceneName, document))
  const [loading, setLoading] = useState(true)
  const [saving, setSaving] = useState(false)
  const saveInFlight = useRef(false)
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const editing = !preview
  const demo = document.showDemoData ?? true
  const [group, setGroup] = useState('全部')
  const [search, setSearch] = useState('')
  const [zoom, setZoom] = useState<number | 'fit'>('fit')
  const [viewport, setViewport] = useState({ width: 794, height: 0 })
  const [inspectorOpen, setInspectorOpen] = useState(() => window.innerWidth >= 1440)
  const [expanded, setExpanded] = useState(false)
  const [devices, setDevices] = useState<Device[]>([])
  const draftRevision = useRef(0)
  const importRequest = useRef(0)
  const scrollRef = useRef<HTMLDivElement>(null)
  const canvasRef = useRef<HTMLDivElement>(null)
  const fileRef = useRef<HTMLInputElement>(null)
  const gesture = useRef<{ kind: 'move' | 'resize'; id: string; clientX: number; clientY: number; component: SceneComponent; before: SceneDocument } | null>(null)
  const selected = document.components.find(component => component.id === selectedId)
  const selectedDevice = devices.find(device => device.id === selected?.deviceId)
  const properties = selectedDevice?.product?.properties || []
  const fitWidth = viewport.width / document.width
  const fitScale = preview
    ? Math.max(.001, Math.min(fitWidth, viewport.height / document.height))
    : Math.max(.15, Math.min(1, fitWidth))
  const scale = zoom === 'fit' ? fitScale : zoom
  const dirty = fingerprint(sceneName, document) !== savedFingerprint
  useUnsavedChanges(dirty, saving)
  const visibleDefinitions = COMPONENT_DEFINITIONS.filter(def => (group === '全部' || def.group === group) && `${def.title}${def.description}`.includes(search))
  const bindingIds = [...new Set(document.components.map(component => component.deviceId).filter((id): id is number => Boolean(id)))].sort((a, b) => a - b).join(',')
  const boundCount = document.components.filter(component => component.deviceId).length

  useEffect(() => {
    let active = true
    cloudSceneApi.detail(id).then(scene => {
      if (active) loadScene(scene)
    }).catch(() => undefined).finally(() => { if (active) setLoading(false) })
    if (editing) deviceApi.listAll().then(page => {
      if (active) setDevices(page.records || [])
    }).catch(() => undefined)
    return () => { active = false }
  }, [id, editing])

  useEffect(() => {
    if (!loaded || loading || !scrollRef.current) return
    const observer = new ResizeObserver(([{ contentRect: { width, height } }]) => setViewport({ width, height }))
    observer.observe(scrollRef.current)
    return () => observer.disconnect()
  }, [loaded, loading])

  useEffect(() => {
    let active = true
    for (const id of bindingIds.split(',').filter(Boolean).map(Number)) {
      const version = useRealtime.getState().captureSnapshot(id)
      deviceApi.realtime(id).then(snapshot => {
        if (!active) return
        useRealtime.getState().applySnapshot(id, snapshot, version)
      }).catch(() => undefined)
    }
    return () => { active = false }
  }, [bindingIds])

  function loadScene(scene: CloudScene) {
    try {
      const doc = parseSceneDocument(scene.document, COMPONENT_DEFINITIONS.map(def => def.type))
      draftRevision.current++
      documentRef.current = doc
      dispatch({ type: 'replace', document: doc })
      setLoaded(true); setSceneName(scene.name); setSelectedId(null)
      setSavedFingerprint(fingerprint(scene.name, doc))
    } catch (error) { message.error(error instanceof Error ? error.message : '组态数据无法读取') }
  }

  function withUnsavedCheck(action: () => void) {
    if (loading) return
    if (saveInFlight.current) { message.info('正在保存，请稍后切换场景'); return }
    if (!dirty) { action(); return }
    Modal.confirm({ title: '当前组态有未保存修改', content: '继续切换会放弃这些修改。', okText: '继续切换', cancelText: '保留修改', onOk: () => { if (!saveInFlight.current) action() } })
  }

  function edit(doc: SceneDocument) {
    if (loading || saveInFlight.current) return
    draftRevision.current++; documentRef.current = doc
    dispatch({ type: 'edit', document: doc })
  }
  function changeHistory(type: 'undo' | 'redo') {
    if (loading || saveInFlight.current) return
    draftRevision.current++; dispatch({ type })
  }
  function updateSelected(patch: Partial<SceneComponent>) {
    if (!selected) return
    edit({ ...document, components: document.components.map(component => component.id === selected.id ? constrainComponent({ ...component, ...patch }, document) : component) })
  }
  function addComponent(type: ComponentType, x?: number, y?: number) {
    if (saveInFlight.current || loading) return
    if (!editing || document.components.length >= 200) { message.info('一个场景最多添加 200 个组件'); return }
    const definition = COMPONENT_DEFINITIONS.find(def => def.type === type)
    if (!definition) return
    const offset = (document.components.length % 8) * 20
    const component = makeComponent(definition, document, x ?? 70 + offset, y ?? 70 + offset)
    edit({ ...document, components: [...document.components, component] }); setSelectedId(component.id); setInspectorOpen(true)
  }
  function removeSelected() {
    if (!selected || !editing || saveInFlight.current) return
    edit({ ...document, components: document.components.filter(component => component.id !== selected.id) }); setSelectedId(null)
  }
  function duplicateSelected() {
    if (!selected || saveInFlight.current || document.components.length >= 200) return
    const copy = constrainComponent({ ...selected, id: createId(), x: selected.x + 24, y: selected.y + 24, title: `${selected.title.slice(0, 125)} 副本` }, document)
    edit({ ...document, components: [...document.components, copy] }); setSelectedId(copy.id)
  }
  function reorderSelected(toFront: boolean) {
    if (!selected || saveInFlight.current) return
    const others = document.components.filter(component => component.id !== selected.id)
    edit({ ...document, components: toFront ? [...others, selected] : [selected, ...others] })
  }
  function resizeCanvas(patch: Partial<SceneDocument>) {
    const next = { ...document, ...patch }
    edit({ ...next, components: document.components.map(component => constrainComponent(component, next)) })
  }

  function startGesture(event: ReactPointerEvent<HTMLDivElement>, component: SceneComponent, kind: 'move' | 'resize') {
    if (loading || saveInFlight.current || !editing || event.button !== 0) return
    event.stopPropagation(); event.preventDefault(); setSelectedId(component.id)
    gesture.current = { kind, id: component.id, clientX: event.clientX, clientY: event.clientY, component, before: documentRef.current }
    event.currentTarget.setPointerCapture(event.pointerId)
  }
  function moveGesture(event: ReactPointerEvent<HTMLDivElement>) {
    const current = gesture.current
    if (!current || saveInFlight.current) return
    const dx = (event.clientX - current.clientX) / scale
    const dy = (event.clientY - current.clientY) / scale
    const snap = (value: number) => documentRef.current.showGrid && !event.altKey ? Math.round(value / 8) * 8 : value
    const patch = current.kind === 'move' ? { x: snap(current.component.x + dx), y: snap(current.component.y + dy) }
      : { width: Math.min(documentRef.current.width - current.component.x, snap(current.component.width + dx)), height: Math.min(documentRef.current.height - current.component.y, snap(current.component.height + dy)) }
    draftRevision.current++
    dispatch({ type: 'transient', document: { ...documentRef.current, components: documentRef.current.components.map(component => component.id === current.id ? constrainComponent({ ...current.component, ...patch }, documentRef.current) : component) } })
  }
  function finishGesture() {
    if (!gesture.current) return
    dispatch({ type: 'finish', before: gesture.current.before }); gesture.current = null
  }

  async function save() {
    if (!editing || !loaded || loading || saveInFlight.current) return
    if (!sceneName.trim()) { message.warning('请填写场景名称'); return }
    const savingName = sceneName.trim()
    const savingDocument = documentRef.current
    try { parseSceneDocument(savingDocument, COMPONENT_DEFINITIONS.map(def => def.type)) }
    catch (error) { message.error(error instanceof Error ? error.message : '组态配置无效'); return }
    saveInFlight.current = true; setSaving(true)
    try {
      await cloudSceneApi.update(id, { name: savingName, document: savingDocument })
      setSceneName(savingName)
      setSavedFingerprint(fingerprint(savingName, savingDocument))
      message.success('组态已保存到云端')
    } catch { /* 请求错误由统一拦截器显示，保留当前修改供重试。 */ }
    finally { saveInFlight.current = false; setSaving(false) }
  }

  function exportDocument() {
    const url = URL.createObjectURL(new Blob([JSON.stringify(document, null, 2)], { type: 'application/json' }))
    const anchor = window.document.createElement('a'); anchor.href = url; anchor.download = `${sceneName || 'cloud-scene'}.json`; anchor.click()
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
  }
  async function importDocument(file?: File) {
    if (!file) return
    const request = ++importRequest.current
    const revision = draftRevision.current
    try {
      if (file.size > 2 * 1024 * 1024) throw new Error('组态文件不能超过 2 MB')
      const doc = parseSceneDocument(JSON.parse(await file.text()), COMPONENT_DEFINITIONS.map(def => def.type))
      if (request !== importRequest.current) return
      if (revision !== draftRevision.current || saveInFlight.current) { message.info('读取文件期间场景已变化，请重新导入'); return }
      withUnsavedCheck(() => { edit(doc); setSelectedId(null); message.success('已导入画布，点击保存后同步到云端') })
    } catch (error) { message.error(error instanceof Error ? error.message : '文件无法解析') }
    finally { if (request === importRequest.current && fileRef.current) fileRef.current.value = '' }
  }

  useEffect(() => {
    const keydown = (event: KeyboardEvent) => {
      if (!loaded || loading || !editing) return
      const target = event.target as HTMLElement
      if (target.closest('.ant-modal')) return
      const modifier = event.ctrlKey || event.metaKey
      if (modifier && event.key.toLowerCase() === 's') { event.preventDefault(); if (!saving) void save(); return }
      if (saveInFlight.current) return
      if (target.isContentEditable || target.closest('input,textarea,.ant-select')) return
      if (event.key === 'Escape') { setSelectedId(null); if (expanded) setExpanded(false); return }
      if (!editing) return
      if (modifier && event.key.toLowerCase() === 'z') { event.preventDefault(); changeHistory(event.shiftKey ? 'redo' : 'undo'); return }
      if (modifier && event.key.toLowerCase() === 'y') { event.preventDefault(); changeHistory('redo'); return }
      if (modifier && event.key.toLowerCase() === 'd') { event.preventDefault(); duplicateSelected(); return }
      if (event.key === 'Delete' || event.key === 'Backspace') { if (selected) { event.preventDefault(); removeSelected() } return }
      if (selected && event.key.startsWith('Arrow')) {
        event.preventDefault(); const step = event.shiftKey ? 10 : 1
        updateSelected({ x: selected.x + (event.key === 'ArrowRight' ? step : event.key === 'ArrowLeft' ? -step : 0), y: selected.y + (event.key === 'ArrowDown' ? step : event.key === 'ArrowUp' ? -step : 0) })
      }
    }
    window.addEventListener('keydown', keydown)
    return () => window.removeEventListener('keydown', keydown)
  }, [document, selectedId, editing, expanded, sceneName, saving, loading, loaded])

  if (loading) return <Card loading />
  if (!loaded) return <Card><Empty description="无法读取场景，请确认场景存在且有访问权限"><Link to="/scada">返回场景列表</Link></Empty></Card>

  return <div className={`cloud-studio${expanded ? ' cloud-studio-expanded' : ''}${preview ? ' cloud-studio-preview' : ''}`}>
    <div className="studio-heading">
      <h1>{sceneName}</h1>
      {editing && <Space wrap>
        <Link to="/scada"><ArrowLeftOutlined /> 返回列表</Link>
        <Button icon={<EyeOutlined />} href={`/scada/${id}/preview`} target="_blank" rel="noopener noreferrer" title="在新标签页打开已保存的版本">预览</Button>
        <Button type="primary" icon={<SaveOutlined />} loading={saving} onClick={() => void save()}>保存组态</Button>
      </Space>}
    </div>
    <div className="studio-toolbar">
      <div className="studio-toolbar-group"><div className="studio-scene-icon"><CloudOutlined /></div><span className={`studio-save-state${dirty ? ' is-dirty' : ''}`}>{preview ? '运行预览' : dirty ? '● 未保存' : <><CheckCircleOutlined /> 已保存</>}</span></div>
      <div className="studio-toolbar-group">
        {editing && <>
        <Tooltip title="撤销 Ctrl+Z"><Button aria-label="撤销" type="text" icon={<UndoOutlined />} disabled={!editing || !history.past.length} onClick={() => changeHistory('undo')} /></Tooltip>
        <Tooltip title="重做 Ctrl+Shift+Z"><Button aria-label="重做" type="text" icon={<RedoOutlined />} disabled={!editing || !history.future.length} onClick={() => changeHistory('redo')} /></Tooltip>
        </>}
        <Select aria-label="画布缩放" size="small" value={zoom} style={{ width: 94 }} onChange={setZoom} options={[{ value: 'fit', label: preview ? '适应窗口' : '适应画布' }, ...[.25, .5, .75, 1, 1.25, 1.5].map(value => ({ value, label: `${value * 100}%` }))]} />
        <Tooltip title="展开工作区"><Button aria-label="展开工作区" type="text" icon={expanded ? <FullscreenExitOutlined /> : <FullscreenOutlined />} onClick={() => setExpanded(!expanded)} /></Tooltip>
        {editing && <>
        <Tooltip title="属性面板"><Button aria-label="显示属性面板" type="text" icon={<SettingOutlined />} onClick={() => setInspectorOpen(!inspectorOpen)} /></Tooltip>
        <Dropdown menu={{ items: [{ key: 'export', label: '导出组态 JSON', icon: <DownloadOutlined /> }, { key: 'import', label: '导入组态 JSON', icon: <UploadOutlined /> }], onClick: ({ key }) => { if (key === 'export') exportDocument(); else fileRef.current?.click() } }}><Button type="text" aria-label="导入导出组态"><DownloadOutlined /></Button></Dropdown>
        </>}
      </div>
    </div>
    <div className="studio-workbench" aria-busy={loading}>
      {editing && <aside className="studio-palette">
        <div className="studio-panel-title"><AppstoreOutlined /> 组件库 <span>{COMPONENT_DEFINITIONS.length}</span></div>
        <Input size="small" aria-label="搜索组态组件" placeholder="搜索组件" prefix={<SearchOutlined />} value={search} onChange={event => setSearch(event.target.value)} allowClear />
        <div className="studio-category-tabs">{GROUPS.map(item => <button key={item} className={group === item ? 'active' : ''} onClick={() => setGroup(item)}>{item}</button>)}</div>
        <div className="studio-component-library">{visibleDefinitions.map(def => <button key={def.type} className={`studio-palette-item palette-${def.type}`} draggable onDragStart={event => { event.dataTransfer.setData('application/x-easyiot-component', def.type); event.dataTransfer.effectAllowed = 'copy' }} onClick={() => addComponent(def.type)} title={`${def.description}，点击或拖入画布`}><span className="studio-palette-preview">{['gauge', 'ring', 'thermometer', 'level', 'pump', 'valve', 'fan', 'motor', 'conveyor', 'pipe', 'line', 'bar', 'area'].includes(def.type) ? <span className="studio-palette-thumbnail"><SceneRenderer component={{ id: `palette-${def.type}`, type: def.type, title: def.title, x: 0, y: 0, width: 240, height: 170, min: 0, max: 100, demoValue: 68, precision: 0, color: '#3b82f6' }} demo /></span> : def.icon}</span><strong>{def.title}</strong><small>{def.description}</small></button>)}</div>
        <div className="studio-palette-tip"><PlusOutlined /> 点击添加，拖拽自由排布</div>
      </aside>}
      <section className="studio-workspace">
        <div className="studio-canvas-info"><span>{sceneName}</span><Space size={8}>{demo && <Tag color="gold" bordered={false}>未绑定组件 · 示例数据</Tag>}{boundCount > 0 && <Tag color="blue" bordered={false}><LinkOutlined /> {boundCount} 个实时绑定</Tag>}<span>{document.width} × {document.height}</span></Space></div>
        <div className="studio-canvas-scroll" ref={scrollRef} onClick={() => setSelectedId(null)}>
          <div className="studio-canvas-sizer" style={{ width: document.width * scale, height: document.height * scale }}>
            <div ref={canvasRef} className={`studio-canvas${editing && document.showGrid ? ' with-grid' : ''}`} style={{ width: document.width, height: document.height, backgroundColor: document.background, transform: `scale(${scale})` }} onDragOver={event => { if (editing) { event.preventDefault(); event.dataTransfer.dropEffect = 'copy' } }} onDrop={event => { event.preventDefault(); const type = event.dataTransfer.getData('application/x-easyiot-component') as ComponentType; const rect = canvasRef.current?.getBoundingClientRect(); if (rect) addComponent(type, (event.clientX - rect.left) / scale, (event.clientY - rect.top) / scale) }}>
              {document.components.map((component, index) => <div key={component.id} className={`studio-object${editing ? ' is-editable' : ''}${editing && selectedId === component.id ? ' is-selected' : ''}`} data-component-id={component.id} data-component-type={component.type} aria-label={`${component.title}组件`} style={{ left: component.x, top: component.y, width: component.width, height: component.height, zIndex: index + 1 } as CSSProperties} onClick={event => { event.stopPropagation(); if (editing) { setSelectedId(component.id); setInspectorOpen(true) } }} onPointerDown={event => startGesture(event, component, 'move')} onPointerMove={moveGesture} onPointerUp={finishGesture} onPointerCancel={finishGesture}>
                <div className="studio-object-content" style={{ transform: component.rotation ? `rotate(${component.rotation}deg)` : undefined, pointerEvents: editing ? 'none' : 'auto' }}><SceneRenderer component={component} preview={!editing} demo={demo} /></div>
                {editing && selectedId === component.id && <><span className="studio-selection-caption">{component.title} · {Math.round(component.width)} × {Math.round(component.height)}</span><div className="studio-resize-handle" aria-label="调整组件尺寸" onPointerDown={event => startGesture(event, component, 'resize')} onPointerMove={moveGesture} onPointerUp={finishGesture} onPointerCancel={finishGesture} /></>}
              </div>)}
              {!document.components.length && <div className="studio-empty-canvas"><BorderOutlined /><h3>{editing ? '从一个组件开始' : '场景暂无组件'}</h3>{editing && <p>将左侧组件拖入画布，构建你的设备可视化场景</p>}</div>}
            </div>
          </div>
        </div>
        <div className="studio-statusbar"><span><span className="studio-status-dot" /> {editing ? '编辑模式' : '运行预览'} · {document.components.length} 个组件</span><span>{Math.round(scale * 100)}% {editing && <span className="studio-shortcut-hint">⌘ / Ctrl + S 保存 · 方向键微调</span>}</span></div>
      </section>
      {editing && inspectorOpen && <aside className="studio-inspector">
        <div className="studio-panel-title"><SettingOutlined /> {selected ? '组件属性' : '画布设置'}<span>{selected ? COMPONENT_DEFINITIONS.find(def => def.type === selected.type)?.title : 'SCENE'}</span></div>
        {selected ? <>
          <div className="studio-selected-summary"><span>{COMPONENT_DEFINITIONS.find(def => def.type === selected.type)?.icon}</span><div><strong>{selected.title}</strong><small>自由定位 · 数据驱动</small></div></div>
          <section><h4>基础属性</h4><label>组件名称<Input value={selected.title} aria-label="组件名称" maxLength={100} onChange={event => updateSelected({ title: event.target.value })} /></label><div className="studio-field-grid">{(['x', 'y', 'width', 'height'] as const).map(key => <label key={key}>{({ x: 'X 位置', y: 'Y 位置', width: '宽度', height: '高度' })[key]}<InputNumber size="small" aria-label={`组件${key}`} value={selected[key]} min={key === 'width' ? 32 : key === 'height' ? 24 : 0} max={key === 'x' || key === 'width' ? document.width : document.height} onChange={value => value !== null && updateSelected({ [key]: value })} /></label>)}</div><label>主题色<ColorPicker value={selected.color || '#2563eb'} showText onChangeComplete={color => updateSelected({ color: color.toHexString() })} /></label><label>旋转角度（°）<InputNumber size="small" value={selected.rotation || 0} min={-180} max={180} onChange={value => updateSelected({ rotation: value || 0 })} /></label></section>
          <section><h4><LinkOutlined /> 设备数据绑定</h4><label>设备<Select aria-label="绑定设备" allowClear showSearch optionFilterProp="label" placeholder="选择设备" value={selected.deviceId || undefined} options={devices.map(device => ({ value: device.id, label: `${device.name} · ${device.sn}` }))} onChange={id => updateSelected({ deviceId: id ?? null, propertyKey: null })} /></label><label>物模型属性<Select aria-label="绑定属性" allowClear placeholder="选择属性" disabled={!selected.deviceId} value={selected.propertyKey || undefined} options={properties.map(property => ({ value: property.propertyKey, label: `${property.name} (${property.propertyKey})` }))} onChange={key => { const property = properties.find(item => item.propertyKey === key); updateSelected({ propertyKey: key ?? null, unit: property?.unit || '', ...(property?.min != null ? { min: property.min } : {}), ...(property?.max != null ? { max: property.max } : {}) }) }} /></label><p className="studio-field-help">绑定后使用设备最新值；未绑定时可展示示例数据。</p></section>
          <section><h4>显示设置</h4><label>单位<Input size="small" value={selected.unit} placeholder="°C / MPa / %" onChange={event => updateSelected({ unit: event.target.value })} /></label><div className="studio-field-grid"><label>最小值<InputNumber value={selected.min ?? 0} onChange={value => updateSelected({ min: value ?? 0 })} /></label><label>最大值<InputNumber value={selected.max ?? 100} onChange={value => updateSelected({ max: value ?? 100 })} /></label><label>小数位<InputNumber min={0} max={6} value={selected.precision ?? 1} onChange={value => updateSelected({ precision: value ?? 1 })} /></label><label>示例值<InputNumber value={selected.demoValue ?? 65} onChange={value => updateSelected({ demoValue: value ?? 0 })} /></label></div>{selected.type === 'text' && <label>文本内容<Input.TextArea rows={3} value={selected.text} onChange={event => updateSelected({ text: event.target.value })} /></label>}{selected.type === 'image' && <label>图片地址<Input value={selected.imageUrl} placeholder="https://…" onChange={event => updateSelected({ imageUrl: event.target.value })} /></label>}{selected.type === 'button' && <><label>命令<Select value={selected.command || 'setProperty'} options={[{ value: 'setProperty', label: '设置属性' }, { value: 'reboot', label: '重启设备' }]} onChange={value => updateSelected({ command: value })} /></label><label>下发值<InputNumber value={typeof selected.commandValue === 'number' ? selected.commandValue : 1} onChange={value => updateSelected({ commandValue: value ?? 1 })} /></label></>}</section>
          <section><h4>图层操作</h4><Space wrap size={6}><Button size="small" icon={<CopyOutlined />} onClick={duplicateSelected}>复制</Button><Button size="small" icon={<ArrowUpOutlined />} onClick={() => reorderSelected(true)}>置顶</Button><Button size="small" icon={<ArrowDownOutlined />} onClick={() => reorderSelected(false)}>置底</Button><Button size="small" danger icon={<DeleteOutlined />} onClick={removeSelected}>移除</Button></Space></section>
        </> : <>
          <div className="studio-inspector-intro"><ExpandOutlined /><strong>设计你的可视化空间</strong><p>选中画布组件即可配置样式、尺寸和设备数据。</p></div>
          <section><h4>场景设置</h4><label>场景名称<Input disabled={saving} value={sceneName} maxLength={100} onChange={event => { draftRevision.current++; setSceneName(event.target.value) }} /></label><div className="studio-field-grid"><label>画布宽度<InputNumber min={320} max={4096} step={80} value={document.width} onChange={value => value !== null && resizeCanvas({ width: value })} /></label><label>画布高度<InputNumber min={320} max={4096} step={60} value={document.height} onChange={value => value !== null && resizeCanvas({ height: value })} /></label></div><label>背景颜色<ColorPicker value={document.background} showText onChangeComplete={color => edit({ ...document, background: color.toHexString() })} /></label><div className="studio-switch-field"><span>网格与吸附</span><Switch size="small" checked={document.showGrid} onChange={value => edit({ ...document, showGrid: value })} /></div><div className="studio-switch-field"><span>未绑定组件示例数据</span><Switch size="small" checked={demo} onChange={value => edit({ ...document, showDemoData: value })} /></div></section>
          <section><h4>场景模板</h4><button className="studio-template-mini" onClick={() => withUnsavedCheck(() => { edit(waterStationTemplate()) })}><span>◉</span><div><strong>智慧泵站</strong><small>水位 · 流量 · 工艺管路</small></div><PlusOutlined /></button><button className="studio-template-mini" onClick={() => withUnsavedCheck(() => { edit(factoryTemplate()) })}><span>▦</span><div><strong>智能制造</strong><small>产线 · 设备 · 能耗分析</small></div><PlusOutlined /></button></section>
        </>}
      </aside>}
    </div>
    <input ref={fileRef} type="file" accept="application/json,.json" hidden onChange={event => void importDocument(event.target.files?.[0])} />
  </div>
}
