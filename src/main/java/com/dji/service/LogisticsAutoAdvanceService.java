package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.util.RedisUtil;
import com.dji.entity.LogisticsTrack;
import com.dji.entity.RentalOrder;
import com.dji.repository.LogisticsTrackRepository;
import com.dji.repository.RentalOrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 物流自动推进：轮询顺丰轨迹 / 读取京东本地轨迹，去程明确签收后自动确认送达；退货仍只提醒验机。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LogisticsAutoAdvanceService {

    public static final String REDIS_SIGNED_PREFIX = "logistics:signed:";
    public static final String REDIS_RETURN_SIGNED_PREFIX = "logistics:return-signed:";
    private static final Pattern SIGNED_RE = Pattern.compile(
            "已签收|本人签收|客户签收|签收成功|妥投|已领取|配送完成|已投递|已妥投|派送成功|派送完成|取出快件");
    private static final Pattern PICKED_UP_RE = Pattern.compile("已领取|已取件|取出快件|已取出");
    private static final Pattern RECEIPT_CONFLICT_RE = Pattern.compile("未签收|拒收|签收异常");
    private static final Pattern PENDING_RECEIPT_RE = Pattern.compile(
            "等待签收|待签收|待取件|待领取|请及时领取|请尽快领取|驿站|快递柜|丰巢|代收点|暂存");

    private final RentalOrderRepository rentalOrderRepository;
    private final LogisticsTrackRepository logisticsTrackRepository;
    private final SfExpressService sfExpressService;
    private final RedisUtil redisUtil;
    private final NotificationService notificationService;
    private final RentalOrderService rentalOrderService;
    private final AuditLogService auditLogService;

    @Value("${logistics.auto-poll.auto-deliver-enabled:true}")
    private boolean autoDeliverEnabled = true;

    public void pollAndHint() {
        List<RentalOrder> orders = rentalOrderRepository.selectList(
                new LambdaQueryWrapper<RentalOrder>()
                        .eq(RentalOrder::getDeleteStatus, false)
                        .and(w -> w
                                .eq(RentalOrder::getStatus, "SHIPPED")
                                .isNotNull(RentalOrder::getTrackingNoSend)
                                .ne(RentalOrder::getTrackingNoSend, "")
                                .or(r -> r
                                        .eq(RentalOrder::getStatus, "RETURNING")
                                        .isNotNull(RentalOrder::getTrackingNoReturn)
                                        .ne(RentalOrder::getTrackingNoReturn, "")))
        );
        log.info("物流自动推进开始，待扫描订单数={}", orders.size());
        for (RentalOrder order : orders) {
            try {
                processOrder(order);
            } catch (Exception e) {
                log.warn("物流自动推进失败 orderId={}: {}", order.getId(), e.getMessage());
            }
        }
    }

    private void processOrder(RentalOrder order) {
        boolean returning = "RETURNING".equals(order.getStatus());
        String key = (returning ? REDIS_RETURN_SIGNED_PREFIX : REDIS_SIGNED_PREFIX) + order.getId();
        // 旧提醒标记不能作为送达依据；自动送达开启时必须重新核实当前运单。
        if ((returning || !autoDeliverEnabled) && redisUtil.exists(key)) return;

        String trackingNo = returning ? order.getTrackingNoReturn() : order.getTrackingNoSend();
        boolean signed;
        if (isJd(trackingNo)) {
            signed = hasLocalSignedTrack(trackingNo);
        } else {
            // 顺丰：API（含手机号失败回退）+ 本地已同步轨迹双通道
            signed = pollSfSigned(order, trackingNo) || hasLocalSignedTrack(trackingNo);
        }
        if (!signed) return;

        if (returning) {
            redisUtil.set(key, "1", 7 * 24 * 3600L);
            notificationService.notifyReturnTrackSigned(order);
            log.info("退货物流显示已签收，已提醒验机完成: orderNo={}, trackingNo={}", order.getOrderNo(), trackingNo);
        } else if (autoDeliverEnabled) {
            boolean advanced = rentalOrderService.autoDeliverFromLogistics(
                    order.getId(), order.getEquipmentId(), trackingNo);
            if (!advanced) {
                log.info("寄出物流明确签收但订单现场校验未通过，留待后续核实: orderNo={}, trackingNo={}",
                        order.getOrderNo(), trackingNo);
                return;
            }
            redisUtil.set(key, "1", 7 * 24 * 3600L);
            notificationService.notifyTrackAutoDelivered(order);
            recordAutoDeliveryAudit(order, trackingNo);
            log.info("寄出物流明确签收，已自动确认送达: orderNo={}, trackingNo={}", order.getOrderNo(), trackingNo);
        } else {
            redisUtil.set(key, "1", 7 * 24 * 3600L);
            notificationService.notifyTrackSigned(order);
            log.info("寄出物流显示已签收，已提醒确认送达: orderNo={}, trackingNo={}", order.getOrderNo(), trackingNo);
        }
    }

    private void recordAutoDeliveryAudit(RentalOrder order, String trackingNo) {
        try {
            auditLogService.recordSystem(
                    "物流自动推进",
                    "自动确认送达",
                    "订单 " + order.getOrderNo(),
                    "去程运单 " + trackingNo + " 已明确签收，状态 SHIPPED -> DELIVERED");
        } catch (Exception e) {
            // 审计故障不回滚已完成的业务状态；错误留在任务日志供运维补查。
            log.error("物流自动送达审计记录失败 orderId={}: {}", order.getId(), e.getMessage());
        }
    }

    private boolean pollSfSigned(RentalOrder order, String trackingNo) {
        String phoneLast4 = null;
        if (order.getCustomerMobile() != null && order.getCustomerMobile().length() >= 4) {
            phoneLast4 = order.getCustomerMobile().substring(order.getCustomerMobile().length() - 4);
        }
        Map<String, Object> result = sfExpressService
                .queryRouteWithPhoneFallback(trackingNo, phoneLast4, false);
        if (!Boolean.TRUE.equals(result.get("success"))) return false;
        Object routesObj = result.get("routes");
        if (!(routesObj instanceof List) || ((List<?>) routesObj).isEmpty()) return false;
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> routes = (List<Map<String, Object>>) routesObj;
        Map<String, Object> current = routes.get(routes.size() - 1);
        String currentTime = String.valueOf(current.getOrDefault("acceptTime", ""));
        for (Map<String, Object> route : routes) {
            String time = String.valueOf(route.getOrDefault("acceptTime", ""));
            if (!time.isEmpty() && (currentTime.isEmpty() || time.compareTo(currentTime) > 0)) {
                current = route;
                currentTime = time;
            }
        }
        String remark = String.valueOf(current.getOrDefault("remark", ""));
        String first = String.valueOf(current.getOrDefault("firstStatusName", ""));
        String second = String.valueOf(current.getOrDefault("secondaryStatusName", ""));
        return looksSigned(remark + first + second);
    }

    private boolean hasLocalSignedTrack(String trackingNo) {
        List<LogisticsTrack> tracks = logisticsTrackRepository.selectList(
                new LambdaQueryWrapper<LogisticsTrack>()
                        .eq(LogisticsTrack::getTrackingNo, trackingNo)
                        .orderByDesc(LogisticsTrack::getScanTime)
                        .orderByDesc(LogisticsTrack::getId)
                        .last("LIMIT 1"));
        if (tracks == null || tracks.isEmpty()) return false;
        LogisticsTrack current = tracks.get(0);
        String description = current.getDescription();
        if (looksSigned(description)) return true;
        // 部分渠道只有可靠的结构化 SIGNED，没有文案；有文案时以严格语义判定为准。
        return "SIGNED".equals(current.getStatus()) && !StringUtils.hasText(description);
    }

    /** 明确签收或已取件才成立；驿站、入柜、待领取以及冲突描述都继续等待。 */
    static boolean looksSigned(String text) {
        if (text == null || text.isEmpty()) return false;
        String normalized = text.replaceAll("\\s+", "");
        if (RECEIPT_CONFLICT_RE.matcher(normalized).find()) return false;
        if (PICKED_UP_RE.matcher(normalized).find()) return true;
        if (PENDING_RECEIPT_RE.matcher(normalized).find()) return false;
        return SIGNED_RE.matcher(normalized).find();
    }

    static boolean hasReceiptConflict(String text) {
        if (text == null || text.isEmpty()) return false;
        String normalized = text.replaceAll("\\s+", "");
        if (RECEIPT_CONFLICT_RE.matcher(normalized).find()) return true;
        return !PICKED_UP_RE.matcher(normalized).find()
                && PENDING_RECEIPT_RE.matcher(normalized).find();
    }

    public boolean isSignedHint(Long orderId) {
        if (orderId == null) return false;
        return redisUtil.exists(REDIS_SIGNED_PREFIX + orderId);
    }

    public boolean isReturnSignedHint(Long orderId) {
        if (orderId == null) return false;
        return redisUtil.exists(REDIS_RETURN_SIGNED_PREFIX + orderId);
    }

    private static boolean isJd(String trackingNo) {
        if (trackingNo == null) return false;
        String t = trackingNo.trim().toUpperCase();
        return t.startsWith("JD") || t.startsWith("JDX") || trackingNo.matches("\\d{12,20}");
    }
}
