# 构建并迁移发布包

适合本地验证后将 JAR 和前端一次上传到 Linux，服务器无需安装 Maven、npm 或源码。运行环境为 JRE 17、MySQL 8、TDengine 3 和 Nginx；只读部署验收另需 Node.js 22.12+。本包采用域名根路径，包含白蓝界面、云组态、配置模板及校验清单，不包含数据库、MQTT 数据或实际密码。

## 1. 本地打包

从仓库根目录执行。默认先运行后端单元测试并构建 JAR，再通过 `npm ci` 安装锁定依赖、执行桌面端与手机端测试并构建。默认不运行需要独立 MySQL 的集成测试，完整协议回归按 [测试说明](./TESTING.md) 单独执行。

```powershell
powershell -File tools/package-release.ps1
# 已经完成本次测试构建，直接打包现有产物：
powershell -File tools/package-release.ps1 -SkipBuild -ReleaseId 20261017-demo
# 帮助：
powershell -File tools/package-release.ps1 -Help
```

```bash
bash tools/package-release.sh
# 已经完成本次测试构建，直接打包现有产物：
bash tools/package-release.sh --skip-build --release-id 20261017-demo
bash tools/package-release.sh --help
```

两种脚本生成相同目录结构，默认位于 `deploy/.cache/releases/`。可使用 `-OutputDirectory` / `--output-dir` 改位置，`-MavenRepository` / `--maven-repository` 指定 Maven 缓存，`-Offline` / `--offline` 只作用于 Maven。普通构建需要 JDK 17、Maven、Node.js 22.12+；Windows 打包依赖系统 tar，Bash 打包还需 sha256sum 和 unzip 或 JDK jar。跳过构建不会下载依赖，但会检查 Spring Boot JAR、前端入口与静态资源。

`SkipBuild` 不证明产物与当前源码一致，也不会重跑测试；先完成当前版本验证再使用。`release-info.json` 会记录 `existing-artifacts-not-retested`，默认构建成功时记录 `unit-tests-and-build-passed`，两种模式都不声称集成测试已通过。脚本拒绝覆盖同名发布，也拒绝前端产物中的 `.env`、源码、source map、私钥、node_modules 和符号链接。

```text
easyiot-<release>/
  INSTALL.md
  app.jar
  front/index.html + assets/...
  front/app/index.html + assets/...  # 手机网页 /app/
  deploy/linux/easyiot.service
  deploy/linux/easyiot.env.example
  deploy/linux/install-release.sh
  nginx/default.conf.template
  backend/sqls/schema.sql
  backend/DEPLOY.md
  tools/deployment-smoke.mjs + PasswordHash.java
  docs/...
  release-info.json
  SHA256SUMS
easyiot-<release>.tar.gz
easyiot-<release>.tar.gz.sha256
```

模板保留占位值；实际 `backend/.env`、`deploy/linux/easyiot.env`、缓存和业务数据不会进入包。手工向前端构建输出放入敏感数据仍应在构建流程中避免。

## 2. 上传与校验

上传 `.tar.gz` 和对应 `.sha256` 到服务器同一个受控目录，再执行以下命令；替换示例发布名。

```bash
sha256sum -c easyiot-20261017-demo.tar.gz.sha256
tar -xzf easyiot-20261017-demo.tar.gz
cd easyiot-20261017-demo
sha256sum -c SHA256SUMS
cat release-info.json
```

任何校验失败都先重新传输或确认来源，不继续发布。校验和用于发现损坏与文件差异，不能代替可信传输或发布签名。

## 3. 首次服务器准备

先按 [环境安装](./ENVIRONMENT_LINUX.md) 准备 JRE 17、MySQL 8、Nginx 和 gettext，并按 [TDengine 指南](TDENGINE.md) 安装 TDengine/taosAdapter。包内其余部署文档保留源码仓库路径，仅作为环境、账号、备份与协议说明；发布已有产物以本页步骤为准。服务器使用已有数据库、密码和 JWT 密钥时应保留配置，不能照抄首次初始化覆盖它们。

首次创建运行用户、目录和 MySQL 业务库/账号，按 [Linux 部署第 2、3 节](./DEPLOY_LINUX.md#2-创建运行账号与目录) 操作。实际账号需要 SELECT、INSERT、UPDATE、DELETE、CREATE、ALTER、INDEX；应用启动会执行内置 SQL，关闭自动初始化时由 DBA 执行包内 `backend/sqls/schema.sql`。已有库升级先备份并审查 SQL，服务能启动不能证明迁移完整。

在包根执行下面配置命令，**仅用于还没有环境文件的首次部署**：

```bash
set -euo pipefail
sudo test ! -e /etc/easyiot/easyiot.env
sudo install -o root -g root -m 0600 deploy/linux/easyiot.env.example /etc/easyiot/easyiot.env
sudoedit /etc/easyiot/easyiot.env
```

填写真实 MySQL 与 TDengine 密码（`IOT_TDENGINE_PASSWORD`），确认 taosAdapter 可达，并用 `openssl rand -base64 48` 生成随机 JWT 密钥；不要保留 `REPLACE_...`。JVM 内存可通过环境文件中的 `JAVA_TOOL_OPTIONS` 调整，默认 `-Xms256m -Xmx512m`。数据和日志固定在 `/var/lib/easyiot`、`/var/log/easyiot`，改路径需同步 systemd 的可写路径。

## 4. 安装与切换本次发布

推荐直接按包根 `INSTALL.md` 准备环境文件后执行以下命令；安装脚本不依赖源码、Maven 或 Node.js，也不会覆盖环境文件。已有部署须先完成备份，再添加 `--upgrade`；自定义 Nginx 站点使用 `--keep-nginx`。

脚本需要 curl，等待受保护接口返回 401 后才重载 Nginx，启动失败会返回非零退出码。修改过环境文件 `SERVER_PORT` 时还需传入同值的 `--api-port`，并同步已有 Nginx 配置；默认 8080 无需额外参数。

```bash
sudo bash deploy/linux/install-release.sh "$(pwd)"
# 已备份的升级：sudo bash deploy/linux/install-release.sh "$(pwd)" --upgrade
```

以下为需要手工控制的等价步骤；已经执行安装脚本时不要重复执行。

在已解压包根执行，替换 `release_id`。首次部署可以直接执行；已有部署先按照 [备份与回滚](./DEPLOY_LINUX.md#8-备份升级与回滚) 备份数据库、配置和 MQTT 数据，再停止服务。不要在备份之前启动新版本。

```bash
set -euo pipefail
release_id=20261017-demo
release_dir=/opt/easyiot/releases/$release_id
if systemctl is-active --quiet easyiot; then
  printf '请先备份并停止现有 easyiot 服务，再切换发布。\n' >&2
  exit 1
fi
sudo test ! -e "$release_dir"
sudo install -d -o root -g root -m 0755 "$release_dir" "$release_dir/front"
sudo install -o root -g easyiot -m 0640 app.jar "$release_dir/app.jar"
sudo cp -R front/. "$release_dir/front/"
sudo chown -R root:root "$release_dir/front"
sudo find "$release_dir/front" -type d -exec chmod 0755 {} +
sudo find "$release_dir/front" -type f -exec chmod 0644 {} +

# 升级时先确认已完成备份，再停正在运行的后端；首次部署无需执行。
# sudo systemctl stop easyiot
sudo ln -sfn "$release_dir" /opt/easyiot/current.next
sudo mv -Tf /opt/easyiot/current.next /opt/easyiot/current
sudo install -o root -g root -m 0644 deploy/linux/easyiot.service /etc/systemd/system/easyiot.service
sudo systemctl daemon-reload
sudo systemctl enable --now easyiot
sudo systemctl status easyiot --no-pager
sudo journalctl -u easyiot -n 100 --no-pager
```

第一次安装 Nginx 站点时使用本包模板，只替换两个应用变量。已有经过审查的 HTTPS 配置时保留证书和安全设置，不要覆盖整个站点。

```bash
export EASYIOT_API_UPSTREAM=127.0.0.1:8080
export EASYIOT_WEB_ROOT=/opt/easyiot/current/front
envsubst '${EASYIOT_API_UPSTREAM} ${EASYIOT_WEB_ROOT}' \
  < nginx/default.conf.template | sudo tee /etc/nginx/conf.d/easyiot.conf >/dev/null
unset EASYIOT_API_UPSTREAM EASYIOT_WEB_ROOT
# 新装 Ubuntu 的默认站点可能占用同一入口；先核对已有站点再取消默认链接。
if [ -L /etc/nginx/sites-enabled/default ]; then sudo unlink /etc/nginx/sites-enabled/default; fi
sudo nginx -t
sudo systemctl enable --now nginx
sudo systemctl reload nginx
```

后续升级通常只需要上传、校验、备份、停止后端、安装新目录并切换链接，再启动后端与执行验收。仅替换 `current` 不会重启旧 Java 进程；不要省略停启服务。前后端共用一个发布链接，避免版本不一致。

## 5. 验收与回滚

```bash
read -r -p '验收用户名: ' EASYIOT_TEST_USERNAME
read -r -s -p '验收密码: ' EASYIOT_TEST_PASSWORD
printf '\n'
export EASYIOT_TEST_USERNAME EASYIOT_TEST_PASSWORD
node tools/deployment-smoke.mjs --url http://127.0.0.1
unset EASYIOT_TEST_USERNAME EASYIOT_TEST_PASSWORD
```

使用实际账号；初始化账号处理见 [内置账号说明](../backend/DEPLOY.md#内置账号处理)。检查 `/scada` 深链接、实时值、历史、告警、场景刷新恢复及独立设备的 MQTT/Modbus 链路。关闭模拟器不会自动停用种子 Modbus 网关，无真实数据时绑定组件显示等待数据符合预期。内嵌 MQTT 默认匿名监听 1883，开放前限制设备网络；HTTP 默认只供本机 Nginx 代理。

回滚前先确认旧代码兼容现有数据库；兼容时停服务、将 `current` 切回原发布、启动并重新验收。不兼容时必须恢复经过验证的数据库与对应配置，切回 JAR 不能回退数据库。生产域名、HTTPS、防火墙及数据备份按服务器实际环境设置。

Docker 仍使用源码中的 Compose 全栈流程，见 [Docker 指南](./DEPLOY_DOCKER.md)。Compose 支持依赖重启的版本为 2.17+；更新后端服务时会同步重启 Nginx，重新解析后端容器地址。[Docker 官方依赖重启说明](https://docs.docker.com/compose/how-tos/startup-order/)
