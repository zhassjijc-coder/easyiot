#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
command=${1:-help}
# COMPOSE_FILE may select compose.registry.yaml for the published-image route.
case "$command" in
  start) docker compose up -d --build --wait --wait-timeout 300 ;;
  status) docker compose ps ;;
  logs) docker compose logs --tail=100 "${2:-easyiot}" ;;
  password)
    username=${2:-admin}
    [[ $username == admin || $username == user ]] || { echo 'Use admin or user' >&2; exit 2; }
    exists=$(printf "SELECT COUNT(*) FROM sys_user WHERE username='%s';\n" "$username" |
      docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --batch --skip-column-names -u root "$MYSQL_DATABASE"')
    [[ $exists == 1 ]] || { echo "Account '$username' does not exist. Clean installations create only admin; user is an optional demo account." >&2; exit 1; }
    IFS= read -r -s -p "New password for ${username} (12+ chars): " password; printf '\n'
    IFS= read -r -s -p 'Confirm password: ' confirm; printf '\n'
    [[ $password == "$confirm" ]] || { echo 'Passwords differ' >&2; exit 2; }
    hash=$(printf '%s\n' "$password" | docker compose exec -T easyiot java -cp /app/password-tool.jar PasswordHash /app/app.jar --stdin)
    unset password confirm
    printf '%s' "$hash" | grep -Eq '^\$2[aby]\$12\$[./A-Za-z0-9]{53}$' || { echo 'Password hashing failed' >&2; exit 1; }
    printf "UPDATE sys_user SET password='%s' WHERE username='%s'; SELECT username,role FROM sys_user WHERE username='%s';\n" "$hash" "$username" "$username" |
      docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 -u root "$MYSQL_DATABASE"'
    unset hash
    echo 'Password updated; verify the new login. Existing JWTs expire normally; rotate IOT_JWT_SECRET to revoke all sessions.' ;;
  *) echo 'bash manage.sh start|status|logs [service]|password [admin|user]' ;;
esac
