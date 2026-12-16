package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.xianguanjia.XianguanjiaAccountUpsertRequest;
import com.dji.common.dto.xianguanjia.XianguanjiaCredentialUpdateRequest;
import com.dji.common.vo.XianguanjiaAccountVO;
import com.dji.service.XianguanjiaAccountService;
import com.dji.service.XianguanjiaOrderSyncService;
import com.dji.service.IntegrationSyncHealthService;
import com.dji.config.XianguanjiaProperties;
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
 * 闲管家店铺账号管理（闲鱼开放平台正规接入方案，与 /api/xianyu/seller（Cookie 备用方案）并列）。
 */
@Api(tags = "闲管家店铺账号")
@RestController
@RequestMapping("/api/xianguanjia/account")
@RequiredArgsConstructor
public class XianguanjiaAccountController {

    private final XianguanjiaAccountService accountService;
    private final XianguanjiaOrderSyncService orderSyncService;
    private final IntegrationSyncHealthService syncHealthService;
    private final XianguanjiaProperties properties;

    @ApiOperation("查询所有闲管家店铺")
    @GetMapping
    @RequiresPermission("xianguanjia:account:list")
    public Result<List<XianguanjiaAccountVO>> list() {
        return Result.ok(accountService.list());
    }

    @ApiOperation("查询闲管家定时同步健康状态")
    @GetMapping("/sync-health")
    @RequiresPermission("xianguanjia:account:list")
    public Result<List<IntegrationSyncHealthVO>> syncHealth() {
        List<IntegrationSyncHealthService.AccountState> accounts = accountService.list().stream()
                .map(a -> new IntegrationSyncHealthService.AccountState(a.getId(), Boolean.TRUE.equals(a.getEnabled()), Boolean.TRUE.equals(a.getSyncEnabled())))
                .collect(Collectors.toList());
        return Result.ok(syncHealthService.list(IntegrationSyncHealthService.XIANGUANJIA, 10, properties.isEnabled() && properties.isSyncEnabled(), accounts));
    }

    @ApiOperation("新建闲管家店铺")
    @PostMapping
    @RequiresPermission("xianguanjia:account:manage")
    public Result<XianguanjiaAccountVO> create(@RequestBody XianguanjiaAccountUpsertRequest request) {
        if (request == null || request.getPlatformMerchantId() == null) {
            return Result.fail("请选择运营商户");
        }
        try {
            return Result.ok(accountService.createWithMerchant(request.getPlatformMerchantId(), request.getMerchantId(), request.getEnabled(),
                    request.getSyncEnabled(), request.getAutoSyncRentalEnabled()));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("编辑闲管家店铺（运营商户/商家ID/启用/定时同步；ERP 转单另行人工确认）")
    @PutMapping("/{id}")
    @RequiresPermission("xianguanjia:account:manage")
    public Result<XianguanjiaAccountVO> update(@PathVariable Long id,
        @RequestBody XianguanjiaAccountUpsertRequest request) {
        try {
            if (request == null) return Result.fail("请求不能为空");
            return Result.ok(accountService.updateWithMerchant(id, request.getPlatformMerchantId(), request.getMerchantId(),
                    request.getEnabled(), request.getSyncEnabled(), request.getAutoSyncRentalEnabled()));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("查询闲管家店铺可绑定的运营商户")
    @GetMapping("/merchant-options")
    @RequiresPermission("xianguanjia:account:manage")
    public Result<List<com.dji.common.vo.SourceAccountMerchantOptionVO>> merchantOptions(
            @org.springframework.web.bind.annotation.RequestParam(required = false) Long accountId) {
        return Result.ok(accountService.merchantOptions(accountId));
    }

    @ApiOperation("更新店铺 AppKey/AppSecret（加密落库，敏感信息不落日志、不回显明文）")
    @PostMapping("/{id}/credential")
    @RequiresPermission("xianguanjia:account:manage")
    public Result<Void> updateCredential(@PathVariable Long id, @RequestBody XianguanjiaCredentialUpdateRequest request) {
        try {
            accountService.updateCredential(id, request != null ? request.getAppKey() : null,
                    request != null ? request.getAppSecret() : null);
            return Result.ok();
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("删除闲管家店铺")
    @DeleteMapping("/{id}")
    @RequiresPermission("xianguanjia:account:manage")
    public Result<Void> delete(@PathVariable Long id) {
        try {
            accountService.delete(id);
            return Result.ok();
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("立即批量同步全部未停用店铺（单店铺失败不影响其他店铺）")
    @PostMapping("/sync-enabled")
    @RequiresPermission("xianguanjia:account:sync")
    public Result<Map<String, Object>> syncEnabled() {
        return Result.ok(orderSyncService.syncAllEnabledAccounts());
    }

    @ApiOperation("立即同步指定店铺（拉取订单快照；只拉取订单快照，不自动转 ERP 租赁订单）")
    @PostMapping("/{id}/sync")
    @RequiresPermission("xianguanjia:account:sync")
    public Result<Map<String, Object>> sync(@PathVariable Long id) {
        try {
            return Result.ok(orderSyncService.syncAccountById(id));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }
}
