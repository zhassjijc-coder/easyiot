package com.easyiot.service;

import com.easyiot.common.BizException;
import com.easyiot.entity.AlarmRecord;
import com.easyiot.mapper.AlarmRecordMapper;
import com.easyiot.websocket.RealtimePushService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AlarmRecordServiceTest {
    @BeforeAll static void initializeMapping() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), AlarmRecord.class);
    }
    private final AlarmRecordMapper records = mock(AlarmRecordMapper.class);
    private final RealtimePushService push = mock(RealtimePushService.class);
    private final AlarmRecordService service = new AlarmRecordService(records, push);

    private AlarmRecord active() {
        AlarmRecord record = new AlarmRecord(); record.setId(1L); record.setStatus("ACTIVE");
        when(records.selectById(1L)).thenReturn(record);
        when(records.update(isNull(), any())).thenReturn(1);
        return record;
    }

    private void beginTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach void cleanup() { TransactionSynchronizationManager.clear(); }

    @Test void handlingPublishesOnlyAfterSuccessfulCommit() {
        AlarmRecord record = active(); beginTransaction();
        assertThat(service.handle(1L).getStatus()).isEqualTo("HANDLED");
        verifyNoInteractions(push);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(push).pushAlarm(record);
        assertThat(record.getHandledAt()).isPositive();
    }

    @Test void rolledBackHandlingDoesNotPublishAHandledEvent() {
        active(); beginTransaction(); service.handle(1L);
        TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        verifyNoInteractions(push);
    }

    @Test void repeatedHandlingPreservesTimestampAndDoesNotSendDuplicateEvents() {
        AlarmRecord record = active(); service.handle(1L);
        long handledAt = record.getHandledAt();
        service.handle(1L);
        assertThat(record.getHandledAt()).isEqualTo(handledAt);
        verify(records, times(1)).update(isNull(), any());
        verify(push, times(1)).pushAlarm(record);
    }

    @Test void concurrentHandlingDoesNotOverwriteAnotherHandlersTimestamp() {
        AlarmRecord record = active(), handled = new AlarmRecord();
        handled.setId(1L); handled.setStatus("HANDLED"); handled.setHandledAt(1234L);
        when(records.selectById(1L)).thenReturn(record, handled);
        when(records.update(isNull(), any())).thenReturn(0);
        assertThat(service.handle(1L).getHandledAt()).isEqualTo(1234L);
        verifyNoInteractions(push);
    }

    @Test void failedDatabaseWriteAndMissingAlarmNeverPublish() {
        active(); when(records.update(isNull(), any())).thenThrow(new IllegalStateException("database unavailable"));
        assertThatThrownBy(() -> service.handle(1L)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.handle(2L)).isInstanceOf(BizException.class);
        verifyNoInteractions(push);
    }
}
