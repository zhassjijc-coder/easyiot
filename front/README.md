# EasyIoT 前端 (front)

EasyIoT 物联网云平台前端，基于 **Vite + React 18 + TypeScript + Ant Design 5 + ECharts + react-grid-layout** 构建，采用现代白蓝色工作台风格，提供设备管理、实时看板与云组态编辑器。

## 启动

```bash
cd front
npm ci
npm run dev
```

- 开发服务器:`http://localhost:5173`
- 接口代理:`/api` 与 `/ws` 均代理到 `http://localhost:8080`(后端需先启动)
- 生产构建:`npm run build`(tsc 类型检查 + vite 打包),产物在 `dist/`

## 生产部署

[Docker 指南](../docs/DEPLOY_DOCKER.md) 提供包含前端的完整 Compose；[普通 Linux 指南](../docs/DEPLOY_LINUX.md) 提供 Nginx 安装、配置与静态文件发布。两者复用 [Nginx 模板](./nginx/default.conf.template)，支持 SPA 深链接、API 和 WebSocket 代理、静态资源缓存。前端部署在域名根路径。

前端 [Dockerfile](./Dockerfile) 使用 Node.js 22 构建并执行测试，最终镜像通过 Nginx 托管静态文件。部署后的检查步骤见 [部署测试](../docs/DEPLOYMENT_TESTING.md)。

## 内置账号

| 账号 | 密码 | 角色 |
| ---- | ------ | ------ |
| admin | admin123 | ADMIN |
| user | user123 | USER |

## 功能说明

### 登录
- 蓝色品牌展示区 + 白色登录表单，`POST /api/auth/login` 获取 JWT
- token 存 localStorage,axios 请求拦截器统一注入 `Authorization: Bearer <jwt>`
- 响应拦截器统一解包 `Result{code,message,data}`,非 200 报错,401 自动跳转登录页
- 路由守卫:未登录访问任意页面跳转 `/login`

### 布局
- 左侧白色响应式菜单：平台概览 / 产品管理 / 网关管理 / 设备管理 / 告警中心 / 数据看板 / 云组态
- 顶部：页面标题与面包屑、WebSocket 实时通道连接状态、用户信息/角色与退出登录

### 概览 Home
- 4 张统计卡：设备总数 / 在线 / 离线 / 活跃告警（`GET /api/stats/overview`），15 秒自动刷新
- 产品模型数量、24 小时遥测量、基于真实设备统计计算的在线率；失败时保留上次数据并提示
- 最新告警表格（`GET /api/alarms?size=6`）与云组态快捷入口

### 产品管理
- 产品表格:搜索、分页、新建/编辑/删除
- 物模型编辑抽屉:properties 数组可视化编辑(Key/名称/数据类型/单位/最小值/最大值,可增删行),`PUT /api/products/{id}/properties` 整体保存

### 设备管理
- 设备表格:名称/SN/产品/在线状态 Tag/最后在线时间
- 按产品、状态、关键字筛选;新建/编辑/删除;点击行进入详情
- 设备详情页:
  - 实时数据卡(WebSocket telemetry 实时刷新)
  - ECharts 实时折线(滚动保留最近 50 点)
  - 历史查询:选择属性 + 时间范围,`GET /api/devices/{id}/telemetry` 绘制曲线
  - 下发命令:`POST /api/devices/{id}/commands`(reboot / setProperty)

### 告警中心
- Tab 1 告警记录:分页列表、状态筛选、标记已处理(`PUT /api/alarms/{id}/handle`)
- Tab 2 告警规则:CRUD(产品/属性/操作符/阈值/级别/启用开关)

### 看板 Dashboard(亮点)
- react-grid-layout 可拖拽编辑器:左侧组件库(数值卡/实时折线/仪表盘/设备状态/告警列表),拖入或点击添加到画布
- 编辑模式:拖动标题栏移动、右下角调整大小、右侧属性面板绑定设备与属性
- 保存:`PUT /api/dashboards/{id}`(widgets 数组整体保存)
- 查看模式:组件通过 WebSocket 实时刷新(折线图预加载最近 30 分钟历史并滚动追加)
- 无看板时提示创建;支持多看板切换与删除

### 云组态 CloudConfiguration

- `/scada` 独立场景编辑器：24 种组件，覆盖数据展示、图表分析、工业设备、基础元素和交互控制
- 智慧泵站、智能制造两套模板，以及空白画布；自由拖拽、缩放、调整尺寸、复制、图层排序、撤销与重做
- 属性面板配置颜色、量程、单位、旋转角度，并绑定设备与物模型属性；真实数据与未绑定组件演示数据明确区分
- 场景保存到 `POST /api/cloud-scenes` / `PUT /api/cloud-scenes/{id}`，重新加载后恢复布局、样式和绑定
- 支持 JSON 导入导出；预览模式的控制开关和指令按钮在确认后调用设备命令接口
- 完整使用说明见 [云组态指南](../docs/CLOUD_CONFIGURATION.md)

### WebSocket 实时通道
- `src/websocket/realtime.ts`:自动重连(指数退避,最大 30s)、30s 心跳 ping、消息分发
- 消息落地到 zustand store(`src/store/realtime.ts`):最新 telemetry / 设备状态 / 实时告警,全局组件响应式消费

## 目录结构

```
front/
├─ src/
│  ├─ api/          # axios 封装 + REST 接口(按契约)
│  ├─ components/   # ECharts 通用封装
│  ├─ layouts/      # 主布局(侧边菜单/顶栏)
│  ├─ pages/        # 登录、概览、产品、网关、设备、告警、看板、云组态
│  ├─ scada/        # 云组态组件目录、模板、编辑历史、场景 API 与 SVG 渲染器
│  ├─ store/        # zustand:auth、realtime
│  ├─ websocket/    # 实时通道封装(重连/心跳/分发)
│  ├─ widgets/      # 看板组件渲染器
│  ├─ styles/       # 白蓝工作台、登录页与概览样式
│  ├─ theme.ts      # Ant Design 白蓝亮色主题配置
│  └─ types/        # API 契约类型定义
├─ vite.config.ts   # 端口 5173,/api 与 /ws 代理到 8080
└─ tsconfig.json
```
