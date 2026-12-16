package com.dji.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.entity.LogisticsTrack;
import com.dji.repository.LogisticsTrackRepository;
import com.dji.service.JdLogisticsService;
import com.dji.service.JdPlaywrightService;
import com.dji.service.LogisticsAutoAdvanceService;
import com.dji.service.SfExpressService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 物流快递追踪接口 — 顺丰路由查询、时效价格查询、京东物流。
 * <p>
 * 公开页时效查询请走 {@code /api/public/delivery-query}（无需登录）。
 * 本类中 {@code /delivery-query} 仍保留在 JWT 白名单，供兼容调用，不加权限注解。
 * ERP 内路由/京东能力需登录且具备 logistics-track 权限。
 * </p>
 */
@Api(tags = "物流快递查询")
@RestController
@RequestMapping("/api/logistics")
@RequiredArgsConstructor
public class LogisticsController {

    private final SfExpressService sfExpressService;
    private final JdLogisticsService jdLogisticsService;
    private final JdPlaywrightService jdPlaywrightService;
    private final LogisticsTrackRepository logisticsTrackRepository;
    private final LogisticsAutoAdvanceService logisticsAutoAdvanceService;

    @ApiOperation("手动触发物流签收扫描（去程明确签收自动送达，退货签收提醒验机）")
    @PostMapping("/auto-advance/run")
    @RequiresPermission("rental-order:list")
    public Result<String> runAutoAdvance() {
        logisticsAutoAdvanceService.pollAndHint();
        return Result.ok("已触发物流签收扫描");
    }

    @ApiOperation("根据运单号查询路由（顺丰官方API），并同步保存到本地数据库")
    @GetMapping("/query/{trackingNo}")
    @RequiresPermission("rental-order:list")
    public Result<Map<String, Object>> track(
            @PathVariable String trackingNo,
            @RequestParam(required = false) String phoneLast4,
            @RequestParam(defaultValue = "false") boolean sandbox) {
        Map<String, Object> result = sfExpressService
                .queryRouteWithPhoneFallback(trackingNo, phoneLast4, sandbox);

        if (Boolean.TRUE.equals(result.get("success")) && result.get("routes") instanceof List) {
            List<?> routes = (List<?>) result.get("routes");
            if (!routes.isEmpty()) {
                syncRoutesToLocal(trackingNo, "SF", "顺丰速运", routes);
            }
        }

        return Result.ok(result);
    }

    @ApiOperation("根据订单号查询路由（顺丰官方API），并同步保存到本地数据库")
    @GetMapping("/query-by-order/{orderNo}")
    @RequiresPermission("rental-order:list")
    public Result<Map<String, Object>> trackByOrder(
            @PathVariable String orderNo,
            @RequestParam(defaultValue = "false") boolean sandbox) {
        Map<String, Object> result = sfExpressService.queryRouteByOrderNo(orderNo, sandbox);

        if (Boolean.TRUE.equals(result.get("success")) && result.get("routes") instanceof List) {
            List<?> routes = (List<?>) result.get("routes");
            if (!routes.isEmpty()) {
                String mailNo = (String) result.get("mailNo");
                syncRoutesToLocal(mailNo != null ? mailNo : orderNo, "SF", "顺丰速运", routes);
            }
        }

        return Result.ok(result);
    }

    /**
     * 时效价格查询。JWT 白名单公开接口，不加 @RequiresPermission。
     * 微信/闲鱼等公共页请优先使用 /api/public/delivery-query。
     */
    @ApiOperation("查询时效和价格")
    @PostMapping("/delivery-query")
    public Result<Map<String, Object>> queryDeliveryTimeAndPrice(@RequestBody Map<String, Object> params) {
        String destCity = (String) params.get("destCity");
        String destProvince = (String) params.get("destProvince");
        String srcCity = (String) params.get("srcCity");
        String srcProvince = (String) params.get("srcProvince");
        int weight = ((Number) params.getOrDefault("weight", 1)).intValue();
        boolean sandbox = params.containsKey("sandbox") ? (Boolean) params.get("sandbox") : false;

        Map<String, Object> result = sfExpressService.queryDeliveryTimeAndPrice(
                destCity, destProvince, srcCity, srcProvince, weight, sandbox);
        return Result.ok(result);
    }

    @ApiOperation("京东物流：打开公开查询页（手动滑块 + JSON 录入）")
    @PostMapping("/jd/session")
    @RequiresPermission("rental-order:update")
    public Result<Map<String, Object>> createJdSession(@RequestBody Map<String, Object> params) {
        String trackingNo = (String) params.get("trackingNo");
        return Result.ok(jdLogisticsService.createTrackUrl(trackingNo));
    }

    @ApiOperation("京东 Playwright 会话：启动并获取验证码截图")
    @PostMapping("/jd/session/start")
    @RequiresPermission("rental-order:update")
    public Result<Map<String, Object>> startJdPlaywrightSession(@RequestBody Map<String, Object> params) {
        String trackingNo = (String) params.get("trackingNo");
        Long orderId = parseOrderId(params.get("orderId") != null ? params.get("orderId").toString() : null);
        if (!jdPlaywrightService.isPlaywrightAvailable()) {
            return Result.fail("Playwright 服务未启动，请先运行 playwright-jd-service");
        }
        Map<String, Object> result = jdPlaywrightService.startSession(trackingNo, orderId);
        if (!Boolean.TRUE.equals(result.get("success"))) {
            return Result.fail(String.valueOf(result.getOrDefault("message", "启动会话失败")));
        }
        return Result.ok(result);
    }

    @ApiOperation("京东 Playwright 会话：刷新验证码（点击京东页刷新按钮）")
    @PostMapping("/jd/session/{sessionId}/refresh")
    @RequiresPermission("rental-order:update")
    public Result<Map<String, Object>> refreshJdCaptcha(@PathVariable String sessionId) {
        Map<String, Object> result = jdPlaywrightService.refreshCaptcha(sessionId);
        if (!Boolean.TRUE.equals(result.get("success"))) {
            return Result.fail(String.valueOf(result.getOrDefault("message", "刷新验证码失败")));
        }
        return Result.ok(result);
    }

    @ApiOperation("京东 Playwright 会话：获取当前验证码截图")
    @GetMapping("/jd/session/{sessionId}/captcha")
    @RequiresPermission("rental-order:update")
    public Result<Map<String, Object>> getJdCaptcha(@PathVariable String sessionId) {
        Map<String, Object> result = jdPlaywrightService.getCaptcha(sessionId);
        if (!Boolean.TRUE.equals(result.get("success"))) {
            return Result.fail(String.valueOf(result.getOrDefault("message", "获取验证码失败")));
        }
        return Result.ok(result);
    }

    @ApiOperation("京东 Playwright 会话：提交验证码（点选坐标或滑块偏移）")
    @PostMapping("/jd/session/{sessionId}/verify")
    @RequiresPermission("rental-order:update")
    public Result<Map<String, Object>> verifyJdCaptcha(
            @PathVariable String sessionId,
            @RequestBody Map<String, Object> params) {
        int offsetX = ((Number) params.getOrDefault("offsetX", 0)).intValue();
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> clicks =
                (java.util.List<Map<String, Object>>) params.get("clicks");
        boolean submit = Boolean.TRUE.equals(params.get("submit"));
        Map<String, Object> result = jdPlaywrightService.verify(sessionId, offsetX, clicks, submit);
        if (!Boolean.TRUE.equals(result.get("success"))) {
            return Result.fail(String.valueOf(result.getOrDefault("message", "验证失败")));
        }
        return Result.ok(result);
    }

    @ApiOperation("京东 Playwright 会话：获取轨迹并入库")
    @GetMapping("/jd/session/{sessionId}/result")
    @RequiresPermission("rental-order:update")
    public Result<Map<String, Object>> getJdSessionResult(
            @PathVariable String sessionId,
            @RequestParam(required = false) Long orderId) {
        Map<String, Object> result = jdPlaywrightService.fetchAndImport(sessionId, orderId);
        if (!Boolean.TRUE.equals(result.get("success"))) {
            return Result.fail(String.valueOf(result.getOrDefault("message", "获取轨迹失败")));
        }
        return Result.ok(result);
    }

    @ApiOperation("京东 Playwright 会话：关闭")
    @DeleteMapping("/jd/session/{sessionId}")
    @RequiresPermission("rental-order:update")
    public Result<Void> closeJdSession(@PathVariable String sessionId) {
        jdPlaywrightService.closeSession(sessionId);
        return Result.ok(null);
    }

    @ApiOperation("京东 Playwright 服务状态")
    @GetMapping("/jd/playwright/status")
    @RequiresPermission("rental-order:list")
    public Result<Map<String, Object>> jdPlaywrightStatus() {
        Map<String, Object> data = new HashMap<>();
        boolean available = jdPlaywrightService.isPlaywrightAvailable();
        data.put("available", available);
        if (available) {
            try {
                Map<String, Object> health = jdPlaywrightService.getPlaywrightHealth();
                data.put("sidecarVersion", health.get("version"));
                data.put("sessions", health.get("sessions"));
            } catch (Exception ignored) {}
        }
        return Result.ok(data);
    }

    @ApiOperation("录入京东物流轨迹（运维降级：手动粘贴 JSON）")
    @PostMapping("/jd/import")
    @RequiresPermission("rental-order:update")
    public Result<Integer> importJdTrace(@RequestBody Map<String, String> params) {
        String jsonStr = params.get("json");
        Long orderId = parseOrderId(params.get("orderId"));
        String expectedTrackingNo = params.get("trackingNo");
        JdLogisticsService.ImportResult result = jdLogisticsService.importTraceFromJson(
                jsonStr, orderId, expectedTrackingNo);
        if (!result.success) {
            return Result.fail(result.message);
        }
        return Result.ok(result.count);
    }

    @ApiOperation("查询京东物流轨迹（优先官方 API，否则本地记录）")
    @GetMapping("/jd/query/{trackingNo}")
    @RequiresPermission("rental-order:list")
    public Result<Map<String, Object>> queryJdTrack(@PathVariable String trackingNo) {
        return Result.ok(jdLogisticsService.queryTracks(trackingNo));
    }

    private Long parseOrderId(String orderIdStr) {
        if (orderIdStr == null || orderIdStr.trim().isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(orderIdStr.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private void syncRoutesToLocal(String trackingNo, String companyCode, String companyName, List<?> routes) {
        try {
            if (routes == null || routes.isEmpty()) return;

            LambdaQueryWrapper<LogisticsTrack> delWrapper = new LambdaQueryWrapper<>();
            delWrapper.eq(LogisticsTrack::getTrackingNo, trackingNo)
                      .eq(LogisticsTrack::getCompanyCode, companyCode);
            logisticsTrackRepository.delete(delWrapper);

            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
            for (Object routeObj : routes) {
                if (!(routeObj instanceof Map)) continue;
                Map<String, Object> route = (Map<String, Object>) routeObj;

                String acceptTime = route.get("acceptTime") != null ? route.get("acceptTime").toString() : null;
                String location = route.get("acceptAddress") != null ? route.get("acceptAddress").toString() : "";
                String remark = route.get("remark") != null ? route.get("remark").toString() : "";
                String opCode = route.get("opCode") != null ? route.get("opCode").toString() : "";

                LogisticsTrack entity = new LogisticsTrack();
                entity.setTrackingNo(trackingNo);
                entity.setCompanyCode(companyCode);
                entity.setCompanyName(companyName);
                if (acceptTime != null) {
                    try {
                        entity.setScanTime(LocalDateTime.parse(acceptTime, fmt));
                    } catch (Exception e) {
                        entity.setScanTime(LocalDateTime.now());
                    }
                }
                entity.setStatus(mapSfStatus(opCode));
                entity.setLocation(location);
                entity.setDescription(remark);
                logisticsTrackRepository.insert(entity);
            }
        } catch (Exception e) {
            // 保存失败不影响主流程
        }
    }

    private String mapSfStatus(String opCode) {
        if (opCode == null) return "IN_TRANSIT";
        switch (opCode) {
            case "50":
            case "70":
                return "COLLECTED";
            case "80":
            case "90":
            case "201":
            case "202":
                return "IN_TRANSIT";
            case "100":
            case "104":
                return "DELIVERING";
            case "200":
            case "205":
            case "206":
                return "SIGNED";
            case "31":
            case "128":
                return "EXCEPTION";
            default:
                return "IN_TRANSIT";
        }
    }
}
