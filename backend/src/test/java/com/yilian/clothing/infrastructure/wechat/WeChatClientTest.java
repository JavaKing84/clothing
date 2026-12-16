package com.yilian.clothing.infrastructure.wechat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WeChatClientTest {

    @Test
    void sha1MatchesWeChatOfficialJsSdkVector() {
        // 微信公众平台 JS-SDK 文档官方校验向量
        String raw = "jsapi_ticket=sM4AOVdWfPE4DxkXGEs8VMCPGGVi4C3VM0P37wVUCFvkVAy_90u5h9nbSlYy3-Sl-HhTdfl2fzFy1AOcHKP7qg"
                + "&noncestr=Wm3WZYTPz0wzccnW&timestamp=1414587457&url=http://mp.weixin.qq.com?params=value";
        assertThat(WeChatClient.sha1(raw)).isEqualTo("0f9de62fce790f9a083d5c99e95740ceb90c27ed");
    }
}
