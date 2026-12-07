# EasyIoT 部署入口

当前部署包含后端、MySQL、TDengine、白蓝色前端与云组态；Nginx 同源代理 `/api/` 和 `/ws/realtime`。后端内嵌 MQTT Broker，EMQX 为可选的外部接入方式。

| 文档 | 内容 |
| --- | --- |
| [本地快速测试](../docs/LOCAL_QUICKSTART.md) | 工具/端口自检、独立本地库、统一启动及停止 |
| [可迁移发布包](../docs/RELEASE.md) | 本地构建，上传预编译 JAR 与前端，服务器不装 Maven/npm |
| [Docker 完整部署](../docs/DEPLOY_DOCKER.md) | Docker 安装、四服务 Compose、配置、持久化、备份升级回滚 |
| [普通 Linux 部署](../docs/DEPLOY_LINUX.md) | JAR + systemd + MySQL + TDengine + Nginx，发布目录与服务管理 |
| [Linux 环境下载安装](../docs/ENVIRONMENT_LINUX.md) | Ubuntu 24.04、Java 17、Maven、Node.js 22+、MySQL、Nginx |
| [EMQX 下载部署与接入](../docs/DEPLOY_EMQX.md) | 认证、ACL、端口分配、MQTT 网关、遥测与命令验收 |
| [部署测试步骤](../docs/DEPLOYMENT_TESTING.md) | 源码回归、部署后只读脚本、业务与协议验收 |

## 环境与配置

源码构建使用 JDK 17、Maven 3.6+、Node.js 22.12+；后端运行只需 JRE 17。部署验收脚本使用 Node.js 22.12+ 原生 WebSocket。业务数据库使用 MySQL 8，遥测历史默认使用 TDengine 3；连接、安装、存储切换和故障恢复见 [混合存储指南](../docs/TDENGINE.md)。Docker 镜像构建已包含 Java/Maven/Node，宿主机无需为了构建另装这些工具。

| 配置 | 普通 Linux | Docker Compose |
| --- | --- | --- |
| HTTP | `SERVER_ADDRESS=127.0.0.1`、`SERVER_PORT=8080` | 内部 8080，宿主端口 `EASYIOT_API_PORT`，默认回环 |
| MQTT | `IOT_MQTT_PORT=1883` | 内部固定 1883，宿主端口 `EASYIOT_MQTT_PORT`，默认回环 |
| MQTT 存储 | `IOT_MQTT_DATA_PATH=/var/lib/easyiot/mqtt` | `mqtt-data` 卷映射 `/app/data/mqtt` |
| 日志 | `LOG_HOME=/var/log/easyiot` | `backend-logs` 卷映射 `/app/logs` |
| 业务数据库 | `MYSQL_HOST/PORT/DB/USERNAME/PASSWORD` | 内网 `mysql:3306`，不发布 3306 |
| 遥测数据库 | `IOT_TDENGINE_URL/DATABASE/USERNAME/PASSWORD` | 内网 `tdengine:6041`，不发布到宿主机 |
| Web | Nginx 80、`/opt/easyiot/current/front` | `web` 服务，宿主默认 `127.0.0.1:8088` |
| JWT | 设置随机 `IOT_JWT_SECRET` | `.env` 必填，空值阻止配置解析 |
| 模拟器 | `IOT_SIMULATOR_ENABLED=false` | 默认关闭 |

Linux 使用 [环境模板](../deploy/linux/easyiot.env.example) 与 [systemd 服务](../deploy/linux/easyiot.service)，Docker 使用 [.env.example](./.env.example) 与 [Compose](./docker-compose.yml)。升级保留密钥、数据库密码与 Compose project name，不要重新生成配置覆盖旧文件。

演示初始化开关 `IOT_DEMO_DATA_ENABLED` 默认 false，与遥测模拟器开关独立。以前已存在的示例网关需手动停用，关闭模拟器不会停用它。登录后停止并禁用它，或设置实际从站参数。Node 从站模拟器需单独运行，JAR 不会启动它。Docker 的 `127.0.0.1` 指向容器自身，不能用于连接宿主机或另一容器的 PLC。

## 内置账号处理

默认仅在没有任何管理员时创建 `admin/admin123`。`IOT_DEMO_DATA_ENABLED=true` 才会初始化普通 user 和其他演示记录，且每库仅成功一次；删除后不会重建。当前没有改密 REST 接口；数据库密码必须为 BCrypt，不能写明文。开放访问前修改管理员和实际存在的其他账号密码。初始化不重置已有密码；关闭开关也不删除已有数据。

[PasswordHash.java](../tools/PasswordHash.java) 使用应用 JAR 中同版本的 BCrypt 库生成散列，无需额外密码工具。从仓库根在 JDK 17 交互终端运行，输入两次独立密码（至少 12 个字符，最多 72 个 UTF-8 字节），密码不回显：

```bash
java tools/PasswordHash.java /opt/easyiot/current/app.jar
# 构建机可将 JAR 改为 backend/target/easy-iot-backend-1.0.0.jar。
# 对第二个账号重新运行，使用另一个密码。
```

Docker 部署可导出 JAR，再在有 JDK 17 的管理机生成：

```bash
# 根目录，dc() 由 Docker 指南定义。
mkdir -p deploy/.cache/password-tool
dc cp easyiot:/app/app.jar deploy/.cache/password-tool/app.jar
java tools/PasswordHash.java deploy/.cache/password-tool/app.jar
```

结果为 `$2a$12$...` 散列。使用数据库管理员交互客户端选择正确库后执行下面 SQL，将占位内容替换为各自完整散列；**在 MySQL 客户端中粘贴，避免 Bash 展开散列中的 `$`**。

```bash
# 普通 Linux，使用本机管理员认证：
sudo mysql easyiot
# 或 mysql -u root -p easyiot

# Docker，输入 MYSQL_ROOT_PASSWORD 对应密码：
dc exec mysql mysql -u root -p easyiot
```

```sql
UPDATE sys_user SET password = '<admin 的完整 BCrypt 散列>' WHERE username = 'admin';
UPDATE sys_user SET password = '<user 的完整 BCrypt 散列>' WHERE username = 'user';
SELECT username, role, LENGTH(password) AS hash_length FROM sys_user;
```

数据库名不同则替换 `easyiot`。确认每条更新影响 1 行，测试新密码登录及旧密码拒绝。已有 JWT 不会因改密立即失效；需要撤销会话时，计划更换 JWT 密钥并重启，所有用户需重新登录。后续验收通过 `EASYIOT_TEST_USERNAME/PASSWORD` 使用实际账号。

## 初始化、升级与数据边界

后端每次启动默认执行 [db/schema.sql](./src/main/resources/db/schema.sql)，与 [sqls/schema.sql](./sqls/schema.sql) 保持同步。建表、种子数据及增量列有存在性守卫，可重复初始化；增量列通过 `information_schema` 检查后执行 DDL。`continue-on-error=false` 会让权限、语法和结构迁移等真实错误阻止应用启动，避免缺表却继续提供接口。启动后仍需审查日志并执行业务验收，升级前保留完整备份。

新库建议管理员创建后授权应用建表、增量修改和业务读写。已有库升级先备份所有业务表；关闭自动初始化时由 DBA 执行新版本 SQL。云组态使用 `iot_cloud_scene`，备份还需保留设备、用户、产品、通道等引用关系。

更换 JAR 不保证数据库可回滚。确认结构兼容才可直接回退应用；否则按指南停止写入，恢复经过验证的数据库备份、对应应用与配置。不要删除持久卷作为升级手段。

实时值目前在内存中，重启后等待重新上报；遥测历史默认存储在 TDengine，告警、看板和场景存储在 MySQL。TDengine 模式使用 MySQL 持久化待写队列，历史与统计存在短暂延迟；`IOT_TELEMETRY_STORE=mysql` 使用 MySQL 历史表。选哪个库就读写哪个库，各自原数据独立保留，切换不需要数据迁移，见 [混合存储指南](../docs/TDENGINE.md)。MQTT 会话及日志使用独立持久目录。项目没有设备命令 ACK 或设备容量承诺，HTTP 成功不能代替设备执行回执。

## MQTT 与 Nginx

内嵌 Broker 默认监听所有网卡并允许匿名连接，按设备网络限制来源。EMQX 不会自动替换内嵌客户端，需要配置外部 MQTT 网关与同 SN 通道。指南使用内嵌 1883、EMQX 1884、Dashboard 18083。当前外部网关使用 `tcp://`，不能直接将 8883 当作 TLS 连接。

Docker 与 Linux 复用 [Nginx 模板](../front/nginx/default.conf.template)，只替换 `EASYIOT_API_UPSTREAM`、`EASYIOT_WEB_ROOT`，保留 `$uri` 等原生变量。项目使用域名根路径，未经前端和代理整体调整不要部署到 `/easyiot/` 子路径。HTTPS 下前端自动使用 `wss`。WebSocket 路由关闭访问日志，避免 JWT 查询参数落盘；代理要求见 [Nginx 官方说明](https://nginx.org/en/docs/http/websocket.html)。
