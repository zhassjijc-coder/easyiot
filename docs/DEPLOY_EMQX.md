# EMQX 安装、认证与 EasyIoT 外部 MQTT 接入

本文使用 Ubuntu 24.04、amd64 和 EMQX 6.3.1 LTS，提供可在服务器复现的安装与业务验收步骤。官方版本和许可资料核对日期为 2026-10-03；本次没有在 Linux 上下载、安装或运行 EMQX，以下步骤仍需在目标服务器执行验证。基础工具先按 [Linux 环境安装](./ENVIRONMENT_LINUX.md) 准备，平台先按 [Linux 部署](./DEPLOY_LINUX.md) 正常运行。

EMQX 是可选外部 Broker。EasyIoT 已带 Moquette Broker；安装 EMQX 不会自动替换它，EMQX Dashboard 用户、MQTT 账号、HTTP API Key 也不会自动成为 EasyIoT 平台账号。

## 1. 版本、许可与本篇端口约定

官方 Ubuntu 文档支持 24.04 和 22.04，当前安装示例及 GitHub 最新 LTS 为 6.3.1。[Ubuntu 安装说明](https://docs.emqx.com/en/emqx/latest/get-started/deploy/install-ubuntu.html)、[固定版本发布与下载](https://github.com/emqx/emqx/releases/tag/6.3.1)

从 5.9 起，EMQX 将社区与企业版整合为 BSL 1.1 的源码可用产品。安装包带单节点 Community License；满足 Additional Use Grant 的独立单节点生产部署可以免费使用，并非所有生产使用都必须付费。集群及向第三方提供 EMQX 托管服务、嵌入式商业产品等使用需要商业许可；旧 Apache 2.0 开源发行版仍保持原许可。项目对外销售、托管或集群场景应核对实际许可条款，不能把“单节点”作为所有商业场景都免费使用的依据。[官方许可 FAQ](https://www.emqx.com/zh/content/license-faq)

本篇固定使用：

| 服务 | 监听地址 | 使用者 |
| --- | --- | --- |
| EasyIoT 内嵌 MQTT | 0.0.0.0:1883 | 现有默认内嵌接入，保持 IOT_MQTT_PORT=1883 |
| EMQX MQTT TCP | 127.0.0.1:1884 | 同机外部网关与实验 MQTT 客户端 |
| EMQX Dashboard/API | 127.0.0.1:18083 | 本机或通过 SSH 隧道管理 |
| EasyIoT HTTP | 127.0.0.1:8080 | 由 Nginx 代理的平台 API |

本篇全部 EMQX 发布/订阅和网关目标都使用 1884，不需要修改应用默认 MQTT 端口。若实际部署希望 EMQX 对设备网络使用 1883，可交换：应用内嵌端口改为 IOT_MQTT_PORT=1884，EMQX 改为 1883，网关和所有测试客户端同步改用 EMQX 的 1883。不要把 IOT_MQTT_PORT 当作外部 EMQX 连接配置，也不要混用两套端口。

先检查占用：

```bash
cat /etc/os-release
dpkg --print-architecture
sudo ss -ltnp | grep -E ':(1883|1884|18083)\b' || true
```

1883 已被 EasyIoT 占用是本方案的预期。1884、18083 被其他服务占用时先定位并调整本方案，不能直接停止未知进程。

## 2. 官方 apt 源下载、固定版本与安装

本节只用于首次安装。若已经安装 EMQX，先用现有管理方式检查版本、许可证、配置和数据，制定升级计划；不要覆盖现有认证数据或整段重写生产配置。

apt 源脚本名称仍含 emqx-enterprise5，它是当前官方 Ubuntu 文档提供的仓库入口，并不表示单节点用户必须购买许可证。先下载并检查脚本，再配置软件源：

```bash
sudo apt-get update
sudo apt-get install -y curl ca-certificates openssl jq mosquitto-clients
emqx_repository_script=$(mktemp /tmp/easyiot-emqx-repository.XXXXXX)
curl --fail --location --show-error --retry 3 \
  https://packagecloud.io/install/repositories/emqx/emqx-enterprise5/script.deb.sh \
  --output "$emqx_repository_script"
less "$emqx_repository_script"
sudo bash "$emqx_repository_script"
sudo apt-get update
apt-cache policy emqx
apt-cache madison emqx
```

确认 apt 候选来自已配置的官方仓库。选择 6.3.1 的准确 apt 包版本，不猜测 Debian 修订后缀；若仓库没有该版本，停止安装，使用官方发布页 Ubuntu 24.04 / amd64 的 .deb 和对应 sha256 文件，或重新核对当前支持的 LTS，不能默默切换为未知 latest。

下面的 Bash 子会话会先下载包和依赖，再安装固定版本。临时 mask 可防止安装脚本启动默认 1883，与平台内嵌 Broker 冲突；完成下一节配置前保持 mask：

```bash
bash <<'BASH'
set -euo pipefail
if dpkg-query -W emqx >/dev/null 2>&1; then
  printf '检测到已有 EMQX 包或配置，停止首次安装流程。\n' >&2
  exit 1
fi

emqx_package_version=$(apt-cache madison emqx |
  awk '$3 ~ /^([0-9]+:)?6[.]3[.]1([-+~]|$)/ {print $3; exit}')
if [ -z "$emqx_package_version" ]; then
  printf '官方仓库中未找到 6.3.1，请核对发布页，不自动升级到 latest。\n' >&2
  exit 1
fi
printf '安装固定包版本：%s\n' "$emqx_package_version"
sudo systemctl mask --runtime emqx.service
sudo apt-get --download-only install --no-install-recommends \
  "emqx=$emqx_package_version"
sudo apt-get install --no-install-recommends "emqx=$emqx_package_version"
sudo apt-mark hold emqx
dpkg-query -W emqx
BASH
```

apt 缓存在 /var/cache/apt/archives；APT 的签名与包校验由包管理器处理。hold 用来避免常规升级意外改变 Broker 主/次版本；后续仍应按官方安全更新与升级说明主动维护版本，升级时先备份，明确目标版本后解除 hold。临时 mask 在重启后失效，因此在配置完成前不要重启服务器。

手动 .deb 安装需先校验官方 sha256，再用 sudo apt-get install ./下载的包.deb 解析依赖；同样先临时 mask 服务并完成 1884 配置。不要用 Ubuntu 22.04 或其他 CPU 架构包代替 24.04 / amd64 包。

6.3 为 DEB/RPM 增加 /opt/emqx 的符号链接，实际 FHS 路径仍保留：配置 /etc/emqx、数据 /var/lib/emqx、日志 /var/log/emqx、程序 /usr/lib/emqx/bin。[目录映射](https://docs.emqx.com/en/emqx/latest/get-started/deploy/install.html)

## 3. 安全模式、监听、认证与 ACL

EMQX 6.3 默认仍为 legacy。本篇新部署选择 hardened，它要求非默认 Erlang cookie、显式认证与有效授权；否则启动或客户端操作会失败。该模式也会拒绝使用 public 密码的 Dashboard 账号，包括已经初始化的 admin，不能先用默认密码登录再改密。本篇在第 4 节通过本机 CLI 设置管理密码，完成后才进入 Dashboard。安全模式必须通过启动环境设置，不能放进 base.hocon。[安全模式说明](https://docs.emqx.com/en/emqx/latest/guides/access-control/security-profile.html)

下面命令仅用于刚安装的全新实例。先备份包提供的配置：

```bash
emqx_config_backup=/var/backups/emqx/initial-$(date +%Y%m%d-%H%M%S)
sudo install -d -o root -g root -m 0700 "$emqx_config_backup"
sudo cp -a /etc/emqx/. "$emqx_config_backup/"

# emqx 账号/组由安装包创建，先确认。
getent passwd emqx
getent group emqx

emqx_cookie=$(openssl rand -hex 32)
# 保留其他启动环境项，仅替换本方案的两项。
sudo sed -i '/^EMQX_SECURITY_PROFILE=/d;/^EMQX_NODE__COOKIE=/d' /etc/emqx/emqx.env
printf 'EMQX_SECURITY_PROFILE=hardened\nEMQX_NODE__COOKIE=%s\n' "$emqx_cookie" |
  sudo tee -a /etc/emqx/emqx.env >/dev/null
unset emqx_cookie
sudo chown root:emqx /etc/emqx/emqx.env
sudo chmod 0640 /etc/emqx/emqx.env
```

将下列基线写入 /etc/emqx/base.hocon。这里只允许同机接入 EMQX，不开放公网匿名访问：

```bash
sudo tee /etc/emqx/base.hocon >/dev/null <<'HOCON'
listeners.tcp.default {
  bind = "127.0.0.1:1884"
}
dashboard.listeners.http {
  bind = "127.0.0.1:18083"
}

authentication = [
  {
    mechanism = password_based
    backend = built_in_database
    enable = true
    user_id_type = username
    password_hash_algorithm {
      name = sha256
      salt_position = suffix
    }
  }
]

authorization {
  no_match = deny
  sources = [
    {
      type = file
      enable = true
      path = "/etc/emqx/acl.conf"
    }
  ]
}
HOCON

sudo tee /etc/emqx/acl.conf >/dev/null <<'ACL'
%% 平台网关只读遥测与发布设备命令。
{allow, {username, "easyiot-emqx-gateway"}, subscribe, ["iot/device/+/data"]}.
{allow, {username, "easyiot-emqx-gateway"}, publish, ["iot/device/+/command"]}.
%% 实验设备只能使用自己的 SN Topic。
{allow, {username, "EMQX_TEST_001"}, publish, ["iot/device/EMQX_TEST_001/data"]}.
{allow, {username, "EMQX_TEST_001"}, subscribe, ["iot/device/EMQX_TEST_001/command"]}.
{deny, all}.
ACL

sudo chown root:emqx /etc/emqx/base.hocon /etc/emqx/acl.conf
sudo chmod 0640 /etc/emqx/base.hocon /etc/emqx/acl.conf
sudo /opt/emqx/bin/emqx check_config
```

密码认证器采用内建数据库，用户名类型为 username；SHA256 与 salt 的配置来自官方示例，客户端仍发送普通密码，EMQX 负责哈希存储。若组织要求 bcrypt/PBKDF2，可按 [认证器说明](https://docs.emqx.com/en/emqx/latest/guides/access-control/authn/mnesia.html) 配置并重新验证。

配置优先级是 base.hocon < cluster.hocon < emqx.conf < 环境变量。Dashboard/API 修改保存在运行时 cluster.hocon；不要手工编辑该文件。若已有配置在更高优先级覆盖监听端口或认证器，应修改真正的配置来源。[配置说明](https://docs.emqx.com/en/emqx/latest/guides/configuration/configuration.html)

ACL 从上到下匹配，本例最后拒绝其他操作；不要保留默认示例中的本机 IP 全部允许规则，否则本机实验无法证明 Topic 权限有效。Dashboard/API 编辑文件 ACL 后，EMQX 会转为读取 data/authz/acl.conf，之后只改原 /etc/emqx/acl.conf 不会生效。[文件 ACL 说明](https://docs.emqx.com/en/emqx/latest/guides/access-control/authz/file.html)

## 4. 启动与确认实际监听

```bash
sudo systemctl unmask --runtime emqx.service
sudo systemctl enable --now emqx
sudo systemctl status emqx --no-pager
sudo journalctl -u emqx -n 100 --no-pager
sudo /opt/emqx/bin/emqx ctl status
sudo /opt/emqx/bin/emqx ctl listeners
sudo /opt/emqx/bin/emqx ctl license info
sudo ss -ltnp | grep -E ':(1883|1884|18083)\b'
curl --fail --silent --show-error http://127.0.0.1:18083/api/v5/status
```

确认 EMQX TCP listener 实际运行在 127.0.0.1:1884，Dashboard 在 127.0.0.1:18083，平台内嵌 Broker 仍使用 1883。status 或进程 active 不能代替后续账号、授权和数据验收。许可证信息应确认是单节点 Community License 或已购买的适用许可证；不要将评估版的连接数套用到当前许可。[CLI](https://docs.emqx.com/en/emqx/latest/guides/cli.html)、[许可证管理](https://docs.emqx.com/en/emqx/latest/get-started/deploy/license.html)

hardened 模式下其他默认 MQTT 监听通常限定回环，但仍需检查 ctl listeners 和 ss 的实际输出。集群通信端口等不属于平台数据接入端口，不应为本篇单节点测试开放到公网。

### 必须先设置 Dashboard 管理密码

在密码管理器中生成并保存一份独立随机强密码（8～64 个字符，包含字母和数字，可加入特殊字符），然后在服务器的受控交互终端执行下面的本机管理命令。read -s 不回显密码，命令使用变量，避免将密码字面量写入 shell 历史；不要启用 set -x，也不要在工单、日志或文档中粘贴实际密码。该步骤不依赖 Dashboard 登录。

```bash
bash <<'BASH'
set -euo pipefail
read -r -s -p '请输入密码管理器保存的 EMQX admin 新密码: ' emqx_admin_password </dev/tty
printf '\n' >/dev/tty
password_length=$(printf '%s' "$emqx_admin_password" | wc -m)
if [ "$emqx_admin_password" = public ] ||
   [ "$password_length" -lt 8 ] || [ "$password_length" -gt 64 ]; then
  printf '管理密码必须为 8～64 个字符，且不能是 public。\n' >&2
  unset emqx_admin_password
  exit 1
fi
sudo /opt/emqx/bin/emqx ctl admins passwd admin "$emqx_admin_password"
unset emqx_admin_password
BASH
```

确认命令成功返回，再使用密码管理器保存的密码登录。CLI 的密码是位置参数，执行时可能短暂出现在本机进程参数中，因此只在受控管理主机运行；上述命令没有将密码打印到终端。实际子命令与参数是 admins passwd <Username> <Password>，已在 [官方 CLI 文档](https://docs.emqx.com/en/emqx/latest/guides/cli.html) 和 [Dashboard 密码重设说明](https://docs.emqx.com/en/emqx/latest/guides/dashboard-security.html) 核实。

如果先前已初始化 admin，修改 EMQX_DASHBOARD__DEFAULT_PASSWORD 或 dashboard.default_password 不会重设它的密码；这两个配置只负责初始化数据库记录。必须使用上述 CLI 或已有合法管理会话修改密码，不要删除 Mnesia 数据来重新初始化账号。[初始化密码配置](https://docs.emqx.com/en/emqx/latest/guides/configuration/dashboard.html)

## 5. Dashboard 与独立 MQTT 账号

在服务器本机浏览器访问 http://127.0.0.1:18083。如果从电脑管理远程服务器，在电脑终端建立 SSH 隧道，保持终端运行：

```bash
# 将 deploy-user 和 server-address 替换为实际 SSH 用户与地址。
ssh -N -L 18083:127.0.0.1:18083 deploy-user@server-address
```

然后在电脑打开 http://127.0.0.1:18083，使用用户名 admin 和第 4 节已通过 CLI 设置、保存在密码管理器中的管理密码登录。本篇采用 hardened，不能尝试用 admin/public 登录；若尚未设置管理密码，先完成上一节。管理密码只用于 EMQX Dashboard，不要放到 EasyIoT 网关中。[Dashboard 安全说明](https://docs.emqx.com/en/emqx/latest/guides/dashboard-security.html)、[hardened 登录限制](https://docs.emqx.com/en/emqx/latest/guides/access-control/security-profile.html)

1. 在「Access Control → Authentication」确认 password_based:built_in_database 已启用，User ID Type 为 username。
2. 打开该认证器的用户管理，创建 easyiot-emqx-gateway，使用独立强密码，关闭超级用户。
3. 创建 EMQX_TEST_001，使用另一份独立强密码，关闭超级用户。
4. 在「Access Control → Authorization」核对文件 ACL 与上述两组权限一致。
5. 在「Monitoring → Cluster Overview → Nodes」确认 Security Profile 是 hardened。

MQTT 超级用户可以绕过授权，因此本例不使用它。产品/平台管理员、EMQX Dashboard 管理员、网关 MQTT 账号和设备 MQTT 账号是四个不同用途，不能混用。

### 可选：HTTP API 管理 MQTT 用户

长期自动化可在「System → API Keys」创建 role=administrator、scopes=[access_control] 的 API Key，保存仅显示一次的 key 与 secret。最新 REST API 文档明确：Dashboard 用户名密码不能直接当作 Basic 凭据；部分旧教程的 curl -u admin:public 不适用于这里。[官方 API 认证与权限](https://docs.emqx.com/en/emqx/latest/guides/api.html)

若使用 API 替代第 2 步创建网关账号，在服务器执行：

```bash
read -r -p 'EMQX API Key: ' EMQX_API_KEY
read -r -s -p 'EMQX API Secret: ' EMQX_API_SECRET
printf '\n'
read -r -s -p '新网关 MQTT 密码: ' EMQX_GATEWAY_PASSWORD
printf '\n'

jq -n --arg password "$EMQX_GATEWAY_PASSWORD" \
  '{user_id:"easyiot-emqx-gateway",password:$password,is_superuser:false}' |
  curl --fail --silent --show-error \
    --user "$EMQX_API_KEY:$EMQX_API_SECRET" \
    --header 'Content-Type: application/json' \
    --request POST --data-binary @- \
    'http://127.0.0.1:18083/api/v5/authentication/password_based%3Abuilt_in_database/users'

unset EMQX_API_KEY EMQX_API_SECRET EMQX_GATEWAY_PASSWORD
```

账号已通过 Dashboard 创建时不要重复 POST。MQTT 用户管理端点与 Dashboard 用户管理端点不同。[用户管理 API](https://docs.emqx.com/en/emqx/latest/guides/access-control/authn/user_management.html)

临时本机脚本也可通过 POST /api/v5/login，发送 Dashboard 用户 admin 与第 4 节设置的当前管理密码换取 Bearer Token；若以后再次改密，使用最新密码。hardened 下 public 同样不能用于这个登录端点，API Key 的 secret 则是另一个凭据。6.3.1 默认 password_login=both 仍支持该流程；若改为 scram_only，需使用 SCRAM 或 API Key。Token 有有效期，不能当永久密钥写进网关配置。[API 登录方式](https://docs.emqx.com/en/emqx/latest/guides/api.html)

## 6. 在 EasyIoT 创建产品、设备、网关和通道

使用经过授权的独立测试设备，不复用已有设备的 SN。以下数据会写入平台业务库，完成后可按测试资产保留或清理。

1. 「产品管理」创建接入协议为 MQTT 的测试产品，产品编码如 EMQX_DEMO，物模型配置：

   | 属性 Key | 名称 | 类型 | 单位/范围 |
   | --- | --- | --- | --- |
   | temperature | 温度 | NUMBER | °C，0～100 |
   | humidity | 湿度 | NUMBER | %，0～100 |
   | power | 开关 | BOOLEAN | 无 |

2. 「设备管理」新建设备，SN=EMQX_TEST_001，选择该产品，确认设备处于启用状态。
3. 「网关管理」新建 MQTT 网关，名称「本机 EMQX 测试」，填入：

   | 配置项 | 值 |
   | --- | --- |
   | Broker 地址 | 127.0.0.1 |
   | 端口 | 1884 |
   | 用户名 | easyiot-emqx-gateway |
   | 密码 | 第 5 节创建的网关 MQTT 密码 |
   | Client ID | 留空自动生成 |
   | 订阅 Topics | iot/device/+/data |
   | QoS | 1 |

4. 打开这个网关的「通道」，新建「EMQX 温湿度」，绑定设备 SN=EMQX_TEST_001，保持通道启用，添加映射：

   | 属性 Key | JSON 路径 | 数据类型 |
   | --- | --- | --- |
   | temperature | data.temperature | NUMBER |
   | humidity | data.humidity | NUMBER |
   | power | data.power | BOOLEAN |

5. 保存后点击网关「启动」，查看运行状态和通道最新值。应连接 EMQX 并完成订阅；没有遥测时暂时没有最新值是正常现象。

设备通过通道绑定 SN 归属于网关，设备表单没有单独的网关地址字段。命令必须匹配唯一的启用通道和启用网关；同一 SN 存在多个有效绑定时明确拒绝下发。已有绑定但全部禁用时也拒绝下发，避免意外转发到内嵌 Broker。只有从未建立通道绑定的 MQTT 设备才使用内嵌 Broker。

本项目 MQTT 网关目前只创建 tcp:// 连接，没有 TLS 证书或 ssl:// 配置入口。不要把 8883 填进现有表单后认为 TLS 已启用。本篇回环 TCP 方案适合服务器内接入；跨主机和公网生产接入应另行设计受控网络与 TLS 链路。Nginx 的 /ws/realtime 是平台实时 WebSocket，不是 EMQX 的 MQTT WebSocket。

## 7. 认证、授权与遥测验证

以下命令在服务器执行；从电脑运行时需额外转发 1884，并调整目标地址。读取设备 MQTT 密码到当前 shell：

```bash
read -r -s -p 'EMQX_TEST_001 MQTT 密码: ' EMQX_DEVICE_PASSWORD
printf '\n'
export EMQX_DEVICE_PASSWORD

# 匿名连接应被拒绝；这两条负向测试预期退出非零。
mosquitto_pub -h 127.0.0.1 -p 1884 \
  -t iot/device/EMQX_TEST_001/data -m '{}' -q 1
mosquitto_pub -h 127.0.0.1 -p 1884 \
  -u EMQX_TEST_001 -P 'deliberately-wrong-password' \
  -t iot/device/EMQX_TEST_001/data -m '{}' -q 1

# 正确账号连接，但发布其他设备 Topic 应被 ACL 拒绝。
mosquitto_pub -V mqttv5 -h 127.0.0.1 -p 1884 \
  -u EMQX_TEST_001 -P "$EMQX_DEVICE_PASSWORD" \
  -t iot/device/OTHER_DEVICE/data -m '{}' -q 1 -d

# 发布正确设备的真实 JSON。
mosquitto_pub -h 127.0.0.1 -p 1884 \
  -u EMQX_TEST_001 -P "$EMQX_DEVICE_PASSWORD" \
  -t iot/device/EMQX_TEST_001/data \
  -m '{"sn":"EMQX_TEST_001","data":{"temperature":26.5,"humidity":61,"power":false}}' \
  -q 1
```

负向测试单独观察结果，不放入 set -e 的正向验收脚本。使用 MQTT 5 与 QoS 1 时可观察授权失败响应，并核对 EMQX 授权日志/指标；仅凭客户端连接成功不能证明发布权限已通过。

遥测 timestamp 可省略，平台使用接收时间；提供时应为 Unix 毫秒时间戳。SN 必须与通道绑定一致，JSON 路径区分大小写。提供非空 payload.sn 时按该 SN 匹配通道，不再同时匹配主题中的其他设备；没有 payload.sn 时才使用主题的完整分段匹配。空映射通道也支持 payload.data 整体透传，本篇显式映射用于验证自定义点位。

在平台查看：

- 设备详情中的温度 26.5、湿度 61、开关 false；新增遥测应进入历史数据。
- 网关「运行数据」中的通道最新值和时间。
- 已连接的页面实时值通过平台 WebSocket 更新。
- 新建独立云组态测试场景，组件绑定该设备 temperature/power；关闭演示数据，真实数值应一致，保存后刷新仍保持绑定。说明见 [云组态使用指南](./CLOUD_CONFIGURATION.md)。

外部 EMQX 的连接状态不等同于平台设备在线状态；平台根据实际遥测接入及网关运行更新状态。不要只在 EMQX Dashboard 看见客户端，就认定平台已收到业务数据。

## 8. 指令接收、回报与告警验证

先在服务器的另一个终端读取同一设备密码并订阅命令，保持运行：

```bash
read -r -s -p 'EMQX_TEST_001 MQTT 密码: ' EMQX_DEVICE_PASSWORD
printf '\n'
mosquitto_sub -h 127.0.0.1 -p 1884 \
  -u EMQX_TEST_001 -P "$EMQX_DEVICE_PASSWORD" \
  -t iot/device/EMQX_TEST_001/command -q 1 -C 1 -W 60 -v
unset EMQX_DEVICE_PASSWORD
```

在 60 秒内打开平台设备详情的「下发命令」，选择 setProperty、属性 power、值 true 后发送。订阅终端应收到该设备 Topic 的 JSON，包含 messageId、command=setProperty、params 中的 power=true 和 timestamp。这验证平台经外部网关向 EMQX 发布，不能只看页面的“命令已下发”。

云组态中也可绑定 power 控制开关，在预览模式操作并确认下发。命令收到只证明发布链路完成，MQTT 测试客户端不会自动执行设备动作或上报新状态；真实设备需要处理指令。为了验证回报更新，在第 7 节保留密码的终端发布：

```bash
mosquitto_pub -h 127.0.0.1 -p 1884 \
  -u EMQX_TEST_001 -P "$EMQX_DEVICE_PASSWORD" \
  -t iot/device/EMQX_TEST_001/data \
  -m '{"sn":"EMQX_TEST_001","data":{"temperature":26.5,"humidity":61,"power":true}}' -q 1
```

页面和组态 power 应在这条遥测到达后更新。不要将前端点击即变色视为设备已执行。

在「告警管理」对该测试产品添加温度 >30 的启用规则，然后发布 temperature=42 的测试遥测：

```bash
mosquitto_pub -h 127.0.0.1 -p 1884 \
  -u EMQX_TEST_001 -P "$EMQX_DEVICE_PASSWORD" \
  -t iot/device/EMQX_TEST_001/data \
  -m '{"sn":"EMQX_TEST_001","data":{"temperature":42,"humidity":61,"power":true}}' -q 1
```

确认平台创建活跃告警，页面和云组态告警组件可见；再次上报持续超限值不应无条件生成重复活跃记录。手工处理该实验告警后，检查活跃告警组件移除相应项。只在独立测试规则、设备和场景中执行，避免触发已有生产规则。

最后停止并重新启动测试网关，重新发布一条遥测，确认恢复订阅和业务接入。按维护窗口重启 EMQX 和平台后重新验收，检查认证用户、通道、组态绑定仍保留。完成后清除当前 shell 密码变量：

```bash
unset EMQX_DEVICE_PASSWORD
```

## 9. 故障定位、备份与验证记录

| 现象 | 优先检查 |
| --- | --- |
| EMQX 无法启动 | 临时 mask 是否解除；随机 cookie；check_config；journalctl；配置目录读取权限 |
| 1883 冲突 | EMQX 实际 bind 是否仍被高优先级配置覆盖；本篇应是 EMQX1884、平台1883 |
| Authentication failed | MQTT username/password，认证器启用，账号是否建在正确认证器；不要使用 Dashboard 密码 |
| 已连接但没有数据 | Topic ACL、平台订阅 Topic、网关 RUNNING、通道 enabled、SN、JSON 路径 |
| 命令被拒绝或发到了内嵌 Broker | 是否未建立通道绑定；绑定是否全部禁用或存在多个启用绑定；网关端口和账号 |
| HTTP API 401/403 | API Key/secret、角色、access_control scope；Dashboard Basic 凭据不支持 |
| Dashboard 或临时登录 API 拒绝 admin | 是否完成第 4 节本机 CLI 改密；hardened 不接受 public；后续改动 default_password 不会重设已初始化账号 |
| 修改 ACL 文件不生效 | 是否已通过 Dashboard/API 改为读取 data/authz/acl.conf；检查真正的配置来源 |
| 云组态仍等待数据 | 是否绑定正确设备与属性、已关闭演示模式，且本次真实遥测已进入平台 |

常用只读检查：

```bash
sudo systemctl status emqx easyiot --no-pager
sudo journalctl -u emqx -n 150 --no-pager
sudo journalctl -u easyiot -n 150 --no-pager
sudo /opt/emqx/bin/emqx ctl listeners
sudo /opt/emqx/bin/emqx ctl license info
sudo ss -ltnp | grep -E ':(1883|1884|18083)\b'
sudo ls -l /var/log/emqx
```

EMQX 的配置和运行数据包含 MQTT 用户、Dashboard 用户及 API Key 等信息。升级前备份 /etc/emqx 与 /var/lib/emqx，并按官方备份/恢复流程验证；不要删除 Mnesia 目录以处理启动问题。EasyIoT 业务库、通道和云组态另按 [Linux 部署的备份步骤](./DEPLOY_LINUX.md#8-备份升级与回滚) 保存，备份 EMQX 不等于备份整个平台。

验收记录至少包含实际软件版本、许可证类型、监听地址、认证/ACL 负向结果、遥测值、历史记录、WebSocket、组态绑定、指令实际接收及重启恢复结果。自动测试命令见 [测试说明](./TESTING.md)，部署只读检查见 [Linux 部署第 7 节](./DEPLOY_LINUX.md#7-部署后验收)。本指南中的步骤未实际运行时，应记录“未执行”，不能标记为 Linux 部署已通过。
