#!/usr/bin/env bash
set -euo pipefail

usage() {
  cat <<'HELP'
Usage: sudo bash deploy/linux/install-release.sh /absolute/path/easyiot-RELEASE [--upgrade] [--keep-nginx] [--api-port PORT]
Requires existing /etc/easyiot/easyiot.env (root-owned 0600), JRE 17 at /usr/bin/java,
MySQL prepared separately, Nginx, curl, envsubst and systemd. No software is downloaded.
First install creates the easyiot service account and runtime directories if absent.
Existing /opt/easyiot/current requires --upgrade: back up DB/config/MQTT data first.
Existing Nginx easyiot.conf is preserved. --keep-nginx also skips creating that file
when an administrator manages the site elsewhere; nginx -t/reload still run.
--api-port defaults to 8080 and must match SERVER_PORT in the prepared environment.
This installs app.jar/front, switches current, starts services and waits for HTTP readiness; not a dry run.
It does not create databases, replace credentials or restore database backups.
HELP
}
if [[ ${1:-} == --help || ${1:-} == -h ]]; then usage; exit 0; fi
[[ $# -ge 1 ]] || { usage >&2; exit 2; }
release_root=$1
shift
upgrade=false
keep_nginx=false
api_port=8080
while (($#)); do
  case "$1" in
    --upgrade) upgrade=true ;;
    --keep-nginx) keep_nginx=true ;;
    --api-port) [[ $# -ge 2 ]] || { echo '--api-port requires a value.' >&2; exit 2; }; api_port=$2; shift ;;
    *) printf 'Unknown option: %s\n' "$1" >&2; exit 2 ;;
  esac
  shift
done
[[ "$api_port" =~ ^[0-9]{1,5}$ ]] && ((10#$api_port >= 1 && 10#$api_port <= 65535)) || { echo 'API port must be 1..65535.' >&2; exit 2; }
api_port=$((10#$api_port))
[[ $EUID -eq 0 ]] || { echo 'Run with sudo bash after preparing the server and environment file.' >&2; exit 2; }
[[ "$release_root" == /* ]] || { echo 'Use an absolute extracted-release path.' >&2; exit 2; }
release_root=$(realpath -- "$release_root")
release_id=${release_root##*/}
release_id=${release_id#easyiot-}
[[ "$release_id" =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$ ]] || { echo 'Extract into the original easyiot-RELEASE directory (safe 1-64 character ID).' >&2; exit 2; }
release_dir="/opt/easyiot/releases/$release_id"
[[ ! -e "$release_dir" && ! -L "$release_dir" ]] || { printf 'Release already exists: %s\n' "$release_dir" >&2; exit 2; }
[[ ! -e /opt/easyiot/current || -L /opt/easyiot/current ]] || { echo '/opt/easyiot/current must be a release symlink, not a regular directory.' >&2; exit 2; }
if [[ -L /opt/easyiot/current ]] && ! $upgrade; then
  echo 'Existing deployment: back up DB/config/MQTT data, then pass --upgrade.' >&2
  exit 2
fi
for command_name in systemctl nginx curl envsubst sha256sum install cp find chmod chown ln mv getent stat; do
  command -v "$command_name" >/dev/null || { printf 'Missing server prerequisite: %s\n' "$command_name" >&2; exit 2; }
done
if systemctl is-active --quiet easyiot && ! $upgrade; then
  echo 'A backend is running. Back up first, then pass --upgrade.' >&2
  exit 2
fi
[[ -x /usr/bin/java ]] || { echo 'Install JRE 17 at /usr/bin/java first.' >&2; exit 2; }
java_version=$(/usr/bin/java -version 2>&1)
grep -Eq 'version "17([.]|["-])' <<<"$java_version" || { echo '/usr/bin/java must use Java 17; check alternatives.' >&2; exit 2; }
env_file=/etc/easyiot/easyiot.env
[[ -f "$env_file" && ! -L "$env_file" ]] || { echo 'Prepare /etc/easyiot/easyiot.env from the example first (no symlink).' >&2; exit 2; }
[[ $(stat -c %u "$env_file") == 0 && $(stat -c %a "$env_file") =~ ^[46]00$ ]] || { echo 'Environment file must be root-owned mode 0600 or 0400.' >&2; exit 2; }
if grep -Eq 'REPLACE_|^[[:space:]]*(MYSQL_PASSWORD|IOT_JWT_SECRET)=[[:space:]]*(""|'"''"')?[[:space:]]*$' "$env_file"; then
  echo 'Replace environment placeholders and empty credentials before installing.' >&2
  exit 2
fi
for required_key in MYSQL_PASSWORD IOT_JWT_SECRET; do
  grep -Eq "^[[:space:]]*$required_key=" "$env_file" || { printf 'Missing environment key: %s\n' "$required_key" >&2; exit 2; }
done
for input_file in app.jar front/index.html SHA256SUMS deploy/linux/easyiot.service nginx/default.conf.template; do
  [[ -s "$release_root/$input_file" ]] || { printf 'Incomplete release: %s\n' "$input_file" >&2; exit 2; }
done
(cd "$release_root" && sha256sum --check --quiet SHA256SUMS)
if [[ -L "$release_root/front" ]] || [[ -n $(find "$release_root/front" -type l -print -quit) ]]; then
  echo 'Release frontend must not contain symbolic links.' >&2
  exit 2
fi
nginx -t

if ! getent group easyiot >/dev/null; then groupadd --system easyiot; fi
if ! getent passwd easyiot >/dev/null; then
  useradd --system --gid easyiot --home-dir /var/lib/easyiot --shell /usr/sbin/nologin easyiot
fi
[[ $(id -u easyiot) != 0 ]] || { echo 'The easyiot account must not have UID 0.' >&2; exit 2; }
install -d -o root -g root -m 0755 /opt/easyiot /opt/easyiot/releases
install -d -o easyiot -g easyiot -m 0750 /var/lib/easyiot /var/lib/easyiot/mqtt /var/log/easyiot
install -d -o root -g root -m 0755 "$release_dir" "$release_dir/front"
install -o root -g easyiot -m 0640 "$release_root/app.jar" "$release_dir/app.jar"
cp -R -- "$release_root/front/." "$release_dir/front/"
chown -R root:root "$release_dir/front"
find "$release_dir/front" -type d -exec chmod 0755 {} +
find "$release_dir/front" -type f -exec chmod 0644 {} +

nginx_created=false
default_site=''
if ! $keep_nginx && [[ ! -e /etc/nginx/conf.d/easyiot.conf && ! -L /etc/nginx/conf.d/easyiot.conf ]]; then
  EASYIOT_API_UPSTREAM="127.0.0.1:$api_port" EASYIOT_WEB_ROOT=/opt/easyiot/current/front \
    envsubst '${EASYIOT_API_UPSTREAM} ${EASYIOT_WEB_ROOT}' \
    < "$release_root/nginx/default.conf.template" > /etc/nginx/conf.d/easyiot.conf
  chmod 0644 /etc/nginx/conf.d/easyiot.conf
  nginx_created=true
  if [[ -L /etc/nginx/sites-enabled/default ]]; then
    default_site=$(readlink /etc/nginx/sites-enabled/default)
    unlink /etc/nginx/sites-enabled/default
  fi
fi
if ! nginx -t; then
  if $nginx_created; then
    rm -f -- /etc/nginx/conf.d/easyiot.conf
    [[ -z "$default_site" ]] || ln -s -- "$default_site" /etc/nginx/sites-enabled/default
  fi
  echo 'Nginx configuration failed; application link was not switched. Release files remain for review.' >&2
  exit 1
fi
previous_release=$(readlink -f /opt/easyiot/current || true)
if $upgrade; then systemctl stop easyiot; fi
install -o root -g root -m 0644 "$release_root/deploy/linux/easyiot.service" /etc/systemd/system/easyiot.service
next_link="/opt/easyiot/current.next.$$"
trap '[[ ! -L "$next_link" ]] || rm -- "$next_link"' EXIT
ln -s -- "$release_dir" "$next_link"
mv -Tf -- "$next_link" /opt/easyiot/current
systemctl daemon-reload
systemctl enable --now easyiot
http_ready=false
for ((attempt=1; attempt<=60; attempt++)); do
  http_status=$(curl --silent --output /dev/null --write-out '%{http_code}' --max-time 2 "http://127.0.0.1:$api_port/api/auth/me" || true)
  if [[ "$http_status" == 401 ]]; then http_ready=true; break; fi
  sleep 2
done
if ! $http_ready; then
  echo 'Backend did not become HTTP-ready. Inspect journalctl -u easyiot and database configuration.' >&2
  echo 'Installed files and current link remain for diagnosis; no automatic database rollback occurred.' >&2
  exit 1
fi
systemctl enable --now nginx
systemctl reload nginx
systemctl is-active --quiet easyiot nginx
printf 'Installed: %s\n' "$release_dir"
[[ -z "$previous_release" ]] || printf 'Previous release (DB compatibility required before rollback): %s\n' "$previous_release"
echo 'Inspect journalctl -u easyiot, then follow INSTALL.md for HTTP/WebSocket/device checks.'
echo 'Application startup may execute its SQL initializer; this installer never connects to MySQL itself.'
