# EasyIoT 平台后端 (easy-iot-backend)

Spring Boot 3 单体模块化 IoT 平台后端:**内嵌 MQTT Broker、统一遥测接入管道、规则告警引擎、实时 WebSocket 推送、内置设备模拟器**,采用 MySQL 业务库 + TDengine 遥测库；传感器历史可通过配置在 MySQL 与 TDengine 之间切换，选择哪个库就读写哪个库。

## 技术栈

| 组件 | 版本 | 职责 |
| --- | --- | --- |
| Java / Maven | 17 / 3.6+ | 运行与构建 |
| Spring Boot | 3.2.x | Web / WebSocket / 事务 / 调度 |
| MyBatis-Plus | 3.5.7 | ORM + 分页 |
| MySQL | 8.x | 业务数据、告警、云组态与遥测待写队列 |
| TDengine | 3.x | 遥测历史；通过 taosAdapter REST 连接，无本地驱动依赖 |
| Moquette | 0.17 | 内嵌 MQTT Broker(平台即 Broker) |
| Eclipse Paho | 1.2.5 | 平台侧 MQTT 客户端(订阅上报 / 下发命令) |
| jjwt | 0.12.x | JWT 认证(REST 拦截器 + WebSocket 握手) |
| spring-security-crypto | — | BCrypt 密码(未引入完整 Spring Security) |

## 工程结构

```text
com.easyiot
├── common          Result 统一响应 / PageVO 分页 / BizException / 全局异常处理
├── auth            JwtUtil / AuthInterceptor / UserContext(ThreadLocal)
├── config          Web / WebSocket / MyBatis-Plus / Bean 配置
├── controller      Auth / Product / Device / Alarm / Dashboard / Stats
├── service         业务层
│   ├── IngestService        遥测接入核心(唯一入口)
│   ├── ProductService       产品 + 物模型(属性 JSON 整体保存,字段统一为 propertyKey)
│   ├── DeviceService        设备 / 实时值 / 历史 / 命令下发
│   ├── AlarmRuleService / AlarmRecordService
│   ├── DashboardService     看板(admin 全量 / user 仅本人)
│   └── StatsService
├── mapper          MyBatis-Plus Mapper
├── entity          User / Product / Device / Telemetry / AlarmRule / AlarmRecord / Dashboard
├── state           StateStore 接口 + InMemoryStateStore(预留 Redis 实现)
├── mqtt            EmbeddedMqttBroker / DeviceSessionInterceptor / PlatformMqttClient / CommandService
├── websocket       RealtimeWebSocketHandler / RealtimePushService
└── simulator       TelemetrySimulator(按物模型生成遥测)
```

## 核心数据流

```text
                    ┌─ 真实设备(MQTT :1883)
设备接入 ───────────┤
                    └─ TelemetrySimulator(每 3s,按物模型)
                            │
                            ▼
        MQTT: iot/device/{sn}/data  ──>  PlatformMqttClient(回环订阅)
                            │
                            ▼
                     IngestService(唯一接入口)
                     ├─ 0. 收到遥测 → 设备置 ONLINE + lastOnlineTime(状态变化则推送)
                     ├─ 1. MySQL 事务提交后更新 StateStore 实时值
                     ├─ 2. 事务内写 MySQL outbox → 后台重试写 TDengine（幂等）
                     ├─ 3. 告警引擎: 匹配启用规则 → AlarmRecord(同规则+设备+属性 ACTIVE 去重)
                     └─ 4. RealtimePushService → WebSocket 广播 telemetry / alarm

设备上下线: Moquette BrokerInterceptor
   CONNECT  → clientId/username = SN → ONLINE + WebSocket status
   DISCONNECT / 连接丢失 → OFFLINE + WebSocket status

命令下发: REST → CommandService → Paho publish iot/device/{sn}/command
```

> 注意:模拟器开启时设备状态由"收到遥测"驱动(模拟器就是设备);要演示真实 MQTT 断开 → OFFLINE,请关闭模拟器(`IOT_SIMULATOR_ENABLED=false`)。

## Modbus TCP 接入

> 设备接入已重构为三层架构:**网关层(协议+协议配置 `iot_gateway`)→ 通道层(自定义点位+绑定设备 SN `iot_channel`)→ 采集**。Modbus 采集/命令一律经网关执行(连接参数来自网关 config,点位来自通道 points),设备上的 modbusHost 等字段仅保留兼容、不再使用;MQTT 网关支持连接任意外部 Broker。运行时由 `com.easyiot.runtime.GatewayRuntimeManager` 管理:启动自动拉起 enabled 网关,MODBUS_TCP 建轮询任务、MQTT 建 Paho 客户端订阅;连续 3 次采集失败置设备 OFFLINE + 网关 ERROR,恢复自动回 RUNNING。API 见 `docs/API_CONTRACT.md`(网关管理页:前端 `/gateways`)。

平台作为 **Modbus TCP 主站**主动轮询从站(PLC/网关场景),与 MQTT 的"设备主动上报"互补。协议栈自研(无第三方依赖):MBAP 头 + FC01/02/03/04(读)/ FC05/06/16(写),按需连接、2.5s 超时。

- **协议挂在产品上**:`protocol = MQTT | MODBUS_TCP`
- **连接参数配置在网关**:`host / port(默认502) / unitId(默认1) / pollIntervalMs(默认3000)`；设备旧连接字段仅保留兼容
- **点位自定义定位**:通道 `points` 配置 `functionCode(01/02/03/04) + registerAddress + registerLength + modbusDataType + byteOrder + bitIndex`，通道绑定设备 SN；同功能码连续地址自动合并批量读
- **数据类型**:INT16 / UINT16 / INT32 / UINT32 / FLOAT32 / INT64 / UINT64 / BOOL / BIT / STRING,解码支持 `scale` 工程量换算
- **字节序**:`ABCD`(大端,默认)/ `CDAB` / `BADC` / `DCBA`,适配不同厂家 PLC 大小端(32/64 位类型)
- **数据复用**:轮询解码后走 `IngestService.ingest` —— 遥测入库、告警、WebSocket 推送、设备自动 ONLINE 与 MQTT 链路完全一致;连续 3 次轮询失败置 OFFLINE
- **命令下发**:`setProperty` 按通道点位写入，FC1 的 BOOL 使用 FC05，FC3 的 BOOL 使用 FC06 值 0/1，数值使用 FC06/FC16 并反向换算 scale；只读点位、未知属性、非法值和 `reboot` 等不支持命令被明确拒绝

从站模拟器(零依赖 Node):

```bash
node tools/modbus-slave-sim.mjs [port]   # 默认 15020,unitId=1
# 寄存器表: 0-1 FLOAT32 温度(随机游走20~30) · 2 UINT16 湿度×10
#           4-5 INT32 负数(验证符号)   · 6-7 UINT32 大数(验证无符号)
# 配合种子产品 MB-TEMP：网关地址设置为可达的 127.0.0.1:15020，
# 通道绑定设备 SN 并配置采集点位；Docker 内回环地址指向容器自身。
```

## 日志体系

日志按 **年-月-日 文件夹**落盘(`logs/{yyyy-MM-dd}/`,保留 30 天,可用 `LOG_HOME` 环境变量改根目录),由 `logback-spring.xml` 配置:

| 文件 | 内容 |
| --- | --- |
| `logs/2026-09-06/app.log` | 业务日志(按天滚动) |
| `logs/2026-09-06/device-raw.log` | **设备原始报文**:Modbus TCP 完整帧十六进制(TX/RX,含事务 ID/功能码/寄存器数据)、MQTT 收发原文(topic + payload,超长截断 2048 字符)、设备会话事件 |
| `logs/2026-09-06/error.log` | 仅 ERROR 级别 |

原始报文由 `com.easyiot.common.RawProtocolLogger`(logger 名 `DEVICE_RAW`)输出,示例:

```text
MODBUS TX-> 127.0.0.1:15020 unitId=1 hex=00 01 00 00 00 06 01 03 00 00 00 03
MODBUS <-RX 127.0.0.1:15020 unitId=1 hex=00 01 00 00 00 09 01 03 06 41 A8 9B 7E 01 A4
MQTT <-RX rawdemo/TH-002/data payload={"sn":"TH-002","data":{"temperature":37.7}}
MQTT TX-> iot/device/TH-002/command payload={"messageId":"...","command":"setProperty",...}
```

`41 A8 9B 7E` 即温度 FLOAT32 大端原始字节,可直接对照设备侧寄存器排查问题。

## 快速启动

```bash
# 1. 准备 MySQL(默认 root/root@localhost:3306,库自动创建)
# 2. 安装并启动 TDengine / taosAdapter，设置 IOT_TDENGINE_PASSWORD（见 ../docs/TDENGINE.md）
#    仅做原有本地演示可显式设置 IOT_TELEMETRY_STORE=mysql
# 3. 启动
mvn spring-boot:run
# 或
mvn package && java -jar target/easy-iot-backend-1.0.0.jar
```

启动后:

- REST API:`http://localhost:8080/api/...`
- 内嵌 MQTT Broker:`localhost:1883`
- WebSocket:`ws://localhost:8080/ws/realtime?token=<jwt>`
- 启动执行建表/增量列与必需管理员初始化；`IOT_DEMO_DATA_ENABLED=true` 时才事务执行一次演示脚本，删除演示后不补建；真实 SQL 错误阻止启动，部署后仍需验收

内置账号(BCrypt):

| 账号 | 密码 | 角色 |
| --- | --- | --- |
| admin | admin123 | ADMIN |
| user（仅可选演示初始化） | user123 | USER |

## MQTT 接入协议

| Topic | 方向 | Payload |
| --- | --- | --- |
| `iot/device/{sn}/data` | 设备 → 平台 | `{"sn":"TH-001","timestamp":1700000000000,"data":{"temperature":25.6,"humidity":60}}` |
| `iot/device/{sn}/command` | 平台 → 设备 | `{"messageId":"uuid","command":"reboot","params":{},"timestamp":...}` |

- 设备身份:`clientId` 或 `username` 填设备 SN,连接即上线,断开即离线
- Broker 允许匿名连接(演示默认;生产环境建议接入认证,见 Moquette `Authenticator` 扩展点)
- 用 mosquitto 客户端模拟:

```bash
mosquitto_pub -h localhost -p 1883 -i TH-001 -u TH-001 \
  -t iot/device/TH-001/data \
  -m '{"sn":"TH-001","timestamp":1700000000000,"data":{"temperature":29.5,"humidity":55}}'
# temperature > 28 会触发种子告警规则(温度过高告警, CRITICAL)
```

## REST API 一览

统一响应 `{"code":200,"message":"success","data":...}`,分页 `data = {records,total,page,size}`,除登录外均需 `Authorization: Bearer <jwt>`。完整契约见 `docs/API_CONTRACT.md`。

| 模块 | 接口 |
| --- | --- |
| Auth | `POST /api/auth/login` · `GET /api/auth/me` |
| Product | `GET/POST /api/products` · `GET/PUT/DELETE /api/products/{id}` · `PUT /api/products/{id}/properties` |
| Device | `GET/POST /api/devices` · `GET/PUT/DELETE /api/devices/{id}` · `GET /api/devices/{id}/realtime` · `GET /api/devices/{id}/telemetry?propertyKey=&start=&end=` · `POST /api/devices/{id}/commands` |
| Alarm | `GET/POST /api/alarm-rules` · `PUT/DELETE /api/alarm-rules/{id}` · `GET /api/alarms` · `PUT /api/alarms/{id}/handle` |
| Dashboard | `GET/POST /api/dashboards` · `GET/PUT/DELETE /api/dashboards/{id}` |
| CloudScene | `GET/POST /api/cloud-scenes` · `GET/PUT/DELETE /api/cloud-scenes/{id}` |
| Stats | `GET /api/stats/overview` |

## WebSocket 实时推送

- 连接:`ws://localhost:8080/ws/realtime?token=<jwt>`,token 校验失败立即关闭
- 服务端推送:`{"type":"telemetry"|"status"|"alarm", ...}`;`status` 仅在状态变化时推送
- 客户端心跳:`{"type":"ping"}` → `{"type":"pong"}`

## 配置项

| 配置 | 默认 | 说明 |
| --- | --- | --- |
| `MYSQL_HOST/PORT/DB/USERNAME/PASSWORD` | localhost:3306/easyiot root/root | MySQL 业务库连接 |
| `IOT_TELEMETRY_STORE` | tdengine | tdengine / mysql；两库历史独立，不需要迁移 |
| `IOT_TDENGINE_URL/DATABASE/USERNAME/PASSWORD` | 127.0.0.1:6041 / easyiot_ts / root / taosdata | 部署必须设置独立密码，见 [TDengine](../docs/TDENGINE.md) |
| `IOT_MQTT_PORT` | 1883 | 内嵌 MQTT Broker 端口 |
| `IOT_MQTT_HOST` | 0.0.0.0 | 内嵌 Broker 监听；统一本地入口使用 127.0.0.1 |
| `IOT_MQTT_DATA_PATH` / `iot.mqtt.data-path` | 系统临时目录/easyiot-moquette | Broker 持久化目录；部署指定持久路径，多测试实例使用独立目录 |
| `IOT_DEMO_DATA_ENABLED` | false | 可选演示数据，每库成功一次；与遥测模拟器独立 |
| `IOT_SIMULATOR_ENABLED` | false | 遥测模拟器(演示用,生产关闭) |
| `iot.simulator.interval-ms` | 3000 | 模拟周期 |
| `IOT_JWT_SECRET` | 内置默认值 | JWT 密钥,**生产必须覆盖**(≥32 字节) |
| `iot.state-store` | memory | 实时值存储,预留 `redis` 实现 |
| `SERVER_ADDRESS` / `SERVER_PORT` | 所有网卡 / 8080 | REST / WebSocket 监听，普通 Linux 部署限制回环地址 |
| `LOG_HOME` | logs | 按日期输出应用、协议原文与错误日志 |

## 测试

后端包含非集成回归与显式启用的数据库/协议集成用例，覆盖设备、网关、云组态、视频与真实 MySQL/HTTP/MQTT/WebSocket/Modbus 链路。运行方式见 [测试说明](../docs/TESTING.md)。

快速自检:

```bash
# 登录
curl -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"admin123"}'
# 概览统计(替换 <token>)
curl http://localhost:8080/api/stats/overview -H "Authorization: Bearer <token>"
```

## 构建与部署

见 [DEPLOY.md](./DEPLOY.md)：Docker 完整部署、普通 Linux 环境下载安装、Nginx、EMQX 接入、账号处理、测试及备份升级回滚。
