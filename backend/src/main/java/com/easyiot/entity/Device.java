package com.easyiot.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 设备
 */
@Data
@TableName("iot_device")
public class Device {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    /** 设备唯一序列号,即 MQTT 的 username/clientId */
    private String sn;

    private Long productId;

    /** OFFLINE / ONLINE / DISABLED */
    private String status;

    private Boolean enabled;

    private String description;

    private Long lastOnlineTime;

    /** Modbus TCP 从站 IP(protocol=MODBUS_TCP 时必填) */
    private String modbusHost;

    /** Modbus TCP 从站端口,默认 502 */
    private Integer modbusPort;

    /** Modbus 从站地址(unit id),默认 1 */
    private Integer unitId;

    /** Modbus 轮询周期(毫秒),默认 3000 */
    private Integer pollIntervalMs;

    private Long createdAt;

    /** 非数据库字段,详情接口附带产品信息 */
    @TableField(exist = false)
    private Product product;

    /** 非数据库字段,按通道 deviceSn 反查所属网关名(未接入网关为 null) */
    @TableField(exist = false)
    private String gatewayName;
}
