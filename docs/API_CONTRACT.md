# EasyIoT API 参考

## 统一约定
- 基础路径: `/api`
- 统一响应: `{ "code": 200, "message": "success", "data": ... }`,非 200 为失败
- 认证: `Authorization: Bearer <jwt>`,除 `/api/auth/login` 外全部需要
- 分页响应 data: `{ "records": [...], "total": 100, "page": 1, "size": 10 }`
- 时间统一毫秒时间戳(epoch ms)
- 设备状态枚举: `OFFLINE / ONLINE` (扩展 `DISABLED`)
- 告警级别: `INFO / WARN / CRITICAL`;告警状态: `ACTIVE / HANDLED`

## 领域模型
- Product(产品/物模型): id, name, code(唯一), category, description, properties(JSON 数组: [{key,name,dataType:"NUMBER|BOOLEAN|STRING|ENUM",unit,min,max,enumValues?}], createdAt)
- Device(设备): id, name, sn(唯一), productId, status, enabled, description, lastOnlineTime, createdAt
- AlarmRule(告警规则): id, name, productId, propertyKey, operator(">","<",">=","<=","==","!="), threshold(number), level, enabled, description
- AlarmRecord(告警记录): id, ruleId, ruleName, deviceId, deviceName, productName, propertyKey, value, operator, threshold, level, status, createdAt, handledAt
- Dashboard(看板): id, name, description, widgets(JSON 数组,见下), ownerUserId, createdAt, updatedAt
- Widget JSON: `{ "i":"uuid", "type":"valueCard|lineChart|gauge|deviceStatus|alarmList", "title":"温度", "deviceId":1, "propertyKey":"temperature", "x":0,"y":0,"w":6,"h":4 }`

## REST API
### Auth
- POST /api/auth/login  body `{username,password}` → data `{token, user:{id,username,role}}`
- GET  /api/auth/me → 当前用户
- 默认管理员为 `admin / admin123`。仅在启用演示数据时，才会初始化普通示例账号 `user / user123`。

### 普通用户管理

以下接口仅管理员可用。响应包含 `id`、`username`、`realName` 和 `createdAt`。

- `GET /api/users` · `GET /api/users/{id}`
- `POST /api/users`，请求体为 `{username,realName,password}`。
- `PUT /api/users/{id}`，请求体同上。省略或留空密码时保留原密码。
- `DELETE /api/users/{id}`，删除账号并保留该账号创建的看板和场景。重置密码或删除账号后，原有会话失效。

### Product(产品与物模型)
- GET    /api/products?page=&size=&keyword=
- POST   /api/products            body: {name,code,category,description}
- PUT    /api/products/{id}
- DELETE /api/products/{id}
- GET    /api/products/{id}       → 含 properties
- PUT    /api/products/{id}/properties  body: properties 数组整体保存

### Device
- GET    /api/devices?page=&size=&productId=&keyword=&status=
- POST   /api/devices             body: {name,sn,productId,description}
- PUT    /api/devices/{id}
- DELETE /api/devices/{id}
- GET    /api/devices/{id}        → 含 product
- GET    /api/devices/{id}/realtime → `{deviceId, sn, status, values:{temperature:25.6,...}, lastOnlineTime}`
- GET    /api/devices/{id}/telemetry?propertyKey=temperature&start=ms&end=ms → `[{propertyKey, value, ts}]` (按 ts 升序)
- POST   /api/devices/{id}/commands  body: {command:"reboot"|"setProperty", params:{}} → 平台下发(MQTT publish 到 iot/device/{sn}/command),返回 {messageId}

### Alarm
- GET    /api/alarm-rules?page=&size= ; POST /api/alarm-rules ; PUT /api/alarm-rules/{id} ; DELETE /api/alarm-rules/{id}
- GET    /api/alarms?page=&size=&deviceId=&status= ; PUT /api/alarms/{id}/handle

### Dashboard
- GET    /api/dashboards (当前用户可见: admin 全部, user 自己的)
- GET    /api/dashboards/summaries (列表概览，包含名称、描述和更新时间)
- POST   /api/dashboards  body {name,description,widgets:[]}
- GET    /api/dashboards/{id}
- PUT    /api/dashboards/{id}   body {name,description,widgets:[]}  (widgets 整体保存)
- DELETE /api/dashboards/{id}

### 统计
- GET /api/stats/overview → `{deviceTotal, deviceOnline, deviceOffline, alarmActive, productCount, telemetryCount24h}`

## WebSocket
- 端点: `ws://host:8080/ws/realtime?token=<jwt>`(原生 WebSocket,不用 STOMP)
- 服务端推送 JSON:
  - `{type:"telemetry", deviceId, sn, values:{temperature:25.6}, ts}`
  - `{type:"status", deviceId, sn, status:"ONLINE"|"OFFLINE", ts}`
  - `{type:"alarm", alarm:{...AlarmRecord}, ts}`
- 客户端可发 `{type:"ping"}` 保活,服务端回 `{type:"pong"}`
- 推送策略:服务端维护在线连接列表,telemetry 全量广播(第一版),后续可按订阅过滤

## MQTT 设备接入(内嵌 Broker)
- 平台内嵌 MQTT Broker,端口 1883(可配 `iot.mqtt.port`)
- 设备上报: topic `iot/device/{sn}/data`,payload `{"sn":"...","timestamp":ms,"data":{"temperature":25.6}}`
- 设备上下线: MQTT CONNECT/DISCONNECT 事件驱动设备状态(按 clientId 或 username = sn 识别)
- 平台下发: topic `iot/device/{sn}/command`
- 设备遥测字段若在产品物模型中定义则按物模型校验/补全,未定义字段原样保留

## 数据存储
- MySQL：用户、设备、网关、告警、看板、云组态与遥测待写队列；选用 MySQL 存储时，传感器历史读写 `iot_telemetry`；选用 TDengine 时仅查询该时序库，切换不搬运数据。
- TDengine：默认遥测历史存储。设备/属性分子表，相同设备、属性、毫秒时间戳为同一采样点；重复写入更新该点。历史查询接口保持不变；写入异步重试，历史与统计最终一致，详见 [混合存储](TDENGINE.md)。
- 内存：设备最新实时值，重启后等待重新上报；当前没有 Redis 实现。
- 告警引擎: 遥测到达后匹配启用中的规则,触发即写 AlarmRecord 并 WebSocket 推送

## 设备接入三层架构(网关层 → 通道层 → 采集,当前推荐)
设备接入重构为 **网关层(选协议+协议配置)→ 通道层(自定义点位+绑定设备 SN)→ 采集接收数据**。协议栈(ModbusTcpClient / ModbusPointMapping / 数据类型解码编码)与统一接入管道(IngestService)直接复用。

### 网关(iot_gateway)
字段:`id, name, protocol("MQTT"|"MODBUS_TCP_SERVER"|"MODBUS_TCP"), config(JSON), status("STOPPED"|"RUNNING"|"ERROR"), lastError, enabled, createdAt, updatedAt`
- MODBUS_TCP_SERVER（设备主动连接）config `{"heartbeatFormat":"TEXT","heartbeat":"GW01","heartbeatTimeoutSec":90,"unitId":1,"pollIntervalMs":3000,"timeoutMs":2500}`。心跳支持 TEXT / HEX，2–128 字节，不得重复或互为前缀。详见 [Modbus 接入](MODBUS.md)。
- MODBUS_TCP（系统主动连接）config:`{"host":"127.0.0.1","port":15020,"unitId":1,"pollIntervalMs":3000,"timeoutMs":2500}`
- MQTT config:`{"brokerHost":"...","brokerPort":1883,"username":"","password":"","clientId":"","subscribeTopics":["iot/device/+/data"],"qos":1}` —— 支持连接任意外部 Broker(也含指向本平台内嵌 Broker)
- 指向内嵌 Broker 的 MQTT 网关:与平台内置订阅(`iot/device/+/data`)重复的主题自动跳过订阅(日志说明,防数据双写);其余主题(如 `demo/+/data`)正常订阅;全部重复则不建立客户端
- 应用启动时自动 start 所有 enabled 网关;新建 enabled 网关也会自动启动;重复启动不重建连接。修改网关配置会重启运行中的网关。服务端模式修改通道时保留连接，下次轮询生效

### 通道(iot_channel)
字段:`id, gatewayId, name, deviceSn(绑定设备 SN,数据归属), points(JSON 数组), enabled, createdAt, updatedAt`
- 两种 Modbus TCP 模式共用点位:`{"propertyKey":"temperature","functionCode":3,"registerAddress":0,"registerLength":2,"modbusDataType":"FLOAT32","byteOrder":"ABCD","bitIndex":null,"scale":1.0}`(同功能码连续地址自动合并批量读)
- MQTT 点位:`{"propertyKey":"temperature","path":"data.temperature","dataType":"NUMBER"}`(path 点分路径取 JSON 字段,dataType NUMBER/BOOLEAN/STRING/ENUM;未定义 points 的通道把 payload.data 整体透传,保持旧行为)

### Gateway/Channel REST API
- `GET    /api/gateways?page=&size=&keyword=` · `GET /api/gateways/all`
- `POST   /api/gateways` body `{name,protocol,config,enabled}`(enabled=true 自动启动)
- `GET/PUT/DELETE /api/gateways/{id}`(PUT 后运行中网关自动重启)
- `POST   /api/gateways/{id}/start` · `POST /api/gateways/{id}/stop`
- `GET    /api/gateways/{id}/runtime` → `{status,lastError,runtimeInfo:{lastPollAt,successCount,failCount,channels:[{id,name,deviceSn,lastValue}]}}`
- `GET/POST /api/gateways/{id}/channels`;`GET/PUT/DELETE /api/channels/{id}`(points 随通道整体保存)

### 采集与命令路由(运行时)
- MODBUS_TCP_SERVER 网关由 Netty 监听，按首个心跳绑定当前连接。列表的 `connection` 与运行状态的 `runtimeInfo` 返回 listenPort、connected，在线时还包括 remoteIp、remotePort、connectedAt、lastHeartbeatAt（毫秒）。RUNNING 表示监听任务已启动，connected 表示设备已连接。断开或心跳超时后等待重连，离线命令不会排队或转发到其他协议。
- MODBUS_TCP 网关:按 config 连接,轮询其通道点位,解码后 `IngestService.ingest(通道.deviceSn, ts, values)`;连续 ≥3 次失败 → 通道设备全部 deviceOffline + 网关 status=ERROR+lastError,成功恢复 RUNNING
- MQTT 网关:Paho 客户端连接 config 指定的 Broker 并订阅 subscribeTopics;从 topic 分段或 payload.sn 解析 SN,匹配 deviceSn 相同的通道,按 points.path 提取后 ingest
- 命令下发(POST /api/devices/{id}/commands):按设备 SN 反查通道→网关 —— 两种 Modbus TCP 网关按通道点位映射写寄存器(FC05/FC06/FC16,含 scale 反向);MQTT 网关向该网关 Broker 发布 `iot/device/{sn}/command`(指向内嵌 Broker 时复用平台内置链路)。无网关时:MQTT 产品走内嵌 Broker 兜底,两种 Modbus TCP 产品报错(必须经网关)

### 设备 API 变更
- 设备列表/详情新增 `gatewayName` 字段(按通道 deviceSn 反查,轻量实现,未接入网关为 null)
- 设备上的 `modbusHost/modbusPort/unitId/pollIntervalMs` 列保留但**不再使用**(轮询/命令一律走网关);前端设备表单已移除这四项输入

### 数据库与种子
`iot_gateway`、`iot_channel` 建表(IF NOT EXISTS)+ 种子(INSERT IGNORE 守卫,两份 schema.sql 同步):
- 网关「本地Modbus模拟器」(MODBUS_TCP 127.0.0.1:15020,enabled,启动自动拉起),通道绑定 `MB-SIM-001`:temperature(FLOAT32/FC03/地址0/ABCD)、humidity(UINT16/FC03/地址2/scale 0.1)、int32val(INT32/地址4)、uint32val(UINT32/地址6)
- 网关「内嵌MQTT」(MQTT 127.0.0.1:1883,subscribeTopics `iot/device/+/data`)**enabled=0 仅作示例**(运行时重复主题跳过机制 + 种子禁用双保险)

## Modbus TCP 接入(v2,设备级直连,已被网关层取代)
> 注意:本节描述的"协议挂产品 / 连接参数挂设备"方式已被上述网关层取代,以下字段与行为仅作兼容保留(轮询与命令一律走网关)。

平台作为 **Modbus TCP 主站**主动轮询从站设备(PLC 场景),协议栈自研(`com.easyiot.modbus`,无第三方 Modbus 依赖),遥测复用统一接入管道(入库 / 告警 / WebSocket / 设备自动 ONLINE)。

### 协议字段
- Product 新增 `protocol`(varchar(20),默认 `MQTT`,可选 `MODBUS_TCP`),在产品列表/详情/创建/更新中透传。
- Device 新增 4 个字段,在设备创建/更新/详情中透传:
  - `modbusHost`(varchar,从站 IP,MODBUS_TCP 设备必填)
  - `modbusPort`(int,默认 502)
  - `unitId`(int,从站地址,默认 1)
  - `pollIntervalMs`(int,轮询周期毫秒,默认 3000)

### 物模型属性新增可选字段(properties JSON 每项,仅 MODBUS_TCP 产品使用)
| 字段 | 说明 |
| --- | --- |
| `functionCode` | 采集功能码:1 读线圈 / 2 读离散输入 / 3 读保持寄存器 / 4 读输入寄存器 |
| `registerAddress` | 寄存器/线圈起始地址 |
| `registerLength` | 寄存器字数,默认按数据类型推算 |
| `modbusDataType` | `INT16` `UINT16` `INT32` `UINT32` `FLOAT32` `INT64` `UINT64` `BOOL` `BIT` `STRING` |
| `byteOrder` | `ABCD`(默认) `CDAB` `BADC` `DCBA`,对 32/64 位类型生效(不同厂家 PLC 大小端适配) |
| `bitIndex` | BIT 类型时寄存器内的位序号(0 = LSB) |
| `scale` | 可选缩放:解码后 value = raw × scale(如寄存器 555、scale 0.1 → 55.5);写命令反向 ÷scale |

### 轮询行为
- 轮询器每 1s 扫描 `protocol='MODBUS_TCP'` 且 enabled 的设备,按各自 `poll_interval_ms` 到期才轮询。
- 一次轮询 = 该设备所有点位按功能码分组、同 FC 连续地址合并批量读,解出 `propertyKey→value` 后调用统一接入管道(与 MQTT 上报等价:遥测入库、告警、WebSocket 推送、设备自动 ONLINE)。
- 轮询连续失败 ≥3 次 → 设备置 `OFFLINE`(WebSocket 推送 status);成功后清零。内置遥测模拟器跳过 MODBUS_TCP 设备。

### 命令下发(POST /api/devices/{id}/commands)
对 `protocol='MODBUS_TCP'` 的设备走 Modbus 写寄存器路径(响应结构不变,仍返回 `{messageId}`):
- `command=setProperty` 且 params 为 `{propertyKey: value}`:按该属性的点位映射写入 —— BOOLEAN→FC05 写线圈;数值→按 `modbusDataType` 编码(含字节序与 scale 反向)写入 `registerAddress`,单字 FC06 / 多字 FC16;BIT 为读改写。
- `command=reboot` 等其他命令:仅记录日志并返回 messageId(无寄存器操作)。
- 无对应点位映射的属性跳过;连接失败抛错(命令不落寄存器)。

### 数据库迁移
`iot_product.protocol`、`iot_device.modbus_host/modbus_port/unit_id/poll_interval_ms` 以 `ALTER TABLE ADD COLUMN` 增量迁移(两份 schema.sql:backend/sqls/ 与 src/main/resources/db/)。MySQL 8 不支持 `ADD COLUMN IF NOT EXISTS`，脚本先查 `information_schema`，仅缺列时执行 DDL；当前 `continue-on-error=false`，真实初始化错误会阻止启动。种子数据含示例产品 `MB-TEMP`(Modbus温度传感器,temperature: FLOAT32/FC03/地址0/ABCD;humidity: UINT16/FC03/地址2/scale 0.1)。

### 联调工具
`backend/tools/modbus-slave-sim.mjs`:零依赖 Node 原生 net 实现的 Modbus TCP 从站模拟器,`node tools/modbus-slave-sim.mjs [port]`(默认 15020,unitId=1),寄存器布局含 FLOAT32 温度(随机游走 20~30)、UINT16 湿度×10、INT32(-15)、UINT32(4000000000),支持 FC01/02/03/04/05/06/16,写操作打印日志。
