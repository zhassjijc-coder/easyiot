[简体中文](README.md) | **English**

# EasyIoT

A lightweight IoT platform for device connectivity and visualization. Built with Spring Boot, React, MySQL, and TDengine, EasyIoT brings devices, live telemetry, alarms, and visual SCADA into a white-and-blue workspace for learning, prototyping, and small-scale device management.

## Features

| Module | Capabilities |
| --- | --- |
| Connectivity | MQTT and Modbus TCP (outbound client or inbound TCP server with device heartbeats), gateways, channels, custom point mappings, and external EMQX integration |
| Products & devices | Product data models, device management, online status, and property commands |
| Data & alarms | Live telemetry, historical charts, threshold rules, alarm handling, and WebSocket updates |
| Dashboards & SCADA | Overview lists, drag-and-drop editors, and previews in separate tabs. SCADA offers 24 components, device bindings, and JSON import/export |
| User management | Administrators can create, find, edit, and delete regular accounts and reset passwords |
| Video (optional) | Associate cameras with IoT devices through GoWVP/Owl and preview streams over WebRTC; disabled by default |
| Mobile | Android and mobile web for device inspection, live readings, alarm handling, and linked cameras |

## Screenshots

The SCADA editor with demo devices and sample data. The application UI shown below is in Chinese.

![SCADA editor](docs/images/scada-editor.png)

<details>
<summary>View the overview and mobile workspace</summary>

![Platform overview](docs/images/overview.png)

<img src="docs/images/mobile.png" alt="EasyIoT mobile workspace" width="320" />

</details>

## Requirements

| Workflow | Requirements |
| --- | --- |
| Docker deployment (recommended) | Docker Engine / Docker Desktop with the Docker Compose plugin; Linux containers |
| Development from source | JDK 17, Maven 3.6+, Node.js 22.12+, MySQL 8, TDengine 3 (MySQL-only mode for simplified local demos) |
| Android build (optional) | Android Studio, JDK 21, Android SDK 36; see the [mobile guide](app/README.md) |

Docker provides Java and Node.js during the build. Compose starts MySQL, TDengine, and Nginx. The first build requires network access to download images and dependencies.

## Quick start with Docker Compose

Clone or download the source and run these commands from the project root in Bash (Linux, macOS, or Windows WSL). Compose builds the JAR and web assets from source. On Windows, start Docker Desktop and enable Linux containers and WSL integration first.

**1. Prepare configuration for a new deployment**

```bash
cp -n backend/.env.example backend/.env
```

Edit `backend/.env`. Set `MYSQL_PASSWORD` and `MYSQL_ROOT_PASSWORD` to different passwords, set a separate `IOT_TDENGINE_PASSWORD` (generate with `printf 'Td9_%s\n' "$(openssl rand -hex 24)"`), and set `IOT_JWT_SECRET` to a random value of at least 32 characters; `openssl rand -hex 32` can generate one. Keep the existing configuration and Compose project name when upgrading.

Only the required administrator is created by default. To explore without hardware, set `IOT_DEMO_DATA_ENABLED=true` for one-time demo fixtures, and `IOT_SIMULATOR_ENABLED=true` for simulated telemetry. Modbus acquisition requires a separate real or simulated slave device.

**2. Build and start**

```bash
docker compose --env-file backend/.env -f backend/docker-compose.yml up -d --build
```

Once the services are ready, open **http://localhost:8088** and sign in with **`admin / admin123`**. Named volumes persist both databases, MQTT data, and logs. MySQL stores business data and a durable delivery queue; TDengine stores telemetry history. History is eventually consistent and may appear after a short delay.

Access is limited to the local host by default. Before exposing a server, configure HTTPS, change the administrator and any existing account passwords, and disable the simulator and sample gateway. See [deployment and account configuration](backend/DEPLOY.md); troubleshooting and upgrades are covered in the [Docker guide](docs/DEPLOY_DOCKER.md).

**3. Optional: start the mobile website**

```bash
docker compose --env-file backend/.env \
  -f backend/docker-compose.yml -f backend/docker-compose.app.yml up -d --build
```

The mobile website is available locally at **http://localhost:8089** and shares the same backend. See the [mobile guide](app/README.md) for Android builds and physical-device access. Deploy the separate video services only when needed; see [video integration](docs/VIDEO.md).

## Documentation & development

The detailed guides below are currently in Chinese.

- [Local development](docs/LOCAL_QUICKSTART.md) · [Testing](docs/TESTING.md) · [API reference](docs/API_CONTRACT.md)
- [MySQL / TDengine storage selection](docs/TDENGINE.md)
- [SCADA guide](docs/CLOUD_CONFIGURATION.md) · [EMQX integration](docs/DEPLOY_EMQX.md)

```text
backend/    Spring Boot backend, protocol integrations, and tests
front/      React desktop UI and SCADA editor
app/        Mobile website and Android project
deploy/     Deployment templates
tools/      Local startup, testing, and packaging scripts
docs/       Guides and screenshots
```

The current architecture runs as a single instance. Devices and video resources are shared across the platform; full tenant isolation is not implemented. Video requires separate [GoWVP/Owl](https://github.com/gowvp/owl) and ZLMediaKit services. Real cameras, cross-network playback, and Android hardware require validation in the target environment.

## License

EasyIoT is licensed under the [MIT License](LICENSE).
