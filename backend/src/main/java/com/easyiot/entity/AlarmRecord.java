package com.easyiot.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 告警记录
 */
@Data
@TableName("iot_alarm_record")
public class AlarmRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long ruleId;

    private String ruleName;

    private Long deviceId;

    private String deviceName;

    private String productName;

    private String propertyKey;

    private Double value;

    private String operator;

    private Double threshold;

    /** INFO / WARN / CRITICAL */
    private String level;

    /** ACTIVE / HANDLED */
    private String status;

    private Long createdAt;

    private Long handledAt;
}
