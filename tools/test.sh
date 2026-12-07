#!/usr/bin/env bash
set -euo pipefail

project_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
maven_args=(-B)
repo_path=""
while (($#)); do
  case "$1" in
    --integration) maven_args+=(-Diot.integration=true); shift ;;
    --offline) maven_args+=(-o); shift ;;
    --maven-repository)
      [[ $# -ge 2 ]] || { echo '--maven-repository requires a path' >&2; exit 2; }
      repo_path="$2"; shift 2 ;;
    --help)
      echo 'Usage: bash tools/test.sh [--integration] [--offline] [--maven-repository ABSOLUTE_PATH]'
      exit 0 ;;
    *) echo "Unknown option: $1" >&2; exit 2 ;;
  esac
done
for command_name in java mvn node npm; do
  command -v "$command_name" >/dev/null || { echo "Missing dependency: $command_name" >&2; exit 2; }
done
if [[ -z "$repo_path" && -d "$project_root/backend/.cache/maven-repository" ]]; then
  repo_path="$project_root/backend/.cache/maven-repository"
fi
[[ -z "$repo_path" ]] || maven_args+=("-Dmaven.repo.local=$repo_path")
[[ -d "$project_root/front/node_modules" ]] || { echo 'Install frontend dependencies first: cd front && npm ci' >&2; exit 2; }
(
  cd "$project_root/backend"
  mvn "${maven_args[@]}" package
)
(
  cd "$project_root/front"
  node --test "$project_root/tools/local-config.test.mjs" "$project_root/tools/video-setup.test.mjs" "$project_root/tools/telemetry-migration.test.mjs"
  npm test
  npm run build
)
(
  cd "$project_root/app"
  npm test
  npm run build
)
echo 'EasyIoT tests and builds passed.'
