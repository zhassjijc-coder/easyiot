package com.easyiot.state;

import java.util.Map;

/**
 * 设备实时状态存储抽象。
 * 第一版为内存实现;后续可切换 Redis 实现(配置 iot.state-store)。
 */
public interface StateStore {

    /**
     * 更新设备最新属性值(整批覆盖式合并)
     */
    void updateValues(long deviceId, Map<String, Object> values);

    /**
     * 获取设备全部最新属性值
     */
    Map<String, Object> getValues(long deviceId);

    /**
     * 清除设备状态(设备删除时)
     */
    void evict(long deviceId);
}
