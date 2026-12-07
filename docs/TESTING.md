# 测试说明

## 一键验证（PowerShell）

前置环境：Java 17、Maven、Node.js 22.12+，`front` 和 `app` 依赖均已安装（分别执行 `npm ci`）。

```powershell
# 不需要 MySQL：后端回归测试 + jar 打包 + 前端测试 + 生产构建
.\tools\test.ps1

# 增加真实 MySQL / HTTP / MQTT / WebSocket / Modbus 全链路测试
.\tools\test.ps1 -Integration
```

脚本自动使用已有 `backend/.cache/maven-repository`，也可通过 `-MavenRepository` 指定缓存。依赖齐全时可加 `-Offline`。

## 一键验证（Linux Bash）

```bash
(cd front && npm ci)
(cd app && npm ci)
bash tools/test.sh
bash tools/test.sh --integration
# 缓存齐全时可加 --offline；--maven-repository 使用绝对路径。
```

Linux 与 PowerShell 脚本执行相同的后端回归/打包、前端测试与构建。集成测试数据库与端口要求见下方，部署后 Nginx、HTTP、WebSocket 验收另见 [部署测试文档](./DEPLOYMENT_TESTING.md)。

## 分别运行

```powershell
cd backend
mvn test
mvn '-Diot.integration=true' package

cd ../front
npm test
npm run build
```

本地 Maven 缓存齐全时，可离线执行：

```powershell
mvn -B -o '-Dmaven.repo.local=.cache/maven-repository' '-Diot.integration=true' package
```

## 后端测试范围

| 测试类 | 用例数 | 验证范围 |
| --- | ---: | --- |
| `IngestServiceTest` | 7 | 提交后推送、回滚不发布、输入快照、空值/非有限数过滤、禁用设备、状态去重、活跃告警去重 |
| `InMemoryStateStoreTest` | 3 | 空值处理、不可变快照、并发更新、清理 |
| `DeviceServiceTest` | 1 | 列表一次批量查产品，避免逐设备查询 |
| `DeviceMutationTest` | 9 | 产品引用、SN/命令校验、禁用状态、提交后缓存与推送、回滚 |
| `ProductServiceTest` | 14 | 产品/物模型校验、规范化、引用删除保护、无效更新不写入 |
| `DashboardServiceTest` | 7 | 组件文档校验、归属权限、存储字段隐藏、更新往返 |
| `RequestContractTest` | 2 | 真实 MVC 参数与 JSON 格式错误返回 400 |
| `StatsServiceTest` | 1 | 24 小时统计排除未来遥测 |
| `GatewayServiceTest` | 9 | 部分更新、配置整体校验、非法配置拒绝入库 |
| `ChannelServiceTest` | 4 | 通道更新校验、新点位返回、非法 Modbus 映射、MQTT 透传 |
| `AlarmRuleServiceTest` | 5 | 规则条件/等级/阈值与产品数值属性引用校验 |
| `AlarmRecordServiceTest` | 5 | 提交后处理推送、回滚、幂等处理和并发更新 |
| `ModbusCommandServiceTest` | 3 | 不支持的命令、缺失映射、只读点位和无效参数拒绝 |
| `ModbusTcpClientTest` | 18 | 真实 TCP 读写、拆包、畸形头/PDU、位长度、写回执、异常码、故障重连、FC16 分片、地址边界 |
| `ModbusGatewayTaskTest` | 1 | 超过 125 寄存器的合并点位分批读取，跨寄存器点位完整解码 |
| `GatewayRuntimeTest` | 4 | 最新值合并/隔离、通道重绑定、停止回调、连续失败与恢复 |
| `MqttGatewayTaskTest` | 3 | 连接停止释放、payload SN 优先匹配、主题精确分段匹配 |
| `RealtimeWebSocketHandlerTest` | 4 | 鉴权、发送失败清理、心跳与广播并发安全 |
| `CloudSceneServiceTest` | 47 | 云组态 CRUD、归属权限、文档往返、画布边界、组件类型/数量/ID、可选配置及前后端校验契约 |
| `EndToEndTest` | 4 | 真实 MySQL 和全部协议/API 集成；默认跳过，显式启用；包含外部 MQTT 网关自定义路径、管理功能及 SQL 重复初始化 |
| `VideoClientTest` / `VideoLoginTest` | 10 | 通道脱敏、SDP 同源校验、大小限制、RSA 登录与认证刷新 |
| `VideoServiceTest` | 7 | 视频开关、关联权限、参数与重复校验 |
| `VideoIntegrationTest` | 1 | 真实 HTTP/MySQL 视频关联、播放协议、权限与设备删除清理 |
| `EmbeddedMqttBrokerTest` | 1 | Broker 绑定地址和持久化路径配置 |
| `GatewayRuntimeLifecycleTest` | 3 | 重启后旧 MQTT/Modbus 回调不污染新运行状态 |
| `ChannelRoutingTest` | 5 | 唯一有效绑定、禁用绑定及重复绑定拒绝 |
| `CommandRoutingTest` | 3 | 命令路由及网关 timeoutMs 传递 |
| `TdengineClientTest` | 11 | REST 认证、SQL 业务错误、非法配置/输入、超时、响应上限与超量历史提示 |
| `TdengineTelemetryStorageTest` | 2 | 异常时间戳拒绝入队，TDengine 删除失败保留待写数据 |
| `TelemetryOutboxWorkerTest` | 5 | 设备锁、事务与确认顺序、故障退避、删除保护、多批投递 |
| `TdengineIntegrationTest` | 5 | 显式启用；真实 TDengine SQL、幂等、文本、查询和删除 |
| `TdenginePipelineIntegrationTest` | 1 | 显式启用；真实 MySQL + TDengine 持久队列、事务回滚与故障恢复 |

普通后端测试不启动外部数据库；TDengine 客户端契约测试使用本地 HTTP 假服务。原 MySQL/协议集成测试显式使用 MySQL 兼容模式，不能当作混合存储已通过；真实 TDengine 测试另行启用，见下节。实际用例数以当次 Surefire 报告为准。

## 集成测试数据库与端口

集成测试连接 `127.0.0.1:3306`，使用 `MYSQL_USERNAME` / `MYSQL_PASSWORD`，默认 `root` / `root`。账号需有创建测试库、建表和读写权限。

每次生成独立数据库 `easyiot_test_<时间戳>`，HTTP、MQTT 和测试 Modbus 从站使用随机端口；遥测模拟器关闭，MQTT 持久化目录也独立。不会连接业务库 `easyiot`。测试库保留用于失败排查，最近一次名称写入 `backend/.cache/test-database.txt`，创建历史写入 `backend/.cache/test-databases.txt`，确认无需保留后可删除记录中属于本次验证的测试库。

集成测试检查登录/鉴权、产品物模型、设备 CRUD、看板与云组态归属权限、云组态数据库往返/更新/删除/非法更新保持原值、MQTT 上报/告警去重/命令接收/断开离线、WebSocket 鉴权/心跳/推送、Modbus 网关/通道/轮询/写入/启停，以及真实数据库回滚后实时值未被污染、禁用设备不接入遥测。

## 前端测试范围

`npm test` 使用 Node 内置测试器和 esbuild 编译真实 TypeScript 模块，不需要新增测试框架。共 42 项用例：6 项覆盖视频连接、取消、断线和释放；8 项覆盖实时连接、告警去重及禁用设备缓存；6 项覆盖图表数值过滤、历史/实时合并、物模型/点位校验和完整分页；6 项覆盖云组态模板边界、24 类组件、拖拽历史、撤销重做、无效导入、绑定往返；6 项通过 React 服务端渲染覆盖 24 类组件、真实绑定、精度、缺值、控制禁用及数据表；新增 10 项覆盖 HTTP 快照与 WebSocket 的竞态、连接失败恢复、普通 HTTP 下组件 ID 生成、迟到 401 和浏览器存储不可用。

`npm run build` 同时执行 TypeScript 类型检查和 Vite 生产打包。物模型类型统一为 `propertyKey`，页面访问旧字段 `key` 会被类型检查发现。

云组态的交互验收可按 [使用说明](./CLOUD_CONFIGURATION.md) 检查模板、绑定、保存与预览。

统一入口另执行本地配置、迁移、视频生成等工具测试；新增演示开关独立性校验，当前共 18 项。
## 视频与移动端补充

完整回归同时执行 `app` 的 9 项 API/会话/取消/超时测试与构建。首次运行前在 `front`、`app` 分别执行 `npm ci`。视频的真实摄像头与跨网络验收见 [视频指南](VIDEO.md)，手机端运行与真机测试见 [移动端指南](../app/README.md)。


## TDengine 真实服务测试

准备独立测试用 TDengine 3.3.8.8 / taosAdapter，填写 `IOT_TDENGINE_URL`、`IOT_TDENGINE_USERNAME` 和 `IOT_TDENGINE_PASSWORD`，在 `backend/` 执行：

```bash
mvn -B -Diot.tdengine.integration=true -Dtest=TdengineIntegrationTest test
```

测试创建独立时序库，验证真实 SQL、毫秒时间戳、同时间多属性、重复写、字符串、范围查询、统计与删除；不要指向生产实例。

同时准备与现有集成测试相同的本机 MySQL 测试权限，可验证完整 Spring/MySQL/TDengine 待写队列：

```bash
mvn -B -Diot.tdengine.pipeline=true -Dtest=TdenginePipelineIntegrationTest test
```

该用例创建独立 MySQL 与 TDengine 库，注入临时 REST 故障，检查事务回滚、重试顺序、历史补齐、设备删除失败保护及待写清理。MySQL 测试库保留并记在 `backend/.cache/tdengine-pipeline-databases.txt`。混合存储还需按 [TDengine 验收步骤](TDENGINE.md#故障恢复与验收) 在部署后检查进程重启。GitHub Actions 的独立 TDengine 服务用于这一回归；本地结果与远端 CI 状态分别记录。

## 演示数据初始化

`DemoDataIntegrationTest` 显式启用 `-Diot.integration=true`，在独立 MySQL 测试库验证：默认关闭只创建必需管理员；管理员密码不被重置；开启后使用自然标识关联数据，不覆盖已有业务；删除示例后重新执行不会补建；部分失败回滚演示数据及一次性标记，修复后可重试。原协议与视频集成测试显式开启演示数据，仅作为隔离测试夹具。
