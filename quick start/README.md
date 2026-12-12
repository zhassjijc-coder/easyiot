# Docker Compose 一键部署

从 GitHub 下载源码后，可在项目根目录按[项目首页](../README.md)直接用 Docker Compose 构建。如果需要把部署文件汇总后再上传，先在开发机执行 `node tools/prepare-docker-bundle.mjs --build`。GitHub 源码仓库只保留部署模板，命令会生成本目录需要的 JAR 和 `web/dist`。

生成后，将**本文件夹整体上传**到 Linux 服务器，运行只需 [Docker Engine 与 Compose 插件](https://docs.docker.com/engine/install/ubuntu/)。首次构建需联网下载基础镜像及少量系统包。

## 1. 首次初始化与启动

以下命令均在**本文件夹内**执行，路径有空格时加引号：

```bash
cd '/你上传的位置/quick start'
docker version
docker compose version
bash init.sh
docker compose config --quiet
docker compose up -d --build --wait --wait-timeout 300
docker compose ps
```

`init.sh` 首次生成 `.env`，为 MySQL 应用账号、MySQL root、TDengine root、JWT 分别生成随机值，已有 `.env` 不会覆盖。在服务器私下用编辑器查看/修改 `.env`，不要上传 GitHub。

MySQL 自动创建业务库和账号；后端启动自动建表升级并创建必需的管理员账号（不存在任何管理员时），默认不插入演示数据，TDengine 数据库和超级表也由后端初始化。无需手动导入 SQL。`database/schema.sql` 为 MySQL 初始化脚本副本，**不是实际业务数据备份**。

默认电脑端：`http://127.0.0.1:8088`，手机网页：`http://127.0.0.1:8088/app/`。默认网页登录账号只有 `admin / admin123`；普通 `user / user123` 仅在首次开启演示初始化时创建。

已有版本中已经存在的演示记录会保留，不会自动清理。若以前启用了演示网关，可在网关管理停止、禁用或删除；重启不会按关闭的开关补建。

远程首次操作可在自己电脑建立隧道：`ssh -N -L 8088:127.0.0.1:8088 用户@服务器IP`。然后访问本机 8088。先修改两个网页账号密码：

```bash
bash manage.sh password admin
bash manage.sh password user  # 仅当你已经创建或初始化了 user 账号时执行
```

之后按需将 `.env` 中 `EASYIOT_WEB_BIND` 改为服务器可访问地址（例如 `0.0.0.0`），执行下面的重建命令；访问 `http://服务器IP:8088`。公网正式使用配置域名/HTTPS，并按需放行安全组。MQTT 默认为本机访问；真实设备接入时修改 `EASYIOT_MQTT_BIND` 并限制来源。

### 是否初始化演示数据（自由选择）

服务器 `.env` 中配置：

```dotenv
# 默认 false：只保留系统必需的管理员初始化，不创建演示产品/设备/规则/网关/通道/普通 user 账号。
IOT_DEMO_DATA_ENABLED=false
# 单独控制是否持续产生模拟遥测，两者互相独立。
IOT_SIMULATOR_ENABLED=false
```

想体验演示时，将 `IOT_DEMO_DATA_ENABLED=true`；需要自动模拟上报，再将 `IOT_SIMULATOR_ENABLED=true`。也可直接在所用 YAML 的 `easyiot.environment` 中设置 `IOT_DEMO_DATA_ENABLED: "true"` 或 `"false"`（直接写定时会覆盖 .env）。修改后执行：

```bash
cd '/root/quick start'
docker compose up -d --force-recreate easyiot web
```

开启后，每个 MySQL 数据库仅成功初始化一次，通过系统记录 `iot_system_seed / demo-v1` 标记；**即使一直保持 true，删除演示记录后再重启也不会补建**。关闭后不插入任何演示记录，不删除已有业务或演示数据，不重置账号密码。失败会回滚本次演示数据及标记，下次可重试。

建表、表结构升级与管理员初始化仍会执行；修改 `database/demo-data.sql` 副本不会触发执行。演示账号和业务记录使用实际关联 ID，不占用固定主键来覆盖现有数据。

## 2. 服务与端口

| 服务 | 容器内部 | 宿主机默认 | 用途 |
| --- | --- | --- | --- |
| Nginx / 电脑端 / 手机网页 | 80/TCP | 127.0.0.1:8088 | 同源代理 API 和 WebSocket |
| Java 后端 | 8080/TCP | 127.0.0.1:8080 | 调试接口，公网不必开放 |
| 内嵌 MQTT | 1883/TCP | 127.0.0.1:1883 | 默认 Broker 为 Moquette，未额外运行 EMQX |
| Modbus TCP 服务端 | 15021/TCP | 127.0.0.1:15021 | 启用服务端网关后，设备主动连接 |
| MySQL | 3306/TCP | 不发布 | 业务数据、告警、云组态与遥测待写队列 |
| TDengine / taosAdapter | 6030 / 6041/TCP | 不发布 | 遥测历史 |
| GoWVP（可选） | 15123/TCP | 127.0.0.1:15123 | 视频平台管理 |
| GB28181 SIP（可选） | 15060/TCP+UDP | 15060/TCP+UDP | 摄像头注册 |
| 媒体（可选） | 20000–20100/TCP+UDP | 同端口 | GB28181 / WebRTC；旧版另用 8000/TCP+UDP |

修改宿主机 Web/MQTT/API 端口用 `.env` 的 `EASYIOT_*_PORT`，不要改容器内部固定端口。MySQL、TDengine 不需要对公网开放。

## 3. 已部署在 /root/quick start，后续怎么更新

下面所有命令都在服务器 SSH 终端执行，先进入目录：

```bash
cd '/root/quick start'
```

### 情况一：替换后端 JAR

先备份旧 JAR 与数据库，再将新 JAR 上传到 **/root/quick start/backend/app.jar**，覆盖同名文件。文件必须叫 `app.jar`，然后执行：

```bash
docker compose up -d --build --force-recreate easyiot web
docker compose logs --tail=100 easyiot
```

这会把新 JAR 放进新的后端镜像，并重建后端和网页容器。只执行 `restart` 会继续使用镜像里的旧 JAR。

### 情况二：替换前端网页

将本地新 `dist` **里面的文件**上传到 **/root/quick start/web/dist/**，覆盖 `index.html` 和 `assets/` 等内容，不要变成 `web/dist/dist/`。只更新电脑端时保留 `web/dist/app/` 手机网页；手机网页单独更新到这个子目录。

```bash
docker compose up -d --build --force-recreate web
```

随后刷新浏览器。若前后端同时升级，上传两边文件后执行情况一的命令即可。

### 情况三：随时切换传感器历史存储

MySQL 和 TDengine 各保存自己的传感器历史。**选哪个，就写入、查询和统计哪个库的数据。切换不搬运数据，也不合并两个库的历史。** 用户、设备配置、告警、云组态等业务数据一直保存在 MySQL。

在服务器的原 `.env` 中选择下面一组配置（同名项只保留一行）：

| 当前使用 | COMPOSE_FILE | IOT_TELEMETRY_STORE |
| --- | --- | --- |
| MySQL 存传感器历史 | compose.mysql.yaml | mysql |
| TDengine 存传感器历史 | compose.yaml | tdengine |

**如果已经启用下文的 HTTPS，切换时保留覆盖文件：** MySQL 使用 `COMPOSE_FILE=compose.mysql.yaml:compose.https.yaml`，TDengine 使用 `COMPOSE_FILE=compose.yaml:compose.https.yaml`。

这两个 YAML 都应保存在 `/root/quick start/`。切到 MySQL 后可以停止不用的 TDengine 服务，数据卷保留：

```bash
cd '/root/quick start'
docker compose -f compose.yaml stop tdengine
docker compose config --quiet
docker compose up -d --build --force-recreate easyiot web
```

切回 TDengine 时将 `.env` 改为表格第二组，保留原数据库密码和项目名，然后执行：

```bash
cd '/root/quick start'
docker compose config --quiet
docker compose up -d --build --force-recreate easyiot web
```

选择由后端启动时读取，因此改完配置需要重建后端，刷新网页后生效。当前不提供网页上的运行时热切换按钮。`.env` 的 `COMPOSE_FILE` 会让后续普通 Docker Compose 命令继续使用选定配置。

例如：上午使用 MySQL，下午切 TDengine，晚上切回 MySQL，此时显示 MySQL 中上午以及切回后保存的数据；下午保存在 TDengine 的数据会在下次切回 TDengine 时显示。历史按各自的保留策略保存。无需进行数据迁移。

切到 MySQL 时，之前尚未投递完成的 TDengine 批次保留在原待写队列中，切回 TDengine 后继续重试，不会混写到 MySQL 历史表。不要执行 `down -v`；旧 TDengine 容器的 orphan 提示表示当前配置未使用它。

### 情况四：修改其他 YAML / 环境配置

编辑当前实际使用的文件：默认 `compose.yaml`，MySQL-only 模式为 `compose.mysql.yaml`。保存后：

```bash
docker compose config --quiet
docker compose up -d --build
```

数据库改密还需按下一节先修改库内账号，不能只改 `.env`。只需重启、没有修改文件时使用 `docker compose restart easyiot web`。

`node tools/prepare-docker-bundle.mjs --build` 是你在本地开发机修改源码后测试、编译和收集文件用的，**不需要在服务器执行**。已有新 JAR/dist，直接上传即可。已有部署始终保留原 `.env`、`COMPOSE_PROJECT_NAME` 和数据卷；更换项目名会连到另一组卷。

### 情况五：修改 MySQL 或 TDengine 表结构

先在本地测试库验证升级 SQL 与新代码，再操作服务器；不要通过删库/删卷重新初始化。升级期间暂停后端写入：

```bash
cd '/root/quick start'
docker compose stop easyiot web
umask 077
backup_dir="backups/schema-$(date +%Y%m%d-%H%M%S)"
mkdir -p "$backup_dir"
cp .env "$backup_dir/easyiot.env"
docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -u root --single-transaction --no-tablespaces --set-gtid-purged=OFF "$MYSQL_DATABASE"' > "$backup_dir/mysql.sql"
test -s "$backup_dir/mysql.sql"
```

确认 dump 命令成功且备份可恢复，再继续。涉及删字段、缩短长度、修改类型时，要先处理不兼容的旧数据；建表存在性判断不会自动处理这些变化。

**A. 修改 MySQL 表结构：推荐随 JAR 升级**

1. 在开发机修改 `backend/src/main/resources/db/schema.sql`，写入可重复执行的升级 SQL；同步 `backend/sqls/schema.sql`。已存在字段应跳过添加，不能只修改 CREATE TABLE。
2. 修改对应实体/接口代码，测试后执行 `node tools/prepare-docker-bundle.mjs --build`。
3. 上传新 `backend/app.jar` 到服务器，`database/schema.sql` 可同步保留副本；然后：

```bash
docker compose up -d --build --force-recreate easyiot web
docker compose logs --tail=100 easyiot
```

Spring Boot 会执行 **新 JAR 内** 的 MySQL SQL。若你选择提前手动执行：`docker compose exec mysql mysql -u root -p`，输入旧 root 密码，先 `USE easyiot;`（库名以实际 `MYSQL_DB` 为准），再执行经验证的升级语句。随后仍需上传匹配的新 JAR，且其升级 SQL 必须能安全重复执行。单独覆盖外部 `database/schema.sql` 不会自动执行。

**B. 修改 TDengine 结构：配套代码与人工升级 SQL**

以下仅用于已部署 TDengine 的环境，MySQL-only 用户不需要执行。当前 TDengine 启动逻辑只负责建库/建超级表和结构校验，**不会自动执行 MySQL 的 schema.sql，也不会自动完成任意 ALTER**。

1. 开发机同时修改 TDengine 写入/查询逻辑、`TdengineClient` 的初始化及结构校验，并编写适用于当前版本的升级 SQL，在测试库验证。
2. 保持后端停止，停止 TDengine 后做单机离线备份（使用同一个 SSH 会话中的 `backup_dir`）：

```bash
docker compose -f compose.yaml stop tdengine
td_container=$(docker compose -f compose.yaml ps -a -q tdengine)
test -n "$td_container"
mkdir -p "$backup_dir/tdengine-data"
docker cp "$td_container:/var/lib/taos/." "$backup_dir/tdengine-data/"
# 备份成功后再继续；记录镜像版本和原配置。
docker compose -f compose.yaml up -d tdengine
docker compose -f compose.yaml exec tdengine taos -u root -p
```

3. 在 taos 客户端输入原 TDengine 密码，按经过测试的方案执行带正确库名的升级语句（例如针对超级表的 ALTER STABLE），退出客户端。
4. 上传匹配的新 JAR，按 A 中的更新命令重建后端，核对启动日志、历史查询和新上报。结构与新代码不一致时后端会拒绝启动，不要关闭校验来绕过。

TDengine 数据目录备份需配合匹配的版本、架构、主机配置和原密码恢复；已有数据不能仅凭一份建表 SQL 恢复。MySQL 改表和 TDengine 改结构都可能已经提交部分修改，换回旧 JAR 不会自动撤销 SQL。

## 4. 账号密码怎么改

- **网页登录**：`bash manage.sh password admin` / `user`，交互输入两次新密码（至少 12 字符、最多 72 个 UTF-8 字节）。无需宿主机装 Java；不会打印明文密码。已签发 JWT 会正常到期；需要全部退出登录时另换 `.env` 的 `IOT_JWT_SECRET` 并重建后端及 web。
- **MySQL**：`.env` 的 `MYSQL_USERNAME` / `MYSQL_PASSWORD` 是应用账号，`MYSQL_ROOT_PASSWORD` 是数据库管理员密码。首次启动前可直接设置；**已有库不能只改 `.env`**。先 `docker compose exec mysql mysql -u root -p`，输入旧 root 密码，执行 `SELECT User,Host FROM mysql.user;`，根据实际账号/Host 执行 `ALTER USER 'easyiot'@'%' IDENTIFIED BY '<新密码>';`（Host 以查询结果为准）。root 也对其实际账号行执行 ALTER。随后同步 `.env`，重建 mysql、easyiot、web。更换应用用户名需先创建新账号并授予业务库所需权限。
- **TDengine**：首次密码在 `.env` 的 `IOT_TDENGINE_PASSWORD`；已有库先 `docker compose exec tdengine taos -u root -p` 用旧密码登录，执行 `ALTER USER root PASS '<新密码>';`，再同步 `.env` 并重建 tdengine、easyiot、web。不能靠修改环境变量重置库内密码。
- **GoWVP**：见下节。它的 admin、SIP 密码与 EasyIoT 网页账号互相独立。

数据库改密在维护窗口操作，建议使用十六进制随机密码，避免 SQL 引号和环境变量转义问题。不要删除数据卷来解决密码不匹配。

## 5. 可选 GB28181 视频

默认不启动视频。需要时执行（将 IP 换成摄像头和浏览器都能访问的服务器 IPv4）：

```bash
bash init.sh --video 你的服务器IPv4
docker compose up -d --build --wait --wait-timeout 300
```

此操作生成 `video/data/config.toml`、`zlm.ini`，在 `.env` 设置 `COMPOSE_PROFILES=video` 和视频连接账号。已有视频目录不会覆盖。AI、录像与预览转码默认关闭，2 核 2G 先测试单路 H.264 小码流，不代表整套服务容量已保证。

GoWVP 管理界面本机入口 `http://127.0.0.1:15123/web/`，随机 admin 密码查看 `video/data/config.toml` 的 `[Server].Password`；摄像头填写 `[Sip]` 中的地址、端口、ID、密码。在 GoWVP 先添加并验证摄像头，再到 EasyIoT 关联设备。

`gb28181_web` 是 GoWVP/Owl 的网页管理端，不必额外再安装一份才能接入 EasyIoT。当前 EasyIoT 提供通道查询、设备关联和 WebRTC 预览，录像回放、云台控制、AI 未集成到本系统；真实摄像头和跨网播放仍需实机验收。

修改 GoWVP admin 密码时同步 `config.toml` 与 `.env` 的 `IOT_VIDEO_PASSWORD`，执行 `docker compose restart gowvp`，再 `docker compose up -d --force-recreate easyiot web`。SIP 密码改变后摄像头也要同步；媒体 Secret 若变更，GoWVP 与 zlm.ini 中的 API secret 必须一致。

服务器按表中端口放行视频 SIP/媒体；管理端口保持受控访问。WebRTC 远程网页应使用 HTTPS，媒体 IP/NAT 映射需按实际网络配置，未提供 TURN 中继。视频镜像默认跟随上游 `latest`，验收后将 `.env` 的 `GOWVP_IMAGE` 固定为实际 digest。

关闭视频：`docker compose stop gowvp`，将 `.env` 的 `COMPOSE_PROFILES=`、`IOT_VIDEO_ENABLED=false`，再重建 easyiot/web；数据目录保留。

## 6. 日常维护与备份

```bash
docker compose ps
docker compose logs --tail=100 easyiot
docker compose logs --tail=100 tdengine
docker compose exec web nginx -t
docker stats --no-stream
docker compose stop       # 停止，保留数据
docker compose start      # 恢复停止的容器
```

用户、遥测等保存在 MySQL/TDengine 命名卷；MQTT、后端日志也有命名卷；视频数据在 `video/data`。`database/schema.sql` 不能代替备份；**不要执行 `down -v` 或清理这些卷**。

备份至少包含 MySQL（含待写队列）、TDengine、`.env` 和视频数据。MySQL 可在停后端写入后使用 `mysqldump`；TDengine 需匹配版本的逻辑备份或停止服务后做一致性卷备份，不能只备份 MySQL。回退镜像不会回退数据库。

数据库切换仅选择当前读写的数据源，不需要数据迁移。时序库初始化保留期默认 365 天，已有库修改环境变量不会自动 ALTER。

## 目录内容

`backend/`：JAR、密码工具与运行镜像；`web/dist/`：电脑端及 `/app/` 手机网页；`database/`：必需的 MySQL schema.sql 与可选 demo-data.sql；`compose.yaml`：本地构建部署；`compose.registry.yaml`：远程镜像部署；`tools/`：辅助工具。

未来做到像 Owl 一样“拉镜像即可运行”，操作见 [镜像发布](镜像发布.md)。

## 【公网开放】

按当前 `quick start` 配置，只开放实际使用的端口：

| 场景 | 公网端口 | 协议 | 用途 |
| --- | --- | --- | --- |
| 临时访问网页 | **8088** | TCP | `http://服务器IP:8088` |
| 正式 HTTPS 访问 | **443** | TCP | 需另外配置 HTTPS，当前 Compose 不会自动提供 |
| HTTP 跳转/证书申请 | **80** | TCP | 按 HTTPS 方案需要开放 |
| Modbus TCP 服务端 | **15021** | TCP | 仅限可信设备网段，优先使用 VPN |
| 公网 MQTT 设备接入 | **1883** | TCP | 仅在设备需要连接时开放，限制来源或配置认证 |
| 开启 GB28181 视频 | **15060** | TCP、UDP | 摄像头注册及 SIP 信令 |
| 开启视频 | **20000–20100** | TCP、UDP | 视频媒体与 WebRTC |
| 兼容旧版视频服务 | **8000** | TCP、UDP | 旧版 GoWVP WebRTC；确认新版不用时可不开放 |

**不需要对公网开放：** MySQL `3306`、TDengine `6030/6041`、后端 `8080`、GoWVP 管理端 `15123`。网页会代理后端接口，管理页面可通过 SSH 隧道访问。

当前网页默认绑定本机。临时直接通过公网访问时，将服务器 `.env` 修改为：

```dotenv
EASYIOT_WEB_BIND=0.0.0.0
```

然后在服务器的部署目录执行：

```bash
cd '/root/quick start'
docker compose up -d --force-recreate web
```

公网 MQTT 设备还需要将 `EASYIOT_MQTT_BIND` 设置为设备可达的绑定地址，再执行 `docker compose up -d --force-recreate easyiot web`；仅放行安全组端口不会改变本机绑定。

### Modbus TCP 设备主动连接云端

1. 服务器 `.env` 中将 `EASYIOT_MODBUS_SERVER_BIND` 改为服务器 VPN 或内网 IP，`EASYIOT_MODBUS_SERVER_PORT=15021`。默认只允许本机访问。
2. 在本目录执行 `docker compose config --quiet` 和 `docker compose up -d --build --force-recreate easyiot web`。已有部署同时更新 JAR、网页和所用 Compose 文件，保留原 .env 和数据卷。JAR 启动时自动为网关表补充心跳唯一索引及字段。
3. 在网关管理新建「Modbus TCP（系统作为服务端）」，填写设备实际心跳（文本或 HEX），再添加通道和点位。所有网关共用端口，心跳须唯一且不能互为前缀。
4. 设备连到服务器可达 IP 和映射端口，10 秒内发送首次心跳，以后定时发送相同心跳。点击网关状态查看来源 IP、最近心跳和采集结果。设备需通过该连接响应 Modbus TCP 读写。

固定心跳仅用于识别设备，不能提供认证和加密。请勿向全网开放。若由平台主动连接设备，选择客户端模式并填写设备 IP 和端口，无需放行 15021。

**公网视频预览应使用 HTTPS。** MQTT 当前默认匿名接入，不建议将 `1883` 对所有来源开放。云安全组和服务器防火墙也需同步检查，SSH 管理端口按你的实际配置单独放行。

### 通过证书文件将管理系统 HTTP 升级为 HTTPS

**本节仅针对 EasyIoT 管理系统的网页、同源 API 和 WebSocket 入口。** 由管理端 Nginx 加载证书、提供 HTTPS，转发到 Java 后端的内部 HTTP 连接保持原样。MQTT、MySQL、TDengine、GoWVP 管理端及 GB28181 SIP/媒体服务不做 HTTPS 改造，继续使用原来的协议与端口。

默认占用服务器 **80/TCP 和 443/TCP**。如果已有宝塔/Nginx 等占用这些端口，请使用现有代理配置管理系统 HTTPS，不要同时绑定。业务数据保持原样。

**1. 准备域名和证书文件**

将域名的 A 记录解析到服务器公网 IPv4；准备该域名对应的 Nginx 格式 PEM 证书与匹配的未加密私钥。证书应包含完整证书链（站点证书在前，中间证书在后），文件扩展名不是判断格式的依据。证书中的域名必须与访问域名一致，直接访问 IP 通常不能通过域名证书校验。参考 [Nginx 官方 HTTPS 说明](https://nginx.org/en/docs/http/configuring_https_servers.html)。

在服务器创建目录，将证书和私钥上传后分别命名为：

```text
/root/quick start/certs/fullchain.pem
/root/quick start/certs/privkey.pem
```

```bash
cd '/root/quick start'
mkdir -p certs
# 先完成文件上传，再设置权限并检查证书时间。
chmod 700 certs
chmod 600 certs/privkey.pem
openssl x509 -in certs/fullchain.pem -noout -subject -issuer -dates
```

证书目录已被 Git 忽略，私钥不要提交 GitHub。这里使用你已有的有效证书，不会自动申请或续期。

**2. 上传配置并修改 .env**

确保服务器有本目录提供的两个文件：`compose.https.yaml` 和 `web/default.https.conf.template`。打开原 `.env`，保留密码和项目名，将下面内容配置好，域名换成你证书对应的实际域名：

```dotenv
EASYIOT_TLS_DOMAIN=iot.example.com
EASYIOT_TLS_BIND=0.0.0.0
EASYIOT_WEB_BIND=127.0.0.1
# 使用 TDengine 的本地构建部署：
COMPOSE_FILE=compose.yaml:compose.https.yaml
```

每个变量只保留一行。上面的多文件分隔符 `:` 用于 **Linux 服务器**。按你的实际部署方式选择 COMPOSE_FILE：

| 部署方式 | COMPOSE_FILE |
| --- | --- |
| TDengine，本地 JAR/dist | compose.yaml:compose.https.yaml |
| MySQL-only，本地 JAR/dist | compose.mysql.yaml:compose.https.yaml |
| 已发布的远程镜像 | compose.registry.yaml:compose.https.yaml |

切换数据库时，也要保留末尾的 `:compose.https.yaml`，才能继续使用 HTTPS。域名只填主机名，不带 `https://`、端口或路径。`EASYIOT_WEB_BIND=127.0.0.1` 保留本机 8088 映射，新增的公网入口是 80/443。

**3. 检查并启用**

```bash
docker compose config --quiet
# 在临时容器中校验，不占用端口，不停止当前网页。
docker compose run --rm --no-deps web nginx -t
# 只有上面的检查成功后，才执行下面命令。
docker compose up -d --force-recreate web
docker compose exec web nginx -t
docker compose ps
```

无需重新编译 JAR 或网页。健康检查使用本机 HTTP /healthz，避免 HTTPS 跳转影响容器健康状态。HTTP 访问会跳转到你配置的 HTTPS 域名；HTTPS 中保留 API、手机网页和 WebSocket 代理，前端使用 wss。

放行安全组与服务器防火墙的 80/443 后访问：

```text
https://你的域名/
https://你的域名/app/
```

也可执行 `curl -I https://你的域名/`，应通过正常证书验证。确认成功后可关闭管理系统的公网 8088，仅保留本机映射。本节不会给 GoWVP、摄像头或视频媒体链路加载证书；相关端口仍按上表配置。

**4. 续期换证书 / 修改配置**

证书续期后替换 `certs` 内同名文件（目录挂载支持替换文件），再检查和热加载：

```bash
docker compose exec web nginx -t
# 检查成功再加载新证书。
docker compose exec web nginx -s reload
```

如果更改的是域名、.env 或 Nginx 模板，执行 `docker compose up -d --force-recreate web`，让模板重新生成。证书链/私钥不匹配、证书文件缺失时应修复后再启用；不要跳过验证。需暂时恢复 HTTP 时，将 COMPOSE_FILE 改回单个原配置文件，再重建 web，恢复公网 HTTP 还需按上节设置 WEB_BIND/防火墙。
