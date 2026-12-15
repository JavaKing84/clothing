package com.yilian.clothing.interfaces.controller;

import com.yilian.clothing.application.service.SyncAppService;
import com.yilian.clothing.domain.model.Permission;
import com.yilian.clothing.domain.model.ReconcileBatch;
import com.yilian.clothing.infrastructure.security.RequirePermission;
import com.yilian.clothing.interfaces.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 离线同步（Q23）：逐条裁决，整批留痕。 */
@Tag(name = "11 离线同步", description = "断网扫码后批量对账")
@RestController
@RequestMapping("/api/v1/sync")
public class SyncController {

    private final SyncAppService syncAppService;

    public SyncController(SyncAppService syncAppService) {
        this.syncAppService = syncAppService;
    }

    @Operation(summary = "离线批次对账",
            description = "返回每条记录的 ACCEPTED/DUPLICATED/CONFLICTED/REJECTED，绝不整批回滚")
    @PostMapping("/batch")
    @RequirePermission(Permission.SALE_CREATE)
    public Result<ReconcileBatch> batch(@Valid @RequestBody SyncRequest request) {
        // 旧版本只保存条码，不含原店员、实收和支付信息，禁止写入正式账本。
        throw com.yilian.clothing.common.BizException.of(com.yilian.clothing.common.ResultCode.CONFLICT,
                "旧版离线记录需人工核对，请升级并使用整单补传");
    }

    @Operation(summary = "批次结果回查")
    @GetMapping("/batches/{batchNo}")
    @RequirePermission(Permission.USER_MANAGE)
    public Result<ReconcileBatch> detail(@PathVariable String batchNo) {
        return Result.ok(syncAppService.batchDetail(batchNo));
    }

    @Operation(summary = "断网前预热：商品+库存快照")
    @GetMapping("/bootstrap")
    public Result<SyncAppService.Bootstrap> bootstrap(@RequestParam(defaultValue = "1") long warehouseId) {
        return Result.ok(syncAppService.bootstrap(warehouseId));
    }

    public record SyncRequest(@NotBlank String batchNo, @NotBlank String deviceId,
                              long warehouseId,
                              @NotEmpty List<SyncItem> items) {
        public SyncRequest {
            if (warehouseId <= 0) {
                warehouseId = 1L;
            }
        }
    }

    public record SyncItem(@NotBlank String clientToken, @Min(1) long deviceSeq,
                           @NotBlank String barcode, int scanType, @Min(1) int quantity) {
    }
}
