package com.yilian.clothing.interfaces.controller;

import com.yilian.clothing.application.service.AuthAppService;
import com.yilian.clothing.application.service.WeChatAuthAppService;
import com.yilian.clothing.infrastructure.wechat.WeChatClient;
import com.yilian.clothing.interfaces.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 微信公众号：网页授权登录、绑定员工账号、JS-SDK 扫码签名（Q65）。 */
@Tag(name = "01 认证 · 微信公众号", description = "公众号菜单打开 H5，openid 绑定员工后免密登录")
@RestController
@RequestMapping("/api/v1")
public class WeChatController {

    private final WeChatAuthAppService service;

    public WeChatController(WeChatAuthAppService service) {
        this.service = service;
    }

    @Operation(summary = "公众号配置（匿名可访问；只返回 appId）")
    @GetMapping("/auth/wechat/config")
    public Result<Map<String, Object>> config() {
        return Result.ok(service.config());
    }

    @Operation(summary = "网页授权 code 登录：已绑定直接返回 token，未绑定返回 bindTicket")
    @PostMapping("/auth/wechat/login")
    public Result<WeChatAuthAppService.WeChatLogin> login(@Valid @RequestBody CodeRequest request) {
        return Result.ok(service.login(request.code()));
    }

    @Operation(summary = "用手机号+密码把当前微信绑定到员工账号")
    @PostMapping("/auth/wechat/bind")
    public Result<AuthAppService.LoginResult> bind(@Valid @RequestBody BindRequest request) {
        return Result.ok(service.bind(request.bindTicket(), request.phone(), request.password()));
    }

    @Operation(summary = "解绑当前账号的微信")
    @PostMapping("/wechat/unbind")
    public Result<Void> unbind() {
        service.unbind();
        return Result.ok();
    }

    @Operation(summary = "JS-SDK 签名：微信内调起摄像头扫条码（wx.scanQRCode）")
    @GetMapping("/wechat/jssdk")
    public Result<WeChatClient.JsSdkConfig> jsSdk(@RequestParam String url) {
        return Result.ok(service.jsSdk(url));
    }

    public record CodeRequest(@NotBlank @Size(max = 128) String code) {
    }

    public record BindRequest(@NotBlank String bindTicket, @NotBlank String phone, @NotBlank String password) {
    }
}
