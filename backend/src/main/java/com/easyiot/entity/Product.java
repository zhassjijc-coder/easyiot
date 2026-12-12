package com.easyiot.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

/**
 * 产品(物模型模板)
 * DB 中 properties 为 JSON 字符串,对外输出为 JSON 数组(properties 字段)
 */
@Data
@TableName("iot_product")
public class Product {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    /** 产品唯一标识 */
    private String code;

    private String category;

    /** 接入协议: MQTT(默认) | MODBUS_TCP | MODBUS_TCP_SERVER */
    private String protocol;

    private String description;

    /** 数据库列 properties(JSON 字符串) */
    @TableField("properties")
    @JsonIgnore
    private String propertiesJson;

    private Long createdAt;

    /** 非数据库字段,对外输出已解析的物模型属性数组 */
    @TableField(exist = false)
    private JsonNode properties;
}
