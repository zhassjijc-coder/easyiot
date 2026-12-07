#!/usr/bin/env node
// Generates private configuration; never overwrites an existing video installation.
import fs from 'node:fs'
import path from 'node:path'
import { randomBytes } from 'node:crypto'
import { fileURLToPath } from 'node:url'
import { isIP } from 'node:net'

const args = process.argv.slice(2)
if (args.includes('--help')) {
  console.log('node tools/video-setup.mjs --host <camera-and-browser-reachable IPv4> [--native]')
  process.exit(0)
}
let host = '', native = false
for (let i = 0; i < args.length; i++) {
  if (args[i] === '--host' && args[i + 1]) host = args[++i]
  else if (args[i] === '--native') native = true
  else throw new Error(`Unknown option: ${args[i]}`)
}
if (isIP(host) !== 4 || /^(127\.|0\.|224\.)/.test(host)) throw new Error('--host must be a real IPv4 reachable by both cameras and browsers; not localhost or a container address.')
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const target = path.join(root, 'deploy/video/data')
const envPath = path.join(root, 'deploy/video/video.env')
if (fs.existsSync(target) || fs.existsSync(envPath)) throw new Error('Existing video configuration found. Edit it manually; refusing to overwrite passwords or camera data.')
const secret = () => randomBytes(16).toString('hex')
const password = secret(), jwt = secret(), sip = secret(), media = secret()
fs.mkdirSync(target, { recursive: true, mode: 0o700 })
fs.writeFileSync(path.join(target, 'config.toml'), `[Server]
Username = 'admin'
Password = '${password}'
RTMPSecret = '${secret()}'
[Server.HTTP]
Port = 15123
Timeout = '1m0s'
JwtSecret = '${jwt}'
AuthURL = ''
[Server.HTTP.PProf]
Enabled = false
[Server.AI]
Disabled = true
[Server.Recording]
Disabled = true
[Data.Database]
Dsn = './configs/data.db'
[Log]
Dir = './logs'
Level = 'info'
[Sip]
Host = '${host}'
Port = 15060
ID = '34010000002000000001'
Password = '${sip}'
[Media]
IP = '127.0.0.1'
HTTPPort = ${native ? 18089 : 8080}
Secret = '${media}'
Type = 'zlm'
WebHookIP = '127.0.0.1'
RTPPortRange = '20000-20100'
SDPIP = '${host}'
PreviewDisabled = false
PreviewFFmpeg = 'ffmpeg'
PreviewMaxConcurrent = 3
`, { flag: 'wx', mode: 0o600 })
fs.writeFileSync(envPath, `IOT_VIDEO_ENABLED=true
IOT_VIDEO_BASE_URL=http://${native ? '127.0.0.1' : 'gowvp'}:15123
IOT_VIDEO_USERNAME=admin
IOT_VIDEO_PASSWORD=${password}
IOT_VIDEO_API_SECRET=
GOWVP_IMAGE=gospace/gowvp:latest
`, { flag: 'wx', mode: 0o600 })
fs.writeFileSync(path.join(target, 'zlm.ini'), `[api]
secret=${media}
apiDebug=0
[http]
port=${native ? 18089 : 8080}
sslport=0
[rtsp]
port=8554
sslport=0
[rtmp]
port=1935
sslport=0
[rtc]
externIP=${host}
port=20000
tcpPort=20000
[rtp_proxy]
port_range=20001-20100
[shell]
port=0
`, { flag: 'wx', mode: 0o600 })
console.log('Created deploy/video/data/config.toml, zlm.ini and deploy/video/video.env (credentials are not printed).')
console.log(native ? 'Native mode: configure ZLMediaKit HTTP 18089 and matching api.secret; see docs/VIDEO_LINUX.md.' : 'Next: follow the Compose command in docs/VIDEO.md. Use a pinned image digest after acceptance.')
