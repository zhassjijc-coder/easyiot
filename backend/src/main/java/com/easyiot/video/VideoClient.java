package com.easyiot.video;

import com.easyiot.common.BizException;
import com.easyiot.common.PageVO;
import com.easyiot.common.RequestValidation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Map;
import java.security.KeyFactory;
import java.security.spec.X509EncodedKeySpec;
import java.security.spec.MGF1ParameterSpec;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

/** GoWVP/Owl API adapter. Only whitelisted fields and SDP cross the browser boundary. */
@Component
public class VideoClient {
    public record Channel(String id, String name, String channelCode, String type, boolean online) { }
    private final VideoProperties properties;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private String token;
    private long refreshAt;

    public VideoClient(VideoProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
    }

    public void requireEnabled() {
        if (!properties.isEnabled()) throw new BizException(404, "视频模块未启用");
    }

    private URI base() {
        requireEnabled();
        try {
            URI uri = URI.create(properties.getBaseUrl());
            if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                    || !(uri.getPath().isEmpty() || uri.getPath().equals("/"))
                    || (properties.getApiSecret().isBlank()
                        ? properties.getUsername().isBlank() || properties.getPassword().isBlank()
                        : !properties.getApiSecret().matches("[A-Za-z0-9_]{1,32}"))) {
                throw new IllegalArgumentException();
            }
            return URI.create(uri.getScheme() + "://" + uri.getRawAuthority());
        } catch (IllegalArgumentException e) {
            throw new BizException(503, "视频配置不完整，请检查平台地址及 APISecret 或平台用户名密码");
        }
    }

    public PageVO<Channel> channels(int page, int size, String keyword) {
        RequestValidation.page(page, size);
        if (size > 100 || page > 100000) throw new BizException("视频分页 size 最大 100，page 最大 100000");
        RequestValidation.optionalText(keyword, "搜索词", 128);
        URI url = base().resolve("/channels?page=" + page + "&size=" + size + "&key=" + encode(keyword == null ? "" : keyword));
        JsonNode body = parse(request(url, null, true));
        if (!body.path("items").isArray() || !body.path("total").canConvertToLong() || body.path("total").asLong() < 0) {
            throw upstream("视频平台返回的通道列表格式不兼容");
        }
        var items = new ArrayList<Channel>();
        for (JsonNode item : body.path("items")) {
            String id = item.path("id").asText();
            if (id.isBlank() || id.length() > 128) throw upstream("视频平台返回了无效通道标识");
            items.add(new Channel(id, item.path("name").asText(id), item.path("channel_id").asText(),
                    item.path("type").asText(), item.path("is_online").asBoolean()));
        }
        return new PageVO<>(items, body.path("total").asLong(), page, size);
    }

    public Channel channel(String id) {
        validateChannelId(id);
        return channels(1, 100, id).getRecords().stream().filter(c -> c.id().equals(id)).findFirst()
                .orElseThrow(() -> new BizException(404, "视频通道不存在，请刷新通道列表"));
    }

    public static String validateChannelId(String id) {
        String value = RequestValidation.requiredText(id, "视频通道 ID", 128);
        if (value.equals(".") || value.equals("..") || value.chars().anyMatch(c -> c < 32 || c == 127))
            throw new BizException("视频通道 ID 无效");
        return value;
    }

    public String answer(String channelId, String offer) {
        validateChannelId(channelId);
        if (offer == null || offer.length() > 65536 || !offer.startsWith("v=0") || !offer.contains("m=video"))
            throw new BizException("无效的视频 SDP 请求");
        URI root = base();
        JsonNode play = parse(request(root.resolve("/channels/" + encode(channelId) + "/play"), "", true));
        String rtc = "";
        for (JsonNode item : play.path("items")) {
            if (!item.path("webrtc").asText().isBlank()) { rtc = item.path("webrtc").asText(); break; }
        }
        URI signaling = signalingUri(root, rtc);
        // The playback token is already in the URI; do not send the platform API secret to media endpoints.
        String response = request(signaling, offer, false);
        String sdp;
        if (response.startsWith("v=0")) sdp = response;
        else {
            JsonNode result = parse(response);
            if (!result.path("code").isInt() || result.path("code").asInt() != 0) throw upstream("视频协商失败，请检查流媒体服务与摄像头状态");
            sdp = result.path("sdp").asText();
        }
        if (sdp.length() > 65536 || !sdp.startsWith("v=0") || !sdp.contains("m=video")) throw upstream("视频平台返回了无效 SDP");
        return sdp;
    }

    static URI signalingUri(URI root, String value) {
        try {
            if (value.startsWith("webrtc://")) value = root.getScheme() + value.substring("webrtc".length());
            URI uri = URI.create(value);
            if (!root.getScheme().equals(uri.getScheme()) || !root.getRawAuthority().equals(uri.getRawAuthority())
                    || uri.getUserInfo() != null || uri.getFragment() != null
                    || !"/proxy/sms/index/api/webrtc".equals(uri.getRawPath()) || uri.getRawQuery() == null) throw new IllegalArgumentException();
            return uri;
        } catch (IllegalArgumentException e) {
            throw upstream("视频平台未提供受支持的同源 WebRTC 播放地址");
        }
    }

    private String request(URI uri, String body, boolean authenticated) {
        String credential = authenticated ? credential(null) : null;
        var result = send(uri, body, credential);
        if (authenticated && (result.statusCode() == 401 || result.statusCode() == 403) && properties.getApiSecret().isBlank()) {
            result = send(uri, body, credential(credential));
        }
        if (result.statusCode() == 401 || result.statusCode() == 403) throw upstream("视频平台认证失败，请检查服务端视频凭据");
        if (result.statusCode() < 200 || result.statusCode() >= 300) throw upstream("视频平台请求失败，请检查通道和流媒体服务");
        if (result.body().length > 2_097_152) throw upstream("视频平台响应过大");
        return new String(result.body(), StandardCharsets.UTF_8);
    }

    /** Stable Owl releases use RSA-OAEP login; recent builds additionally support APISecret. */
    private synchronized String credential(String rejected) {
        if (!properties.getApiSecret().isBlank()) return properties.getApiSecret();
        if (token != null && System.currentTimeMillis() < refreshAt && !token.equals(rejected)) return token;
        token = null;
        try {
            String pem = new String(Base64.getDecoder().decode(parse(request(base().resolve("/login/key"), null, false)).path("key").asText()), StandardCharsets.UTF_8);
            byte[] der = Base64.getDecoder().decode(pem.replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", "").replaceAll("\\s", ""));
            var key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
            var cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
            byte[] credentials = json.writeValueAsBytes(Map.of("username", properties.getUsername(), "password", properties.getPassword()));
            String encrypted = Base64.getEncoder().encodeToString(cipher.doFinal(credentials));
            String value = parse(request(base().resolve("/login"), json.writeValueAsString(Map.of("data", encrypted)), false)).path("token").asText();
            if (value.isBlank() || value.length() > 8192 || value.contains("\r") || value.contains("\n")) throw new IllegalArgumentException();
            token = value; refreshAt = System.currentTimeMillis() + Duration.ofHours(12).toMillis();
            return token;
        } catch (BizException e) { throw e; }
        catch (Exception e) { throw upstream("视频平台登录失败，请检查用户名、密码及平台版本"); }
    }

    private HttpResponse<byte[]> send(URI uri, String body, String credential) {
        boolean login = uri.getPath().equals("/login") || uri.getPath().equals("/login/key");
        var builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(login ? 5 : 20));
        if (credential != null) builder.header("Authorization", "Bearer " + credential)
                .header("X-Forwarded-Prefix", base().toString());
        if (body == null) builder.GET();
        else builder.header("Content-Type", credential != null || login ? "application/json" : "application/sdp")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        try {
            return http.send(builder.build(), info -> new LimitedBody());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw upstream("视频请求已中断");
        } catch (IOException e) {
            // Upstream exceptions can contain URLs/tokens. Never return or log their raw contents.
            throw upstream("视频服务不可达或响应超时，请检查地址、网络及服务状态");
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        private final java.util.concurrent.CompletableFuture<byte[]> result = new java.util.concurrent.CompletableFuture<>();
        private java.util.concurrent.Flow.Subscription subscription;
        public java.util.concurrent.CompletionStage<byte[]> getBody() { return result; }
        public void onSubscribe(java.util.concurrent.Flow.Subscription value) { subscription = value; value.request(1); }
        public void onNext(java.util.List<java.nio.ByteBuffer> buffers) {
            for (var buffer : buffers) {
                if (bytes.size() + buffer.remaining() > 2_097_152) { subscription.cancel(); result.completeExceptionally(new IOException("response too large")); return; }
                byte[] chunk = new byte[buffer.remaining()]; buffer.get(chunk); bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        public void onError(Throwable error) { result.completeExceptionally(error); }
        public void onComplete() { result.complete(bytes.toByteArray()); }
    }

    private JsonNode parse(String body) {
        try {
            JsonNode value = json.readTree(body);
            if (value == null || !value.isObject()) throw upstream("视频平台响应不是有效 JSON 对象");
            return value;
        }
        catch (IOException e) { throw upstream("视频平台响应不是有效 JSON"); }
    }
    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20"); }
    private static BizException upstream(String message) { return new BizException(502, message); }
}
