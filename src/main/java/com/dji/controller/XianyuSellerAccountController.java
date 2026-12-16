package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.xianyu.seller.SellerCookieUpdateRequest;
import com.dji.common.dto.xianyu.seller.XianyuSellerAccountUpsertRequest;
import com.dji.common.vo.XianyuSellerAccountVO;
import com.dji.service.XianyuSellerAccountService;
import com.dji.service.IntegrationSyncHealthService;
import com.dji.config.XianyuSellerProperties;
import com.dji.common.vo.IntegrationSyncHealthVO;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 闲鱼卖家账号管理（支持多个闲鱼账号/多店铺各自独立同步）。
 */
@Api(tags = "闲鱼卖家账号")
@RestController
@RequestMapping("/api/xianyu/seller/account")
@RequiredArgsConstructor
public class XianyuSellerAccountController {

    private final XianyuSellerAccountService accountService;
    private final IntegrationSyncHealthService syncHealthService;
    private final XianyuSellerProperties properties;

    @ApiOperation("查询所有闲鱼卖家账号")
    @GetMapping
    @RequiresPermission("xianyu:seller:list")
    public Result<List<XianyuSellerAccountVO>> list() {
        return Result.ok(accountService.list());
    }

    @ApiOperation("查询卖家订单定时同步健康状态")
    @GetMapping("/sync-health")
    @RequiresPermission("xianyu:seller:list")
    public Result<List<IntegrationSyncHealthVO>> syncHealth() {
        List<IntegrationSyncHealthService.AccountState> accounts = accountService.list().stream()
                .map(a -> new IntegrationSyncHealthService.AccountState(a.getId(), Boolean.TRUE.equals(a.getEnabled()), Boolean.TRUE.equals(a.getSyncEnabled())))
                .collect(Collectors.toList());
        return Result.ok(syncHealthService.list(IntegrationSyncHealthService.XIANYU_SELLER, 10, properties.isEnabled() && properties.isSyncEnabled(), accounts));
    }

    @ApiOperation("查询已过期卖家 Cookie 账号数量")
    @GetMapping("/alerts")
    @RequiresPermission("xianyu:seller:list")
    public Result<Map<String, Long>> alerts() {
        java.util.Map<String, Long> out = new java.util.LinkedHashMap<>();
        out.put("expiredCount", accountService.expiredAlertCount());
        return Result.ok(out);
    }

    @ApiOperation("新建闲鱼卖家账号")
    @PostMapping
    @RequiresPermission("xianyu:seller:cookie")
    public Result<XianyuSellerAccountVO> create(@RequestBody XianyuSellerAccountUpsertRequest request) {
        if (request == null || request.getPlatformMerchantId() == null) {
            return Result.fail("请选择运营商户");
        }
        try {
            return Result.ok(accountService.createWithMerchant(request.getPlatformMerchantId(), request.getEnabled(), request.getSyncEnabled(),
                    request.getAutoSyncRentalEnabled()));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("编辑闲鱼卖家账号（运营商户/启用/定时同步（租赁订单仅支持人工转入））")
    @PutMapping("/{id}")
    @RequiresPermission("xianyu:seller:cookie")
    public Result<XianyuSellerAccountVO> update(@PathVariable Long id,
                                                 @RequestBody XianyuSellerAccountUpsertRequest request) {
        try {
            if (request == null) return Result.fail("请求不能为空");
            return Result.ok(accountService.updateWithMerchant(id, request.getPlatformMerchantId(), request.getEnabled(),
                    request.getSyncEnabled(), request.getAutoSyncRentalEnabled()));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("查询卖家账号可绑定的运营商户")
    @GetMapping("/merchant-options")
    @RequiresPermission("xianyu:seller:cookie")
    public Result<List<com.dji.common.vo.SourceAccountMerchantOptionVO>> merchantOptions(
            @org.springframework.web.bind.annotation.RequestParam(required = false) Long accountId) {
        return Result.ok(accountService.sellerMerchantOptions(accountId));
    }

    @ApiOperation("更新账号 Cookie（写数据库，免重启；敏感信息不落日志）")
    @PostMapping("/{id}/cookie")
    @RequiresPermission("xianyu:seller:cookie")
    public Result<Void> updateCookie(@PathVariable Long id, @RequestBody SellerCookieUpdateRequest request) {
        String cookie = request != null ? request.getCookie() : null;
        if (!StringUtils.hasText(cookie)) {
            return Result.fail("cookie 不能为空");
        }
        try {
            accountService.updateCookie(id, cookie.trim());
            return Result.ok();
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("删除闲鱼卖家账号")
    @DeleteMapping("/{id}")
    @RequiresPermission("xianyu:seller:cookie")
    public Result<Void> delete(@PathVariable Long id) {
        try {
            accountService.delete(id);
            return Result.ok();
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("立即批量同步全部已启用账号（单个账号失败不影响其他账号）")
    @PostMapping("/sync-enabled")
    @RequiresPermission("xianyu:seller:sync")
    public Result<Map<String, Object>> syncEnabled() {
        return Result.ok(accountService.syncEnabledAccounts());
    }

    @ApiOperation("立即同步指定账号（只读闲鱼侧，幂等写本地快照表）")
    @PostMapping("/{id}/sync")
    @RequiresPermission("xianyu:seller:sync")
    public Result<Map<String, Object>> sync(@PathVariable Long id) {
        try {
            return Result.ok(accountService.sync(id));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("立即检测指定账号 Cookie（读取店铺名和头像，不拉取订单；非空头像会回写运营商户）")
    @PostMapping("/{id}/check-session")
    @RequiresPermission("xianyu:seller:sync")
    public Result<Map<String, Object>> checkSession(@PathVariable Long id) {
        return Result.ok(accountService.checkSession(id));
    }
}
