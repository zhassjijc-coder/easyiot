package com.easyiot.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.easyiot.common.BizException;
import com.easyiot.common.PageVO;
import com.easyiot.common.RequestValidation;
import com.easyiot.entity.AlarmRecord;
import com.easyiot.mapper.AlarmRecordMapper;
import com.easyiot.websocket.RealtimePushService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 告警记录服务
 */
@Service
@RequiredArgsConstructor
public class AlarmRecordService {

    private final AlarmRecordMapper alarmRecordMapper;
    private final RealtimePushService pushService;

    public PageVO<AlarmRecord> page(long page, long size, Long deviceId, String status) {
        RequestValidation.page(page, size);
        LambdaQueryWrapper<AlarmRecord> wrapper = new LambdaQueryWrapper<>();
        if (deviceId != null) {
            wrapper.eq(AlarmRecord::getDeviceId, deviceId);
        }
        if (StringUtils.hasText(status)) {
            wrapper.eq(AlarmRecord::getStatus, status);
        }
        wrapper.orderByDesc(AlarmRecord::getId);
        Page<AlarmRecord> result = alarmRecordMapper.selectPage(new Page<>(page, size), wrapper);
        return PageVO.of(result, r -> r);
    }

    /**
     * 处理告警: ACTIVE -> HANDLED
     */
    @Transactional
    public AlarmRecord handle(Long id) {
        AlarmRecord record = alarmRecordMapper.selectById(id);
        if (record == null) {
            throw BizException.notFound("告警记录");
        }
        if ("HANDLED".equals(record.getStatus())) return record;
        long handledAt = System.currentTimeMillis();
        int updated = alarmRecordMapper.update(null, new LambdaUpdateWrapper<AlarmRecord>()
                .eq(AlarmRecord::getId, id).eq(AlarmRecord::getStatus, "ACTIVE")
                .set(AlarmRecord::getStatus, "HANDLED").set(AlarmRecord::getHandledAt, handledAt));
        if (updated == 0) {
            AlarmRecord fresh = alarmRecordMapper.selectById(id);
            if (fresh != null && "HANDLED".equals(fresh.getStatus())) return fresh;
            throw new BizException("告警状态已变更，请刷新后重试");
        }
        record.setStatus("HANDLED");
        record.setHandledAt(handledAt);
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() { pushService.pushAlarm(record); }
            });
        } else {
            pushService.pushAlarm(record);
        }
        return record;
    }
}
