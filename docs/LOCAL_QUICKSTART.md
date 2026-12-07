# 本地快速测试

本地启动脚本默认显式使用 MySQL 兼容模式，便于沿用原有一键演示；Docker/普通 Linux 的默认部署采用 MySQL + TDengine。验证新存储时，先按 [TDengine 指南](TDENGINE.md) 准备服务，并设置下文的本地 TDengine 变量。

适用于当前 EasyIoT，Windows PowerShell 和 Linux 都使用同一个 Node 入口。已有 JDK 17、Maven、Node.js 22.12+ 和正在运行的 MySQL 8 后，从仓库根执行：

```powershell
# 检查工具、MySQL TCP 和端口；此步骤不修改数据库。
node tools/local.mjs doctor

# 首次或改完代码：安装锁定依赖，测试/构建，启动后端、前端和 Modbus 模拟从站。
node tools/local.mjs start
```

依赖缓存齐全时可用 `node tools/local.mjs start --offline`。入口会优先使用 `JAVA_HOME/bin/java`，避免 PATH 中旧 Java 或损坏的转发程序。Windows 可在当前终端设置 `$env:JAVA_HOME='你的 JDK17 目录'`，Linux 设置 `export JAVA_HOME=/你的/jdk17`，不需要修改系统全局配置。

出现 `EasyIoT ready` 后打开 **http://127.0.0.1:5173**，初始账号 `admin/admin123`、`user/user123`。保留启动终端，在另一个终端运行：

```powershell
# 验证前端深链接、API、云组态接口和经过 Vite 代理的 WebSocket。
node tools/local.mjs check
```

开发模式验收共 17 项，省略只适用于 Nginx 的“缺失静态资源必须 404”检查；生产部署仍使用 18 项的完整 [deployment-smoke.mjs](../tools/deployment-smoke.mjs)。

## 日常启动与停止

已经构建过、代码和依赖均未改变时，可以跳过构建快速启动：

```powershell
node tools/local.mjs start --skip-build
```

`--skip-build` 不运行回归、不重建 JAR，也不刷新已有依赖；修改后端或依赖后重新运行普通 `start`。前端由 Vite 提供热更新。

按 **Ctrl+C** 停止本次启动的 Java、Vite 和模拟从站，保留 MySQL 服务、数据库和本地历史数据。脚本不会结束原来占用同一端口的其他进程；端口冲突会在启动前报错。Windows 的关闭会终止本次子进程树；生产服务使用 systemd/Docker 管理，不使用这个开发入口。

日志位于 `deploy/.cache/local/backend.log`、`web.log`、`modbus.log`，应用按日期日志和 MQTT 存储在对应数据库子目录。启动失败时脚本停止自己创建的服务，并提示检查日志。

启动状态记录为 `deploy/.cache/local/session.json`。正常退出会清理；进程已经退出的记录会自动恢复。记录中的 PID 仍存活时拒绝另起一套服务；如果系统异常关机后恰巧 PID 已被其他程序复用，先确认没有 EasyIoT 启动终端，再仅删除该状态文件，不要按记录去结束其他进程。

本地启动入口为了演示默认显式开启一次性演示初始化；设置 `EASYIOT_LOCAL_DEMO_DATA_ENABLED=false` 可关闭。它与 `IOT_SIMULATOR_ENABLED` 分别控制示例记录和模拟上报，Docker/普通 JAR 默认均关闭演示数据。已完成初始化的库删除示例后不会自动补回。

## 数据库与端口

本地入口默认使用 **easyiot_local**，不会沿用普通 `MYSQL_DB` 或生产 Spring 外部配置，也不会删除现有数据库。启动会在这个独立库中创建/补齐项目表和演示数据；MySQL 账号需有相应建库、建表及读写权限。已有该本地库时继续使用原数据和密码，不重置用户账号。

TDengine 本地模式：设置 `EASYIOT_LOCAL_TELEMETRY_STORE=tdengine`，以及 `EASYIOT_LOCAL_TDENGINE_URL/DATABASE/USERNAME/PASSWORD`；本地库默认 `easyiot_local_ts`。完整示例见 [TDengine 本地启动](TDENGINE.md#本地一键启动-tdengine-模式)。

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `EASYIOT_LOCAL_MYSQL_HOST` | 127.0.0.1 | 本地 MySQL 地址 |
| `EASYIOT_LOCAL_MYSQL_PORT` | 3306 | MySQL 端口 |
| `EASYIOT_LOCAL_MYSQL_USERNAME` | root | 本地测试账号；也可用独立账号 |
| `EASYIOT_LOCAL_MYSQL_PASSWORD` | root | MySQL 账号实际密码 |
| `EASYIOT_LOCAL_DB` | easyiot_local | 只允许此名称或 `easyiot_local_<名称>`，避免误连业务库 |
| `EASYIOT_LOCAL_HTTP_PORT` | 8080 | 后端与 WebSocket |
| `EASYIOT_LOCAL_WEB_PORT` | 5173 | 浏览器入口 |
| `EASYIOT_LOCAL_MQTT_PORT` | 1883 | 内嵌 Broker |

模拟从站固定 15020，与种子网关一致。HTTP、Web、MQTT 和 Modbus 端口不能重复。页面、HTTP 与本地入口的 MQTT 监听均限定回环地址；这是开发入口的配置，服务器部署另按部署指南设置。

PowerShell 示例：

```powershell
$env:EASYIOT_LOCAL_MYSQL_USERNAME='你的本地测试账号'
# 交互隐藏输入；临时进程环境仍需按本地凭据保护，勿启用环境变量转录。
$credential = Get-Credential -UserName $env:EASYIOT_LOCAL_MYSQL_USERNAME -Message '本地 MySQL 凭据'
$env:EASYIOT_LOCAL_MYSQL_PASSWORD=$credential.GetNetworkCredential().Password
$env:EASYIOT_LOCAL_DB='easyiot_local_demo'
$env:EASYIOT_LOCAL_HTTP_PORT='18080'
$env:EASYIOT_LOCAL_WEB_PORT='15173'
node tools/local.mjs start
```

Linux Bash 示例：

```bash
read -r -p '本地 MySQL 用户: ' EASYIOT_LOCAL_MYSQL_USERNAME
read -r -s -p '本地 MySQL 密码: ' EASYIOT_LOCAL_MYSQL_PASSWORD
printf '\n'
export EASYIOT_LOCAL_MYSQL_USERNAME EASYIOT_LOCAL_MYSQL_PASSWORD
export EASYIOT_LOCAL_DB=easyiot_local_demo
node tools/local.mjs start
```

入口只对自己创建的 Java/前端子进程传入本地连接，忽略继承的 `SPRING_*` 外部配置和 `JAVA_TOOL_OPTIONS` 等 JVM 覆盖；不改当前终端的原设置。若已修改平台登录密码，在启动与 check 两个终端都设置实际的 `EASYIOT_TEST_USERNAME`、`EASYIOT_TEST_PASSWORD`。这两个变量是**平台登录**，与 MySQL 账号不同。

## 验证业务与准备服务器

管理员可从左侧 **用户管理** 新增、搜索、编辑和删除普通用户。编辑时留空密码可保留原密码。重置密码或删除账号会使该用户退出，删除账号会保留其看板和场景。

**数据看板** 和 **云组态** 都先显示列表。点击 **编辑** 进入编辑器，点击 **预览** 在新标签页查看已保存的版本。

模拟器与 Modbus 从站会提供实时数据，可直接检查概览、设备详情、看板、云组态和告警。创建专用测试场景验证保存、刷新、绑定、导入导出与控制；不要覆盖已有场景。默认种子 Modbus 网关如被手工禁用，需要在页面启用后才会采集。

完整源码回归在 Windows 运行 `./tools/test.ps1 -Integration`，Linux 运行 `bash tools/test.sh --integration`；使用独立 `easyiot_test_*` 测试库，具体权限及端口见 [测试说明](./TESTING.md)。`local check` 读取已有数据，不执行真实设备写入或覆盖场景。

本地验证后按 [发布包说明](./RELEASE.md) 打包，在服务器安装 JRE、MySQL、TDengine、Nginx 并按包内说明部署。Docker 路线见 [Docker 部署](./DEPLOY_DOCKER.md)，普通 Linux 路线见 [Linux 部署](./DEPLOY_LINUX.md)，所需下载步骤见 [环境安装](./ENVIRONMENT_LINUX.md)。服务器关闭演示模拟器、配置独立账号和 JWT 密钥，使用完整生产验收脚本验证。
