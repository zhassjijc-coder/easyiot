# EasyIoT Linux 发布包

这是预构建发布包，服务器不需要 Maven、npm 或源码。运行需要 JRE 17（`/usr/bin/java`）、MySQL 8、TDengine 3 / taosAdapter、Nginx、gettext/envsubst 和 systemd。软件安装参考 [环境说明](../../docs/ENVIRONMENT_LINUX.md)；不要在服务器执行源码构建部分。

1. 通过可信渠道接收 `.tar.gz` 与 `.sha256`，先 `sha256sum -c easyiot-<版本>.tar.gz.sha256`，解压后进入包根，执行 `sha256sum -c SHA256SUMS`，查看 `release-info.json` 的验证记录。
2. 首次部署先按 [TDengine 指南](../../docs/TDENGINE.md) 安装 TDengine 及 taosAdapter，再由管理员创建 MySQL 数据库和应用账号，按 [数据库准备](../../docs/DEPLOY_LINUX.md#3-创建业务数据库与配置文件) 授权。已有部署先备份数据库、配置和 MQTT 数据；不要重新生成原有密码/JWT 密钥。
3. 仅在环境文件不存在时执行以下准备。实际凭据保存在服务器，不包含在发布包中：

```bash
set -euo pipefail
sudo install -d -o root -g root -m 0700 /etc/easyiot
sudo test ! -e /etc/easyiot/easyiot.env
sudo install -o root -g root -m 0600 deploy/linux/easyiot.env.example /etc/easyiot/easyiot.env
sudoedit /etc/easyiot/easyiot.env
```

填入真实 MySQL 密码和 `IOT_TDENGINE_PASSWORD`，使用 `openssl rand -base64 48` 生成 JWT 密钥，替换所有 `REPLACE_...`。已有 `/etc/easyiot/easyiot.env` 时保留它，按需要 `sudoedit`；不要覆盖。

4. 在包根安装，使用解压包的绝对路径：

```bash
# 首次部署：
sudo bash deploy/linux/install-release.sh "$(pwd)"
# 已有部署：先完成数据库/配置/MQTT 备份，再执行这一行替代上面一行。
# sudo bash deploy/linux/install-release.sh "$(pwd)" --upgrade
```

脚本创建运行账号和目录，复制 `app.jar` 与 `front/` 到 `/opt/easyiot/releases/<版本>/`，切换 `current` 并启动服务。它保留实际环境文件和已有 `/etc/nginx/conf.d/easyiot.conf`，创建新站点后先验证 `nginx -t` 再切换后端。已由管理员在其他站点配置 HTTPS/代理时添加 `--keep-nginx`，保留该站点。自定义 systemd 参数宜保存在 drop-in 中；安装会更新主服务文件。

脚本使用 curl 等待后端受保护接口返回 401，再启用或重载 Nginx；未就绪时返回失败，文件和版本链接保留用于诊断。若环境文件的 `SERVER_PORT` 不是 8080，传入相同的 `--api-port 端口`，并同步已有 Nginx 配置。这个就绪检查仍需配合下面的业务验收。

脚本不安装软件、不直接连接或更改 MySQL；**启动应用仍会运行 MySQL 与 TDengine 的 SQL 初始化**。升级必须事先备份和审查数据库兼容性，安装中断后保留文件供检查，不自动回滚数据库。

5. 验证服务：

```bash
sudo systemctl status easyiot nginx --no-pager
sudo journalctl -u easyiot -n 100 --no-pager
curl --fail http://127.0.0.1/ >/dev/null
curl --fail http://127.0.0.1/scada >/dev/null
curl --fail http://127.0.0.1/app/ >/dev/null
```

浏览器检查登录、云组态、真实设备与告警。可选 Node.js 22.12+ 只读验收：设置实际 `EASYIOT_TEST_USERNAME`、`EASYIOT_TEST_PASSWORD`，运行 `node tools/deployment-smoke.mjs --url http://127.0.0.1 --mobile`。页面能打开不代表 MQTT/Modbus 已经通过验证。

开放网络前修改必需的管理员 `admin/admin123` 以及实际存在的其他账号；`user/user123` 只在开启演示初始化时创建，详见 [账号处理](../../backend/DEPLOY.md#内置账号处理)。限制 MQTT 1883 的来源、配置 HTTPS；后端 HTTP 默认为回环 8080。关闭模拟器后仍需检查并停用示例 Modbus 网关。

详细手工发布、备份与回滚见 [发布说明](../../docs/RELEASE.md)。发布链接回退不会回退数据库。
