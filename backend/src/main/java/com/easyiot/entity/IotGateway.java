package com.easyiot.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

/**
 * 网关(接入层):选择协议 + 协议连接配置。
 * config 列按协议存放 JSON:
 * <pre>
 * MODBUS_TCP: {"host":"127.0.0.1","port":15020,"unitId":1,"pollIntervalMs":3000,"timeoutMs":2500}
 * MQTT:      {"brokerHost":"127.0.0.1","brokerPort":1883,"username":"","password":"",
 *             "clientId":"","subscribeTopics":["iot/device/+/data"],"qos":1}
 * </pre>
 */
@Data
@TableName("iot_gateway")
public class IotGateway {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    /** 接入协议: MODBUS_TCP | MODBUS_TCP_SERVER | MQTT */
    private String protocol;

    /** 数据库列 config(JSON 字符串) */
    @JsonIgnore
    @TableField("config")
    private String configJson;

    @JsonIgnore
    private String reverseCode;

    public static final String SERVER = "MODBUS_TCP_SERVER";

    public static boolean isModbus(String protocol) {
        return "MODBUS_TCP".equalsIgnoreCase(protocol) || SERVER.equalsIgnoreCase(protocol);
    }

    /** 运行状态: STOPPED / RUNNING / ERROR */
    private String status;

    /** 最近一次错误信息 */
    private String lastError;

    private Boolean enabled;

    private Long createdAt;

    private Long updatedAt;

    /** 非数据库字段,对外输出已解析的协议配置对象 */
    @TableField(exist = false)
    private JsonNode config;

    @TableField(exist = false)
    private java.util.Map<String, Object> connection;
}
