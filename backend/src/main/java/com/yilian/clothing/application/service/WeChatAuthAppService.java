package com.yilian.clothing.application.service;

import com.yilian.clothing.common.BizException;
import com.yilian.clothing.common.ResultCode;
import com.yilian.clothing.domain.model.Operator;
import com.yilian.clothing.domain.model.UserAccount;
import com.yilian.clothing.domain.repository.SupportRepository;
import com.yilian.clothing.infrastructure.cache.RateLimiter;
import com.yilian.clothing.infrastructure.security.AuthContext;
import com.yilian.clothing.infrastructure.wechat.WeChatClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 微信公众号登录（Q65 公众号形态 + Q67 手机号密码）。
 *
 * <p>流程：
 * <ol>
 *   <li>店员在公众号菜单打开 H5 → 前端跳微信静默授权拿 code；</li>
 *   <li>{@link #login(String)} 用 code 换 openid：已绑定 → 直接签发 JWT；未绑定 → 返回一次性 bindTicket；</li>
 *   <li>店员输入手机号+密码，{@link #bind} 校验密码通过后把 openid 写到账号上，以后免密。</li>
 * </ol>
 * openid 只在服务端 Redis 里短暂停留（10 分钟），前端永远拿不到 openid 本身，
 * 防止有人伪造 openid 冒充别人登录。</p>
 */
@Service
public class WeChatAuthAppService {

    private static final String BIND_KEY = "wx:bind:";

    private final WeChatClient weChatClient;
    private final SupportRepository supportRepository;
    private final AuthAppService authAppService;
    private final StringRedisTemplate redis;
    private final RateLimiter rateLimiter;

    public WeChatAuthAppService(WeChatClient weChatClient, SupportRepository supportRepository,
                                AuthAppService authAppService, StringRedisTemplate redis,
                                RateLimiter rateLimiter) {
        this.weChatClient = weChatClient;
        this.supportRepository = supportRepository;
        this.authAppService = authAppService;
        this.redis = redis;
        this.rateLimiter = rateLimiter;
    }

    public Map<String, Object> config() {
        return Map.of("enabled", weChatClient.enabled(), "appId", weChatClient.enabled() ? weChatClient.appId() : "");
    }

    public WeChatLogin login(String code) {
        requireEnabled();
        String openid = call(() -> weChatClient.openidByCode(code));
        Optional<UserAccount> user = supportRepository.findUserByOpenid(openid);
        if (user.isPresent()) {
            return new WeChatLogin(true, authAppService.issue(user.get()), null);
        }
        String ticket = UUID.randomUUID().toString().replace("-", "");
        redis.opsForValue().set(BIND_KEY + ticket, openid, Duration.ofMinutes(10));
        return new WeChatLogin(false, null, ticket);
    }

    public AuthAppService.LoginResult bind(String ticket, String phone, String password) {
        requireEnabled();
        if (!rateLimiter.allow("wx:bind:" + phone, 10, 0.2)) {
            throw BizException.of(ResultCode.RATE_LIMITED);
        }
        String openid = redis.opsForValue().get(BIND_KEY + ticket);
        if (openid == null) {
            throw BizException.of(ResultCode.PARAM_ERROR, "微信授权已过期，请从公众号菜单重新进入");
        }
        // 先校验密码（含限流/锁定），通过后才消费 ticket
        AuthAppService.LoginResult result = authAppService.login(phone, password);
        redis.delete(BIND_KEY + ticket);
        supportRepository.bindOpenid(result.user().id(), openid);
        return result;
    }

    public void unbind() {
        Operator op = AuthContext.current();
        if (op == null) {
            throw BizException.of(ResultCode.UNAUTHORIZED);
        }
        supportRepository.unbindOpenid(op.id());
    }

    public WeChatClient.JsSdkConfig jsSdk(String url) {
        requireEnabled();
        if (url == null || !url.startsWith("http") || url.length() > 1024) {
            throw BizException.of(ResultCode.PARAM_ERROR, "url 不合法");
        }
        // 签名用的 url 不含 # 及其后部分（微信规定）
        int hash = url.indexOf('#');
        String clean = hash >= 0 ? url.substring(0, hash) : url;
        return call(() -> weChatClient.jsSdkConfig(clean));
    }

    private void requireEnabled() {
        if (!weChatClient.enabled()) {
            throw BizException.of(ResultCode.PARAM_ERROR, "未配置公众号：请在 .env 填写 WX_APP_ID 与 WX_APP_SECRET");
        }
    }

    private static <T> T call(java.util.function.Supplier<T> supplier) {
        try {
            return supplier.get();
        } catch (WeChatClient.WeChatException e) {
            throw BizException.of(ResultCode.PARAM_ERROR, e.getMessage());
        }
    }

    /**
     * @param bound      是否已绑定员工账号
     * @param session    已绑定时的登录结果
     * @param bindTicket 未绑定时的一次性绑定票据（10 分钟）
     */
    public record WeChatLogin(boolean bound, AuthAppService.LoginResult session, String bindTicket) {
    }
}
