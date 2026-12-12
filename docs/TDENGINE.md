# MySQL + TDengine 混合存储

MySQL 保存用户、产品、设备、网关、告警、看板、云组态和遥测待写队列；TDengine 保存设备遥测历史。网页和手机端的历史查询接口保持不变。

## 运行方式

| 方式 | 历史存储 | 用途 |
| --- | --- | --- |
| Docker / 普通 Linux 默认部署 | TDengine | 使用本指南配置两种数据库 |
| `node tools/local.mjs start` 默认 | MySQL | 沿用原有本地快速演示，无需先装 TDengine |
| `IOT_TELEMETRY_STORE=mysql` | MySQL | 完整的传感器历史存储选项，与 TDengine 独立保存数据 |

原 `backend/docker-compose.yml` 默认部署两个数据库；`quick start` 另提供 `compose.mysql.yaml`，可在选用 MySQL 时不启动 TDengine。两种存储都是独立可选的数据源。

直接运行 JAR 默认使用 TDengine。两种数据库可通过配置反复切换：当前选择哪个库，就写入、查询、统计哪个库的传感器历史。各库原数据独立保留，无需迁移，也不合并查询。

## Docker Compose

根目录执行：

```bash
cp -n backend/.env.example backend/.env
# 编辑 backend/.env，填写 MYSQL_PASSWORD、MYSQL_ROOT_PASSWORD、
# IOT_TDENGINE_PASSWORD 和 IOT_JWT_SECRET；各数据库使用独立密码。
docker compose --env-file backend/.env -f backend/docker-compose.yml config --quiet
docker compose --env-file backend/.env -f backend/docker-compose.yml up -d --build
```

Compose 固定使用社区版 `tdengine/tsdb:3.3.8.8`，包含 `taosd` 和 `taosAdapter`；新版社区镜像仓库名为 `tdengine/tsdb`，与企业版 `tdengine/tsdb-ee` 区分。关闭 Keeper、Explorer 和 taosX 辅助进程，仅保留本项目所需服务。

TDengine 地址为内部 `http://tdengine:6041`，数据库端口不映射到公网。`tdengine-data` 和 `tdengine-logs` 为持久卷。初次使用自定义 root 密码；已有数据卷必须提供原来实际密码，修改环境变量不会替你重置现有账号。镜像说明见 [TDengine 官方社区镜像](https://hub.docker.com/r/tdengine/tsdb)。

宿主机运行后端或迁移工具时，增加本地专用覆盖文件，仅映射 `127.0.0.1:16041`：

```bash
docker compose --env-file backend/.env -f backend/docker-compose.yml \
  -f backend/docker-compose.tdengine-local.yml up -d tdengine
```

此时宿主机目标地址为 `http://127.0.0.1:16041`；正常容器内后端仍使用 `http://tdengine:6041`。如 16041 已占用，在 `.env` 设置其他 `EASYIOT_TDENGINE_LOCAL_PORT`，同步修改宿主机连接地址。

## Linux 原生安装

Ubuntu 24.04 x86_64 为项目部署示例；其他系统/架构先确认上游安装包支持。按 [官方安装说明](https://docs.tdengine.com/operations-and-tooling/operations/install/) 和 [社区版下载](https://www.taosdata.com/all-downloads) 选择 **TDengine TSDB OSS 3.x 完整服务端包**，本项目联调用版本为 3.3.8.8。完整包需要包含 `taosd`、`taosAdapter`、`taos`；仅安装客户端不能提供存储服务。

以下为固定版本 x86_64 官方完整包；其他架构从官方下载中心选择，不能直接复用 x64 二进制。官网提供校验值时先核对；同时保存安装包与本地 SHA256 供后续传输校验：

```bash
curl -fL --retry 3 \
  https://downloads.taosdata.com/tdengine-tsdb-oss/3.3.8.8/tdengine-tsdb-oss-3.3.8.8-linux-x64.tar.gz \
  -o tdengine-tsdb-oss-3.3.8.8-linux-x64.tar.gz
sha256sum tdengine-tsdb-oss-3.3.8.8-linux-x64.tar.gz > tdengine-package.sha256
tar -xzf tdengine-tsdb-oss-3.3.8.8-linux-x64.tar.gz
cd tdengine-tsdb-oss-3.3.8.8
sudo bash install.sh -e no
taos -V
sudo systemctl enable --now taosd
sudo systemctl enable --now taosadapter
sudo systemctl status taosd taosadapter --no-pager
```

新安装时用 `taos` 交互客户端登录并修改 root 默认密码；已有实例沿用原凭据，不重置密码：

```bash
taos -u root -p
```

在客户端执行 `ALTER USER root PASS '<独立强密码>';`，密码不要写进 shell 命令或提交仓库。建议使用 `printf 'Td9_%s\n' "$(openssl rand -hex 24)"` 生成包含大小写、数字和下划线的随机密码。3.3.8.8 镜像会拒绝纯小写十六进制密码。退出客户端后验证 REST（curl 将交互询问密码）：

```bash
curl --fail --user root -H 'Content-Type: text/plain' \
  --data-binary 'SELECT SERVER_VERSION()' http://127.0.0.1:6041/rest/sql
```

必须同时检查 HTTP 成功和 JSON 中 `code: 0`；HTTP 200 本身不能证明 SQL 成功。taosAdapter 提供 REST 服务，必须与 taosd 一起运行。限制 6030、6041 和其他管理端口只允许本机/受控数据库网络访问，不向公网开放。REST 协议见 [官方 REST 参考](https://github.com/taosdata/TDengine/blob/main/docs/zh/10-developer-guide/08-connectors-reference/10-rest-api.mdx)。

在 `/etc/easyiot/easyiot.env` 填写：

```dotenv
IOT_TELEMETRY_STORE=tdengine
IOT_TDENGINE_URL=http://127.0.0.1:6041
IOT_TDENGINE_DATABASE=easyiot_ts
IOT_TDENGINE_USERNAME=root
IOT_TDENGINE_PASSWORD=<实际密码>
IOT_TDENGINE_KEEP_DAYS=365
```

保留原 MySQL 配置。按 [Linux 部署](DEPLOY_LINUX.md) 启动 EasyIoT；应用会初始化数据库与 `telemetry` 超级表，账号需有相应建库/表和读写权限。连接失败会阻止 TDengine 模式启动，修复地址、密码与服务状态后再启动。

`KEEP_DAYS` 只在首次建库时使用，默认保留 365 天；修改环境变量不会自动改变已有库。已有库由管理员检查并调整保留策略，并保持应用参数与实际保留时间一致。数据库必须为毫秒精度；应用会检查实际保留期、精度与超级表结构。实际保留期小于配置值时会阻止启动，需确认后调整库或应用参数，避免历史批次因过期一直重试。

## 本地一键启动 TDengine 模式

已有本地 MySQL 和 TDengine 后，在 PowerShell 从项目根目录执行：

```powershell
$env:EASYIOT_LOCAL_TELEMETRY_STORE='tdengine'
$env:EASYIOT_LOCAL_TDENGINE_URL='http://127.0.0.1:16041'
$env:EASYIOT_LOCAL_TDENGINE_DATABASE='easyiot_local_ts'
$env:EASYIOT_LOCAL_TDENGINE_USERNAME='root'
$tdCredential=Get-Credential -UserName root -Message 'TDengine 数据库凭据'
$env:EASYIOT_LOCAL_TDENGINE_USERNAME=$tdCredential.UserName
$env:EASYIOT_LOCAL_TDENGINE_PASSWORD=$tdCredential.GetNetworkCredential().Password
node tools/local.mjs doctor
node tools/local.mjs start
```

上例连接 Docker 本地覆盖文件的 16041；连接原生安装时改成实际地址/端口（默认 6041）。Linux 使用同名 `export EASYIOT_LOCAL_...` 变量。脚本限定 TDengine 本地库名为 `easyiot_local_ts` 或带后缀的独立库，忽略继承的生产 `IOT_TDENGINE_*` 配置。停止本地进程会保留两个数据库的数据。

## 切换传感器历史存储

- 使用 MySQL：`IOT_TELEMETRY_STORE=mysql`。
- 使用 TDengine：`IOT_TELEMETRY_STORE=tdengine`，提供原 TDengine 连接配置。

修改配置后重启/重建后端，刷新网页即可。切回某个库后继续读写该库原有的数据（以实际保留期为准）。用户、设备、告警与云组态等业务数据始终在 MySQL，切换只影响传感器历史的写入、查询和历史统计。

`quick start` 使用 `.env` 同时选择 Compose：MySQL 对应 `COMPOSE_FILE=compose.mysql.yaml`，TDengine 对应 `COMPOSE_FILE=compose.yaml`。在部署目录执行 `docker compose up -d --build --force-recreate easyiot web`。MySQL 模式不需要运行 TDengine；具体命令见 [独立部署说明](../quick%20start/README.md)。普通 Linux 运行 JAR 时修改服务环境文件后重启 easyiot 服务即可。

没有网页热切换按钮，不进行数据搬运、双写或跨库历史合并。原待写 TDengine 批次在切换期间保留，切回 TDengine 后继续投递；不会改写到另一个历史库。

## 故障恢复与验收

遥测接入在 MySQL 事务中写入 `iot_telemetry_outbox`，与在线状态、告警一起提交；提交后更新实时值并推送。后台每秒扫描，有界批量写 TDengine，成功后删除队列；失败按 5 秒起、最多 60 秒间隔重试，保留原数据。MySQL 不可用时无法可靠入队，不能把这一机制理解为数据库全部故障时仍保证接收。

TDengine 模式会在入队前拒绝早于配置保留范围、超过当前时间 24 小时的时间戳，以及过长/NUL 字符串；设备必须正确校时，时间戳使用毫秒，不能把 Unix 秒直接传入。这样可避免无效时间批次阻塞同一设备的后续历史。

历史与首页统计读取 TDengine，存在短暂延迟。登录后通过 `/api/system/telemetry-storage` 查看当前存储、待写批数、失败批数与最早待写时间；TDengine 故障会使历史查询报错，不会悄悄改读旧 MySQL 表。长期故障会使队列占用磁盘，需要监控并及时处理。

单次历史查询默认上限 10000 个采样点（`IOT_TDENGINE_QUERY_LIMIT`）；超过上限返回明确提示，请缩小时间范围或指定属性后重试，不会静默截断曲线。

验收步骤：

1. MQTT / Modbus 上报后，检查实时值、告警及历史曲线；上报包含多个属性时，每个属性均能查到。
2. 暂停 TDengine 后继续向测试设备上报，确认队列增加；恢复 TDengine 后确认队列清空、历史补齐。
3. 重启后端，再查历史，确认待写数据没有因进程重启丢失。
4. 删除测试设备，确认历史与待写队列清理。TDengine 不可用时设备删除会失败并保留业务设备，修复后重试；跨库删除不具备分布式事务回滚，已经成功清除的 TDengine 历史不能靠 MySQL 回滚恢复。

同一设备/属性/时间戳的重试覆盖原采样点。当前采用单实例投递；没有实现多实例分布式队列或跨库事务。

## 备份与回滚

MySQL 的 `mysqldump` 不包含 TDengine。升级前停止 EasyIoT 写入，备份 MySQL（含待写队列）、TDengine、配置和 MQTT 数据。单机离线备份可在停止 TDengine 后归档 `/var/lib/taos`，同时保留 `/etc/taos`、实际密码、主机名、版本/架构和镜像 ID；Docker 具体命令见 [Docker 备份](DEPLOY_DOCKER.md#7-备份与升级)。恢复到隔离环境时使用匹配版本与配置，确认服务、历史曲线及待写队列正常，再评估正式恢复。

在线逻辑备份可使用匹配版本的 `taosdump`，参考 [官方备份工具说明](https://docs.tdengine.com/operations-and-tooling/operations/backup/#data-backup-and-restoration-using-taosdump)。不要把企业版的完整备份 SQL 套到本项目社区版。回退 JAR/镜像不会回退任何一个数据库。

## 配置起点

应用首次建 TDengine 库时使用单副本、1 个 vgroup 与 16 MB 写缓冲，适合小规模演示；不能当作容量保证。加入第二种数据库后，不建议继续将 2 核 2 GB 作为整套系统加视频的稳定运行目标。至少先在 4 GB 内存主机上做实际负载验证；视频转码/录像/AI 和高频遥测需要另算资源。
