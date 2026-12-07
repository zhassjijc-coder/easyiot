package com.easyiot.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 遥测历史记录(时序数据)
 */
@Data
@TableName("iot_telemetry")
public class Telemetry {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long deviceId;

    private String propertyKey;

    /** 数值型属性值 */
    private Double value;

    /** 非数值型属性原值 */
    private String valueStr;

    /** 毫秒时间戳 */
    private Long ts;
}
