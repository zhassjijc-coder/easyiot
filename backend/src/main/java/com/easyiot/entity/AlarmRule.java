package com.easyiot.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 告警规则
 */
@Data
@TableName("iot_alarm_rule")
public class AlarmRule {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    private Long productId;

    private String propertyKey;

    /** > < >= <= == != */
    private String operator;

    private Double threshold;

    /** INFO / WARN / CRITICAL */
    private String level;

    private Boolean enabled;

    private String description;

    private Long createdAt;
}
