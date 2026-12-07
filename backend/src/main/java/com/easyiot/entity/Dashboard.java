package com.easyiot.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

/**
 * 看板
 */
@Data
@TableName("iot_dashboard")
public class Dashboard {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    private String description;

    /** 数据库列 widgets(JSON 字符串) */
    @TableField("widgets")
    @JsonIgnore
    private String widgetsJson;

    private Long ownerUserId;

    private Long createdAt;

    private Long updatedAt;

    /** 非数据库字段,对外输出已解析的 widgets 数组 */
    @TableField(exist = false)
    private JsonNode widgets;
}
