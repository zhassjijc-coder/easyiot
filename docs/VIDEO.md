# 可选视频模块

默认关闭，不需要安装视频服务。开启后可把一个或多个摄像头关联到 IoT 设备，查看实时画面。管理员维护关联，普通用户可观看启用的监控点。所有设备当前为平台共享资源，尚无租户隔离。

## 最快验证界面（没有摄像头也能测）

先在终端 1 运行：

```powershell
node tools/video-mock.mjs
```

终端 2 设置并启动：

```powershell
$env:EASYIOT_LOCAL_VIDEO_ENABLED='true'
$env:EASYIOT_LOCAL_VIDEO_API_SECRET='local_video_fixture'
node tools/local.mjs start
```

登录后进入「视频监控 → 关联视频通道」，选择 IoT 设备与演示通道，测试保存、筛选、设置、解除。演示接口**不提供视频画面**，点击播放会提示服务不可用。正常停止两个终端后，清除上述变量即可恢复默认模式。

## 接入真实 GoWVP

对接的是 [GoWVP/Owl](https://github.com/gowvp/owl)，参考前端为 [gb28181_web](https://github.com/gowvp/gb28181_web)。摄像头注册、RTSP/ONVIF 添加和云台管理在 GoWVP 完成；EasyIoT 提供关联、预览和启停观看。本版不含录像回放、云台控制和 AI 分析。

| EasyIoT 环境变量 | 值 |
| --- | --- |
| `IOT_VIDEO_ENABLED` | `true` 开启，`false` 关闭 |
| `IOT_VIDEO_BASE_URL` | 后端能访问的平台根地址，如 `http://127.0.0.1:15123`，不加 `/api` |
| `IOT_VIDEO_USERNAME` / `IOT_VIDEO_PASSWORD` | GoWVP 登录账号密码；兼容 v1.4.21 的 RSA-OAEP 登录，自动缓存、刷新 token |
| `IOT_VIDEO_API_SECRET` | 支持此功能的新版 GoWVP 可改用 APISecret；设置后优先使用它 |

本地快捷启动使用相同名称加 `EASYIOT_LOCAL_` 前缀并去掉 `IOT_`，例如 `EASYIOT_LOCAL_VIDEO_PASSWORD`。修改环境变量后重启后端并刷新网页。关闭模块会隐藏入口并拒绝视频接口，保留关联数据。禁用关联或关闭模块会阻止新的播放请求，已经建立的媒体连接需停止观看或由媒体平台强制断开。

## Docker 部署

先按 [Docker 指南](DEPLOY_DOCKER.md)准备 `backend/.env`。以下命令均在项目根目录执行：

```bash
# 替换为摄像头和浏览器都能访问的服务器 IPv4
node tools/video-setup.mjs --host 192.168.1.10
docker compose --env-file backend/.env --env-file deploy/video/video.env -f backend/docker-compose.yml -f backend/docker-compose.video.yml --profile video up -d --build
```

生成器拒绝覆盖现有配置，不会打印随机密码。GoWVP 管理入口为服务器本机 `http://127.0.0.1:15123/web/`；管理员密码在 `deploy/video/data/config.toml`，远程管理可用 SSH 隧道 `ssh -L 15123:127.0.0.1:15123 用户@服务器`。

镜像默认使用上游提供的 `gospace/gowvp:latest` 便于试用。验收后用 `docker image inspect gospace/gowvp:latest --format '{{index .RepoDigests 0}}'` 获取完整摘要，写入 `deploy/video/video.env` 的 `GOWVP_IMAGE` 后固定版本；更新前备份整个 `deploy/video/data`。

不使用视频时，只运行原来的基础 Compose 命令，保持 `backend/.env` 中 `IOT_VIDEO_ENABLED=false`。如果之前启用了视频，先用上面的完整 Compose 参数执行 `stop gowvp`，再用基础 Compose 执行 `up -d`；不要删除数据库或数据目录。

## 非 Docker 部署与验收

下载、Nginx、ZLMediaKit、systemd 步骤见 [VIDEO_LINUX.md](VIDEO_LINUX.md)。

1. 在 GoWVP 添加摄像头，并先确认它自己的预览能播放。
2. 浏览器使用 **HTTPS** 或本机 `localhost`；手机通过局域网 HTTP 通常不具备 WebRTC 安全上下文。
3. 「视频监控」关联设备并播放；设备详情的「查看视频」可直接筛选该设备。
4. 确认两名用户能同时观看，关闭其中一个不会中断另一个；离开页面或切后台会释放当前连接。

黑屏重点检查：GoWVP 的 `Media.SDPIP` 是浏览器可达 IP；SIP 15060 TCP/UDP、媒体 20000–20100 TCP/UDP 已放行；稳定版还需 8000 TCP/UDP。Nginx 代理 HTTP 信令，媒体仍直接走 WebRTC 端口。跨 NAT 场景需要正确映射公网地址/端口；本版不提供 TURN 中继。优先使用 H.264，H.265 取决于浏览器与上游转码能力。

后端不向浏览器暴露平台密码、APISecret、RTSP 凭据或播放 token，仅转发受校验的同源 WebRTC SDP。平台认证失败不会注销 EasyIoT 用户。上游版本依据：v1.4.21 与源码 `d773c5745d8a6b9716a933b1da04ea663c4b728f`。
