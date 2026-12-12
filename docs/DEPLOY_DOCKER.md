# Docker 部署：MySQL、TDengine、EasyIoT 与 Nginx

本文部署仓库现有的完整四服务栈，包括 MySQL 业务库、TDengine 遥测库、Java 后端及内嵌 MQTT Broker、白蓝色前端与云组态。所有项目命令从仓库根目录执行。普通 Linux 部署见 [DEPLOY_LINUX.md](./DEPLOY_LINUX.md)，软件环境与 Node.js 22 安装见 [ENVIRONMENT_LINUX.md](./ENVIRONMENT_LINUX.md)，协议与功能回归见 [TESTING.md](./TESTING.md)。

新部署与已有部署使用不同的配置准备流程。已有业务库必须保留原 Compose 项目名、数据卷和数据库凭据，不能直接覆盖 `.env` 或照抄首次随机密码生成步骤。

## 1. 安装 Docker

### Ubuntu 24.04

下面采用 Docker 官方 APT 仓库，安装 Engine、Buildx 与 Compose 插件。先核对系统与架构，软件版本以服务器实际仓库为准。以下示例针对新主机；已有 Docker、Podman、containerd 或 Kubernetes 的主机，应先审查软件冲突和现有工作负载，再按 [Docker 官方 Ubuntu 安装文档](https://docs.docker.com/engine/install/ubuntu/) 处理冲突包。

```bash
cat /etc/os-release
uname -m
dpkg --print-architecture

sudo apt-get update
sudo apt-get install -y ca-certificates curl openssl lsb-release
lsb_release -a
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg \
  -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc

sudo tee /etc/apt/sources.list.d/docker.sources >/dev/null <<EOF
Types: deb
URIs: https://download.docker.com/linux/ubuntu
Suites: $(. /etc/os-release && printf '%s' "${UBUNTU_CODENAME:-$VERSION_CODENAME}")
Components: stable
Architectures: $(dpkg --print-architecture)
Signed-By: /etc/apt/keyrings/docker.asc
EOF

sudo apt-get update
apt-cache policy docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo apt-get install -y docker-ce docker-ce-cli containerd.io \
  docker-buildx-plugin docker-compose-plugin
sudo systemctl enable --now docker
sudo systemctl status docker --no-pager
sudo docker version
sudo docker compose version
sudo docker buildx version
sudo docker run --rm hello-world
```

本文使用 `sudo docker`，不要求把运行账号加入 Docker 组。Docker 宿主机访问权限应由管理员管理。若要固定软件版本，先从上述仓库核对候选，再按官方步骤安装指定版本；不要根据本文猜测当前最新版本号。

### Windows 入口

从 [Docker Desktop 官方 Windows 安装页](https://docs.docker.com/desktop/setup/install/windows-install/) 下载适合主机架构的安装包，按当前系统要求启用虚拟化与 WSL 2，安装后启动 Docker Desktop 并选择 Linux 容器。本文镜像不能使用 Windows 容器模式。

在 PowerShell 核对 WSL，然后在 Docker Desktop 的 WSL Integration 中启用用于部署的 Ubuntu 发行版：

```powershell
wsl --version
wsl --list --verbose
docker version
docker compose version
```

后续 Bash 命令在该 WSL Ubuntu 中执行，源码建议位于 Linux 用户目录，如 `~/easy_iot`，便于保护 `.env` 文件权限。Docker Desktop 已提供 Docker Engine；不要在同一 WSL 环境再照抄上面的 Engine 安装过程。Windows Server 的部署支持范围应单独核对官方文档，不能直接视为 Desktop 支持的客户端系统。

```bash
# 在已开启 Desktop 集成的 WSL Ubuntu 中安装配置生成所需工具。
sudo apt-get update
sudo apt-get install -y ca-certificates curl openssl
docker version
docker compose version
```

## 2. 统一项目命令与识别已有部署

```bash
# 当前目录是仓库根，必须包含 backend/、front/、docs/ 和 tools/。
test -f backend/docker-compose.yml && test -f front/Dockerfile
repo_root=$(pwd)
set -euo pipefail
umask 077

# Ubuntu Engine：统一在根目录执行，不依赖当前目录的隐式 .env 搜索。
dkr() { sudo docker "$@"; }
dc() { dkr compose --env-file backend/.env -f backend/docker-compose.yml "$@"; }
```

Windows Docker Desktop 的 WSL 环境，以及已配置 Docker 访问权限的环境，将 `dkr` 改为下面的定义；`dc` 不变：

```bash
dkr() { docker "$@"; }
```

已有部署先读取**非敏感**的项目标识和卷清单：

```bash
dkr ps -a --format '{{.Names}}\t{{.Label "com.docker.compose.project"}}\t{{.Label "com.docker.compose.service"}}'
dkr volume ls
if [ -f backend/.env ]; then
  sed -n '/^COMPOSE_PROJECT_NAME=/p' backend/.env
fi
```

容器标签中的 `com.docker.compose.project` 才是已有栈的实际项目名。例如旧版从 `backend/` 启动且没有指定名称，实际名称可能是 `backend`；此时必须在新配置中继续写 `COMPOSE_PROJECT_NAME=backend`，不能改成示例的 `easyiot`。如果容器已删除，检查 MySQL 卷的标签与原部署记录，确认后再启动。Compose 使用项目名隔离资源，切换项目名可能创建另一组空卷。[项目名规则及优先级](https://docs.docker.com/compose/how-tos/project-name/)

不要额外使用不一致的 `-p`。本文 `dkr` 在 Linux 使用 sudo，不能假定临时的 `VARIABLE=value dc ...` 会传给 Compose；配置统一修改已备份的 `backend/.env`。Docker Desktop 不使用 sudo 时，已导出的同名 shell 变量也可能覆盖文件值，启动前应清理旧的 `MYSQL_*`、`EASYIOT_*` 和 `COMPOSE_PROJECT_NAME` 变量。[Compose 环境变量处理](https://docs.docker.com/compose/how-tos/environment-variables/variable-interpolation/)

## 3. 准备配置

### 首次部署

仅当服务器没有需要沿用的 EasyIoT 数据卷与业务库时执行：

```bash
# 拒绝覆盖已有配置。若失败，按“已有部署”流程处理。
test ! -e backend/.env
cp backend/.env.example backend/.env
chmod 0600 backend/.env

db_password=$(openssl rand -base64 32)
root_password=$(openssl rand -base64 32)
td_password="Td9_$(openssl rand -hex 24)"
jwt_secret=$(openssl rand -base64 48)
release_id=$(date +%Y%m%d-%H%M%S)

# 随机值不回显；base64 字符不含本例 sed 的分隔符 |。
sed -i "s|^MYSQL_PASSWORD=.*$|MYSQL_PASSWORD=${db_password}|" backend/.env
sed -i "s|^MYSQL_ROOT_PASSWORD=.*$|MYSQL_ROOT_PASSWORD=${root_password}|" backend/.env
sed -i "s|^IOT_TDENGINE_PASSWORD=.*$|IOT_TDENGINE_PASSWORD=${td_password}|" backend/.env
sed -i "s|^IOT_JWT_SECRET=.*$|IOT_JWT_SECRET=${jwt_secret}|" backend/.env
sed -i "s|^EASYIOT_IMAGE_TAG=.*$|EASYIOT_IMAGE_TAG=${release_id}|" backend/.env
unset db_password root_password td_password jwt_secret

# 校验配置而不把解析后的密码/密钥打印到终端。
dc config --quiet
dc config --services
```

不要运行会打印完整配置的 `dc config`，不要在排查截图、日志或工单中附上 `.env`；`docker inspect` 的完整输出也可能包含环境密码。配置文件不是 Docker Secret，拥有宿主机 Docker 管理权限的人可以读取容器环境。

### 已有部署

保留原 `.env`，先做受限备份，再补齐 [示例配置](../backend/.env.example) 新增的变量。没有旧文件时，从部署记录恢复原数据库名、用户、密码、JWT 密钥与项目名；不能靠重新生成密码恢复访问。

```bash
test -f backend/.env
config_backup=backend/.env.backup.$(date +%Y%m%d-%H%M%S)
cp backend/.env "${config_backup}"
chmod 0600 backend/.env "${config_backup}"
# 用本机编辑器修改 backend/.env，只补齐已核实的配置。
${EDITOR:-vi} backend/.env
dc config --quiet
```

MySQL 镜像的初始化环境变量只在空数据目录初始化时设置数据库与账号。已有 `mysql-data` 卷时修改 `MYSQL_PASSWORD`、`MYSQL_ROOT_PASSWORD`、`MYSQL_USERNAME` 或 `MYSQL_DB`，不会自动修改库内账号或创建另一套业务库；可能导致 MySQL 健康检查或后端连接失败。需要改密时，由 DBA 使用当前有效管理员凭据修改实际账号，再同步配置并重建相关容器。不要删除卷来解决密码不一致。[MySQL 官方镜像的环境变量说明](https://hub.docker.com/_/mysql)

### 配置与端口

| 配置 | 本项目默认行为 |
| --- | --- |
| `COMPOSE_PROJECT_NAME` | 新部署示例为 `easyiot`；已有部署必须沿用原值 |
| `EASYIOT_IMAGE_TAG` | 后端和前端共用发布标签，建议每次发布使用不同值 |
| `MYSQL_DB` / `MYSQL_USERNAME` | 默认 `easyiot`；后端在 Compose 网络访问 `mysql:3306` |
| `MYSQL_PASSWORD` / `MYSQL_ROOT_PASSWORD` | 必填，分别用于应用账号与数据库管理员账号 |
| `IOT_TDENGINE_PASSWORD` | 必填，TDengine 独立密码，包含大小写字母、数字和下划线。首次初始化 root，已有卷必须沿用实际密码 |
| `IOT_TDENGINE_URL` / `IOT_TDENGINE_DATABASE` | 默认 `http://tdengine:6041` / `easyiot_ts`，仅 Compose 内网访问 |
| `IOT_TELEMETRY_STORE` | 默认 `tdengine`；可选 `mysql`，当前选择哪个库就读写哪个库，不需要迁移历史 |
| `IOT_JWT_SECRET` | 必填，生产使用至少 32 字节随机材料；升级时保留可避免无意失效登录 |
| `IOT_DEMO_DATA_ENABLED` | 默认 `false`；true 时每库仅成功插入一次演示数据，删除后不补建 |
| `IOT_SIMULATOR_ENABLED` | 默认 `false`，独立控制持续生成模拟遥测 |
| `JAVA_TOOL_OPTIONS` | 默认 `-Xms256m -Xmx512m`，只是起点，不构成容量保证 |
| `EASYIOT_WEB_BIND` / `EASYIOT_WEB_PORT` | 宿主机 `127.0.0.1:8088` 映射到 web 的 80 |
| `EASYIOT_API_BIND` / `EASYIOT_API_PORT` | 宿主机 `127.0.0.1:8080` 映射到后端的 8080 |
| `EASYIOT_MQTT_BIND` / `EASYIOT_MQTT_PORT` | 宿主机 `127.0.0.1:1883` 映射到后端的 1883 |

若使用 [Modbus TCP 服务端](MODBUS.md)，在 `backend/.env` 将 `EASYIOT_MODBUS_SERVER_BIND` 从 `127.0.0.1` 改为服务器 VPN 地址，`EASYIOT_MODBUS_SERVER_PORT` 默认为 `15021`。只放行设备网段。

宿主机端口可以在 `.env` 修改，**容器内部端口固定**：MySQL 3306、TDengine REST 6041、后端 HTTP 8080、内嵌 MQTT 1883、Modbus TCP 15021、Nginx 80。例如 `EASYIOT_MQTT_PORT=1884` 只改变宿主机映射，不能同步把内部 `IOT_MQTT_PORT` 改成 1884。MySQL 不发布宿主机端口。

## 4. 构建并启动完整栈

Docker 构建无需宿主机安装 Java/Maven/Node；后端构建阶段使用 JDK 17 与 Maven，运行阶段为 JRE 17，前端构建使用 Node.js 22，运行阶段为 Nginx。首次拉取和构建需要访问官方镜像仓库、Maven 与 npm 仓库。

以下启动命令用于首次部署。已有部署先按第 7 节备份、构建、检查权限和升级，不要在备份前运行本节的 `up`，以免后端提前执行 SQL 增量。

```bash
dc config --quiet
# 先确认项目固定的 mysql:8.0 镜像在当前平台可获取。
dc pull mysql tdengine
dc build easyiot web
dc up -d --no-build --wait --wait-timeout 300
dc ps
dc logs --tail=120 mysql tdengine easyiot web
dc exec -T web nginx -t
curl --fail --silent --show-error http://127.0.0.1:8088/ >/dev/null
curl --fail --silent --show-error http://127.0.0.1:8088/scada >/dev/null
```

若修改 Web 映射端口，将后续 URL 的 8088 改为实际值。镜像拉取、架构或仓库访问失败应先排查，不要直接把 MySQL 主版本改为其他标签；数据库版本升级需要单独评估、备份与恢复演练。当前基础镜像标签可能随仓库更新而变化，生产应记录本次实际镜像 ID，并根据组织发布流程固定经验证的版本或 digest。

启动顺序为 MySQL 与 TDengine 健康后启动后端、后端健康后启动 web。`--wait` 失败时保留容器与卷，读取日志排查，不要通过反复删卷来重试。[Compose up 与等待选项](https://docs.docker.com/reference/cli/docker/compose/up/)

健康检查只能证明有限条件：MySQL 能用配置中的业务账号执行 `SELECT 1`；后端受保护接口能返回 401；web 首页能下载。它们不保证 SQL 增量完整、云组态权限正确、MQTT 数据已上报或 PLC 点位可读写。`restart: unless-stopped` 也不表示容器一旦 unhealthy 就会自动重启；进程是否退出和健康状态是不同条件。[Docker 重启策略](https://docs.docker.com/engine/containers/start-containers-automatically/)

web 对 easyiot 的依赖包含 `restart: true`：使用 Compose 显式更新或重启后端时同步重启 Nginx，重新解析上游地址。手工在 Compose 之外替换后端容器时仍需主动重启 web；它不表示 Docker 自动重启后端进程时一定连带重启 Nginx。[Compose 启动和重启依赖](https://docs.docker.com/compose/how-tos/startup-order/)

## 5. 数据、默认账号与网络访问

### 持久化与初始化

| Compose 卷 | 容器路径 | 保存内容 |
| --- | --- | --- |
| `mysql-data` | MySQL `/var/lib/mysql` | 用户、物模型、设备、网关、通道、告警、看板、云组态与遥测待写队列（兼容模式另含历史） |
| `tdengine-data` | TDengine `/var/lib/taos` | 遥测历史与数据库元数据 |
| `tdengine-logs` | TDengine `/var/log/taos` | TDengine 服务日志 |
| `mqtt-data` | 后端 `/app/data/mqtt` | Moquette Broker 数据 |
| `backend-logs` | 后端 `/app/logs` | 按日期落盘的业务、原始报文与错误日志 |

默认命名卷的实际名称带项目名前缀，例如 `easyiot_mysql-data`。容器重建会继续挂载同名卷；`dc down` 停止并删除容器及网络，通常保留这些命名卷。`dc down -v`、删除卷和卷清理操作会破坏持久数据，不能用于普通升级或修复。[Docker 卷生命周期](https://docs.docker.com/engine/storage/volumes/)

后端自动执行 `db/schema.sql`，包含云组态表。建表、种子和增量列均有存在性守卫；仅缺列才执行对应 DDL。当前 `continue-on-error=false`，真实 SQL 错误会阻止后端启动。旧版本曾全局忽略错误，升级前需要检查原结构；服务 healthy 仍不能代替业务验收。

默认仅初始化必需的 `admin/admin123`，演示数据默认关闭；`IOT_DEMO_DATA_ENABLED=true` 时才通过一次性事务创建 `user/user123` 及示例产品、设备、网关、通道和规则。关闭开关不会删除已有记录，演示记录删除后重启也不补建；生产开放前按 [内置账号处理](../backend/DEPLOY.md#内置账号处理) 修改种子账号，数据库密码不是网页登录密码。当前密码存储为 BCrypt，没有修改密码的 REST 接口，不能写入明文。

默认关闭遥测模拟器，**不会停用已启用的种子 Modbus 网关**。首次登录后检查“本地Modbus模拟器”网关，停止并禁用它，或换成真实设备连接参数。其目标 `127.0.0.1:15020` 在容器里表示后端容器本身；宿主机运行的 Node 从站不会因此自动可达，JAR 也不会启动该从站。真实设备/外部 MQTT 配置应使用容器能够访问的地址。

### 本机与远程访问

默认浏览器地址是 `http://127.0.0.1:8088`。远端服务器部署时，可从自己电脑建立 SSH 隧道：

```bash
# 在自己的电脑执行，将 user 和 server.example.com 换成实际 SSH 登录目标。
ssh -N -L 127.0.0.1:18088:127.0.0.1:8088 user@server.example.com
```

隧道保持连接时，在自己电脑打开 `http://127.0.0.1:18088`；WebSocket 也会经过相同入口。若要对内网或公网发布 Web，修改绑定为经过确认的地址，配置 HTTPS、访问控制与边界防火墙后再开放。Docker 端口发布可能绕过 UFW 的常规规则，不能只用 `ufw deny` 判断容器端口已被阻断。[官方防火墙说明](https://docs.docker.com/engine/install/ubuntu/#firewall-limitations)

内嵌 Broker 在容器内允许匿名 MQTT；默认 loopback 映射只供宿主机访问。真实设备跨主机访问时，调整 `EASYIOT_MQTT_BIND` 并只允许设备网络来源，设备连接宿主机映射端口。外部 EMQX 是可选 MQTT 网关目标，不会自动接管内嵌 Broker，安装与网关接入见 [DEPLOY_EMQX.md](./DEPLOY_EMQX.md)；同机监听端口必须区分。

## 6. 测试与部署验收

后端 Dockerfile 的 `mvn -B package` 会执行非集成单元测试，前端 Dockerfile 在 `npm run build` 之前执行 `npm test`；第 4 节的两个镜像构建均须成功。构建测试不挂载现有业务数据卷，不连接现有业务库。

完整 MySQL/HTTP/MQTT/WebSocket/Modbus 回归需要独立测试环境，按 [TESTING.md](./TESTING.md) 启用 `-Diot.integration=true`。当前集成测试固定连接本机 3306，并创建独立 `easyiot_test_<时间戳>` 测试库；本文业务 MySQL 没有发布 3306，不应为了回归临时暴露业务数据库或把测试指向业务库。记录和清理测试库需要按测试文档逐一确认。

部署后的只读验收使用宿主机 Node.js 22.12+（包括已有的 Node.js 24），安装步骤见 [ENVIRONMENT_LINUX.md](./ENVIRONMENT_LINUX.md)：

```bash
node --version
node -e 'if (Number(process.versions.node.split(".")[0]) < 22 || typeof WebSocket !== "function") process.exit(1)'
read -r -p '验收用户名（留空使用 admin）: ' EASYIOT_TEST_USERNAME
read -r -s -p '验收密码（留空使用 admin123）: ' EASYIOT_TEST_PASSWORD
printf '\n'
EASYIOT_TEST_USERNAME=${EASYIOT_TEST_USERNAME:-admin}
EASYIOT_TEST_PASSWORD=${EASYIOT_TEST_PASSWORD:-admin123}
export EASYIOT_TEST_USERNAME EASYIOT_TEST_PASSWORD
node tools/deployment-smoke.mjs --url http://127.0.0.1:8088
unset EASYIOT_TEST_USERNAME EASYIOT_TEST_PASSWORD
```

已修改内置账号时使用实际凭据。脚本验证前端路由和资源、API 认证、产品/设备/告警/网关/看板/云组态等只读接口与认证 WebSocket 心跳，不创建、修改或删除业务数据。不要把首页 200 或容器 healthy 等同于这些检查通过。

浏览器直接打开 `/scada`，检查 24 类组件、模板、场景列表及真实绑定状态；需要验证编辑、保存、刷新恢复和普通用户归属权限时，使用经过授权的独立测试场景。关闭模拟器且没有真实上报时显示“等待设备数据”是预期行为，不能据此认定部署失败。

## 7. 备份与升级

### 已运行本文四服务栈后的升级

下面的可执行主流程仅适用于**已经按本文成功运行并验收过 MySQL、TDengine、easyiot、web 四个服务**的后续升级。前后端镜像须仍采用本文的发布标签与健康检查，后端数据目录为 `/app/data/mqtt`、日志目录为 `/app/logs`。旧版两服务配置、自定义镜像或不同目录的部署，先按本节后面的“旧版首次迁移”处理，不直接套用此脚本。

开始前，仓库中的 `backend/docker-compose.yml` 和 `backend/.env` 必须是当前运行栈实际使用的版本，**尚未被新版本文件覆盖**；若本地已更新，先从部署记录找回原文件。复制已经更新的 Compose 不等于备份原配置。先完成下面的备份，再更新源码和新版本 Compose。

确认磁盘空间、现有项目标签与卷挂载。以下步骤在同一 Bash 会话内执行，备份包含敏感数据，目录使用 0700、文件使用 0600。应另存到受控备份存储，并验证可恢复性。

```bash
dc config --quiet
backend_container=$(dc ps -a -q easyiot)
web_container=$(dc ps -a -q web)
mysql_container=$(dc ps -a -q mysql)
td_container=$(dc ps -a -q tdengine)
test -n "${backend_container}" && test -n "${web_container}" && test -n "${mysql_container}" && test -n "${td_container}"
test "$(dkr inspect --format '{{.State.Running}}' "${backend_container}")" = true
test "$(dkr inspect --format '{{.State.Running}}' "${web_container}")" = true
dc exec -T easyiot sh -c 'test -d /app/data/mqtt && test -d /app/logs'
old_backend_image=$(dkr inspect --format '{{.Image}}' "${backend_container}")
old_web_image=$(dkr inspect --format '{{.Image}}' "${web_container}")
rollback_tag=rollback-$(date +%Y%m%d-%H%M%S)

backup_dir="${repo_root}/.cache/deployment-backups/$(date +%Y%m%d-%H%M%S)"
mkdir -p "${backup_dir}"
chmod 0700 "${backup_dir}"
cp backend/.env "${backup_dir}/easyiot.env"
cp backend/docker-compose.yml "${backup_dir}/docker-compose.yml"
printf '%s\n' "${rollback_tag}" > "${backup_dir}/rollback-tag.txt"
dc images > "${backup_dir}/images.txt"
dkr inspect --format '{{range .Mounts}}{{println .Name .Destination}}{{end}}' \
  "${backend_container}" > "${backup_dir}/backend-volumes.txt"
dkr inspect --format '{{range .Mounts}}{{println .Name .Destination}}{{end}}' \
  "${mysql_container}" > "${backup_dir}/mysql-volumes.txt"

# 用独立回退标签保留当前前后端，避免发布标签被覆盖。
dkr tag "${old_backend_image}" "easyiot-backend:${rollback_tag}"
dkr tag "${old_web_image}" "easyiot-web:${rollback_tag}"
dkr image save "easyiot-backend:${rollback_tag}" "easyiot-web:${rollback_tag}" \
  | gzip > "${backup_dir}/application-images.tar.gz"

# 停止业务写入。MySQL 逻辑备份；TDengine 停止后备份数据目录。
dc stop web easyiot
dc stop tdengine
dkr cp "${td_container}:/var/lib/taos/." - | gzip > "${backup_dir}/tdengine-data.tar.gz"
dc exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -u root --single-transaction --routines --triggers --events --hex-blob --set-gtid-purged=OFF --databases "$MYSQL_DATABASE"' \
  | gzip > "${backup_dir}/easyiot.sql.gz"
# 从已停止容器归档挂载目录，避免 Broker 写入时复制。
dkr cp "${backend_container}:/app/data/mqtt" - | gzip > "${backup_dir}/mqtt.tar.gz"
dkr cp "${backend_container}:/app/logs" - | gzip > "${backup_dir}/backend-logs.tar.gz"
chmod 0600 "${backup_dir}"/*
test -s "${backup_dir}/easyiot.sql.gz"
gzip -t "${backup_dir}/easyiot.sql.gz" "${backup_dir}/mqtt.tar.gz" \
  "${backup_dir}/backend-logs.tar.gz" "${backup_dir}/application-images.tar.gz" \
  "${backup_dir}/tdengine-data.tar.gz"
```

备份失败时暂停升级，修复备份或恢复当前服务；不能因为管道产生了 `.gz` 文件就认为备份完整。开头的 `set -o pipefail` 可避免掩盖 dump 失败。该 SQL 使用容器内当前管理员凭据，密码不会作为宿主机命令参数打印；若已修改实际账号而没有同步容器环境，先解决凭据不一致。

TDengine 的目录备份必须配合相同版本/架构的镜像、配置与实际 root 密码；记录 TDengine 镜像 ID。上述备份停止了 TDengine，备份后使用后面的 `dc up` 恢复服务。独立恢复步骤见 [TDengine 指南](TDENGINE.md)。

维护窗口前，在**隔离环境**恢复 MySQL SQL、TDengine 数据和 MQTT 归档、启动对应镜像并运行验收，记录实际 MySQL 版本和备份对应的发布。不要直接复制运行中的 MySQL 数据目录当作一致性备份。恢复到旧数据库结构或跨数据库主版本时由 DBA 评估，不在在线业务库上试验。

备份完成后再取得已审查的新版本源码与 Compose，保留原 `.env` 中的项目名、数据库凭据、端口和 JWT 密钥，只更新发布标签并构建前后端。应用升级不要同时无计划升级 MySQL 镜像：

```bash
new_release=$(date +%Y%m%d-%H%M%S)
sed -i "s|^EASYIOT_IMAGE_TAG=.*$|EASYIOT_IMAGE_TAG=${new_release}|" backend/.env
dc config --quiet
dc build easyiot web
```

镜像以 UID/GID 10001 运行，新建命名卷会保留镜像初始化权限。若管理员导入或恢复文件后，本文两个挂载目录留有 UID 0 文件，**先完成上面备份，保持后端停止，在新镜像构建成功后、启动前**执行一次受限校正：

```bash
dc run --rm --no-deps --user 0 --entrypoint sh easyiot \
  -c 'chown -R 10001:10001 /app/data/mqtt /app/logs'
```

该命令只校正后端挂载的 MQTT 和日志目录，不操作 MySQL 服务或 `mysql-data`。不要全局修改 Docker 数据目录权限。确认校正成功后再运行下面的 `dc up`；若已因权限启动失败，先 `dc stop web easyiot`，备份后校正并重新启动。

```bash
# 审查本版本 SQL 增量后启动；不拉取新的数据库镜像。
dc up -d --no-build --pull never --wait --wait-timeout 300
dc ps
dc logs --tail=150 easyiot mysql web
dc exec -T web nginx -t
# 按第 6 节设置实际验收账号，然后执行。
node tools/deployment-smoke.mjs --url http://127.0.0.1:8088
```

前后端使用同一发布标签并一起升级。若 Compose 定义变化，需要核对原卷挂载和内部网络，不可切换项目名来“修复”启动问题。此流程保存的是已运行本文四服务栈的原配置和原镜像，不能推断它覆盖其他旧版部署。

### 旧版首次迁移到四服务栈

切换存储按 [数据库选择指南](TDENGINE.md) 配置；MySQL 与 TDengine 各自保存历史，选哪个就查询哪个，不需要数据迁移。旧版可能只有 MySQL/后端，没有 web，也可能没有 `/app/data/mqtt`、`/app/logs`，或者把 Broker 数据写到容器临时目录。迁移前按原部署方式建立恢复点，至少保存以下内容：

1. **原来实际使用的** Compose、环境文件、Dockerfile/构建源码、原项目名和发布命令。当前新仓库的文件不能代替这些原文件；原密码和 JWT 密钥应保存于受限备份，不重新生成。
2. 当前容器的实际镜像 ID、镜像引用和镜像归档，MySQL 的实际版本、卷名与挂载关系；外置前端另行备份。
3. 停止业务写入后的 MySQL 逻辑备份，并在隔离环境恢复验证，使用旧部署实际有效的数据库凭据。
4. 已确认的 Broker 数据、日志目录和其他旧版持久文件。结合**旧版源码/启动参数、启动日志与下面的 inspect 输出**确认目录；工作目录只能帮助定位相对路径，不能证明 Broker 一定写在当前版本的路径。

下面只展示读取容器标识和保存已确认目录，不替代旧部署的数据库备份或完整恢复流程：

```bash
read -r -p '实际旧后端容器名或 ID: ' legacy_container
test -n "${legacy_container}"
dkr inspect --format 'image={{.Config.Image}} imageID={{.Image}} workdir={{.Config.WorkingDir}}{{println}}{{range .Mounts}}{{println .Name .Destination}}{{end}}' \
  "${legacy_container}"
dkr logs --tail=100 "${legacy_container}"
```

不要打印完整 inspect 的环境变量来寻找路径，以免泄露凭据。确认原配置与数据库备份方案后，在维护窗口停止旧后端，按实际容器内路径归档；下列提示必须填写已核实的目录，不能填本文新默认路径来碰运气：

```bash
legacy_backup="${repo_root}/.cache/legacy-migration/$(date +%Y%m%d-%H%M%S)"
mkdir -p "${legacy_backup}"
chmod 0700 "${legacy_backup}"
read -r -p '已确认的旧 Broker 容器内绝对路径: ' legacy_mqtt_path
read -r -p '已确认的旧日志容器内绝对路径: ' legacy_log_path
test -n "${legacy_mqtt_path}" && test -n "${legacy_log_path}"
dkr stop "${legacy_container}"
dkr cp "${legacy_container}:${legacy_mqtt_path}" - | gzip > "${legacy_backup}/mqtt.tar.gz"
dkr cp "${legacy_container}:${legacy_log_path}" - | gzip > "${legacy_backup}/logs.tar.gz"
chmod 0600 "${legacy_backup}"/*
gzip -t "${legacy_backup}/mqtt.tar.gz" "${legacy_backup}/logs.tar.gz"
```

同时完成上述原文件、实际镜像与数据库备份；目录不存在或归档失败时暂停迁移。先在隔离环境演练新栈对原数据的兼容性，再保留原项目名和 MySQL 卷，明确新 Broker/日志卷与旧数据的迁移方式。新目录数据导入后若由 root 所有，仅在新 Compose 确实挂载本文两个目标目录、已完成备份且后端停止时，使用上面的 UID 10001 校正命令；不修改 MySQL 卷。

首次迁移失败时，使用**保存的原配置、原镜像与原部署方式**恢复，并评估新 SQL 对原数据库的影响。旧 Compose 未定义 `image: ...:${EASYIOT_IMAGE_TAG}` 时，本节标签切换命令不会控制它；旧镜像没有 curl 时，现版 HTTP 健康检查也不会通过。不能把旧镜像放到新 Compose 下再用 `--wait`，就声称完成了通用旧版回滚。

## 8. 回滚

本节只回退第 7 节“已运行本文四服务栈后的升级”所保存的配置与两个应用镜像，不用于旧版首次迁移。只有确认原版本代码兼容升级后的数据库结构与数据时，才能仅回退应用镜像。以下沿用第 7 节的 `backup_dir` 和 `rollback_tag`；新的会话先指定并核实准确备份目录，读取其中 `rollback-tag.txt`，不要猜测路径。

```bash
test -s "${backup_dir}/easyiot.env"
test -s "${backup_dir}/docker-compose.yml"
test -s "${backup_dir}/application-images.tar.gz"
dc stop web easyiot

# 本地旧镜像已被清理时，从备份加载；命名卷仍须保留。
gzip -dc "${backup_dir}/application-images.tar.gz" | dkr image load
cp "${backup_dir}/easyiot.env" backend/.env
cp "${backup_dir}/docker-compose.yml" backend/docker-compose.yml
chmod 0600 backend/.env
sed -i "s|^EASYIOT_IMAGE_TAG=.*$|EASYIOT_IMAGE_TAG=${rollback_tag}|" backend/.env
dc config --quiet
dc up -d --no-build --pull never --wait --wait-timeout 300
dc ps
dc logs --tail=150 easyiot mysql web
# 按第 6 节设置实际验收账号，然后通过原 Web 映射端口验收。
node tools/deployment-smoke.mjs --url http://127.0.0.1:8088
```

**回退镜像不会回退数据库。** 如果旧版本不兼容当前结构，应先保持应用停止，由 DBA 确认恢复点，在隔离环境验证恢复后，按经过审核的恢复流程恢复对应数据库、配置、MQTT 数据和应用。数据库恢复会丢弃备份之后的写入；JWT 或数据库密码在升级期间已主动变更时，也必须协调恢复，不能只拷贝旧环境文件。

不要运行 `dc down -v`、删卷或全局 prune 来回滚。旧数据库不能通过“脚本可重复执行”推出兼容性，MySQL 主版本回退也不应通过替换容器标签尝试。备份归档要保留到升级稳定并满足组织保留周期后再按策略清理。

## 9. 从 Docker 导出普通 Linux 发布文件

没有本机 Java/Maven/Node 构建环境时，可以利用 Dockerfile 的 `artifacts` 阶段导出 JAR 与静态站点，再按 [普通 Linux 部署](./DEPLOY_LINUX.md) 创建运行用户、数据库、systemd 和 Nginx 配置：

```bash
artifact_dir="${repo_root}/.cache/native-artifacts/$(date +%Y%m%d-%H%M%S)"
mkdir -p "${artifact_dir}/backend" "${artifact_dir}/front"
dkr build --target artifacts --output "type=local,dest=${artifact_dir}/backend" backend
dkr build --target artifacts --output "type=local,dest=${artifact_dir}/front" front
test -s "${artifact_dir}/backend/app.jar"
test -s "${artifact_dir}/front/dist/index.html"
```

产物为 `backend/app.jar` 和 `front/dist/`，导出目录下的这些相对路径用于发布到 `/opt/easyiot/releases/<release>/{app.jar,front/}`；不要把 `dist` 文件夹再嵌套到已作为 Web 根目录的 `front` 内。导出只生成文件，不包含 JRE、数据库、Nginx 服务或自动安装。使用 sudo 构建时产物可能由 root 所有，部署时按 Linux 指南设置最终权限。[Docker 本地文件导出](https://docs.docker.com/build/exporters/local-tar/)

## 10. 故障定位

```bash
dc config --quiet
dc ps -a
dc logs --tail=200 mysql easyiot web
dc exec -T web nginx -t
dkr volume ls
sudo ss -ltnp | grep -E ':(8088|8080|1883)\b'
```

| 现象 | 检查 |
| --- | --- |
| 缺少密码变量、Compose 配置拒绝启动 | `.env` 是否存在、3 个必填随机凭据是否已设置；仅运行 `config --quiet` 防止泄露 |
| 镜像拉取或构建失败 | 仓库可达性、架构支持、磁盘空间、Maven/npm 下载；不要跳过测试掩盖错误 |
| MySQL unhealthy、后端连接失败 | 已有卷与当前凭据是否一致，容器日志和实际账号授权是否正确 |
| 登录后看不到原数据 | 项目名、数据库名、实际挂载卷是否变了；停止新栈并确认原资源，不能删旧卷 |
| 后端 healthy 但云组态 API 500 | SQL 初始化是否完整、`iot_cloud_scene` 是否存在；401 检查未验证数据库 |
| web unhealthy、502、`/scada` 刷新 404 | Nginx 生成配置、上游 `easyiot:8080`、静态站点与 SPA 回退是否完整 |
| 浏览器 WS 失败 | `/ws/realtime` Upgrade、JWT 查询参数、代理与 http/ws 或 https/wss 是否一致 |
| 远程打不开页面 | 默认只绑定 loopback；使用 SSH 隧道或审查实际绑定和边界规则 |
| MQTT 设备连不上 | 宿主机绑定/映射端口与设备目标是否一致，默认不接受跨主机访问 |
| Modbus 种子网关 ERROR | 容器里的 `127.0.0.1` 不是宿主机；禁用示例或配置真实可达设备 |
| 文件写入失败 | 新建卷是否保留镜像中 UID 10001 的权限，已有卷迁移后是否适配；不要全局放开权限 |

业务日志保存在 `backend-logs` 的日期目录，可从后端 `/app/logs` 导出受限副本；原始设备报文可能包含业务数据。实时状态在内存，应用重启后等待设备再次上报；历史默认保存在 TDengine，场景与遥测待写队列保存在 MySQL。TDengine 暂时不可用时保留队列重试，排障与数据迁移见 [TDengine 指南](TDENGINE.md)。本文流程不构成千级或万级设备容量保证，生产资源应结合采集频率、数据保留时间和并发访问验证。
