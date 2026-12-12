import path from 'node:path'

export function localConfig(env = process.env) {
  const port = (key, fallback) => {
    const value = env[key] ?? String(fallback)
    if (!/^\d+$/.test(value) || Number(value) < 1024 || Number(value) > 65535) throw new Error(`${key} must be an integer from 1024 to 65535`)
    return Number(value)
  }
  const database = env.EASYIOT_LOCAL_DB || 'easyiot_local'
  if (!/^easyiot_local(?:_[a-zA-Z0-9]+)*$/.test(database) || database.length > 64) throw new Error('EASYIOT_LOCAL_DB must be easyiot_local or easyiot_local_<name>, at most 64 characters')
  const mysqlHost = env.EASYIOT_LOCAL_MYSQL_HOST || '127.0.0.1'
  if (!/^[a-zA-Z0-9.-]+$/.test(mysqlHost)) throw new Error('EASYIOT_LOCAL_MYSQL_HOST must be a hostname or IPv4 address')
  const telemetryStore = env.EASYIOT_LOCAL_TELEMETRY_STORE || 'mysql'
  if (!['mysql', 'tdengine'].includes(telemetryStore)) throw new Error('EASYIOT_LOCAL_TELEMETRY_STORE must be mysql or tdengine')
  let tdengineUrl
  try { tdengineUrl = new URL(env.EASYIOT_LOCAL_TDENGINE_URL || 'http://127.0.0.1:6041') } catch { throw new Error('EASYIOT_LOCAL_TDENGINE_URL must be an HTTP(S) origin') }
  if (!['http:', 'https:'].includes(tdengineUrl.protocol) || tdengineUrl.username || tdengineUrl.password || tdengineUrl.pathname !== '/' || tdengineUrl.search || tdengineUrl.hash) throw new Error('EASYIOT_LOCAL_TDENGINE_URL must be an HTTP(S) origin without credentials, path or query')
  const tdengineDatabase = env.EASYIOT_LOCAL_TDENGINE_DATABASE || 'easyiot_local_ts'
  if (!/^easyiot_local_ts(?:_[a-zA-Z0-9]+)*$/.test(tdengineDatabase) || tdengineDatabase.length > 64) throw new Error('EASYIOT_LOCAL_TDENGINE_DATABASE must be easyiot_local_ts or easyiot_local_ts_<name>, at most 64 characters')
  const config = {
    database, mysqlHost, mysqlPort: port('EASYIOT_LOCAL_MYSQL_PORT', 3306),
    mysqlUsername: env.EASYIOT_LOCAL_MYSQL_USERNAME || 'root',
    mysqlPassword: env.EASYIOT_LOCAL_MYSQL_PASSWORD ?? 'root',
    httpPort: port('EASYIOT_LOCAL_HTTP_PORT', 8080), webPort: port('EASYIOT_LOCAL_WEB_PORT', 5173),
    mqttPort: port('EASYIOT_LOCAL_MQTT_PORT', 1883), modbusPort: 15020,
    modbusServerPort: port('EASYIOT_LOCAL_MODBUS_SERVER_PORT', 15021),
    telemetryStore, tdengineUrl: tdengineUrl.origin, tdengineDatabase,
    tdengineUsername: env.EASYIOT_LOCAL_TDENGINE_USERNAME || 'root',
    tdenginePassword: env.EASYIOT_LOCAL_TDENGINE_PASSWORD ?? 'taosdata',
  }
  if (new Set([config.httpPort, config.webPort, config.mqttPort, config.modbusPort, config.modbusServerPort]).size !== 5) throw new Error('HTTP, Web, MQTT and Modbus ports must be different')
  return config
}

export function localEnvironment(config, root, secret, base = process.env) {
  const env = { ...base }
  // A production Spring/JVM override must not redirect this local runner to a business database.
  for (const key of Object.keys(env)) {
    if (/^SPRING_/i.test(key) || /^IOT_TDENGINE_/i.test(key) || /^(JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|_JAVA_OPTIONS)$/i.test(key)) delete env[key]
  }
  return {
    ...env,
    MYSQL_HOST: config.mysqlHost, MYSQL_PORT: String(config.mysqlPort), MYSQL_DB: config.database,
    MYSQL_USERNAME: config.mysqlUsername, MYSQL_PASSWORD: config.mysqlPassword,
    SPRING_DATASOURCE_URL: `jdbc:mysql://${config.mysqlHost}:${config.mysqlPort}/${config.database}?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true`,
    SPRING_DATASOURCE_USERNAME: config.mysqlUsername, SPRING_DATASOURCE_PASSWORD: config.mysqlPassword,
    SPRING_SQL_INIT_MODE: 'always',
    IOT_TELEMETRY_STORE: config.telemetryStore,
    IOT_TDENGINE_URL: config.tdengineUrl, IOT_TDENGINE_DATABASE: config.tdengineDatabase,
    IOT_TDENGINE_USERNAME: config.tdengineUsername, IOT_TDENGINE_PASSWORD: config.tdenginePassword,
    IOT_TDENGINE_TIMEOUT_MS: '5000', IOT_TDENGINE_KEEP_DAYS: '365',
    SERVER_ADDRESS: '127.0.0.1', SERVER_PORT: String(config.httpPort),
    IOT_MODBUS_SERVER_HOST: '127.0.0.1', IOT_MODBUS_SERVER_PORT: String(config.modbusServerPort),
    IOT_MQTT_HOST: '127.0.0.1', IOT_MQTT_PORT: String(config.mqttPort), IOT_MQTT_DATA_PATH: path.join(root, 'deploy/.cache/local', config.database, 'mqtt'),
    IOT_JWT_SECRET: secret, IOT_SIMULATOR_ENABLED: 'true',
    IOT_DEMO_DATA_ENABLED: base.EASYIOT_LOCAL_DEMO_DATA_ENABLED === 'false' ? 'false' : 'true',
    IOT_VIDEO_ENABLED: base.EASYIOT_LOCAL_VIDEO_ENABLED === 'true' ? 'true' : 'false',
    IOT_VIDEO_BASE_URL: base.EASYIOT_LOCAL_VIDEO_BASE_URL || 'http://127.0.0.1:15123',
    IOT_VIDEO_API_SECRET: base.EASYIOT_LOCAL_VIDEO_API_SECRET || '',
    IOT_VIDEO_USERNAME: base.EASYIOT_LOCAL_VIDEO_USERNAME || '',
    IOT_VIDEO_PASSWORD: base.EASYIOT_LOCAL_VIDEO_PASSWORD || '',
    MODBUS_SIM_HOST: '127.0.0.1',
    LOG_HOME: path.join(root, 'deploy/.cache/local', config.database, 'logs'),
    EASYIOT_DEV_API_TARGET: `http://127.0.0.1:${config.httpPort}`,
  }
}
