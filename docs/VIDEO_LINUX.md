# Linux 原生视频服务（不使用 Docker）

适用于 Ubuntu 24.04 / x86_64，作为 EasyIoT 的独立可选服务。先完成 [基础环境](ENVIRONMENT_LINUX.md) 和 EasyIoT 部署。以下新增软件不改变 EasyIoT 的 MySQL、MQTT 配置。

## 1. 下载视频服务

```bash
sudo apt update
sudo apt install -y curl ca-certificates git cmake build-essential pkg-config libssl-dev libsrtp2-dev ffmpeg
sudo useradd --system --home-dir /opt/gowvp --shell /usr/sbin/nologin gowvp
sudo install -d -o gowvp -g gowvp /opt/gowvp /opt/gowvp/configs
curl -fL --retry 3 https://github.com/gowvp/owl/releases/download/v1.4.21/linux_amd64 -o /tmp/gowvp-v1.4.21
sudo install -m 0755 /tmp/gowvp-v1.4.21 /opt/gowvp/gowvp
```

ARM64 将下载文件名改成 `linux_arm64`。文件名来自 [上游 v1.4.21 发行页](https://github.com/gowvp/owl/releases/tag/v1.4.21)；不要把源码压缩包当成可执行文件。升级前备份 `configs/`，不要覆盖正在使用的密码。

## 2. 安装 ZLMediaKit

```bash
git clone --depth 1 --recurse-submodules --shallow-submodules https://github.com/ZLMediaKit/ZLMediaKit.git
cd ZLMediaKit
git rev-parse HEAD > ../zlmediakit-version.txt
cmake -S . -B build -DCMAKE_BUILD_TYPE=Release -DENABLE_WEBRTC=ON
cmake --build build -j2
sudo install -d /opt/zlmediakit
sudo cp -R release/linux/Release/. /opt/zlmediakit/
sudo chown -R gowvp:gowvp /opt/zlmediakit
```

首次下载依赖较多；将 `zlmediakit-version.txt` 随部署记录保存，验收后固定该提交。具体平台依赖见 [ZLMediaKit 官方项目](https://github.com/ZLMediaKit/ZLMediaKit)。

## 3. 配置两个服务

在 EasyIoT 项目根目录执行（开发机生成后上传这两个文件也可以）：

```bash
node tools/video-setup.mjs --host 192.168.1.10 --native
sudo install -o gowvp -g gowvp -m 0600 deploy/video/data/config.toml /opt/gowvp/configs/config.toml
sudo install -o gowvp -g gowvp -m 0600 deploy/video/data/zlm.ini /opt/zlmediakit/config.ini
```

替换示例 IP 为真实服务器 IP。生成器产生随机账号密码、SIP 密码与匹配的媒体配置，且关闭 shell 管理端口。已有安装勿覆盖配置，只核对下列字段：

| 配置节 | 字段 | 设置 |
| --- | --- | --- |
| `[api]` | `secret` | 与 GoWVP `config.toml` 中 `Media.Secret` 完全一致 |
| `[http]` | `port` / `sslport` | `18089` / `0`，避开 EasyIoT、Nginx |
| `[rtsp]` | `port` / `sslport` | `8554` / `0`，避免非 root 监听 554 失败 |
| `[rtc]` | `externIP` | 浏览器可达的服务器 IPv4 |
| `[rtc]` | `port` / `tcpPort` | `20000` / `20000` |
| `[rtp_proxy]` | `port_range` | `20001-20100` |

GoWVP 运行后会同步媒体 hook/端口参数。ZLMediaKit 的 HTTP API 18089 仅供服务器内部访问，外部防火墙不要放行。

## 4. 使用 systemd 启动

创建 `/etc/systemd/system/zlmediakit.service`：

```ini
[Unit]
Description=ZLMediaKit video media service
After=network-online.target
[Service]
User=gowvp
Group=gowvp
WorkingDirectory=/opt/zlmediakit
ExecStart=/opt/zlmediakit/MediaServer -c /opt/zlmediakit/config.ini
Restart=on-failure
RestartSec=5
NoNewPrivileges=true
[Install]
WantedBy=multi-user.target
```

创建 `/etc/systemd/system/gowvp.service`：

```ini
[Unit]
Description=GoWVP video platform
After=network-online.target zlmediakit.service
Wants=zlmediakit.service
[Service]
User=gowvp
Group=gowvp
WorkingDirectory=/opt/gowvp
ExecStart=/opt/gowvp/gowvp -conf /opt/gowvp/configs
Restart=on-failure
RestartSec=5
NoNewPrivileges=true
[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now zlmediakit gowvp
sudo journalctl -u gowvp -u zlmediakit -n 80 --no-pager
curl -f http://127.0.0.1:15123/health
```

平台界面位于 `/web/`。如果发行二进制没有携带网页资源，请按 [gb28181_web](https://github.com/gowvp/gb28181_web) 的构建说明生成 `build/client/` 并部署到 GoWVP 对应版本要求的 `www/` 目录，或使用已有 GoWVP 管理界面。不要把 EasyIoT 前端目录覆盖到这里。

## 5. 接入 EasyIoT 与 Nginx

将 `deploy/video/video.env` 中 **`IOT_VIDEO_` 开头的五行**合并到 `/etc/easyiot/easyiot.env`，保留其他已有配置，`GOWVP_IMAGE` 不需要。之后：

```bash
sudo systemctl restart easyiot
sudo nginx -t
sudo systemctl reload nginx
```

EasyIoT 现有 Nginx `/api/` 已能代理视频信令，无需新增公开视频 API 路由。给站点配置可信 HTTPS 后，按 [视频验收步骤](VIDEO.md#非-docker-部署与验收)测试。GoWVP 管理端建议走 SSH 隧道；媒体端口按摄像头和客户端来源放行。无法播放时先检查 GoWVP 自身预览，再检查 EasyIoT。

本指南已核对上游接口与配置，当前 Windows 环境没有执行 Linux systemd 和真实摄像头验收，不能据此视为硬件兼容性承诺。
