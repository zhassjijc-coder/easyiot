import type { SceneComponent, SceneDocument } from './types'
import { createId } from '@/utils/id'

function component(type: SceneComponent['type'], title: string, x: number, y: number, width: number, height: number, extra: Partial<SceneComponent> = {}): SceneComponent {
  return { id: createId(), type, title, x, y, width, height, color: '#2563eb', min: 0, max: 100, precision: 1, demoValue: 68, ...extra }
}

export function waterStationTemplate(): SceneDocument {
  return { version: 1, width: 1440, height: 900, background: '#f5f8ff', showGrid: false, components: [
    component('text', '智慧泵站 · 运行总览', 40, 28, 990, 70, { text: '智慧泵站 · 运行总览' }),
    component('clock', '系统时间', 1088, 28, 312, 70),
    component('metric', '累计供水量', 40, 118, 320, 112, { demoValue: 1286.4, unit: 'm³', color: '#2563eb' }),
    component('metric', '瞬时流量', 387, 118, 320, 112, { demoValue: 86.2, unit: 'm³/h', color: '#0891b2' }),
    component('metric', '管网压力', 734, 118, 320, 112, { demoValue: 0.42, unit: 'MPa', precision: 2, color: '#6366f1' }),
    component('status', '泵站运行状态', 1080, 118, 320, 112, { demoValue: 1, color: '#10b981' }),
    component('rectangle', '工艺区背景', 40, 258, 990, 340, { color: '#ffffff' }),
    component('text', '供水工艺流程', 68, 278, 700, 44, { text: '供水工艺流程' }),
    component('pipe', '供水管道', 248, 437, 590, 42, { demoValue: 1, color: '#60a5fa' }),
    component('level', '清水池液位', 82, 334, 170, 238, { demoValue: 72, unit: '%', color: '#38bdf8' }),
    component('pump', '1# 增压泵', 294, 348, 198, 200, { demoValue: 1 }),
    component('valve', '调节阀', 518, 363, 144, 171, { demoValue: 1, color: '#0891b2' }),
    component('gauge', '出口压力', 725, 328, 250, 240, { demoValue: 42, unit: '%', color: '#2563eb' }),
    component('ring', '设备健康度', 1058, 258, 342, 340, { demoValue: 96.8, unit: '%', color: '#10b981' }),
    component('line', '流量变化趋势', 40, 626, 664, 238, { demoValue: 86.2, unit: 'm³/h' }),
    component('bar', '能耗分析', 732, 626, 668, 238, { demoValue: 62, unit: 'kWh', color: '#6366f1' }),
  ] }
}

export function factoryTemplate(): SceneDocument {
  return { version: 1, width: 1440, height: 900, background: '#f5f8ff', showGrid: false, components: [
    component('text', '智能制造 · 产线监控', 40, 28, 980, 70, { text: '智能制造 · 产线监控' }),
    component('clock', '系统时间', 1090, 28, 310, 70),
    component('metric', '今日产量', 40, 118, 320, 112, { demoValue: 2840, precision: 0, unit: '件' }),
    component('metric', '设备温度', 387, 118, 320, 112, { demoValue: 36.8, unit: '°C', color: '#f59e0b' }),
    component('ring', '设备稼动率', 734, 118, 320, 220, { demoValue: 92.4, unit: '%', color: '#10b981' }),
    component('status', '产线状态', 1080, 118, 320, 112, { demoValue: 1, color: '#10b981' }),
    component('rectangle', '产线背景', 40, 258, 665, 340, { color: '#ffffff' }),
    component('text', '装配产线 A', 68, 280, 480, 44, { text: '装配产线 A' }),
    component('conveyor', '输送带', 76, 394, 580, 158, { demoValue: 1 }),
    component('fan', '排风设备', 750, 370, 300, 230, { demoValue: 1, color: '#0891b2' }),
    component('thermometer', '车间温度', 1080, 258, 150, 340, { demoValue: 26.5, unit: '°C', max: 50 }),
    component('motor', '驱动电机', 1250, 298, 150, 268, { demoValue: 1 }),
    component('area', '产量趋势', 40, 626, 664, 238, { demoValue: 80, unit: '件' }),
    component('dataTable', '设备数据', 732, 626, 668, 238),
  ] }
}
