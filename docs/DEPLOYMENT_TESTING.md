# 部署测试与验收

配套部署说明：[Docker](./DEPLOY_DOCKER.md)、[普通 Linux](./DEPLOY_LINUX.md)、[环境下载安装](./ENVIRONMENT_LINUX.md)、[EMQX](./DEPLOY_EMQX.md)。请在目标环境执行以下验收步骤，保留自己的运行结果。

## 1. 发布前源码回归

安装 JDK 17、Maven、Node.js 22.12+；从仓库根准备前端锁定依赖：

```bash
(cd front && npm ci)
(cd app && npm ci)
bash tools/test.sh
# 缓存齐全时：
bash tools/test.sh --offline
# 指定 Maven 缓存需使用绝对路径：
bash tools/test.sh --maven-repository /path/to/maven-repository
```

Windows PowerShell 对应 `./tools/test.ps1`，可加 `-Offline`、`-MavenRepository`。两份脚本执行后端测试及可执行 JAR 打包、前端测试、TypeScript/Vite 生产构建；脚本不会自动安装依赖。

统一入口执行后端、桌面端、手机端和部署工具的测试，以本次命令输出为准。Docker 的后端构建执行 `mvn package`，前端执行 `npm test && npm run build`；真实数据库集成验收需另外运行。

### 独立数据库与真实协议集成

在隔离测试主机准备 MySQL `127.0.0.1:3306`，使用能创建测试库、建表与读写的测试账号：

```bash
read -r -p '测试 MySQL 用户: ' MYSQL_USERNAME
read -r -s -p '测试 MySQL 密码: ' MYSQL_PASSWORD
printf '\n'
export MYSQL_USERNAME MYSQL_PASSWORD
bash tools/test.sh --integration
unset MYSQL_USERNAME MYSQL_PASSWORD
```

PowerShell 可设置同名环境变量并运行 `./tools/test.ps1 -Integration`。依赖缓存完整可同时启用离线模式。

集成测试固定连接本机 3306，**不使用 `MYSQL_HOST/MYSQL_PORT`**。Docker 的业务 MySQL 默认没有宿主端口，不能将普通业务账号和容器地址直接交给该测试。另建隔离测试环境；不要为方便测试把生产数据库公开。后端回归覆盖真实 MySQL、HTTP、MQTT、WebSocket 和 Modbus TCP，以及 SQL 重复初始化，从站与 HTTP/MQTT 使用随机端口。

数据库为 `easyiot_test_<时间戳>`；模拟器关闭、MQTT 存储独立。测试库保留便于排查，名称写在 `backend/.cache/test-database.txt` 和历史文件 `test-databases.txt`。测试完核对本轮记录，仅删除本轮独立库。详细用例见 [TESTING.md](./TESTING.md)。

## 2. 部署后只读自动验收

先确认部署完成、Nginx 与后端就绪，再执行零额外 npm 依赖的 [deployment-smoke.mjs](../tools/deployment-smoke.mjs)。运行环境需 Node.js 22.12+ 和原生 WebSocket；地址为部署域名根路径。

```bash
read -r -p '验收用户名: ' EASYIOT_TEST_USERNAME
read -r -s -p '验收密码: ' EASYIOT_TEST_PASSWORD
printf '\n'
export EASYIOT_TEST_USERNAME EASYIOT_TEST_PASSWORD

# Docker 默认宿主入口（在服务器本机运行）：
node tools/deployment-smoke.mjs --url http://127.0.0.1:8088
# 普通 Linux Nginx 入口（二选一）：
# node tools/deployment-smoke.mjs --url http://127.0.0.1
# HTTPS 域名：
# node tools/deployment-smoke.mjs --url https://iot.example.com

unset EASYIOT_TEST_USERNAME EASYIOT_TEST_PASSWORD
```

未设置或留空时使用演示账号 `admin/admin123`；改密后必须设置真实凭据，见 [账号处理](../backend/DEPLOY.md#内置账号处理)。不要在 URL 中嵌入账号、token 或密码，也不要忽略 HTTPS 证书错误。

基础验收 **18 项**；预构建 Linux 发布包含 `/app/` 手机网页，增加 `--mobile` 参数后为 **22 项**（额外检查手机入口、缓存、脚本和缺失资源）。

基础检查：

| 范围 | 检查 |
| --- | --- |
| 前端 6 项 | `/`、`/devices`、`/dashboard`、`/scada` 深链接；入口 JS 可加载；不存在的资源返回 404 |
| HTTP 11 项 | 未登录访问受保护接口返回 401；登录；当前用户；概览；产品、设备、规则、告警、网关分页；看板与云组态列表 |
| WebSocket 1 项 | JWT 握手、经过 Nginx 的 `ping/pong`，HTTPS 使用 `wss` |

脚本仅登录及读取数据，不创建、更新或删除业务记录。每项输出 `PASS`，任意失败返回非零状态码；失败会标明接口或阶段。登录成功同时验证数据库连接，读取云组态接口能发现缺表或迁移不完整。它不验证设备协议或云组态拖拽交互。

仅定位后端时可跳过前端六项：

```bash
node tools/deployment-smoke.mjs --url http://127.0.0.1:8080 --skip-web
```

此模式共 12 项，成功不能代替完整 Nginx 验收。错误密码应使验收失败；不得把默认账号登录失败当作代理故障。Docker 的 401 健康检查只说明 HTTP 已起来，Web 健康检查只说明首页可读，两者都不是完整业务验收。

## 3. 浏览器与云组态

使用独立验收账号和测试场景，检查：

1. 登录后白蓝工作台、移动布局、菜单与错误提示正常；直接访问或刷新 `/devices`、`/dashboard`、`/scada` 可加载。
2. 云组态 24 类组件和两个行业模板正常显示；添加、拖动、缩放、复制、图层排序、撤销重做正常。
3. 保存测试场景，刷新恢复布局、样式、设备及属性绑定；JSON 导出再导入保持一致，非法文档被拒绝。
4. 使用测试设备上报实际数值，核对详情最新值、历史曲线、看板、云组态与 WebSocket 同步更新。未绑定组件的演示值和真实绑定值应有明确区别。
5. 普通用户不能读取或修改其他人的看板/场景；管理员可查看全部。测试权限不得覆盖已有业务场景。
6. 关闭模拟器后“等待设备数据”是正常状态。重启应用，MySQL 中的场景与 TDengine 中的历史仍在（兼容模式历史在 MySQL），内存最新值需等待再次上报。

操作指南见 [CLOUD_CONFIGURATION.md](./CLOUD_CONFIGURATION.md)。

## 4. MQTT、EMQX 与 Modbus

MQTT 测试使用单独 SN、产品及通道。先检查内嵌 Broker/EMQX 的端口、账号和 ACL，再上报包含物模型属性的 JSON。核对入库、告警去重、前端更新及命令订阅；外部 EMQX 按 [接入指南](./DEPLOY_EMQX.md) 配置网关，不能只启动 Broker 就认为已接入。

Modbus 可在隔离环境运行 `node backend/tools/modbus-slave-sim.mjs`，网关配置真实可达的从站地址和通道点位，观察运行状态、读取与写入。Docker 容器的回环地址不是宿主机。当前写命令只支持 `setProperty`，只读点位、不支持的命令、未知点位和非法参数会被拒绝；HTTP 成功仅代表已提交/写入，不提供设备 ACK。

设备命令可能改变实际设备状态，验收使用模拟从站或明确授权的测试设备。不要对生产 PLC 为验证而写随机值。外部 MQTT 断开连接不会经由内嵌 Broker 的会话拦截器，不能据此要求与内嵌接入完全相同的即时离线行为。项目暂无全局遥测 TTL；Modbus 网关 `timeoutMs` 为 1–60000 的整数，默认 2500 ms，实际用于采集及命令的 TCP 连接与读取超时。

## 5. 重启、升级与故障验收

在维护窗口验证数据库、MQTT 存储、日志和配置持久化，升级前备份 MySQL、TDengine 及配置；历史延迟、队列恢复和旧数据迁移的检查见 [TDengine 指南](TDENGINE.md)。更新前后端为同一版本，执行只读脚本与测试场景恢复检查。只有确认数据库兼容才能单独回退应用；完整备份应在隔离库执行恢复验证。

遇到失败依次检查服务状态、监听端口、数据库初始化日志、Nginx 配置与静态文件权限、JWT 与实际账号，再检查网关/通道/设备 SN。日志反馈不要包含数据库密码、JWT 或 WebSocket token。以实际输出记录时间、版本、检查结果和未验证内容，不把静态配置检查写成容器或 Linux 服务运行成功。
