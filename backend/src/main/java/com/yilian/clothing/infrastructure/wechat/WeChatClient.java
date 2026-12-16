package com.yilian.clothing.infrastructure.wechat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

/**
 * 微信公众号 API 客户端：网页授权换 openid、JS-SDK 签名。
 *
 * <p>access_token / jsapi_ticket 每天调用次数有限（2000 次），必须缓存。
 * 缓存放 Redis 而不是本地内存：后端多实例时各自刷新会把对方的 token 顶掉失效。</p>
 */
@Component
public class WeChatClient {

    private static final String KEY_TOKEN = "wx:access_token";
    private static final String KEY_TICKET = "wx:jsapi_ticket";

    private final WeChatProperties props;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final RestClient http;

    public WeChatClient(WeChatProperties props, StringRedisTemplate redis, ObjectMapper json) {
        this.props = props;
        this.redis = redis;
        this.json = json;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    public boolean enabled() {
        return props.enabled();
    }

    public String appId() {
        return props.appId();
    }

    /** 网页授权 code → openid（snsapi_base，静默授权，用户无感）。 */
    public String openidByCode(String code) {
        JsonNode node = get(props.apiBase() + "/sns/oauth2/access_token?appid=" + enc(props.appId())
                + "&secret=" + enc(props.appSecret()) + "&code=" + enc(code) + "&grant_type=authorization_code");
        String openid = node.path("openid").asText("");
        if (openid.isBlank()) {
            throw new WeChatException("微信授权失败：" + node.path("errmsg").asText("未返回 openid"));
        }
        return openid;
    }

    /** JS-SDK 签名（wx.config 用），用于在微信内调起摄像头扫码 wx.scanQRCode。 */
    public JsSdkConfig jsSdkConfig(String url) {
        String ticket = jsapiTicket();
        String nonce = java.util.UUID.randomUUID().toString().replace("-", "");
        long ts = System.currentTimeMillis() / 1000;
        String raw = "jsapi_ticket=" + ticket + "&noncestr=" + nonce + "&timestamp=" + ts + "&url=" + url;
        return new JsSdkConfig(props.appId(), ts, nonce, sha1(raw));
    }

    private String accessToken() {
        String cached = redis.opsForValue().get(KEY_TOKEN);
        if (cached != null) {
            return cached;
        }
        JsonNode node = get(props.apiBase() + "/cgi-bin/token?grant_type=client_credential&appid="
                + enc(props.appId()) + "&secret=" + enc(props.appSecret()));
        String token = node.path("access_token").asText("");
        if (token.isBlank()) {
            throw new WeChatException("获取 access_token 失败：" + node.path("errmsg").asText("未知错误"));
        }
        long ttl = Math.max(60, node.path("expires_in").asLong(7200) - 300);
        redis.opsForValue().set(KEY_TOKEN, token, Duration.ofSeconds(ttl));
        return token;
    }

    private String jsapiTicket() {
        String cached = redis.opsForValue().get(KEY_TICKET);
        if (cached != null) {
            return cached;
        }
        JsonNode node = get(props.apiBase() + "/cgi-bin/ticket/getticket?type=jsapi&access_token=" + enc(accessToken()));
        String ticket = node.path("ticket").asText("");
        if (ticket.isBlank()) {
            // token 可能被别处刷新失效：清缓存，下次重取
            redis.delete(KEY_TOKEN);
            throw new WeChatException("获取 jsapi_ticket 失败：" + node.path("errmsg").asText("未知错误"));
        }
        long ttl = Math.max(60, node.path("expires_in").asLong(7200) - 300);
        redis.opsForValue().set(KEY_TICKET, ticket, Duration.ofSeconds(ttl));
        return ticket;
    }

    private JsonNode get(String url) {
        try {
            String body = http.get().uri(url).retrieve().body(String.class);
            return json.readTree(body == null ? "{}" : body);
        } catch (WeChatException e) {
            throw e;
        } catch (Exception e) {
            throw new WeChatException("微信接口不可用：" + e.getMessage());
        }
    }

    static String sha1(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1")
                    .digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    public record JsSdkConfig(String appId, long timestamp, String nonceStr, String signature) {
    }

    public static class WeChatException extends RuntimeException {
        public WeChatException(String message) {
            super(message);
        }
    }
}
