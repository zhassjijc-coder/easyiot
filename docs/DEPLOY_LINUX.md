# 普通 Linux 部署：JRE、MySQL、TDengine、Nginx 与可选 EMQX

本文提供 Ubuntu 24.04 的安装示例，部署当前 EasyIoT 后端、白蓝色前端与云组态。其他发行版需调整包名、服务名及 MySQL 管理员登录方式。应用运行需要 JRE 17；源码构建需要 JDK 17、Maven 和 Node.js 22.12+，部署验收脚本也需要 Node.js 22.12+。软件实际版本以服务器包仓库和安装输出为准，不假定所有 Linux 仓库都提供相同版本。

MQTT Broker 已内嵌在后端中，MySQL 业务库与 TDengine 遥测库为默认必需服务；先按 [TDengine 安装与配置](TDENGINE.md) 安装 `taosd` 和 `taosadapter`。EMQX 用于外部 MQTT 接入，可按 [EMQX 部署与接入](./DEPLOY_EMQX.md) 单独安装。EMQX 不会自动替换内嵌 Broker。本文不包含容器部署，Docker 方案见 [部署入口](../backend/DEPLOY.md)。

除明确注明的命令外，以下所有命令从仓库根目录执行；配置、构建、首次发布各段在同一个 Bash 会话中运行。首次部署先在受控网络完成，验证后再配置域名、HTTPS 和对外访问。

## 1. 核对系统与安装环境

```bash
# 当前目录必须包含 backend/、front/、deploy/、tools/。
test -f backend/pom.xml && test -f front/package.json
repo_root=$(pwd)
set -euo pipefail

cat /etc/os-release
uname -m

# Ubuntu 24.04：更新索引后先检查候选版本，再安装。
sudo apt-get update
apt-cache policy openjdk-17-jdk-headless maven mysql-server nginx gettext-base
sudo apt-get install -y openjdk-17-jdk-headless maven mysql-server nginx \
  gettext-base curl openssl ca-certificates lsb-release

lsb_release -a
/usr/lib/jvm/java-17-openjdk-$(dpkg --print-architecture)/bin/java -version
mvn -version
mysql --version
nginx -v
command -v envsubst

sudo systemctl enable --now mysql
sudo systemctl status mysql --no-pager
sudo mysql -e 'SELECT VERSION();'
```

确认 MySQL 候选与实际版本满足项目的 MySQL 8.x 要求。上述 `sudo mysql` 使用本机管理员登录；如果服务器采用密码认证，改为 `mysql -u root -p`。不要直接套用其他版本数据库的认证插件或授权语句。

运行主机可以只安装 `openjdk-17-jre-headless`，构建在另一台主机或 CI 完成。若 `/usr/bin/java` 已指向其他 Java 主版本，执行 `sudo update-alternatives --config java`，选择刚安装的 Java 17，并核对 `java -version`；本文 systemd 服务明确使用 `/usr/bin/java`。

按 [环境安装步骤](./ENVIRONMENT_LINUX.md) 中的官方二进制下载、架构匹配与 SHA256 校验流程安装 Node.js 22，然后验证：

```bash
node --version
npm --version
node -e 'const [major, minor] = process.versions.node.split(".").map(Number); if (major < 22 || (major === 22 && minor < 12) || typeof WebSocket !== "function") process.exit(1)'
```

部署验收脚本使用原生 WebSocket，接受 Node.js 22.12+（包括已安装的 Node.js 24）；不要直接依赖 Ubuntu 仓库的旧版 Node.js，需通过上述检查。安装其他架构的二进制前先核对 `uname -m`。

## 2. 创建运行账号与目录

目录布局如下：

```text
/opt/easyiot/releases/<release>/app.jar
/opt/easyiot/releases/<release>/front/
/opt/easyiot/current -> /opt/easyiot/releases/<release>
/etc/easyiot/easyiot.env
/var/lib/easyiot/mqtt/
/var/log/easyiot/
```

```bash
if ! id easyiot >/dev/null 2>&1; then
  sudo useradd --system --user-group --home-dir /var/lib/easyiot \
    --shell /usr/sbin/nologin easyiot
fi

sudo install -d -o root -g root -m 0755 /opt/easyiot /opt/easyiot/releases
sudo install -d -o root -g root -m 0700 /etc/easyiot
sudo install -d -o easyiot -g easyiot -m 0750 /var/lib/easyiot \
  /var/lib/easyiot/mqtt /var/log/easyiot
```

运行用户只能写 MQTT 数据与日志目录；发布目录由管理员管理，前端静态文件需允许 Nginx 读取。不要把整个仓库或发布目录改为运行用户所有。

## 3. 创建业务数据库与配置文件

以下用于**首次创建新的数据库账号**。若已存在 `easyiot` 账号或业务库，先确认现有权限与密码，跳过创建账号步骤并使用现有凭据；不要为了照抄示例重置现有账号密码。

```bash
# 密码只保存在当前 shell 变量与受限配置文件中，不输出到终端。
db_password=$(openssl rand -base64 32)
jwt_secret=$(openssl rand -base64 48)

sudo mysql <<SQL
CREATE DATABASE IF NOT EXISTS easyiot CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'easyiot'@'127.0.0.1' IDENTIFIED BY '${db_password}';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX ON easyiot.* TO 'easyiot'@'127.0.0.1';
SQL

sudo install -o root -g root -m 0600 deploy/linux/easyiot.env.example /etc/easyiot/easyiot.env
sudo tee /etc/easyiot/easyiot.env >/dev/null <<EOF
MYSQL_HOST=127.0.0.1
MYSQL_PORT=3306
MYSQL_DB=easyiot
MYSQL_USERNAME=easyiot
MYSQL_PASSWORD=${db_password}
IOT_TELEMETRY_STORE=tdengine
IOT_TDENGINE_URL=http://127.0.0.1:6041
IOT_TDENGINE_DATABASE=easyiot_ts
IOT_TDENGINE_USERNAME=root
IOT_TDENGINE_PASSWORD=REPLACE_WITH_TDENGINE_PASSWORD
IOT_TDENGINE_KEEP_DAYS=365
SERVER_ADDRESS=127.0.0.1
SERVER_PORT=8080
IOT_JWT_SECRET=${jwt_secret}
IOT_SIMULATOR_ENABLED=false
IOT_DEMO_DATA_ENABLED=false
IOT_MQTT_PORT=1883
IOT_MODBUS_SERVER_HOST=127.0.0.1
IOT_MODBUS_SERVER_PORT=15021
IOT_MQTT_DATA_PATH=/var/lib/easyiot/mqtt
LOG_HOME=/var/log/easyiot
TZ=Asia/Shanghai
EOF
sudo chmod 0600 /etc/easyiot/easyiot.env
# 验证应用账号的实际 TCP 登录，密码仅传给此子进程，不回显。
MYSQL_PWD="${db_password}" mysql --protocol=TCP -h 127.0.0.1 -u easyiot \
  --database=easyiot -e 'SELECT CURRENT_USER(), DATABASE();'
unset db_password jwt_secret
# 填入已安装 TDengine 的实际密码；不要保留占位值。
sudoedit /etc/easyiot/easyiot.env
```

现有账号场景可直接复制模板后 `sudoedit /etc/easyiot/easyiot.env`，填写已确认的数据库凭据和由 `openssl rand -base64 48` 生成的 JWT 密钥。不要保留模板占位值。配置文件由 systemd 读取，不需要让 `easyiot` 用户或 Nginx 用户直接读取它；也不要在问题反馈中贴出其全部内容。

MySQL 远程部署时修改 `MYSQL_HOST` 与对应账号的允许来源，限制数据库访问，并按实际环境配置连接保护。当前默认 JDBC URL 含 `useSSL=false`；需要 TLS 时使用完整的 `SPRING_DATASOURCE_URL` 覆盖连接串，不要认为修改地址就已启用 TLS。

### 初始化与升级 SQL

后端默认在每次启动时执行 `backend/src/main/resources/db/schema.sql`，数据库账号需要上述建表、增量修改与种子数据写入权限。脚本包含云组态表 `iot_cloud_scene`，旧库升级后需确认此表实际创建成功。

建表、种子数据和增量列都有存在性守卫；缺列才通过会话级 `PREPARE` 执行 `ALTER TABLE`，可以重复初始化。当前 `continue-on-error=false`，权限、语法或其他迁移错误会阻止启动，不能为了启动成功将它改成全局忽略。旧版本曾忽略 SQL 错误，升级时尤其需要核对原数据库结构及日志。

DBA 管理初始化时，可以在维护窗口手工执行同步脚本，并关闭应用自动初始化：

```bash
# 从仓库根执行，管理员权限和目标数据库必须确认正确。
# 任意 SQL 错误立即失败，不使用 --force。
mysql -u root -p easyiot < backend/sqls/schema.sql 2> schema-init-errors.log
cat schema-init-errors.log

# 只有核对完整表、列和种子数据后，才在环境文件中添加：
# SPRING_SQL_INIT_MODE=never
```

检查命令退出码和错误日志；存在错误先修复，再重新执行并验收。开启 `SPRING_SQL_INIT_MODE=never` 的后续升级必须由 DBA 执行新版本迁移，不能再依赖应用自动创建云组态等新表。

schema.sql 仅包含建表升级与必需管理员初始化。默认不创建演示数据；`IOT_DEMO_DATA_ENABLED=true` 时才由独立初始化器事务执行 demo-data.sql，每库仅成功一次，删除示例后重启不补建。普通 user 账号属于可选演示数据。生产开放前修改这些账号的密码。当前没有修改密码的 REST 接口，密码存储为 BCrypt，不能在 `sys_user.password` 写入明文。密码替换方法见 [部署入口中的账号处理](../backend/DEPLOY.md#内置账号处理)。

`IOT_SIMULATOR_ENABLED=false` 仅关闭遥测模拟器，**不会**停用已启用的网关。首次登录后检查示例“本地Modbus模拟器”网关，停止并禁用它，或填入实际设备连接参数。Node 从站模拟器需另外启动，JAR 不会自动拉起它。

## 4. 构建与部署前测试

```bash
# 始终从仓库根开始；子目录命令放在子 shell 中。
java -version
mvn -version
node --version
(cd backend && mvn -B package)
(cd front && npm ci && npm test && npm run build)

test -s backend/target/easy-iot-backend-1.0.0.jar
test -s front/dist/index.html
```

普通后端测试不连接数据库，会跳过显式启用的集成测试；`package` 同时运行单元测试并构建可执行 JAR。前端测试及构建检查主题、云组态组件、编辑历史、数据绑定与类型契约。不要用 `-DskipTests` 作为生产发布的默认验证方式。

若需完整 MySQL、HTTP、MQTT、WebSocket、Modbus 回归，先准备**独立测试环境和测试账号**，再运行：

```bash
read -r -p '测试 MySQL 用户: ' MYSQL_USERNAME
read -r -s -p '测试 MySQL 密码: ' MYSQL_PASSWORD
printf '\n'
export MYSQL_USERNAME MYSQL_PASSWORD
(cd backend && mvn -B -Diot.integration=true package)
unset MYSQL_USERNAME MYSQL_PASSWORD
```

集成测试固定连接 `127.0.0.1:3306`，不读取 `MYSQL_HOST/MYSQL_PORT`；测试账号需有创建 `easyiot_test_<时间戳>` 数据库、建表与读写权限。HTTP、MQTT 和测试从站使用随机端口。测试不会使用业务库 `easyiot`，但会保留测试库供排查，名称记录在 `backend/.cache/test-database.txt` 与 `test-databases.txt`；确认记录后仅清理属于本次测试的库。完整测试说明见 [TESTING.md](./TESTING.md)。

## 5. 发布 JAR 与前端

```bash
release_id=$(date +%Y%m%d-%H%M%S)
release_dir=/opt/easyiot/releases/${release_id}
sudo install -d -o root -g root -m 0755 "${release_dir}" "${release_dir}/front"
sudo install -o root -g easyiot -m 0640 backend/target/easy-iot-backend-1.0.0.jar "${release_dir}/app.jar"
sudo cp -a front/dist/. "${release_dir}/front/"
sudo chown -R root:root "${release_dir}/front"
sudo find "${release_dir}/front" -type d -exec chmod 0755 {} +
sudo find "${release_dir}/front" -type f -exec chmod 0644 {} +

# 首次发布；升级时先按第 8 节停服务并备份。
sudo ln -sfn "${release_dir}" /opt/easyiot/current.next
sudo mv -Tf /opt/easyiot/current.next /opt/easyiot/current
sudo install -o root -g root -m 0644 deploy/linux/easyiot.service /etc/systemd/system/easyiot.service
sudo systemctl daemon-reload
sudo systemctl enable --now easyiot
sudo systemctl status easyiot --no-pager
sudo journalctl -u easyiot -n 100 --no-pager
```

确认日志没有数据库连接、初始化、JWT 密钥或 MQTT 监听失败。`active` 表示进程运行，不代表所有接口、网关和新表均已可用。服务限制可写路径为 `/var/lib/easyiot`、`/var/log/easyiot`；修改存储路径时应同步调整 systemd 的 `ReadWritePaths`。

## 6. 配置 Nginx

与 Docker 复用同一份 [Nginx 模板](../front/nginx/default.conf.template)，只替换两个 EasyIoT 变量，保留 `$host`、`$uri`、`$http_upgrade` 等 Nginx 原生变量。

```bash
export EASYIOT_API_UPSTREAM=127.0.0.1:8080
export EASYIOT_WEB_ROOT=/opt/easyiot/current/front
envsubst '${EASYIOT_API_UPSTREAM} ${EASYIOT_WEB_ROOT}' \
  < front/nginx/default.conf.template | sudo tee /etc/nginx/conf.d/easyiot.conf >/dev/null
unset EASYIOT_API_UPSTREAM EASYIOT_WEB_ROOT

# Ubuntu 新安装的默认站点会竞争端口 80；已有其他站点时先审查冲突。
if [ -L /etc/nginx/sites-enabled/default ]; then
  sudo unlink /etc/nginx/sites-enabled/default
fi
sudo nginx -t
sudo systemctl enable --now nginx
sudo systemctl reload nginx
sudo systemctl status nginx --no-pager
curl --fail --silent --show-error http://127.0.0.1/ >/dev/null
curl --fail --silent --show-error http://127.0.0.1/scada >/dev/null
```

模板包含 `/api/` 代理、`/ws/realtime` WebSocket 升级与查询参数保留、`/scada` 等 SPA 深链接回退、静态资源缓存和首页禁缓存。页面访问使用 Nginx 的 80 端口，后端 REST 仅监听 `127.0.0.1:8080`。HTTPS 在验证通过后按组织证书与域名配置，浏览器会相应使用 `wss`。

如使用 UFW，在启用防火墙前保留当前 SSH 访问：

```bash
sudo ufw allow OpenSSH
sudo ufw allow 'Nginx Full'
sudo ufw status verbose
# MQTT 仅按设备来源放行，例如以下命令须替换为实际设备网段：
# sudo ufw allow from <device-cidr> to any port 1883 proto tcp
```

[Modbus TCP 服务端](MODBUS.md) 在启用对应网关后监听。远程设备接入时，将 `IOT_MODBUS_SERVER_HOST` 改为服务器 VPN 地址，重启后端并只允许设备网段访问 TCP 15021。客户端模式无需开放此入站端口。

内嵌 MQTT 监听 `0.0.0.0:1883` 且默认匿名访问，应限制设备网络来源。若在同机安装 EMQX，不能让两者都占用 1883；按照 [EMQX 指南](./DEPLOY_EMQX.md) 区分监听端口与网关目标。3306 不应直接面向公网，8080 已限定本机访问。

## 7. 部署后验收

```bash
# 从仓库根运行；通过 Nginx 验证而不是绕过代理。
# 首次部署默认只读验收账号为 admin/admin123。
# 已修改种子账号时必须使用实际账号，否则登录验收会失败。
read -r -p '验收用户名（留空使用 admin）: ' EASYIOT_TEST_USERNAME
read -r -s -p '验收密码（留空使用 admin123）: ' EASYIOT_TEST_PASSWORD
printf '\n'
EASYIOT_TEST_USERNAME=${EASYIOT_TEST_USERNAME:-admin}
EASYIOT_TEST_PASSWORD=${EASYIOT_TEST_PASSWORD:-admin123}
export EASYIOT_TEST_USERNAME EASYIOT_TEST_PASSWORD
node tools/deployment-smoke.mjs --url http://127.0.0.1
unset EASYIOT_TEST_USERNAME EASYIOT_TEST_PASSWORD
```

该脚本执行只读验收：登录、前端与 API 路由以及 WebSocket 连接等检查；不会创建业务设备、修改告警或覆盖场景。脚本要求 Node.js 22.12+，不能把普通 `curl /` 返回 200 等同于所有协议和业务功能通过。

另外在浏览器确认 `/scada` 可以直接打开，24 类组件与行业模板正常显示；在经过授权的测试场景中保存布局和设备绑定，刷新后仍能恢复，真实数据不被未绑定组件的演示值替代。已有生产场景只读检查，不为了验收覆盖用户场景。检查管理员全量可见、普通用户仅能访问本人场景的权限行为。

无真实设备时，绑定组件显示“等待设备数据”是正常现象；生产模拟器已关闭。实际 MQTT 上报、外部 EMQX 网关、PLC 寄存器读写需用独立测试设备验收，完整自动协议回归使用第 4 节的独立集成测试。

## 8. 备份、升级与回滚

先确认目标数据库、磁盘空间与当前发布路径。备份应包含全部业务表，另需备份 TDengine 遥测库和 MySQL 待写队列，按 [混合存储备份](TDENGINE.md#备份与回滚) 完成 TDengine 一致性备份；下面的 MySQL dump 不包含 TDengine 历史。尤其是 `sys_user`、产品、设备、网关、通道、告警、`iot_dashboard` 和 `iot_cloud_scene`；仅保存 JAR 或导出云组态 JSON 不能恢复设备 ID 与用户归属。

```bash
# 维护窗口执行：先停写入，避免应用升级/DDL与备份同时进行。
old_release=$(readlink -f /opt/easyiot/current)
test -n "${old_release}"
sudo systemctl stop easyiot

backup_dir=/var/backups/easyiot/$(date +%Y%m%d-%H%M%S)
sudo install -d -o root -g root -m 0700 "${backup_dir}"
sudo mysqldump --single-transaction --routines --triggers --events \
  --hex-blob --set-gtid-purged=OFF easyiot | gzip | \
  sudo tee "${backup_dir}/easyiot.sql.gz" >/dev/null
sudo cp /etc/easyiot/easyiot.env "${backup_dir}/easyiot.env"
printf '%s\n' "${old_release}" | sudo tee "${backup_dir}/release-path.txt" >/dev/null
sudo tar -czf "${backup_dir}/mqtt.tar.gz" -C /var/lib/easyiot mqtt
sudo chmod 0600 "${backup_dir}"/*
```

管理员采用密码认证时把 `sudo mysqldump` 改为相应的 `mysqldump -u root -p`，不要把明文密码放到命令参数。检查备份文件非空、`gzip -t` 通过，并在隔离环境恢复验证。保留备份所用 MySQL 版本与当前数据库结构记录。

新版本先完成第 4 节构建与回归，再按第 5 节**仅上传文件的部分**创建新 `release_dir`，审查增量 SQL，然后在维护窗口切换：

```bash
# 服务应已停止，release_dir 是本次新发布目录。
test -s "${release_dir}/app.jar" && test -s "${release_dir}/front/index.html"
sudo ln -sfn "${release_dir}" /opt/easyiot/current.next
sudo mv -Tf /opt/easyiot/current.next /opt/easyiot/current
sudo systemctl start easyiot
sudo systemctl status easyiot --no-pager
sudo journalctl -u easyiot -n 150 --no-pager
sudo nginx -t
sudo systemctl reload nginx
node tools/deployment-smoke.mjs --url http://127.0.0.1
```

升级验收使用实际的 `EASYIOT_TEST_USERNAME/PASSWORD`；上面命令如果没有设置，会使用脚本默认账号。前后端作为同一发布目录切换，避免新前端配旧接口。若增量 SQL 失败，应停服务处理，不能忽略错误继续运行。

只有确认旧版本兼容当前数据库结构和数据时，才可单纯回退发布链接：

```bash
sudo systemctl stop easyiot
test -s "${old_release}/app.jar" && test -s "${old_release}/front/index.html"
sudo ln -sfn "${old_release}" /opt/easyiot/current.next
sudo mv -Tf /opt/easyiot/current.next /opt/easyiot/current
sudo systemctl start easyiot
sudo systemctl reload nginx
node tools/deployment-smoke.mjs --url http://127.0.0.1
```

**更换 JAR 不保证数据库可回滚。** 不兼容迁移需要 DBA 在停止业务写入后恢复已验证的数据库备份、对应发布与配置，必要时恢复 MQTT 数据。数据库恢复会丢弃备份之后的业务写入，必须确认恢复点；不要在在线业务库上直接试运行恢复命令。不能只对新版本执行过的 SQL 使用“幂等”一词，就推断旧版本可安全恢复。

## 9. 故障定位

```bash
sudo systemctl status easyiot mysql nginx --no-pager
sudo journalctl -u easyiot -n 200 --no-pager
sudo journalctl -u mysql -n 100 --no-pager
sudo nginx -t
sudo tail -n 100 /var/log/nginx/error.log
sudo find /var/log/easyiot -maxdepth 2 -type f -name '*.log' -print
sudo ss -ltnp | grep -E ':(80|443|8080|1883|3306)\b'
sudo namei -l /opt/easyiot/current/front/index.html
sudo namei -l /var/lib/easyiot/mqtt
```

| 现象 | 检查 |
| --- | --- |
| systemd `203/EXEC` 或 Java 启动失败 | `/usr/bin/java` 是否为 JRE 17、JAR 是否完整、运行账号和目录是否存在 |
| `200/CHDIR` 或日志/MQTT 路径写入失败 | `current` 链接、目录权限、配置路径及 `ReadWritePaths` 是否一致 |
| 数据库连接失败 | MySQL 服务、实际账号来源、凭据、数据库名与远程网络连通性；不要贴出完整环境文件 |
| 云组态接口 500 或缺表 | 检查 SQL 初始化日志与 `iot_cloud_scene`，特别是 CREATE/ALTER 权限和禁用自动初始化后的手工迁移 |
| Nginx 502 | 后端是否运行、8080 本机监听和 `EASYIOT_API_UPSTREAM` 生成结果 |
| `/scada` 刷新 404、页面加载旧版本 | SPA 回退、`current/front` 权限、Nginx 实际配置及静态文件发布是否完整 |
| 页面有数据但 WebSocket 不连接 | `/ws/realtime` 的 Upgrade 头、JWT 查询参数、HTTPS/wss 与反向代理配置 |
| 1883 被占用 | 内嵌 Broker、外部 EMQX 或其他进程是否使用同一端口，监听与设备目标端口是否一致 |
| 网关 ERROR、设备等待数据 | 示例网关是否停用；实际 PLC/EMQX 地址是否可达、通道是否绑定正确 SN 和点位 |
| 验收登录 401 | 当前账号是否已改密、验收环境变量是否正确、JWT 密钥是否在升级时意外改变 |

日志分为 `/var/log/easyiot/<日期>/app.log`、`device-raw.log` 和 `error.log`，原始设备日志用于核对 MQTT Topic 与 Modbus 报文。应用实时值保存在内存，重启后等待重新上报；遥测历史默认在 TDengine，云组态配置和待写队列在 MySQL 中。存储切换、历史延迟及各库独立保存方式见 [混合存储指南](TDENGINE.md)。堆内存参数只是部署起点，本项目没有提供千级或万级设备容量保证，应根据实际采集频率、组件数和并发访问进行压测后调整。
