#!/usr/bin/env bash
set -euo pipefail

project_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
output_dir="$project_root/deploy/.cache/releases"
release_id="$(date -u +%Y%m%d-%H%M%S)"
skip_build=false
offline=false
maven_repository=''
while (($#)); do
  case "$1" in
    --skip-build) skip_build=true; shift ;;
    --offline) offline=true; shift ;;
    --output-dir|--release-id|--maven-repository)
      [[ $# -ge 2 && -n "$2" ]] || { printf '%s requires a value\n' "$1" >&2; exit 2; }
      case "$1" in
        --output-dir) output_dir="$2" ;;
        --release-id) release_id="$2" ;;
        --maven-repository) maven_repository="$2" ;;
      esac
      shift 2 ;;
    --help|-h)
      cat <<'HELP'
Usage: bash tools/package-release.sh [--skip-build] [--output-dir PATH]
       [--release-id ID] [--maven-repository PATH] [--offline] [--help]
Default: backend unit tests + package, npm ci, frontend tests + build, then package.
--skip-build packages existing artifacts WITHOUT rerunning tests/builds; freshness is your responsibility.
--offline applies to Maven only; npm ci still requires its configured registry/cache.
Requires Bash, tar, gzip, sha256sum, and unzip or JDK jar. Normal builds also need JDK 17,
Maven and Node.js 22.12+ with npm. Output: deploy/.cache/releases/easyiot-ID/ and .tar.gz.
No real .env, database, MQTT data, node_modules or application source tree is included.
HELP
      exit 0 ;;
    *) printf 'Unknown option: %s\n' "$1" >&2; exit 2 ;;
  esac
done
[[ "$release_id" =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$ ]] || { echo 'Invalid release ID: use 1-64 letters/numbers/dots/underscores/hyphens, starting with letter/number.' >&2; exit 2; }
for command_name in tar gzip sha256sum; do
  command -v "$command_name" >/dev/null || { printf 'Missing dependency: %s\n' "$command_name" >&2; exit 2; }
done
if ! command -v unzip >/dev/null && ! command -v jar >/dev/null; then
  echo 'JAR validation requires unzip or JDK jar (normal JDK builds already provide jar).' >&2
  exit 2
fi

mkdir -p -- "$output_dir"
output_dir="$(cd -- "$output_dir" && pwd)"
front_dir="$project_root/front/dist"
case "$output_dir/" in "$front_dir/"*) echo 'Output directory must be outside front/dist.' >&2; exit 2 ;; esac
package_name="easyiot-$release_id"
package_path="$output_dir/$package_name"
archive_path="$output_dir/$package_name.tar.gz"
for destination in "$package_path" "$archive_path" "$archive_path.sha256"; do
  [[ ! -e "$destination" && ! -L "$destination" ]] || { printf 'Refusing to overwrite: %s\n' "$destination" >&2; exit 2; }
done

if ! $skip_build; then
  for command_name in java mvn node npm; do
    command -v "$command_name" >/dev/null || { printf 'Missing dependency: %s\n' "$command_name" >&2; exit 2; }
  done
  node -e 'const [major,minor]=process.versions.node.split(".").map(Number);if(major<22||(major===22&&minor<12))throw Error("Node.js 22.12+ required")'
  node --test "$project_root/tools/local-config.test.mjs" "$project_root/tools/video-setup.test.mjs" "$project_root/tools/telemetry-migration.test.mjs"
  maven_args=(-B)
  $offline && maven_args+=(-o)
  if [[ -z "$maven_repository" && -d "$project_root/backend/.cache/maven-repository" ]]; then
    maven_repository="$project_root/backend/.cache/maven-repository"
  fi
  if [[ -n "$maven_repository" ]]; then
    case "$maven_repository" in /*|[A-Za-z]:/*) ;; *) maven_repository="$PWD/$maven_repository" ;; esac
    maven_args+=("-Dmaven.repo.local=$maven_repository")
  fi
  (cd "$project_root/backend" && mvn "${maven_args[@]}" package)
  (cd "$project_root/front" && npm ci && npm test && npm run build)
  (cd "$project_root/app" && npm ci && npm test && npm run build)
else
  echo 'SkipBuild: packaging existing files. Tests, builds and source freshness were NOT verified by this run.' >&2
fi

jar_path="$project_root/backend/target/easy-iot-backend-1.0.0.jar"
[[ -s "$jar_path" ]] || { printf 'Missing application JAR: %s\n' "$jar_path" >&2; exit 2; }
if command -v unzip >/dev/null; then
  jar_entries=$(unzip -Z1 "$jar_path")
else
  jar_entries=$(jar tf "$jar_path")
fi
for entry in 'META-INF/MANIFEST.MF' 'BOOT-INF/classes/com/easyiot/EasyIotApplication.class' 'org/springframework/boot/loader/launch/JarLauncher.class'; do
  grep -Fxq "$entry" <<<"$jar_entries" || { printf 'Not a runnable EasyIoT Spring Boot JAR (missing %s).\n' "$entry" >&2; exit 2; }
done
[[ -s "$front_dir/index.html" && ! -L "$front_dir" ]] || { echo 'Missing front/dist/index.html or dist is a symbolic link.' >&2; exit 2; }
while IFS= read -r -d '' item; do
  name="${item##*/}"
  if [[ -L "$item" || "$name" == .env || "$name" == .env.* || "$name" == node_modules || "$name" == .git || "$name" =~ \.(map|tsx?|java|pem|key)$ ]]; then
    printf 'Refusing symbolic link/source/secret/cache in frontend output: %s\n' "$item" >&2
    exit 2
  fi
done < <(find "$front_dir" -mindepth 1 -print0)
asset_paths=$(grep -oE '/assets/[^"[:space:]<>?#]+' "$front_dir/index.html") || { echo 'Frontend index.html has no built /assets/ references.' >&2; exit 2; }
while IFS= read -r asset; do
  [[ "$asset" != *..* && -f "$front_dir$asset" ]] || { printf 'Missing or unsafe frontend asset: %s\n' "$asset" >&2; exit 2; }
done <<<"$asset_paths"

copy_files=(
  'deploy/linux/INSTALL.md|INSTALL.md'
  'deploy/linux/install-release.sh|deploy/linux/install-release.sh'
  'deploy/linux/easyiot.service|deploy/linux/easyiot.service'
  'deploy/linux/easyiot.env.example|deploy/linux/easyiot.env.example'
  'front/nginx/default.conf.template|nginx/default.conf.template'
  'backend/sqls/schema.sql|backend/sqls/schema.sql'
  'backend/sqls/demo-data.sql|backend/sqls/demo-data.sql'
  'backend/DEPLOY.md|backend/DEPLOY.md'
  'tools/deployment-smoke.mjs|tools/deployment-smoke.mjs'
  'tools/PasswordHash.java|tools/PasswordHash.java'
  'tools/video-setup.mjs|tools/video-setup.mjs'
  'tools/telemetry-migrate.mjs|tools/telemetry-migrate.mjs'
  'tools/lib/telemetry-migration.mjs|tools/lib/telemetry-migration.mjs'
  'app/README.md|docs/MOBILE.md'
)
[[ -s "$project_root/app/dist/index.html" && ! -L "$project_root/app/dist" ]] || { echo 'Missing mobile build' >&2; exit 2; }
while IFS= read -r -d '' item; do
  [[ ! -L "$item" && "${item##*/}" != .env* && ! "$item" =~ \.(map|tsx?|pem|key)$ ]] || { echo 'Unexpected mobile build file' >&2; exit 2; }
  if [[ -f "$item" ]]; then
    relative="${item#"$project_root/app/dist/"}"
    copy_files+=("app/dist/$relative|front/app/$relative")
  fi
done < <(find "$project_root/app/dist" -mindepth 1 -print0)
for doc in VIDEO.md VIDEO_LINUX.md; do copy_files+=("docs/$doc|docs/$doc"); done
for doc in RELEASE.md DEPLOY_LINUX.md ENVIRONMENT_LINUX.md DEPLOY_DOCKER.md DEPLOY_EMQX.md TESTING.md DEPLOYMENT_TESTING.md CLOUD_CONFIGURATION.md TDENGINE.md; do
  copy_files+=("docs/$doc|docs/$doc")
done
for pair in "${copy_files[@]}"; do
  [[ -f "$project_root/${pair%%|*}" ]] || { printf 'Missing release input: %s\n' "${pair%%|*}" >&2; exit 2; }
done

stage_path=$(mktemp -d "$output_dir/.release-XXXXXXXX")
stage_path=$(cd -- "$stage_path" && pwd)
[[ $(dirname -- "$stage_path") == "$output_dir" && ${stage_path##*/} == .release-* ]] || {
  echo 'Unexpected release staging path; refusing cleanup.' >&2; exit 2;
}
trap 'rm -rf -- "$stage_path"' EXIT
stage_package="$stage_path/$package_name"
mkdir -p -- "$stage_package/front"
cp -- "$jar_path" "$stage_package/app.jar"
cp -R -- "$front_dir/." "$stage_package/front/"
for pair in "${copy_files[@]}"; do
  destination="$stage_package/${pair#*|}"
  mkdir -p -- "$(dirname -- "$destination")"
  cp -- "$project_root/${pair%%|*}" "$destination"
done
# The installation guide moves from deploy/linux to the root of the archive.
sed 's,](../../,](,g' "$project_root/deploy/linux/INSTALL.md" > "$stage_package/INSTALL.md"
verification='unit-tests-and-build-passed'
$skip_build && verification='existing-artifacts-not-retested'
cat > "$stage_package/release-info.json" <<JSON
{
  "releaseId": "$release_id",
  "createdAtUtc": "$(date -u +%Y-%m-%dT%H:%M:%SZ)",
  "verification": "$verification",
  "integrationTests": "not-run-by-packager",
  "java": 17,
  "runtime": "Linux JRE 17 + MySQL 8 + TDengine 3 + Nginx"
}
JSON
(
  cd "$stage_package"
  find . -type f ! -name SHA256SUMS -print0 | LC_ALL=C sort -z | while IFS= read -r -d '' item; do
    sha256sum -- "${item#./}"
  done > SHA256SUMS
  # Predictable Linux permissions even when the build was produced on a restrictive workstation.
  find . -type d -exec chmod 0755 {} +
  find . -type f -exec chmod 0644 {} +
)
tar -czf "$stage_path/$package_name.tar.gz" -C "$stage_path" "$package_name"
mv -- "$stage_package" "$package_path"
mv -- "$stage_path/$package_name.tar.gz" "$archive_path"
(cd "$output_dir" && sha256sum "$package_name.tar.gz" > "$package_name.tar.gz.sha256")
printf 'Release directory: %s\nRelease archive: %s\n' "$package_path" "$archive_path"
echo 'Next: upload archive + .sha256; follow docs/RELEASE.md. No server or database was changed.'
