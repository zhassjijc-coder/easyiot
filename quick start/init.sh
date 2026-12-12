#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
umask 077
video_ip=''
if [[ ${1:-} == --video && $# == 2 ]]; then video_ip=$2
elif [[ $# != 0 ]]; then printf 'Usage: bash init.sh [--video <reachable IPv4>]\n' >&2; exit 2; fi
if [[ -n $video_ip ]]; then
  [[ $video_ip =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}$ ]] || { echo 'Use a reachable IPv4 address' >&2; exit 2; }
  IFS=. read -r a b c d <<< "$video_ip"
  for octet in "$a" "$b" "$c" "$d"; do (( 10#$octet <= 255 )) || exit 2; done
  (( 10#$a != 0 && 10#$a != 127 && 10#$a < 224 )) || { echo 'Do not use loopback/multicast' >&2; exit 2; }
  [[ ! -e video/data ]] || { echo 'Existing video/data retained; edit its configuration manually.' >&2; exit 1; }
fi
secret() { od -An -N24 -tx1 /dev/urandom | tr -d ' \n'; }
if [[ ! -e .env ]]; then
  cp .env.example .env
  for key in MYSQL_PASSWORD MYSQL_ROOT_PASSWORD IOT_TDENGINE_PASSWORD IOT_JWT_SECRET; do
    value=$(secret)
    # TDengine 3.3.8.8 rejects lowercase hexadecimal alone. Keep all 192 random bits.
    if [[ $key == IOT_TDENGINE_PASSWORD ]]; then value="Td9_${value}"; fi
    sed -i "s|^${key}=.*$|${key}=${value}|" .env
  done
  chmod 600 .env
  echo 'Created .env with independent random secrets (not printed).'
else echo 'Existing .env retained; no passwords overwritten.'; fi
if [[ -n $video_ip ]]; then
  password=$(secret); sip=$(secret); media=$(secret); jwt=$(secret); rtmp=$(secret)
  mkdir -p video/data
  cat > video/data/config.toml <<EOF
[Server]
Username = 'admin'
Password = '${password}'
RTMPSecret = '${rtmp}'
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
Host = '${video_ip}'
Port = 15060
ID = '34010000002000000001'
Password = '${sip}'
[Media]
IP = '127.0.0.1'
HTTPPort = 8080
Secret = '${media}'
Type = 'zlm'
WebHookIP = '127.0.0.1'
RTPPortRange = '20000-20100'
SDPIP = '${video_ip}'
PreviewDisabled = true
PreviewFFmpeg = 'ffmpeg'
PreviewMaxConcurrent = 1
EOF
  cat > video/data/zlm.ini <<EOF
[api]
secret=${media}
apiDebug=0
[http]
port=8080
sslport=0
[rtsp]
port=8554
sslport=0
[rtmp]
port=1935
[rtc]
externIP=${video_ip}
port=20000
tcpPort=20000
[rtp_proxy]
port_range=20001-20100
[shell]
port=0
EOF
  sed -i "s|^COMPOSE_PROFILES=.*$|COMPOSE_PROFILES=video|;s|^IOT_VIDEO_ENABLED=.*$|IOT_VIDEO_ENABLED=true|;s|^IOT_VIDEO_USERNAME=.*$|IOT_VIDEO_USERNAME=admin|;s|^IOT_VIDEO_PASSWORD=.*$|IOT_VIDEO_PASSWORD=${password}|" .env
  echo 'Video enabled, passwords stored privately in .env and video/data/config.toml; AI/recording/transcoding disabled.'
fi
echo 'Next: docker compose up -d --build --wait --wait-timeout 300'
