package com.dji.controller;

import com.dji.common.PageVO;
import com.dji.common.Result;
import com.dji.common.dto.RentalOrderDTO;
import com.dji.common.vo.ReturnInfoVO;
import com.dji.entity.Category;
import com.dji.entity.DepositPlatform;
import com.dji.entity.RentalOrder;
import com.dji.service.CategoryService;
import com.dji.service.DepositPlatformService;
import com.dji.service.EquipmentQrService;
import com.dji.service.EquipmentService;
import com.dji.service.IdempotencyService;
import com.dji.service.NotificationService;
import com.dji.service.PromoterService;
import com.dji.service.RegionService;
import com.dji.service.RentalOrderService;
import com.dji.service.SfExpressService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

@Api(tags = "公开查询（无需登录）")
@RestController
@RequestMapping("/api/public")
@RequiredArgsConstructor
public class PublicController {
    @org.springframework.beans.factory.annotation.Value("${rental.return-address:}")
    private String returnAddress;
    @org.springframework.beans.factory.annotation.Value("${rental.return-phone:}")
    private String returnPhone;
    @org.springframework.beans.factory.annotation.Value("${rental.return-consignee:}")
    private String returnConsignee;

    private final EquipmentService equipmentService;
    private final SfExpressService sfExpressService;
    private final RegionService regionService;
    private final RentalOrderService rentalOrderService;
    private final NotificationService notificationService;
    private final CategoryService categoryService;
    private final DepositPlatformService depositPlatformService;
    private final IdempotencyService idempotencyService;
    private final PromoterService promoterService;
    private final EquipmentQrService equipmentQrService;

    @ApiOperation("查询可用设备（闲鱼客户用）- 按分类统计数量")
    @GetMapping("/equipment/available")
    public Result<List<Map<String, Object>>> availableEquipment(
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate) {
        if (startDate != null && endDate != null && startDate.isAfter(endDate)) {
            return Result.fail("开始日期不能晚于结束日期");
        }
        List<Map<String, Object>> list = equipmentService.countAvailableByCategory(startDate, endDate);
        return Result.ok(list);
    }

    @ApiOperation("查询每台设备可用性（带可用标识，下单表单用）")
    @GetMapping("/equipment/availability")
    public Result<List<Map<String, Object>>> publicEquipmentAvailability(
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate) {
        if (startDate != null && endDate != null && startDate.isAfter(endDate)) {
            return Result.fail("开始日期不能晚于结束日期");
        }
        return Result.ok(equipmentService.getAvailability(startDate, endDate, null));
    }

    @ApiOperation("查询所有分类及租赁定价（闲鱼客户用）")
    @GetMapping("/category-price")
    public Result<List<Category>> getCategoryPrices() {
        return Result.ok(categoryService.list());
    }

    @ApiOperation("计算租赁价格（按分类定价插值），可选推广码自动涨价")
    @GetMapping("/calc-price")
    public Result<Map<String, Object>> calcPrice(@RequestParam Long categoryId, @RequestParam Integer days,
                                                  @RequestParam(required = false) String promoterCode) {
        return Result.ok(categoryService.calcPrice(categoryId, days, promoterCode));
    }

    @ApiOperation("查询免押平台列表（闲鱼客户用）")
    @GetMapping("/deposit-platforms")
    public Result<List<DepositPlatform>> getDepositPlatforms() {
        return Result.ok(depositPlatformService.list());
    }

    @ApiOperation("扫设备二维码查看机型说明（无需登录，不含任何客户信息）")
    @GetMapping("/equipment-scan")
    public Result<Map<String, Object>> equipmentScan(@RequestParam String token) {
        try {
            return Result.ok(equipmentQrService.publicScan(token));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    /**
     * 二维码贴在机身上，谁都能扫，所以租期这类个人信息必须先验手机号后四位。
     * 失败信息保持统一措辞，不区分“没有租约”和“号码不对”，避免被用来试探。
     */
    @ApiOperation("扫码后凭手机号后四位或快递单号查询自己的归还时间")
    @PostMapping("/equipment-scan/rental")
    public Result<Map<String, Object>> equipmentScanRental(@RequestBody Map<String, String> params) {
        try {
            // 兼容旧字段名 mobileLast4；新前端统一传 credential（手机号后 4 位或快递单号）
            String credential = params.get("credential") != null
                    ? params.get("credential") : params.get("mobileLast4");
            return Result.ok(equipmentQrService.publicRental(params.get("token"), credential));
        } catch (EquipmentQrService.TooManyAttemptsException e) {
            // 被限流要如实告知，否则客户会一直重试也不知道为什么总是失败
            return Result.fail(e.getMessage());
        } catch (IllegalArgumentException | IllegalStateException e) {
            // 「凭证不对」和「查不到对应订单」故意用同一句，避免被用来试探这台设备的租赁历史
            return Result.fail("凭证不正确，请确认后重试（可用手机号或身份证后 4 位，也可用订单号、免押号、快递单号；订单发货后即可查询，完结 90 天内仍可查）");
        }
    }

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

    @ApiOperation("查询省份列表（支持模糊搜索）")
    @GetMapping("/provinces")
    public Result<List<Map<String, Object>>> getProvinces(@RequestParam(required = false) String keyword) {
        return Result.ok(regionService.getProvinces(keyword));
    }

    @ApiOperation("根据省份ID查询城市列表（支持模糊搜索）")
    @GetMapping("/cities")
    public Result<List<Map<String, Object>>> getCities(@RequestParam Integer provId,
                                                       @RequestParam(required = false) String keyword) {
        return Result.ok(regionService.getCities(provId, keyword));
    }

    @ApiOperation("公开创建租赁订单（无需登录）")
    @PostMapping("/order/create")
    public Result<Map<String, Object>> createPublicOrder(@Validated @RequestBody RentalOrderDTO dto) {
        if (dto.getStartDate() == null || dto.getEndDate() == null) {
            return Result.fail("请选择完整的租赁日期");
        }
        if (dto.getEndDate().isBefore(dto.getStartDate())) {
            return Result.fail("结束日期不能早于开始日期");
        }
        if (dto.getRentalDays() == null) {
            dto.setRentalDays((int) (dto.getEndDate().toEpochDay() - dto.getStartDate().toEpochDay()) + 1);
        }
        String key = dto.getIdempotencyKey() == null ? null : dto.getIdempotencyKey().trim();
        if (key == null || key.isEmpty()) return Result.fail("请提供幂等标识");
        if (key.length() > 128) return Result.fail("幂等标识长度不能超过128个字符");
        dto.setIdempotencyKey(key);
        String payloadHash = idempotencyService.payloadHash(dto);
        RentalOrder existing = rentalOrderService.findByIdempotencyKey(key);
        if (existing != null) return sameRequestOrConflict(existing, payloadHash);
        if (key != null && !key.isEmpty() && !idempotencyService.tryLock(key)) {
            existing = rentalOrderService.findByIdempotencyKey(key);
            return existing != null ? sameRequestOrConflict(existing, payloadHash) : Result.fail("订单正在提交，请稍后重试");
        }
        final RentalOrder order;
        try {
            order = rentalOrderService.createPublicOrder(dto, payloadHash);
        } catch (DuplicateKeyException e) {
            existing = rentalOrderService.findByIdempotencyKey(key);
            if (existing != null) return sameRequestOrConflict(existing, payloadHash);
            throw e;
        } finally {
            idempotencyService.unlock(key);
        }
        notificationService.notifyNewOrder(order);
        return Result.ok(toPublicOrderResult(order));
    }

    private Result<Map<String, Object>> sameRequestOrConflict(RentalOrder order, String payloadHash) {
        if (!payloadHash.equals(order.getIdempotencyPayloadHash())) {
            return Result.fail("同一幂等标识不能提交不同订单内容");
        }
        return Result.ok(toPublicOrderResult(order));
    }

    private Map<String, Object> toPublicOrderResult(RentalOrder order) {
        Map<String, Object> result = new java.util.HashMap<>();
        result.put("id", order.getId());
        result.put("orderNo", order.getOrderNo());
        result.put("customerName", order.getCustomerName());
        result.put("customerMobile", order.getCustomerMobile());
        result.put("equipmentName", order.getEquipmentName());
        result.put("startDate", order.getStartDate());
        result.put("endDate", order.getEndDate());
        result.put("rentalDays", order.getRentalDays());
        result.put("depositType", order.getDepositType());
        result.put("depositAmount", order.getDepositAmount());
        result.put("sendCost", order.getSendCost());
        result.put("sendEstimateDays", order.getSendEstimateDays());
        result.put("returnEstimateDays", order.getReturnEstimateDays());
        result.put("totalRentalFee", order.getTotalRentalFee());
        result.put("promoterId", order.getPromoterId());
        result.put("promoterName", order.getPromoterName());
        result.put("promoterMarkupRate", order.getPromoterMarkupRate());
        result.put("promoterCommissionRate", order.getPromoterCommissionRate());
        result.put("promoterCommission", order.getPromoterCommission());
        result.put("status", order.getStatus());
        result.put("createTime", order.getCreateTime());
        return result;
    }

    @ApiOperation("验证推广编号是否有效")
    @GetMapping("/promoter/validate")
    public Result<Map<String, Object>> validatePromoter(@RequestParam String code) {
        com.dji.entity.Promoter p = promoterService.findByCode(code);
        Map<String, Object> result = new java.util.HashMap<>();
        result.put("valid", p != null);
        if (p != null) {
            result.put("name", p.getName());
            result.put("commissionRate", p.getCommissionRate());
        }
        return Result.ok(result);
    }

    @ApiOperation("推广员查询自己的订单（POST body：推广编号+密码+分页）")
    @PostMapping("/promoter/orders")
    public Result<PageVO<Map<String, Object>>> queryPromoterOrders(@RequestBody Map<String, Object> body) {
        String promoterCode = str(body.get("promoterCode"));
        String password = str(body.get("password"));
        Long current = positiveLong(body.get("current"), 1L, 100000L, "页码");
        Long size = positiveLong(body.get("size"), 10L, 100L, "每页数量");
        return Result.ok(promoterService.queryOrdersByCode(promoterCode, password, current, size));
    }

    @ApiOperation("推广员月度佣金汇总（POST body：需密码验证）")
    @PostMapping("/promoter/commission/monthly")
    public Result<List<Map<String, Object>>> queryPromoterMonthlyCommission(@RequestBody Map<String, Object> body) {
        return Result.ok(promoterService.queryMonthlyCommission(str(body.get("promoterCode")), str(body.get("password"))));
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Long positiveLong(Object value, long defaultValue, long maxValue, String fieldName) {
        if (value == null) return defaultValue;
        final long parsed;
        if (value instanceof Number) {
            parsed = ((Number) value).longValue();
        } else {
            try {
                parsed = Long.parseLong(String.valueOf(value));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(fieldName + "必须是正整数");
            }
        }
        if (parsed < 1 || parsed > maxValue) {
            throw new IllegalArgumentException(fieldName + "必须在 1 到 " + maxValue + " 之间");
        }
        return parsed;
    }

    @ApiOperation("查询归还信息（闲鱼客服用）- 按订单号查或按结束日期给默认说明")
    @GetMapping("/return-info")
    public Result<ReturnInfoVO> getReturnInfo(
            @RequestParam(required = false) String orderNo,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate) {
        if (orderNo != null) {
            RentalOrder order = rentalOrderService.getByOrderNo(orderNo);
            if (order != null) {
                return Result.ok(buildReturnInfo(order.getEndDate(), order.getEquipmentName()));
            }
        }
        if (endDate != null) {
            return Result.ok(buildReturnInfo(endDate, null));
        }
        ReturnInfoVO fallback = new ReturnInfoVO();
        fallback.setEndDate("");
        fallback.setExpressReturnDesc("租期结束次日中午12点前顺丰或京东揽件寄回（运费自理，需拍视频留底）");
        fallback.setSelfPickupDesc("当天下午5点前送到石围塘地铁站");
        fallback.setConsignee(returnConsignee);
        fallback.setPhone(returnPhone);
        fallback.setAddress(returnAddress);
        fallback.setNotes("寄回时请拍视频留底，以免产生纠纷。如无需继续使用，请尽早安排寄回。");
        return Result.ok(fallback);
    }

    private ReturnInfoVO buildReturnInfo(LocalDate endDate, String deviceName) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MM月dd日");
        LocalDate deadline = endDate.plusDays(1);
        String deadlineStr = deadline.format(fmt);

        ReturnInfoVO vo = new ReturnInfoVO();
        vo.setEndDate(endDate.toString());
        vo.setReturnDeadline(deadline.toString());
        vo.setReturnDeadlineDesc(deadlineStr + "中午12点前");
        vo.setExpressReturnDesc(deadlineStr + "中午12点前顺丰/京东揽件寄回（运费自理，需拍视频留底）");
        vo.setSelfPickupDesc(deadlineStr + "下午5点前送到石围塘地铁站");
        vo.setConsignee(returnConsignee);
        vo.setPhone(returnPhone);
        vo.setAddress(returnAddress);
        vo.setNotes("寄回时请拍视频留底，以免产生纠纷。如无需继续使用，请尽早安排寄回。");
        return vo;
    }

}
