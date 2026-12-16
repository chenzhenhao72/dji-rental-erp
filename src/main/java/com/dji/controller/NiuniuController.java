package com.dji.controller;

import com.dji.common.PageVO;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.niuniu.NiuniuOrderLinkDTO;
import com.dji.common.dto.niuniu.NiuniuAccountConfigDTO;
import com.dji.common.dto.niuniu.NiuniuOrderQueryDTO;
import com.dji.common.dto.niuniu.NiuniuQrCodeCreateDTO;
import com.dji.common.dto.niuniu.NiuniuQrCodeResolveDTO;
import com.dji.entity.NiuniuQrCodeRequest;
import com.dji.common.vo.NiuniuModuleStatusVO;
import com.dji.common.vo.NiuniuDashboardOverviewVO;
import com.dji.common.vo.NiuniuDashboardSnapshotVO;
import com.dji.common.vo.NiuniuAccountConfigVO;
import com.dji.common.vo.NiuniuMerchantOptionVO;
import com.dji.common.vo.NiuniuQrCodeVO;
import com.dji.common.vo.NiuniuSyncResultVO;
import com.dji.common.vo.NiuniuRentalOrderCandidateVO;
import com.dji.entity.NiuniuOrderSnapshot;
import com.dji.service.NiuniuOrderService;
import com.dji.service.NiuniuAccountConfigService;
import com.dji.service.NiuniuApiClient;
import com.dji.service.IntegrationSyncHealthService;
import com.dji.config.NiuniuProperties;
import com.dji.entity.NiuniuAccountConfig;
import com.dji.common.vo.IntegrationSyncHealthVO;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.stream.Collectors;

@Api(tags = "牛牛免押")
@RestController
@RequestMapping("/api/niuniu")
@RequiredArgsConstructor
public class NiuniuController {

    private final NiuniuOrderService orderService;
    private final NiuniuAccountConfigService accountConfigService;
    private final NiuniuApiClient apiClient;
    private final IntegrationSyncHealthService syncHealthService;
    private final NiuniuProperties niuniuProperties;

    @ApiOperation("查询牛牛账号配置")
    @GetMapping("/config")
    @RequiresPermission("niuniu:list")
    public Result<NiuniuAccountConfigVO> config() {
        return Result.ok(accountConfigService.getConfig());
    }

    @ApiOperation("测试牛牛账号连接")
    @PostMapping("/config/test")
    @RequiresPermission("niuniu:update")
    public Result<Void> testConfig(@Validated @RequestBody NiuniuAccountConfigDTO dto) {
        apiClient.testCredentials(accountConfigService.credentialsForTest(dto));
        return Result.ok();
    }

    @ApiOperation("保存牛牛账号配置")
    @PutMapping("/config")
    @RequiresPermission("niuniu:update")
    public Result<NiuniuAccountConfigVO> saveConfig(@Validated @RequestBody NiuniuAccountConfigDTO dto) {
        NiuniuAccountConfigVO result = accountConfigService.save(dto);
        apiClient.credentialsChanged();
        return Result.ok(result);
    }

    @ApiOperation("牛牛账号台账")
    @GetMapping("/accounts")
    @RequiresPermission("niuniu:list")
    public Result<List<NiuniuAccountConfigVO>> accounts() { return Result.ok(accountConfigService.list()); }

    @ApiOperation("查询牛牛定时同步健康状态")
    @GetMapping("/accounts/sync-health")
    @RequiresPermission("niuniu:list")
    public Result<List<IntegrationSyncHealthVO>> syncHealth() {
        List<IntegrationSyncHealthService.AccountState> accounts = accountConfigService.enabledAccounts().stream()
                .map(a -> new IntegrationSyncHealthService.AccountState(a.getId(), !Boolean.FALSE.equals(a.getEnabled()), true))
                .collect(Collectors.toList());
        return Result.ok(syncHealthService.list(IntegrationSyncHealthService.NIUNIU, 5, niuniuProperties.isSyncEnabled(), accounts));
    }

    @ApiOperation("牛牛账号可绑定免押商户")
    @GetMapping("/accounts/merchant-options")
    @RequiresPermission("niuniu:update")
    public Result<List<NiuniuMerchantOptionVO>> merchantOptions(@RequestParam(required = false) Long editingAccountId) {
        return Result.ok(accountConfigService.merchantOptions(editingAccountId));
    }

    @ApiOperation("新增牛牛账号")
    @PostMapping("/accounts")
    @RequiresPermission("niuniu:update")
    public Result<NiuniuAccountConfigVO> createAccount(@Validated @RequestBody NiuniuAccountConfigDTO dto) {
        NiuniuAccountConfigVO result = accountConfigService.create(dto); apiClient.credentialsChanged(result.getId()); return Result.ok(result);
    }

    @ApiOperation("编辑牛牛账号")
    @PutMapping("/accounts/{id}")
    @RequiresPermission("niuniu:update")
    public Result<NiuniuAccountConfigVO> updateAccount(@PathVariable Long id, @Validated @RequestBody NiuniuAccountConfigDTO dto) {
        NiuniuAccountConfigVO result = accountConfigService.update(id, dto); apiClient.credentialsChanged(id); return Result.ok(result);
    }

    @ApiOperation("测试牛牛账号")
    @PostMapping("/accounts/test")
    @RequiresPermission("niuniu:update")
    public Result<Void> testAccount(@Validated @RequestBody NiuniuAccountConfigDTO dto) { apiClient.testCredentials(accountConfigService.credentialsForTest(dto)); return Result.ok(); }

    @ApiOperation("启停牛牛账号")
    @PutMapping("/accounts/{id}/enabled")
    @RequiresPermission("niuniu:update")
    public Result<Void> setAccountEnabled(@PathVariable Long id, @RequestParam boolean enabled) { accountConfigService.setEnabled(id, enabled); apiClient.credentialsChanged(id); return Result.ok(); }

    @ApiOperation("设置默认牛牛账号")
    @PutMapping("/accounts/{id}/default")
    @RequiresPermission("niuniu:update")
    public Result<Void> setDefaultAccount(@PathVariable Long id) { accountConfigService.setDefault(id); return Result.ok(); }

    @ApiOperation("删除牛牛账号")
    @DeleteMapping("/accounts/{id}")
    @RequiresPermission("niuniu:update")
    public Result<Void> deleteAccount(@PathVariable Long id) { accountConfigService.delete(id); apiClient.credentialsChanged(id); return Result.ok(); }

    /** 配错账号或密码失效时的退路：清掉数据库配置，回到未配置状态重新填 */
    @ApiOperation("清除牛牛账号配置")
    @DeleteMapping("/config")
    @RequiresPermission("niuniu:update")
    public Result<NiuniuAccountConfigVO> clearConfig() {
        NiuniuAccountConfigVO result = accountConfigService.clear();
        apiClient.credentialsChanged();
        return Result.ok(result);
    }

    @ApiOperation("分页查询牛牛免押订单")
    @GetMapping("/orders")
    @RequiresPermission("niuniu:list")
    public Result<PageVO<NiuniuOrderSnapshot>> page(NiuniuOrderQueryDTO dto) {
        return Result.ok(orderService.page(dto));
    }

    @ApiOperation("查询牛牛免押订单详情")
    @GetMapping("/orders/{id}/detail")
    @RequiresPermission("niuniu:detail")
    public Result<JsonNode> detail(@PathVariable Long id) {
        return Result.ok(orderService.getOrderDetail(id));
    }

    @ApiOperation("按免押号查询牛牛免押订单详情（供租赁订单页直接查看）")
    @GetMapping("/orders/by-no/{orderNo}/detail")
    @RequiresPermission("niuniu:detail")
    public Result<JsonNode> detailByOrderNo(@PathVariable String orderNo,
                                             @RequestParam(required = false) Long accountId) {
        return Result.ok(orderService.getOrderDetailByExternalOrderNo(orderNo, accountId));
    }

    /**
     * 完结（解冻）免押订单。
     * <p>不可逆操作，单独一个权限点，不复用 niuniu:update；
     * POST 请求由审计 AOP 自动记录操作人与目标。</p>
     */
    @org.springframework.beans.factory.annotation.Autowired
    private com.dji.repository.NiuniuOrderSnapshotRepository completionSnapshots;
    @org.springframework.beans.factory.annotation.Autowired
    private com.dji.repository.RentalOrderRepository completionOrders;

    /** Keep the existing front-end path, resolving all three identity fields before guarded completion. */
    @PostMapping("/orders/by-no/{orderNo}/complete")
    @RequiresPermission("niuniu:complete")
    public Result<Void> completeByOrderNo(@PathVariable String orderNo,@RequestParam Long accountId,@RequestParam Long snapshotId) {
        com.dji.entity.NiuniuOrderSnapshot snapshot=completionSnapshots.findByAccountIdAndExternalOrderNo(accountId,orderNo);
        if(snapshot==null || !snapshotId.equals(snapshot.getId()))return Result.fail("牛牛账号、免押号或快照已变化，请刷新");
        if(snapshot.getRentalOrderId()!=null && !com.dji.security.DataScope.canViewOrder(completionOrders.findById(snapshot.getRentalOrderId())))
            return Result.fail("订单不存在或无权访问");
        return completeOrder(snapshotId);
    }

    @ApiOperation("完结牛牛免押订单（不可逆，完结后不能再扣款）")
    @PostMapping("/orders/{id}/complete")
    @RequiresPermission("niuniu:complete")
    public Result<Void> completeOrder(@PathVariable Long id) {
        try {
            orderService.completeOrder(id);
            return Result.ok();
        } catch (IllegalArgumentException | IllegalStateException e) {
            return com.dji.service.scan.CompletionRecoveryErrors.failure(e);
        }
    }


    @ApiOperation("查询牛牛免押订单共租风险")
    @GetMapping("/orders/{id}/shared-risk")
    @RequiresPermission("niuniu:risk")
    public Result<JsonNode> sharedRisk(@PathVariable Long id) {
        return Result.ok(orderService.getSharedRisk(id));
    }

    @ApiOperation("查询牛牛免押订单深度风控历史")
    @GetMapping("/orders/{id}/risk-history")
    @RequiresPermission("niuniu:risk")
    public Result<JsonNode> riskHistory(@PathVariable Long id) {
        return Result.ok(orderService.getOrderRiskHistory(id));
    }

    @ApiOperation("查询牛牛免押模块状态")
    @GetMapping("/status")
    @RequiresPermission("niuniu:list")
    public Result<NiuniuModuleStatusVO> status() {
        return Result.ok(orderService.getModuleStatus());
    }

    @ApiOperation("查询牛牛免押控制台数据")
    @GetMapping("/dashboard")
    @RequiresPermission("niuniu:list")
    public Result<JsonNode> dashboard(@RequestParam(required = false) Long accountId) {
        return Result.ok(orderService.getDashboardStat(accountId));
    }

    @ApiOperation("查询牛牛控制台本地订单概览")
    @GetMapping("/dashboard/overview")
    @RequiresPermission("niuniu:list")
    public Result<NiuniuDashboardOverviewVO> dashboardOverview(@RequestParam(required = false) Long accountId) {
        return Result.ok(orderService.getDashboardOverview(accountId));
    }

    @ApiOperation("查询牛牛控制台余额快照")
    @GetMapping("/dashboard/snapshots")
    @RequiresPermission("niuniu:list")
    public Result<List<NiuniuDashboardSnapshotVO>> dashboardSnapshots(@RequestParam(required = false) Long accountId) {
        return Result.ok(orderService.getDashboardSnapshots(accountId));
    }

    @ApiOperation("刷新指定牛牛账号余额快照")
    @PostMapping("/dashboard/refresh")
    @RequiresPermission("niuniu:list")
    public Result<NiuniuDashboardSnapshotVO> refreshDashboardSnapshot(@RequestParam Long accountId) {
        return Result.ok(orderService.refreshDashboardSnapshot(accountId));
    }

    @ApiOperation("同步牛牛免押订单")
    @PostMapping("/sync")
    @RequiresPermission("niuniu:sync")
    public Result<NiuniuSyncResultVO> sync() { return Result.ok(orderService.syncOrders()); }

    @ApiOperation("同步指定牛牛账号订单")
    @PostMapping("/accounts/{id}/sync")
    @RequiresPermission("niuniu:sync")
    public Result<NiuniuSyncResultVO> syncAccount(@PathVariable Long id) {
        try {
            NiuniuSyncResultVO result = orderService.syncOrders(id);
            // 全量同步在服务层逐账号记录；单账号手动同步需要在此写回台账，
            // 否则前端重新拉取后仍会误显示“尚未同步”。
            accountConfigService.recordSync(id, true, null);
            return Result.ok(result);
        } catch (RuntimeException e) {
            accountConfigService.recordSync(id, false, e.getMessage());
            throw e;
        }
    }

    @ApiOperation("生成牛牛免押二维码")
    @PostMapping("/qrcode")
    @RequiresPermission("niuniu:update")
    public Result<NiuniuQrCodeVO> createQrCode(
            @Validated @RequestBody NiuniuQrCodeCreateDTO dto) {
        return Result.ok(orderService.createQrCode(dto));
    }

    @ApiOperation("查询待人工核对的免押码请求")
    @GetMapping("/qrcode/pending")
    @RequiresPermission("niuniu:update")
    public Result<List<NiuniuQrCodeRequest>> pendingQrCodeRequests() {
        return Result.ok(orderService.pendingQrCodeRequests());
    }

    @ApiOperation("人工结案待核对免押码请求")
    @PostMapping("/qrcode/{requestKey}/resolve")
    @RequiresPermission("niuniu:update")
    public Result<Void> resolveQrCodeRequest(@PathVariable String requestKey,
                                              @Validated @RequestBody NiuniuQrCodeResolveDTO dto) {
        orderService.resolveQrCodeRequest(requestKey, dto.getNiuniuAccountId(), dto.getStatus(), dto.getResultBase64());
        return Result.ok();
    }

    @ApiOperation("查询牛牛免押码历史")
    @GetMapping("/qrcode/history")
    @RequiresPermission("niuniu:list")
    public Result<JsonNode> getQrCodeHistory(@RequestParam(required = false) Long accountId) {
        return Result.ok(orderService.getQrCodeHistory(accountId));
    }

    @ApiOperation("关联租赁订单")
    @PutMapping("/orders/{id}/link")
    @RequiresPermission("niuniu:update")
    public Result<Void> link(@PathVariable Long id,
                             @Validated @RequestBody NiuniuOrderLinkDTO dto) {
        orderService.link(id, dto.getRentalOrderId());
        return Result.ok();
    }

    @ApiOperation("查询牛牛订单可能归属的租赁订单")
    @GetMapping("/orders/{id}/rental-order-candidates")
    @RequiresPermission("niuniu:update")
    public Result<List<NiuniuRentalOrderCandidateVO>> rentalOrderCandidates(
            @PathVariable Long id,
            @RequestParam(required = false) String keyword) {
        return Result.ok(orderService.findRentalOrderCandidates(id, keyword));
    }

    @ApiOperation("解除租赁订单关联")
    @DeleteMapping("/orders/{id}/link")
    @RequiresPermission("niuniu:update")
    public Result<Void> unlink(@PathVariable Long id) {
        orderService.unlink(id);
        return Result.ok();
    }
}
