import type { ComponentDefinition } from './types'

/** The catalog also defines the initial canvas size of each component. */
export const COMPONENT_DEFINITIONS: ComponentDefinition[] = [
  { type: 'metric', title: '数值卡片', group: '数据展示', description: '实时数值、单位与数据来源', width: 240, height: 150, icon: '123' },
  { type: 'gauge', title: '弧形仪表', group: '数据展示', description: '可配置量程的精密仪表', width: 240, height: 210, icon: '◴' },
  { type: 'ring', title: '环形进度', group: '数据展示', description: '百分比与完成度展示', width: 220, height: 210, icon: '◉' },
  { type: 'thermometer', title: '温度计', group: '数据展示', description: '随测量值变化的温度刻度', width: 180, height: 260, icon: '♨' },
  { type: 'level', title: '液位水箱', group: '数据展示', description: '动态液位与水波效果', width: 220, height: 270, icon: '▱' },
  { type: 'status', title: '设备状态', group: '数据展示', description: '设备在线状态或属性运行状态', width: 240, height: 130, icon: '●' },
  { type: 'indicator', title: '状态指示灯', group: '数据展示', description: '工业信号灯与运行反馈', width: 160, height: 160, icon: '◌' },
  { type: 'alarmList', title: '告警列表', group: '数据展示', description: '实时告警等级、设备与事件', width: 420, height: 240, icon: '!' },
  { type: 'dataTable', title: '点位数据表', group: '数据展示', description: '设备全部属性的实时数据', width: 360, height: 240, icon: '≡' },
  { type: 'line', title: '实时折线', group: '图表分析', description: '最近 30 分钟历史与实时趋势', width: 420, height: 240, icon: '⌁' },
  { type: 'bar', title: '柱状趋势', group: '图表分析', description: '按时间比较测量值', width: 420, height: 240, icon: '▥' },
  { type: 'area', title: '面积趋势', group: '图表分析', description: '平滑曲线与渐变填充', width: 420, height: 240, icon: '◿' },
  { type: 'pump', title: '离心水泵', group: '工业设备', description: '叶轮旋转与运行反馈', width: 240, height: 210, icon: '⎋' },
  { type: 'valve', title: '管道阀门', group: '工业设备', description: '开关阀状态与管道连接', width: 210, height: 190, icon: '⋈' },
  { type: 'fan', title: '工业风机', group: '工业设备', description: '旋转叶片与通风状态', width: 210, height: 220, icon: '✣' },
  { type: 'motor', title: '驱动电机', group: '工业设备', description: '电机转子与工作状态', width: 240, height: 190, icon: '▣' },
  { type: 'conveyor', title: '传送带', group: '工业设备', description: '连续输送与运转动效', width: 330, height: 170, icon: '⇢' },
  { type: 'pipe', title: '流动管道', group: '工业设备', description: '可旋转管道与流向动画', width: 300, height: 90, icon: '━' },
  { type: 'clock', title: '数字时钟', group: '基础元素', description: '北京时间与完整日期', width: 260, height: 140, icon: '◷' },
  { type: 'text', title: '标题文本', group: '基础元素', description: '空间标题与说明文字', width: 360, height: 90, icon: 'T' },
  { type: 'image', title: '图片容器', group: '基础元素', description: '设备图片、工艺底图与图标', width: 300, height: 220, icon: '▧' },
  { type: 'rectangle', title: '区域面板', group: '基础元素', description: '工艺区域与视觉分组', width: 360, height: 240, icon: '□' },
  { type: 'switch', title: '控制开关', group: '交互控制', description: '确认后向绑定设备下发属性命令', width: 240, height: 150, icon: '⏽' },
  { type: 'button', title: '指令按钮', group: '交互控制', description: '可配置属性值与设备命令', width: 220, height: 150, icon: '↗' },
]
