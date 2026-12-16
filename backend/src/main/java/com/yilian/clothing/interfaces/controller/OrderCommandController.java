package com.yilian.clothing.interfaces.controller;

import com.yilian.clothing.application.service.OrderCommandAppService;
import com.yilian.clothing.domain.model.Permission;
import com.yilian.clothing.infrastructure.security.RequirePermission;
import com.yilian.clothing.interfaces.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/order-commands")
public class OrderCommandController {
    private final OrderCommandAppService orders;

    public OrderCommandController(OrderCommandAppService orders) {
        this.orders = orders;
    }

    @PostMapping("/inbound")
    @RequirePermission(Permission.INBOUND_CREATE)
    public Result<OrderCommandAppService.Confirmed> receive(@Valid @RequestBody Receive request) {
        return Result.ok(orders.receive(new OrderCommandAppService.Receive(request.requestId().toString(),
                request.warehouseId(), request.supplierId(), request.remark(), lines(request.lines()))));
    }

    @PostMapping("/sale")
    @RequirePermission(Permission.SALE_CREATE)
    public Result<OrderCommandAppService.Confirmed> sell(@Valid @RequestBody Sell request) {
        return Result.ok(orders.sell(new OrderCommandAppService.Sell(request.requestId().toString(),
                request.warehouseId(), request.receivedAmount(), request.payType(),
                request.customerName(), request.customerPhone(), request.remark(), lines(request.lines()),
                Boolean.TRUE.equals(request.force()), request.forceReason())));
    }

    private static List<OrderCommandAppService.Line> lines(List<Line> lines) {
        return lines.stream().map(l -> new OrderCommandAppService.Line(
                l.barcode(), l.skuId(), l.qty(), l.purchasePrice())).toList();
    }

    public record Receive(@NotNull UUID requestId, @Positive long warehouseId, @Positive long supplierId,
                          @Size(max = 255) String remark,
                          @NotEmpty @Size(max = 200) List<@NotNull @Valid Line> lines) {}

    public record Sell(@NotNull UUID requestId, @Positive long warehouseId,
                       @NotNull @DecimalMin("0.00") @Digits(integer = 7, fraction = 2) BigDecimal receivedAmount,
                       @NotBlank @Pattern(regexp = "CASH|WECHAT|ALIPAY|CARD") String payType,
                       @Size(max = 32) String customerName, @Size(max = 20) String customerPhone,
                       @Size(max = 255) String remark,
                       @NotEmpty @Size(max = 200) List<@NotNull @Valid Line> lines,
                       Boolean force, @Size(max = 160) String forceReason) {}

    public record Line(@Size(max = 64) String barcode, @Positive Long skuId, @Min(1) @Max(2000) int qty,
                       @DecimalMin("0.00") @Digits(integer = 6, fraction = 2) BigDecimal purchasePrice) {
        @AssertTrue(message = "请选择一个 SKU 或输入条码")
        public boolean isIdentifierValid() {
            return skuId == null ? barcode != null && !barcode.isBlank() : barcode == null;
        }
    }
}
