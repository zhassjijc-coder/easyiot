package com.easyiot.video;

import com.easyiot.auth.*;
import com.easyiot.common.BizException;
import com.easyiot.entity.*;
import com.easyiot.mapper.*;
import org.junit.jupiter.api.*;
import org.springframework.dao.DuplicateKeyException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class VideoServiceTest {
    private final VideoClient client = mock(VideoClient.class);
    private final VideoBindingMapper bindings = mock(VideoBindingMapper.class);
    private final DeviceMapper devices = mock(DeviceMapper.class);
    private final VideoService service = new VideoService(client, bindings, devices);
    @BeforeEach void setup() { UserContext.set(new LoginUser(1L, "admin", "ADMIN")); }
    @AfterEach void teardown() { UserContext.clear(); }
    private VideoBinding body() { var b = new VideoBinding(); b.setDeviceId(1L); b.setChannelId("rtsp_camera"); b.setName("入口"); b.setEnabled(true); return b; }
    @Test void normalUserCannotEnumerateOrModifyUpstreamBindings() {
        UserContext.set(new LoginUser(2L, "user", "USER"));
        assertThatThrownBy(() -> service.channels(1, 12, "")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.save(null, body())).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.delete(1L)).isInstanceOf(BizException.class);
        verifyNoInteractions(bindings, devices); verify(client, never()).channels(anyInt(), anyInt(), any());
    }
    @Test void missingDeviceIsRejectedBeforeUpstream() {
        assertThatThrownBy(() -> service.save(null, body())).hasMessageContaining("设备");
        verify(client, never()).channel(anyString()); verifyNoInteractions(bindings);
    }
    @Test void creationChecksChannelAndDoesNotAcceptClientId() {
        var b = body(); b.setId(999L); b.setCreatedAt(0L);
        when(devices.selectById(1L)).thenReturn(new Device());
        var saved = service.save(null, b);
        verify(client).channel("rtsp_camera"); verify(bindings).insert(saved);
        assertThat(saved.getId()).isNull(); assertThat(saved.getCreatedAt()).isPositive();
    }
    @Test void existingBindingCanBeDisabledWhileUpstreamIsOffline() {
        var existing = body(); existing.setId(8L);
        when(bindings.selectById(8L)).thenReturn(existing); when(devices.selectById(1L)).thenReturn(new Device());
        var changed = body(); changed.setEnabled(false);
        assertThat(service.save(8L, changed).getEnabled()).isFalse();
        verify(client, never()).channel(anyString());
    }
    @Test void disabledOrMissingDeviceCannotBePlayed() {
        var b = body(); b.setEnabled(false); when(bindings.selectById(8L)).thenReturn(b);
        assertThatThrownBy(() -> service.answer(8L, "sdp")).hasMessageContaining("已禁用");
        b.setEnabled(true);
        assertThatThrownBy(() -> service.answer(8L, "sdp")).hasMessageContaining("设备");
        verify(client, never()).answer(any(), any());
    }
    @Test void authenticatedViewerCanWatchEnabledBinding() {
        UserContext.set(new LoginUser(2L, "user", "USER"));
        when(bindings.selectById(8L)).thenReturn(body()); when(devices.selectById(1L)).thenReturn(new Device());
        when(client.answer("rtsp_camera", "sdp")).thenReturn("answer");
        assertThat(service.answer(8L, "sdp")).isEqualTo("answer");
    }
    @Test void duplicatesHaveClearError() {
        when(devices.selectById(1L)).thenReturn(new Device()); doThrow(new DuplicateKeyException("internal")).when(bindings).insert(any(VideoBinding.class));
        assertThatThrownBy(() -> service.save(null, body())).hasMessageContaining("已关联").hasMessageNotContaining("internal");
    }
}
