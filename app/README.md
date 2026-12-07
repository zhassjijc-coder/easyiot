# EasyIoT 移动端

一套 React 界面，同时支持 **Android + 手机网页**。已实现登录、运行概览、设备搜索/分页、实时点位、告警处理、关联视频及退出登录。视频开关来自后端，关闭时不显示入口。

预构建 Linux 发布包已包含手机网页，部署后直接访问 **`https://你的域名/app/`**。下面的开发和 Android 构建命令在完整源码中执行，需要 Node.js 22.12+。

## 本地运行

先在项目根目录启动 `node tools/local.mjs start`，然后另开终端：

```bash
cd app
npm ci
npm run dev
```

打开 `http://127.0.0.1:5174`，服务器地址留空，登录 `admin / admin123`。这是现有后端的真实数据；不另外启动第二个后端。

手机与电脑连同一个 Wi-Fi：用 `npm run dev:lan` 替代 `dev`，手机访问 `http://电脑局域网IP:5174`，服务器地址仍留空。允许开发端口通过本机防火墙；HTTP 局域网页面可查看设备/告警，**视频需 HTTPS**。后端自定义端口时设置 `EASYIOT_DEV_API_TARGET=http://127.0.0.1:实际端口`。

## Android

项目包含完整 `android/` 工程，使用 Capacitor 8.5.3。准备 Android Studio 2025.2.1+、它自带的 JDK 21、Android SDK 36 和 Build Tools 35+，见 [官方环境说明](https://capacitorjs.com/docs/getting-started/environment-setup)。

```bash
# 在 app 目录
npm ci
npm run android:sync
npm run android:open
```

在 Android Studio 选择设备后 Run；也可在 `app/android` 执行 `./gradlew assembleDebug`（Windows：`gradlew.bat assembleDebug`）。产物为 `app/android/app/build/outputs/apk/debug/app-debug.apk`。

Android 登录页必须填写服务器地址：模拟器连接本机后端填写 `http://10.0.2.2:8080`；真机填写实际可达的服务器地址。调试 APK 允许 HTTP，正式包必须使用有效 HTTPS。本地快捷后端仅监听回环地址，真机请连接已部署的 Nginx 地址，不要填手机自己的 `localhost`。

修改网页代码后重新执行 `android:sync` 再构建。调试 APK 用于安装测试；商店发布另行配置签名，不提交 `.jks`、`local.properties`、密码或 token。

## 网页部署

Docker（在项目根目录，已准备 `backend/.env`）：

```bash
docker compose --env-file backend/.env -f backend/docker-compose.yml -f backend/docker-compose.app.yml up -d --build
```

本机入口 `http://127.0.0.1:8089`；对外使用反向代理和 HTTPS。视频可再叠加 `docker-compose.video.yml` 和对应环境文件，见 [视频指南](../docs/VIDEO.md)。

非 Docker：`npm run build` 后把 `app/dist/` 内容放入 Nginx 静态目录，`/api/` 转发到现有后端。可使用独立域名，也可放在桌面端的 `/app/` 子目录；使用 HashRouter，不需要特殊路由重写。页面调用根路径 `/api`，复用桌面端代理。预构建发布包也会包含此网页。

## 测试与边界

```bash
npm test
npm run build
```

默认只在当前会话保存 token，不保存密码、不缓存业务数据供离线访问。设备点位每 5 秒刷新，概览/告警每 10 秒刷新；刷新失败显示错误及原更新时间。视频使用与桌面端相同的 WebRTC 连接清理逻辑。当前移动端不编辑物模型、云组态和视频关联，这些操作在电脑端完成。

Linux 发布包部署后，在包根执行 `node tools/deployment-smoke.mjs --url https://你的域名 --mobile`，同时验证桌面端、手机网页静态资源、API 和 WebSocket。
