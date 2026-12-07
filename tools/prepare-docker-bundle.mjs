#!/usr/bin/env node
// Rebuild optional; runtime bundle is self-contained and never copies real credentials/data.
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { spawnSync } from 'node:child_process'
import { createHash, randomUUID } from 'node:crypto'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const dest = path.join(root, 'quick start')
const args = process.argv.slice(2)
if (args.includes('--help')) { console.log('node tools/prepare-docker-bundle.mjs [--build]\nDefault: copy existing JAR/dist/schema and compile password helper with JDK17+.\n--build: first test/build backend, desktop and mobile. Never copies .env or live databases.'); process.exit(0) }
if (args.some(a => a !== '--build')) throw new Error('Unknown argument; use --help')
const windows = process.platform === 'win32'
function run(executable, argv, cwd = root) {
  let command = executable, parameters = argv
  if (windows && ['npm', 'mvn'].includes(executable)) {
    if (argv.some(a => !/^[-A-Za-z0-9=./]+$/.test(a))) throw new Error('Unsafe build argument')
    command = process.env.ComSpec || 'cmd.exe'; parameters = ['/d', '/s', '/c', `${executable}.cmd ${argv.join(' ')}`]
  }
  const result = spawnSync(command, parameters, { cwd, stdio: 'inherit', windowsHide: true })
  if (result.error || result.status !== 0) throw new Error(`${executable} failed; see output above`)
}
if (args.includes('--build')) {
  const mvn = ['-B']; if (fs.existsSync(path.join(root, 'backend/.cache/maven-repository'))) mvn.push('-Dmaven.repo.local=.cache/maven-repository')
  run('mvn', [...mvn, 'package'], path.join(root, 'backend'))
  for (const project of ['front', 'app']) {
    run('npm', ['ci'], path.join(root, project)); run('npm', ['test'], path.join(root, project)); run('npm', ['run', 'build'], path.join(root, project))
  }
}
for (const file of ['backend/target/easy-iot-backend-1.0.0.jar', 'front/dist/index.html', 'app/dist/index.html']) {
  if (!fs.existsSync(path.join(root, file))) throw new Error(`Missing ${file}; run with --build`)
}
function copy(source, target) {
  fs.mkdirSync(path.dirname(target), { recursive: true })
  fs.copyFileSync(source, target)
}
function site(source, target) {
  const visit = directory => {
    for (const entry of fs.readdirSync(directory, { withFileTypes: true })) {
      const current = path.join(directory, entry.name)
      if (entry.isSymbolicLink() || /^(\.env(?:\..*)?|node_modules|\.git)$/.test(entry.name) || /\.(map|tsx?|pem|key)$/.test(entry.name)) throw new Error('Unexpected source/secret/symlink in build: ' + current)
      if (entry.isDirectory()) visit(current)
      else copy(current, path.join(target, path.relative(source, current)))
    }
  }
  visit(source)
  // Existing hashed assets stay until operator removes them, so cached pages can still load old chunks.
}
copy(path.join(root, 'backend/target/easy-iot-backend-1.0.0.jar'), path.join(dest, 'backend/app.jar'))
site(path.join(root, 'front/dist'), path.join(dest, 'web/dist'))
site(path.join(root, 'app/dist'), path.join(dest, 'web/dist/app'))
for (const [source, target] of [
  ['backend/sqls/schema.sql', 'database/schema.sql'], ['backend/sqls/demo-data.sql', 'database/demo-data.sql'], ['front/nginx/default.conf.template', 'web/default.conf.template'],
  ['tools/PasswordHash.java', 'tools/PasswordHash.java'], ['tools/deployment-smoke.mjs', 'tools/deployment-smoke.mjs'],
  ['tools/telemetry-migrate.mjs', 'tools/telemetry-migrate.mjs'], ['tools/lib/telemetry-migration.mjs', 'tools/lib/telemetry-migration.mjs']
]) copy(path.join(root, source), path.join(dest, target))
const httpTemplate = fs.readFileSync(path.join(dest, 'web/default.conf.template'), 'utf8').replace(/\r\n/g, '\n')
if (!httpTemplate.includes('    listen 80;\n    server_name _;')) throw new Error('Nginx source template changed; review HTTPS generation')
const redirect = `server {
    listen 80;
    server_name \${EASYIOT_TLS_DOMAIN};
    location = /healthz { default_type text/plain; return 200 "ok\\n"; }
    location / { return 308 https://\${EASYIOT_TLS_DOMAIN}$request_uri; }
}

`
const tlsTemplate = httpTemplate.replace('# Docker\'s official entrypoint substitutes only the two EASYIOT variables.', '# HTTPS overlay substitutes the upstream, web root and TLS domain; native Nginx variables remain unchanged.').replace('server {\n    listen 80;\n    server_name _;', redirect + `server {
    listen 443 ssl;
    server_name \${EASYIOT_TLS_DOMAIN};
    ssl_certificate /etc/nginx/certs/fullchain.pem;
    ssl_certificate_key /etc/nginx/certs/privkey.pem;
    ssl_protocols TLSv1.2 TLSv1.3;
    ssl_session_cache shared:SSL:5m;
    ssl_session_timeout 10m;`)
fs.writeFileSync(path.join(dest, 'web/default.https.conf.template'), tlsTemplate)
const helper = path.join(root, 'deploy/.cache/docker-helper', randomUUID())
fs.mkdirSync(helper, { recursive: true })
const jdkTool = name => process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', name + (windows ? '.exe' : '')) : name
run(jdkTool('javac'), ['--release', '17', '-d', helper, path.join(root, 'tools/PasswordHash.java')])
run(jdkTool('jar'), ['--create', '--file', path.join(dest, 'backend/password-tool.jar'), '-C', helper, 'PasswordHash.class'])
let compose = fs.readFileSync(path.join(root, 'backend/docker-compose.yml'), 'utf8').replace(/\r\n/g, '\n')
compose = compose.replace(/Set ([A-Z_]+) in backend\/\.env/g, 'Set $1 in .env')
  .replace('image: easyiot-backend:${EASYIOT_IMAGE_TAG:-local}', 'image: ${EASYIOT_BACKEND_IMAGE:-easyiot-bundle-backend}:${EASYIOT_IMAGE_TAG:-local}')
  .replace('image: easyiot-web:${EASYIOT_IMAGE_TAG:-local}', 'image: ${EASYIOT_WEB_IMAGE:-easyiot-bundle-web}:${EASYIOT_IMAGE_TAG:-local}')
  .replace(/    build:\n      context: \.\n      target: runtime/, '    build: ./backend')
  .replace(/    build:\n      context: \.\.\/front\n      target: runtime/, '    build: ./web')
compose = 'x-logging: &default-logging\n  driver: json-file\n  options:\n    max-size: "20m"\n    max-file: "3"\n\n' + compose.replace(/    restart: unless-stopped/g, '    restart: unless-stopped\n    logging: *default-logging')
const video = fs.readFileSync(path.join(root, 'backend/docker-compose.video.yml'), 'utf8').replace(/\r\n/g, '\n')
  .split('services:\n')[1].replace('../deploy/video/data:/opt/media/bin/configs', './video/data:/opt/media/bin/configs')
const index = compose.indexOf('\nvolumes:\n')
if (index < 0 || !compose.includes('    build: ./web') || !compose.includes('    build: ./backend')) throw new Error('Compose source structure changed; review exporter')
compose = compose.slice(0, index) + '\n' + video.trimEnd() + '\n' + compose.slice(index)
fs.writeFileSync(path.join(dest, 'compose.yaml'), compose)
const mysqlOnly = compose
  .replace(/\n  tdengine:\n[\s\S]*?(?=\n  easyiot:\n)/, '')
  .replace(/      tdengine:\n        condition: service_healthy\n/, '')
  .replace(/^      IOT_TDENGINE_.*\n/gm, '')
  .replace('IOT_TELEMETRY_STORE: ${IOT_TELEMETRY_STORE:-tdengine}', 'IOT_TELEMETRY_STORE: mysql')
  .replace(/^  tdengine-(data|logs):\n/gm, '')
if (/^  tdengine:/m.test(mysqlOnly) || /IOT_TDENGINE_/.test(mysqlOnly) || !mysqlOnly.includes('IOT_TELEMETRY_STORE: mysql')) throw new Error('MySQL-only Compose generation failed')
fs.writeFileSync(path.join(dest, 'compose.mysql.yaml'), mysqlOnly)
fs.writeFileSync(path.join(dest, 'compose.registry.yaml'), compose.replace(/^    build: .*\n/gm, '')
  .replace('${EASYIOT_BACKEND_IMAGE:-easyiot-bundle-backend}', '${EASYIOT_BACKEND_IMAGE:?Set published backend image repository}')
  .replace('${EASYIOT_WEB_IMAGE:-easyiot-bundle-web}', '${EASYIOT_WEB_IMAGE:?Set published web image repository}'))
const sha = file => createHash('sha256').update(fs.readFileSync(file)).digest('hex')
const files = ['backend/app.jar', 'backend/password-tool.jar', 'web/dist/index.html', 'web/dist/app/index.html', 'database/schema.sql']
fs.writeFileSync(path.join(dest, 'bundle-info.json'), JSON.stringify({ createdAt: new Date().toISOString(), source: '--build' === args[0] ? 'tests-and-build' : 'existing-artifacts', sha256: Object.fromEntries(files.map(f => [f, sha(path.join(dest, f))])) }, null, 2) + '\n')
console.log('Prepared: ' + dest + '\nNo .env, live database, or video credentials were copied. Read its README.md.')
