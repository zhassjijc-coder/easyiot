package com.easyiot.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

/** 云组态场景，画布及组件以完整 JSON 文档保存。 */
@Data
@TableName("iot_cloud_scene")
public class CloudScene {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String description;

    @JsonIgnore
    @TableField("document")
    private String documentJson;

    private Long ownerUserId;
    private Long createdAt;
    private Long updatedAt;

    @TableField(exist = false)
    private JsonNode document;
}
