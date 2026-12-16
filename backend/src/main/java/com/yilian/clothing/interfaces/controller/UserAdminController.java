package com.yilian.clothing.interfaces.controller;

import com.yilian.clothing.application.service.UserAdminAppService;
import com.yilian.clothing.domain.model.Permission;
import com.yilian.clothing.infrastructure.security.RequirePermission;
import com.yilian.clothing.interfaces.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 员工管理（仅店主）。列表见 GET /api/v1/users。 */
@Tag(name = "02 元数据 · 员工管理", description = "店主新增店员、停用、重置密码")
@RestController
@RequestMapping("/api/v1/users")
@RequirePermission(Permission.USER_MANAGE)
public class UserAdminController {

    private final UserAdminAppService service;

    public UserAdminController(UserAdminAppService service) {
        this.service = service;
    }

    @Operation(summary = "新增员工")
    @PostMapping
    public Result<Map<String, Long>> create(@Valid @RequestBody CreateRequest request) {
        return Result.ok(service.create(request.phone(), request.password(), request.nickname(), request.role()));
    }

    @Operation(summary = "启用/停用员工（停用后其登录立即失效）")
    @PostMapping("/{id}/status")
    public Result<Void> status(@PathVariable long id, @RequestBody StatusRequest request) {
        service.setEnabled(id, request.enabled());
        return Result.ok();
    }

    @Operation(summary = "重置员工密码")
    @PostMapping("/{id}/password")
    public Result<Void> password(@PathVariable long id, @Valid @RequestBody PasswordRequest request) {
        service.resetPassword(id, request.password());
        return Result.ok();
    }

    public record CreateRequest(@NotBlank String phone, @NotBlank String password,
                                @NotBlank String nickname, @NotBlank String role) {
    }

    public record StatusRequest(boolean enabled) {
    }

    public record PasswordRequest(@NotBlank String password) {
    }
}
