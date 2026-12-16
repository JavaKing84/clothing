package com.yilian.clothing.infrastructure.wechat;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 微信公众号配置（app.wechat）。
 *
 * <p>门店形态是「公众号菜单 → H5」：不上架应用市场、不用装 App。
 * 只需要一个<b>服务号</b>（网页授权需要认证服务号；测试号也可用于联调）。</p>
 *
 * @param appId     公众号 AppID
 * @param appSecret 公众号 AppSecret（只放在服务端 .env，绝不下发前端）
 * @param apiBase   微信 API 根地址，测试时可指向 mock
 */
@ConfigurationProperties(prefix = "app.wechat")
public record WeChatProperties(String appId, String appSecret, String apiBase) {

    public WeChatProperties {
        if (appId == null) appId = "";
        if (appSecret == null) appSecret = "";
        if (apiBase == null || apiBase.isBlank()) apiBase = "https://api.weixin.qq.com";
    }

    public boolean enabled() {
        return !appId.isBlank() && !appSecret.isBlank();
    }
}
