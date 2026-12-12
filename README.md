**简体中文** | [English](README.en.md)

# EasyIoT

轻量级物联网设备接入与可视化平台。基于 Spring Boot、React、MySQL 和 TDengine，将设备接入、实时数据、告警与云组态整合到白蓝色工作台，适合学习、原型验证和小型设备管理。

## 功能

| 模块 | 能力 |
| --- | --- |
| 设备接入 | MQTT、[Modbus TCP 客户端与服务端](docs/MODBUS.md)，支持设备主动连接、心跳识别、点位映射和外部 EMQX |
| 产品与设备 | 产品物模型、设备管理、在线状态、属性命令下发 |
| 数据与告警 | TDengine 遥测历史、实时曲线、阈值告警、告警处理、WebSocket 推送；MySQL 保存业务配置与可靠待写队列 |
| 看板与云组态 | 列表管理、拖拽编辑和独立标签页预览；云组态有 24 种组件，支持设备绑定和 JSON 导入导出 |
| 用户管理 | 管理员可新增、查询、编辑和删除普通用户，并重置密码 |
| 视频监控（可选） | 通过 GoWVP/Owl 关联摄像头与 IoT 设备，提供 WebRTC 预览；默认关闭 |
| 移动端 | Android + 手机网页，支持设备巡检、实时点位、告警处理和关联视频 |

## 界面预览

云组态编辑器，截图使用演示设备与示例数据。

![云组态编辑器](docs/images/scada-editor.png)

<details>
<summary>查看平台概览与手机端</summary>

![平台概览](docs/images/overview.png)

<img src="docs/images/mobile.png" alt="EasyIoT 手机工作台" width="320" />

</details>

## 使用环境

| 方式 | 环境要求 |
| --- | --- |
| Docker 部署（推荐） | Docker Engine / Docker Desktop，Docker Compose 插件，使用 Linux 容器 |
| 源码开发 | JDK 17、Maven 3.6+、Node.js 22.12+、MySQL 8、TDengine 3（本地简化演示可选 MySQL 模式） |
| Android 构建（可选） | Android Studio、JDK 21、Android SDK 36；详见 [移动端说明](app/README.md) |

Docker 在构建阶段提供 Java 和 Node.js，Compose 启动 MySQL、TDengine 和 Nginx。首次构建需要联网下载镜像与依赖。

## 快速部署：Docker Compose

克隆或下载源码后，在项目根目录操作。以下命令直接从源码构建，不需要提前准备 JAR 或 `dist`。使用 Bash（Linux、macOS 或 Windows WSL）；Windows 请先启动 Docker Desktop，并启用 Linux 容器与 WSL 集成。

**1. 准备配置（首次部署）**

```bash
cp -n backend/.env.example backend/.env
```

编辑 `backend/.env`，填写 `MYSQL_PASSWORD`、`MYSQL_ROOT_PASSWORD`（使用不同密码）、`IOT_TDENGINE_PASSWORD`（TDengine 独立密码，建议用 `printf 'Td9_%s\n' "$(openssl rand -hex 24)"` 生成）及 `IOT_JWT_SECRET`（至少 32 字符的随机值，可用 `openssl rand -hex 32` 生成）。已有部署保留原配置与项目名。

默认不创建演示数据，仅初始化必需的管理员。没有硬件时，可设置 `IOT_DEMO_DATA_ENABLED=true` 初始化一次演示产品/设备，再设置 `IOT_SIMULATOR_ENABLED=true` 体验模拟遥测；Modbus 采集需另外连接真实或模拟从站。

**2. 构建并启动**

```bash
docker compose --env-file backend/.env -f backend/docker-compose.yml up -d --build
```

服务就绪后访问 **http://localhost:8088**，初始管理员账号为 **`admin / admin123`**。两种数据库、MQTT 数据和日志使用持久卷。遥测先可靠入队，再写入 TDengine，历史曲线可能有短暂延迟。

默认只允许本机访问。服务器对外使用前配置 HTTPS、修改管理员及实际存在的账号密码，并关闭模拟器及不使用的示例网关，详见 [部署与账号配置](backend/DEPLOY.md)。故障排查与升级步骤见 [Docker 指南](docs/DEPLOY_DOCKER.md)。

**3. 可选：启动手机网页**

```bash
docker compose --env-file backend/.env \
  -f backend/docker-compose.yml -f backend/docker-compose.app.yml up -d --build
```

手机网页本机入口为 **http://localhost:8089**，与电脑端共用后端。Android 构建和真机访问见 [移动端说明](app/README.md)。视频服务独立按需部署，见 [视频接入](docs/VIDEO.md)。

## 文档与开发

- [本地运行](docs/LOCAL_QUICKSTART.md) · [测试方法](docs/TESTING.md) · [API 说明](docs/API_CONTRACT.md)
- [MySQL / TDengine 存储切换](docs/TDENGINE.md)
- [云组态使用](docs/CLOUD_CONFIGURATION.md) · [EMQX 接入](docs/DEPLOY_EMQX.md)

```text
backend/    Spring Boot 后端、协议接入与测试
front/      React 电脑端与云组态编辑器
app/        手机网页与 Android 工程
deploy/     部署模板
tools/      本地启动、测试与打包脚本
docs/       使用说明与截图
```

当前采用单实例架构，普通设备与视频为平台共享资源，尚未实现完整多租户隔离。视频依赖独立的 [GoWVP/Owl](https://github.com/gowvp/owl) 与 ZLMediaKit；真实摄像头、跨网络播放和 Android 真机需按实际环境验收。

## 开源协议

EasyIoT 采用 [MIT 许可证](LICENSE)。
