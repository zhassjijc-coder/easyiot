# Ubuntu 24.04 环境安装与验证

本文用于在普通 Ubuntu 24.04 服务器上准备 EasyIoT 的构建、运行和部署验收环境。命令需要 Bash、联网访问官方软件源和 sudo 权限；其他发行版请调整包名与服务管理方式。本文没有在 Linux 主机上实际执行安装，不能作为目标服务器已通过验收的证明。完整发布、数据库账号和 Nginx 代理步骤见 [Linux 部署](./DEPLOY_LINUX.md)，可选外部 Broker 见 [EMQX 部署](./DEPLOY_EMQX.md)。

## 1. 先确认主机与已有软件

在服务器终端执行，暂时不要替换已有运行中的服务或版本：

```bash
cat /etc/os-release
uname -m
dpkg --print-architecture
df -h / /opt /var
free -h
command -v java javac mvn node npm mysql nginx envsubst curl openssl || true
java -version 2>&1 || true
node --version 2>/dev/null || true
sudo ss -ltnp
```

本指南的 apt 基线为 Ubuntu 24.04；x86_64 对应 Debian 架构 amd64，aarch64 对应 arm64。端口约定：

| 服务 | 默认地址/端口 | 用途 |
| --- | --- | --- |
| Nginx | 80，配置 HTTPS 后 443 | 页面、REST 代理、WebSocket 代理 |
| EasyIoT HTTP | 127.0.0.1:8080 | 后端 REST 和实时 WebSocket |
| EasyIoT 内嵌 MQTT | 1883 | 项目默认设备接入 |
| MySQL | 127.0.0.1:3306 | 业务数据库与遥测待写队列 |
| TDengine / taosAdapter | 127.0.0.1:6041 | 遥测历史；[下载安装](TDENGINE.md) |
| 可选 EMQX MQTT | 127.0.0.1:1884 | 外部 MQTT 网关联调 |
| 可选 EMQX Dashboard/API | 127.0.0.1:18083 | EMQX 管理，独立于平台账号 |

使用 JDK 17 构建后端；仅运行已打包 JAR 的主机可安装 JRE 17。前端构建与部署验收使用 Node.js 22 或 24；已有 Node.js 22.12+ 不自动覆盖，但仍须通过 npm 与 WebSocket 能力检查。Node.js 生产版本应选处于支持期的 LTS，状态以 [官方发布表](https://nodejs.org/en/about/previous-releases) 为准。

## 2. 从 Ubuntu 软件源下载并安装基础包

apt 会下载软件及依赖，并验证软件源签名。先确认源配置和候选版本，再安装：

```bash
sudo apt-get update
apt-cache policy openjdk-17-jdk-headless maven mysql-server nginx gettext-base

sudo apt-get install -y \
  openjdk-17-jdk-headless maven mysql-server nginx gettext-base \
  curl openssl ca-certificates xz-utils tar coreutils jq lsb-release
```

如需先准备下载缓存、再在同一服务器执行安装，可先运行：

```bash
sudo apt-get --download-only install \
  openjdk-17-jdk-headless maven mysql-server nginx gettext-base \
  curl openssl ca-certificates xz-utils tar coreutils jq lsb-release
# 下载缓存位于 /var/cache/apt/archives；随后仍执行上面的 apt-get install。
```

下载缓存不是跨服务器通用的离线安装包：系统版本、架构、依赖与已有软件会影响下载文件。已有 MySQL 或 Nginx 生产实例时，先核对现有版本和配置，再决定是否安装。

可选 EMQX 联调需要 MQTT 客户端：

```bash
sudo apt-get install -y mosquitto-clients
mosquitto_pub --help | head -n 4
mosquitto_sub --help | head -n 4
```

这些是发布/订阅客户端，不会安装或启动 Mosquitto Broker。

## 3. JDK 17 与 Maven

确认 JDK 包含编译器，并让当前构建会话明确使用 Java 17：

```bash
java17_dir=/usr/lib/jvm/java-17-openjdk-$(dpkg --print-architecture)
test -x "$java17_dir/bin/java"
test -x "$java17_dir/bin/javac"
export JAVA_HOME="$java17_dir"
export PATH="$JAVA_HOME/bin:$PATH"

java -version
javac -version
mvn -version
```

三个输出的 Java 主版本都应为 17，Maven 的 Java home 应指向同一套 JDK。不要只检查 javac，却让 Maven 使用其他 Java 版本。项目 systemd 单元使用 /usr/bin/java，部署前还要核对：

```bash
/usr/bin/java -version
readlink -f /usr/bin/java
# 仅当它不指向 Java 17，并确认其他 Java 服务的需要后，选择 alternatives：
# sudo update-alternatives --config java
```

只运行 JAR 的主机可用 openjdk-17-jre-headless；该包不能代替构建需要的 JDK。Maven 首次构建需要下载项目依赖，Maven 安装成功不代表其依赖缓存已齐备。官方资料：[Ubuntu JDK 17 包](https://packages.ubuntu.com/noble/openjdk-17-jdk-headless)、[Maven 安装说明](https://maven.apache.org/install.html)。

## 4. MySQL 8.x

安装及服务管理见 [Ubuntu 官方 MySQL 指南](https://ubuntu.com/server/docs/how-to/databases/install-mysql/)。确认实际主版本为项目要求的 MySQL 8.x：

```bash
mysql --version
sudo systemctl enable --now mysql
sudo systemctl status mysql --no-pager
sudo mysql -e 'SELECT VERSION(), @@port, @@bind_address;'
sudo ss -ltnp | grep ':3306'
```

Ubuntu 本机管理员通常可通过 sudo mysql 登录；采用密码认证的现有服务器改用 mysql -u root -p。不要将 root 密码放到命令参数，也不要因示例登录失败就重置现有数据库账号。

首次安全初始化可执行交互命令，并根据已有配置选择：

```bash
sudo mysql_secure_installation
```

单机部署应将 bind-address 限制为回环地址，远程数据库限制为受控数据库网络，避免向公网开放 3306。Ubuntu 常见配置文件为 /etc/mysql/mysql.conf.d/mysqld.cnf，实际路径以已安装包为准。修改配置后才执行 sudo systemctl restart mysql，再检查状态和连接。

本篇只验证数据库服务。业务库、应用最小权限账号、自动初始化 SQL 和云组态新表检查，按 [Linux 部署第 3 节](./DEPLOY_LINUX.md#3-创建业务数据库与配置文件) 执行。已有业务库安装、升级前先备份；不要删除数据目录来“重新安装”。

## 5. Nginx、gettext、curl 与 OpenSSL

使用 Ubuntu 的 Nginx 包，避免同时安装多个来源的 Nginx。若需要 nginx.org 官方仓库版本，完整步骤以 [Nginx 官方 Linux 包说明](https://nginx.org/en/linux_packages.html) 为准，不要将两套包和服务配置混在同一部署中。

```bash
nginx -v
sudo nginx -t
systemctl status nginx --no-pager
command -v envsubst
envsubst --version | head -n 1
curl --version | head -n 1
openssl version
sha256sum --version | head -n 1
jq --version
```

gettext-base 提供 envsubst，用于生成项目 [Nginx 模板](../front/nginx/default.conf.template)。生成配置时只替换 EASYIOT_API_UPSTREAM 和 EASYIOT_WEB_ROOT，保留 $uri、$host 和 WebSocket 升级变量。站点路径、SPA 回退和服务启动统一按 [Linux 部署第 6 节](./DEPLOY_LINUX.md#6-配置-nginx) 操作。

curl 负责 HTTPS 下载和接口检查，ca-certificates 提供证书信任，OpenSSL 用于生成数据库密码、JWT 密钥和 EMQX cookie。openssl rand -base64 48 可生成 JWT 密钥；实际密钥写入受限配置文件，不提交仓库。不要通过 curl -k 绕过下载服务器的证书验证。

## 6. 从 Node.js 官方目录安装 Node 22 或 24

以下脚本默认选择 Node 22 最新补丁，也支持 NODE_MAJOR=24。它先检查当前 PATH：已有 Node 主版本 22 或更高时只验证，不重新下载或切换版本。Ubuntu 自带 Node 可能是其他主版本，不建议直接把 apt install nodejs 当作这个步骤的替代。

脚本从官方 latest-v22.x 或 latest-v24.x 的 SHASUMS256.txt 读取确切文件名，到该版本的固定目录下载，并校验 SHA256，无需硬编码易过时的补丁版本。[官方二进制下载](https://nodejs.org/en/download)、[官方校验说明](https://github.com/nodejs/node#verifying-binaries)

将下面脚本保存到服务器 /tmp/easyiot-install-node.sh：

```bash
cat > /tmp/easyiot-install-node.sh <<'BASH'
#!/usr/bin/env bash
set -euo pipefail

node_major=$(printenv NODE_MAJOR || printf '22')
case "$node_major" in
  22|24) ;;
  *) printf 'NODE_MAJOR 只允许 22 或 24\n' >&2; exit 1 ;;
esac

if command -v node >/dev/null 2>&1; then
  current_major=$(node -p 'Number(process.versions.node.split(".")[0])')
  if [ "$current_major" -ge 22 ]; then
    printf '保留已有 Node：'
    node --version
    command -v npm >/dev/null 2>&1 || {
      printf '当前 Node 环境没有 npm，请修复该环境后重试。\n' >&2
      exit 1
    }
    npm --version
    node -e 'const [major, minor] = process.versions.node.split(".").map(Number); if ((major === 22 && minor < 12) || typeof WebSocket !== "function") throw new Error("需要 Node 22.12+，请先升级当前 Node 环境")'
    exit 0
  fi
fi

case "$(uname -m)" in
  x86_64) node_arch=x64 ;;
  aarch64|arm64) node_arch=arm64 ;;
  *) printf '本脚本只处理 x86_64 与 aarch64/arm64。\n' >&2; exit 1 ;;
esac

node_download_dir=$(mktemp -d /tmp/easyiot-node.XXXXXX)
trap 'rm -rf -- "$node_download_dir"' EXIT
cd "$node_download_dir"

curl --fail --location --show-error --retry 3 \
  "https://nodejs.org/dist/latest-v$node_major.x/SHASUMS256.txt" \
  --output SHASUMS256.txt

awk -v major="$node_major" -v arch="$node_arch" \
  '$2 ~ ("^node-v" major "[.][0-9]+[.][0-9]+-linux-" arch "[.]tar[.]xz$") {print $2}' \
  SHASUMS256.txt > archive-name.txt
if [ "$(wc -l < archive-name.txt)" -ne 1 ]; then
  printf '校验清单中没有唯一的目标架构包，停止安装。\n' >&2
  exit 1
fi

node_archive=$(cat archive-name.txt)
node_version=$(printf '%s\n' "$node_archive" | sed 's/^node-//;s/-linux-.*$//')
curl --fail --location --show-error --retry 3 \
  "https://nodejs.org/dist/$node_version/$node_archive" \
  --output "$node_archive"
awk -v filename="$node_archive" '$2 == filename {print}' \
  SHASUMS256.txt > selected-shasum.txt
sha256sum --check selected-shasum.txt

node_install_dir=/opt/nodejs/$node_version-linux-$node_arch
if sudo test -e "$node_install_dir"; then
  printf '安装目录已存在，不覆盖：%s\n' "$node_install_dir" >&2
  printf '请先检查目录中的 Node，并按实际需要恢复 PATH。\n' >&2
  exit 1
fi

sudo install -d -o root -g root -m 0755 /opt/nodejs "$node_install_dir"
sudo tar --extract --xz --file "$node_archive" \
  --directory "$node_install_dir" --strip-components=1 --no-same-owner
sudo ln -sfn "$node_install_dir" /opt/nodejs/current
printf 'export PATH=/opt/nodejs/current/bin:$PATH\n' |
  sudo tee /etc/profile.d/easyiot-node.sh >/dev/null
sudo chmod 0644 /etc/profile.d/easyiot-node.sh

export PATH=/opt/nodejs/current/bin:$PATH
node --version
npm --version
node -e 'const [major, minor] = process.versions.node.split(".").map(Number); if (major < 22 || (major === 22 && minor < 12) || typeof WebSocket !== "function") process.exit(1)'
BASH

# 默认安装 Node 22；已有合格 Node 时只验证。
bash /tmp/easyiot-install-node.sh

# 首次安装希望选择 Node 24，使用这一行替代上面的执行命令：
# NODE_MAJOR=24 bash /tmp/easyiot-install-node.sh
```

SHA256 校验失败时脚本在解压前停止，不要删除校验步骤继续安装。更强的发布签名验证可按官方说明使用签名清单与发布密钥完成。上述 SHA256 校验不等同于已经完成 GPG 签名验证。

脚本作为子进程不能改变当前登录 shell 的 PATH。若它实际安装了 /opt/nodejs/current，继续执行下面一段；若保留已有 Node，这个步骤不需要执行：

```bash
# 仅在本脚本已新安装 /opt/nodejs/current 时执行。
test -x /opt/nodejs/current/bin/node
export PATH=/opt/nodejs/current/bin:$PATH
hash -r
node --version
npm --version
node -e 'const [major, minor] = process.versions.node.split(".").map(Number); if (major < 22 || (major === 22 && minor < 12) || typeof WebSocket !== "function") process.exit(1)'
command -v node
command -v npm
```

/etc/profile.d/easyiot-node.sh 对新的登录 shell 生效。CI、非登录 shell 或 systemd 不一定读取它，应显式设置 PATH 或调用绝对路径。不要使用 sudo npm ci 构建项目；依赖和构建文件由普通构建用户管理。

已有 nvm、Node 管理器或受组织管理的 Node 22.12+ 时沿用该环境，并检查实际执行路径和支持期。主版本高于 22 只表示脚本不会覆盖，不表示所有未来版本都已通过本项目兼容性测试。

## 7. 最后验证与进入部署

从仓库根目录执行：

```bash
test -f backend/pom.xml
test -f front/package.json
java -version
mvn -version
node --version
npm --version
mysql --version
nginx -v
command -v envsubst
node -e 'const [major, minor] = process.versions.node.split(".").map(Number); if (major < 22 || (major === 22 && minor < 12) || typeof WebSocket !== "function") process.exit(1)'

(cd backend && mvn -B package)
(cd front && npm ci && npm test && npm run build)
test -s backend/target/easy-iot-backend-1.0.0.jar
test -s front/dist/index.html
```

软件版本检查只证明工具可执行，构建与单元测试成功也不证明线上数据库、Nginx 代理和设备协议可用。随后按 [Linux 部署](./DEPLOY_LINUX.md) 发布并执行只读验收；真实 MySQL、MQTT、WebSocket、Modbus 集成测试使用独立测试环境，具体命令见 [测试说明](./TESTING.md)。记录目标服务器的系统、软件版本、实际命令和结果，再判断部署是否通过。
