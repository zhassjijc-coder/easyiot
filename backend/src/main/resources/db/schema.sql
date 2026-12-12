-- ============================================================
-- EasyIoT 平台数据库脚本(幂等: IF NOT EXISTS + INSERT IGNORE)
-- MySQL 8.x, 数据库: easyiot
-- ============================================================

-- 用户表；默认仅初始化必需的管理员，演示账号由独立开关控制。
CREATE TABLE IF NOT EXISTS sys_user (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    username   VARCHAR(64)  NOT NULL,
    password   VARCHAR(100) NOT NULL,
    real_name  VARCHAR(64)  DEFAULT NULL,
    role       VARCHAR(20)  NOT NULL DEFAULT 'USER',
    created_at BIGINT       DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_username (username)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户表';

-- 产品(物模型模板)
CREATE TABLE IF NOT EXISTS iot_product (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    name        VARCHAR(128) NOT NULL,
    code        VARCHAR(64)  NOT NULL,
    category    VARCHAR(64)  DEFAULT NULL,
    description VARCHAR(512) DEFAULT NULL,
    properties  JSON         DEFAULT NULL COMMENT '物模型属性 JSON 数组',
    created_at  BIGINT       DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_product_code (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '产品表';

-- 设备
CREATE TABLE IF NOT EXISTS iot_device (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    name             VARCHAR(128) NOT NULL,
    sn               VARCHAR(64)  NOT NULL,
    product_id       BIGINT       NOT NULL,
    status           VARCHAR(20)  NOT NULL DEFAULT 'OFFLINE' COMMENT 'OFFLINE/ONLINE/DISABLED',
    enabled          TINYINT      NOT NULL DEFAULT 1,
    description      VARCHAR(512) DEFAULT NULL,
    last_online_time BIGINT       DEFAULT NULL,
    created_at       BIGINT       DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_device_sn (sn),
    KEY idx_device_product (product_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '设备表';

-- 可选视频模块只保存关联；关闭模块不连接视频平台。删除 IoT 设备时清理关联。
CREATE TABLE IF NOT EXISTS iot_video_binding (
    id BIGINT NOT NULL AUTO_INCREMENT,
    device_id BIGINT NOT NULL,
    channel_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    name VARCHAR(128) NOT NULL,
    enabled TINYINT NOT NULL DEFAULT 1,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_video_device_channel (device_id, channel_id),
    CONSTRAINT fk_video_device FOREIGN KEY (device_id) REFERENCES iot_device(id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'IoT 设备与视频通道关联';

-- 告警规则
CREATE TABLE IF NOT EXISTS iot_alarm_rule (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    name         VARCHAR(128) NOT NULL,
    product_id   BIGINT       NOT NULL,
    property_key VARCHAR(64)  NOT NULL,
    operator     VARCHAR(4)   NOT NULL COMMENT '> < >= <= == !=',
    threshold    DOUBLE       NOT NULL,
    level        VARCHAR(20)  NOT NULL DEFAULT 'WARN' COMMENT 'INFO/WARN/CRITICAL',
    enabled      TINYINT      NOT NULL DEFAULT 1,
    description  VARCHAR(512) DEFAULT NULL,
    created_at   BIGINT       DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_rule_product (product_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '告警规则表';

-- 告警记录
CREATE TABLE IF NOT EXISTS iot_alarm_record (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    rule_id      BIGINT       DEFAULT NULL,
    rule_name    VARCHAR(128) DEFAULT NULL,
    device_id    BIGINT       DEFAULT NULL,
    device_name  VARCHAR(128) DEFAULT NULL,
    product_name VARCHAR(128) DEFAULT NULL,
    property_key VARCHAR(64)  DEFAULT NULL,
    value        DOUBLE       DEFAULT NULL,
    operator     VARCHAR(4)   DEFAULT NULL,
    threshold    DOUBLE       DEFAULT NULL,
    level        VARCHAR(20)  DEFAULT NULL COMMENT 'INFO/WARN/CRITICAL',
    status       VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/HANDLED',
    created_at   BIGINT       DEFAULT NULL,
    handled_at   BIGINT       DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_record_device (device_id),
    KEY idx_record_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '告警记录表';

-- 看板
CREATE TABLE IF NOT EXISTS iot_dashboard (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    name          VARCHAR(128) NOT NULL,
    description   VARCHAR(512) DEFAULT NULL,
    widgets       JSON         DEFAULT NULL COMMENT '组件 JSON 数组',
    owner_user_id BIGINT       NOT NULL,
    created_at    BIGINT       DEFAULT NULL,
    updated_at    BIGINT       DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_dashboard_owner (owner_user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '看板表';

-- 云组态场景（独立于普通看板，保存画布、组件与数据绑定）
CREATE TABLE IF NOT EXISTS iot_cloud_scene (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    name          VARCHAR(128) NOT NULL,
    description   VARCHAR(512) DEFAULT NULL,
    document      JSON         NOT NULL COMMENT '版本化组态画布 JSON 文档',
    owner_user_id BIGINT       NOT NULL,
    created_at    BIGINT       DEFAULT NULL,
    updated_at    BIGINT       DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_cloud_scene_owner (owner_user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '云组态场景表';

-- TDengine delivery outbox: committed with device/alarm changes in the same MySQL transaction.
-- The compatibility iot_telemetry table remains available only for store=mysql / historical migration.
CREATE TABLE IF NOT EXISTS iot_telemetry_outbox (
    id BIGINT NOT NULL AUTO_INCREMENT,
    device_id BIGINT NOT NULL,
    payload JSON NOT NULL,
    created_at BIGINT NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at BIGINT NOT NULL DEFAULT 0,
    last_error VARCHAR(512) DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_outbox_device_id (device_id, id),
    KEY idx_outbox_due (next_attempt_at, id),
    CONSTRAINT fk_telemetry_outbox_device FOREIGN KEY (device_id) REFERENCES iot_device(id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'Durable TDengine telemetry delivery queue';
-- MySQL compatibility telemetry history (TDengine is the default store).
CREATE TABLE IF NOT EXISTS iot_telemetry (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    device_id    BIGINT      NOT NULL,
    property_key VARCHAR(64) NOT NULL,
    value        DOUBLE      DEFAULT NULL COMMENT '数值型属性值',
    value_str    VARCHAR(255) DEFAULT NULL COMMENT '非数值型属性原值',
    ts           BIGINT      NOT NULL COMMENT '毫秒时间戳',
    PRIMARY KEY (id),
    KEY idx_telemetry_device_prop_ts (device_id, property_key, ts)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '遥测历史表';

-- ============================================================
-- Modbus TCP 接入(v2 增量)
-- 仅在增量列不存在时执行 ALTER；其他 SQL 错误应终止初始化，不能全局忽略。
-- 使用会话级 PREPARE，兼容 MySQL 8 和 Spring SQL 初始化的分号解析。
-- ============================================================
SET @easyiot_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.columns
           WHERE table_schema = DATABASE() AND table_name = 'iot_product' AND column_name = 'protocol'),
    'SELECT 1',
    'ALTER TABLE iot_product ADD COLUMN protocol VARCHAR(20) NOT NULL DEFAULT ''MQTT'' COMMENT ''接入协议: MQTT | MODBUS_TCP | MODBUS_TCP_SERVER'''
);
PREPARE easyiot_migration FROM @easyiot_ddl;
EXECUTE easyiot_migration;
DEALLOCATE PREPARE easyiot_migration;

SET @easyiot_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.columns
           WHERE table_schema = DATABASE() AND table_name = 'iot_device' AND column_name = 'modbus_host'),
    'SELECT 1',
    'ALTER TABLE iot_device ADD COLUMN modbus_host VARCHAR(64) DEFAULT NULL COMMENT ''Modbus TCP 从站 IP(protocol=MODBUS_TCP 时必填)'''
);
PREPARE easyiot_migration FROM @easyiot_ddl;
EXECUTE easyiot_migration;
DEALLOCATE PREPARE easyiot_migration;

SET @easyiot_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.columns
           WHERE table_schema = DATABASE() AND table_name = 'iot_device' AND column_name = 'modbus_port'),
    'SELECT 1',
    'ALTER TABLE iot_device ADD COLUMN modbus_port INT DEFAULT 502 COMMENT ''Modbus TCP 从站端口,默认 502'''
);
PREPARE easyiot_migration FROM @easyiot_ddl;
EXECUTE easyiot_migration;
DEALLOCATE PREPARE easyiot_migration;

SET @easyiot_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.columns
           WHERE table_schema = DATABASE() AND table_name = 'iot_device' AND column_name = 'unit_id'),
    'SELECT 1',
    'ALTER TABLE iot_device ADD COLUMN unit_id INT DEFAULT 1 COMMENT ''Modbus 从站地址(unit id),默认 1'''
);
PREPARE easyiot_migration FROM @easyiot_ddl;
EXECUTE easyiot_migration;
DEALLOCATE PREPARE easyiot_migration;

SET @easyiot_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.columns
           WHERE table_schema = DATABASE() AND table_name = 'iot_device' AND column_name = 'poll_interval_ms'),
    'SELECT 1',
    'ALTER TABLE iot_device ADD COLUMN poll_interval_ms INT DEFAULT 3000 COMMENT ''Modbus 轮询周期(毫秒),默认 3000'''
);
PREPARE easyiot_migration FROM @easyiot_ddl;
EXECUTE easyiot_migration;
DEALLOCATE PREPARE easyiot_migration;

-- 网关与通道结构
CREATE TABLE IF NOT EXISTS iot_gateway (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    name       VARCHAR(128) NOT NULL,
    protocol   VARCHAR(20)  NOT NULL DEFAULT 'MQTT' COMMENT '接入协议: MODBUS_TCP | MODBUS_TCP_SERVER | MQTT',
    config     JSON         DEFAULT NULL COMMENT '协议配置 JSON(按协议字段不同)',
    status     VARCHAR(20)  NOT NULL DEFAULT 'STOPPED' COMMENT '运行状态: STOPPED/RUNNING/ERROR',
    last_error VARCHAR(512) DEFAULT NULL COMMENT '最近一次错误信息',
    enabled    TINYINT      NOT NULL DEFAULT 1,
    created_at BIGINT       DEFAULT NULL,
    updated_at BIGINT       DEFAULT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '网关表(接入层:协议+协议配置)';

-- 云端反向连接网关。普通网关编码为 NULL，允许多行；设备编码区分大小写。
SET @easyiot_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.columns
           WHERE table_schema = DATABASE() AND table_name = 'iot_gateway' AND column_name = 'reverse_code'),
    'SELECT 1',
    'ALTER TABLE iot_gateway ADD COLUMN reverse_code VARCHAR(256) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL, ADD UNIQUE KEY uk_gateway_reverse_code (reverse_code)'
);
PREPARE easyiot_migration FROM @easyiot_ddl;
EXECUTE easyiot_migration;
DEALLOCATE PREPARE easyiot_migration;

CREATE TABLE IF NOT EXISTS iot_channel (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    gateway_id BIGINT       NOT NULL,
    name       VARCHAR(128) NOT NULL,
    device_sn  VARCHAR(64)  NOT NULL COMMENT '绑定设备 SN(数据归属)',
    points     JSON         DEFAULT NULL COMMENT '自定义点位 JSON 数组(按网关协议字段不同)',
    enabled    TINYINT      NOT NULL DEFAULT 1,
    created_at BIGINT       DEFAULT NULL,
    updated_at BIGINT       DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_channel_gateway (gateway_id),
    KEY idx_channel_sn (device_sn)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '通道表(采集层:点位+设备绑定)';


-- 演示数据只初始化一次的记录；关闭演示开关不会插入记录。
CREATE TABLE IF NOT EXISTS iot_system_seed (
    seed_key VARCHAR(64) NOT NULL PRIMARY KEY,
    initialized_at BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统可选初始化记录';

-- 仅在没有任何管理员时创建启动账号，不重置已有管理员密码。
INSERT INTO sys_user (username,password,real_name,role,created_at)
SELECT 'admin','$2a$10$wP4A30VnpvI8DIw7RqgLXOIWTFhF3tfNrGqApM.tuIHq1nKN8ZGc2','系统管理员','ADMIN',1700000000000
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM (SELECT id FROM sys_user WHERE role='ADMIN') existing_admin);
