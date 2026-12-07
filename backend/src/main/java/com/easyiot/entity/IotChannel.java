package com.easyiot.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

/**
 * 通道(采集层):挂在网关下,绑定设备 SN(数据归属)+ 自定义点位。
 * points 列按网关协议存放 JSON 数组:
 * <pre>
 * MODBUS_TCP 点位: {"propertyKey":"temperature","functionCode":3,"registerAddress":0,
 *                   "registerLength":2,"modbusDataType":"FLOAT32","byteOrder":"ABCD",
 *                   "bitIndex":null,"scale":1.0}
 * MQTT 点位:      {"propertyKey":"temperature","path":"data.temperature","dataType":"NUMBER"}
 * </pre>
 */
@Data
@TableName("iot_channel")
public class IotChannel {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long gatewayId;

    private String name;

    /** 绑定设备 SN(采集/下发数据归属) */
    private String deviceSn;

    /** 数据库列 points(JSON 数组字符串) */
    @TableField("points")
    private String pointsJson;

    private Boolean enabled;

    private Long createdAt;

    private Long updatedAt;

    /** 非数据库字段,对外输出已解析的点位数组 */
    @TableField(exist = false)
    private JsonNode points;
}
