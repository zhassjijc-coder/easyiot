package com.easyiot.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.easyiot.entity.Device;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface DeviceMapper extends BaseMapper<Device> {
    @Select("SELECT * FROM iot_device WHERE id=#{id} FOR UPDATE")
    Device selectForUpdate(@Param("id") long id);
}
