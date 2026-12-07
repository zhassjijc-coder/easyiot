package com.easyiot.video;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.easyiot.auth.UserContext;
import com.easyiot.common.*;
import com.easyiot.entity.VideoBinding;
import com.easyiot.mapper.DeviceMapper;
import com.easyiot.mapper.VideoBindingMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class VideoService {
    private final VideoClient client;
    private final VideoBindingMapper bindings;
    private final DeviceMapper devices;

    private void access(boolean admin) {
        client.requireEnabled();
        var user = UserContext.get();
        if (user == null) throw new BizException(401, "未登录");
        if (admin && !user.isAdmin()) throw BizException.forbidden("只有管理员可以管理视频关联和浏览平台通道");
    }
    public PageVO<VideoClient.Channel> channels(int page, int size, String keyword) {
        access(true);
        return client.channels(page, size, keyword);
    }
    public PageVO<VideoBinding> list(int page, int size, Long deviceId) {
        access(false);
        RequestValidation.page(page, size);
        var query = new LambdaQueryWrapper<VideoBinding>().eq(deviceId != null, VideoBinding::getDeviceId, deviceId)
                .orderByDesc(VideoBinding::getId);
        var result = bindings.selectPage(new Page<>(page, size), query);
        var ids = result.getRecords().stream().map(VideoBinding::getDeviceId).distinct().toList();
        var names = new java.util.HashMap<Long, String>();
        if (!ids.isEmpty()) devices.selectBatchIds(ids).forEach(d -> names.put(d.getId(), d.getName()));
        result.getRecords().forEach(b -> b.setDeviceName(names.get(b.getDeviceId())));
        return PageVO.of(result, b -> b);
    }
    public VideoBinding save(Long id, VideoBinding body) {
        access(true);
        VideoBinding binding = id == null ? new VideoBinding() : existing(id);
        if (body.getDeviceId() == null || devices.selectById(body.getDeviceId()) == null) throw BizException.notFound("设备");
        String channelId = VideoClient.validateChannelId(body.getChannelId());
        String name = RequestValidation.requiredText(body.getName(), "监控名称", 128);
        // Permit disabling/renaming an existing binding while the external video service is down.
        if (id == null || !channelId.equals(binding.getChannelId())) client.channel(channelId);
        binding.setDeviceId(body.getDeviceId());
        binding.setChannelId(channelId);
        binding.setName(name);
        binding.setEnabled(body.getEnabled() == null || body.getEnabled());
        try {
            if (id == null) { binding.setCreatedAt(System.currentTimeMillis()); bindings.insert(binding); }
            else bindings.updateById(binding);
        } catch (DuplicateKeyException e) { throw new BizException("该设备已关联此视频通道"); }
        return binding;
    }
    public void delete(Long id) { access(true); existing(id); bindings.deleteById(id); }
    public String answer(Long id, String sdp) {
        access(false);
        VideoBinding binding = existing(id);
        if (!Boolean.TRUE.equals(binding.getEnabled())) throw new BizException("该视频关联已禁用");
        if (devices.selectById(binding.getDeviceId()) == null) throw BizException.notFound("关联设备");
        return client.answer(binding.getChannelId(), sdp);
    }
    private VideoBinding existing(Long id) {
        var binding = bindings.selectById(id);
        if (binding == null) throw BizException.notFound("视频关联");
        return binding;
    }
}
