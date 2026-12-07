package com.easyiot.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("iot_video_binding")
public class VideoBinding {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long deviceId;
    private String channelId;
    private String name;
    private Boolean enabled;
    private Long createdAt;
    @TableField(exist = false)
    private String deviceName;
}
