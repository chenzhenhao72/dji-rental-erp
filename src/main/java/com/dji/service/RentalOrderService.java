package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.IdCardValidator;
import com.dji.common.EquipmentStatusRules;
import com.dji.common.OrderAmounts;
import com.dji.common.OrderDateConflict;
import com.dji.common.OrderProfitBreakdown;
import com.dji.common.OrderStatusRules;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.dto.EquipmentRecommendationSelectionDTO;
import com.dji.common.dto.OrderCostBindingDTO;
import com.dji.common.dto.RentalOrderDTO;
import com.dji.common.vo.ProfitDetailVO;
import com.dji.entity.*;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.UserRepository;
import com.dji.security.DataScope;
import com.dji.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import cn.hutool.core.bean.BeanUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Locale;
import java.util.UUID;

/**
 * 订单完整生命周期管理：
 * PENDING → CONFIRMED → SHIPPED → DELIVERED → RETURNING → COMPLETED（可中间取消 → CANCELLED）。
 * 创建时自动生成订单号、检测时间冲突。
 */
@Service
@RequiredArgsConstructor
public class RentalOrderService {
    @org.springframework.beans.factory.annotation.Autowired private PayrollCommissionService payrollCommission;


    private static final String STATUS_PENDING = "PENDING";
    private static final String STATUS_CONFIRMED = "CONFIRMED";
    private static final String STATUS_SHIPPED = "SHIPPED";
    private static final String STATUS_DELIVERED = "DELIVERED";
    private static final String STATUS_RETURNING = "RETURNING";
    private static final String STATUS_SENT = "SENT";
    private static final String STATUS_COMPLETED = "COMPLETED";
    private static final String STATUS_CANCELLED = "CANCELLED";
    private static final BigDecimal MAX_SEND_COST = new BigDecimal("20.00");
    static final String PICKUP_METHOD_EXPRESS = "EXPRESS";
    static final String PICKUP_METHOD_SELF = "SELF";
    private static final String HOLDER_EMPLOYEE = "EMPLOYEE";
    private static final String HOLDER_CUSTOMER = "CUSTOMER";
    private static final Set<String> RENTAL_ACTIVE_STATUSES = new HashSet<>(Arrays.asList(
            STATUS_CONFIRMED,
            STATUS_SHIPPED,
            STATUS_DELIVERED,
            STATUS_RETURNING,
            STATUS_SENT
    ));

    private final RentalOrderRepository rentalOrderRepository;
    private final EquipmentRepository equipmentRepository;
    private final PlatformService platformService;
    private final DepositPlatformService depositPlatformService;
    private final UserRepository userRepository;
    private final PromoterService promoterService;
    private final CategoryService categoryService;
    private final OrderProfitCalculator orderProfitCalculator;
    private final RentalRiskEnrichmentService rentalRiskEnrichmentService;
    private final NiuniuOrderLinkService niuniuOrderLinkService;
    private final EquipmentHolderResolver equipmentHolderResolver;
    private final OrderAccessoryService orderAccessoryService;
    private final com.dji.repository.XianguanjiaOrderRepository xianguanjiaOrderRepository;
    private final XianguanjiaOrderSyncService xianguanjiaOrderSyncService;
    private final XianyuSellerOrderLinkService xianyuSellerOrderLinkService;
    private final AuditLogService auditLogService;
    private final com.dji.service.sf.SfShipmentCancellationGuard sfShipmentCancellationGuard;
    @Autowired
    private EquipmentRecommendationService equipmentRecommendationService;
    @Autowired
    private EquipmentDirectShipPlanService equipmentDirectShipPlanService;
    @Autowired
    private com.dji.repository.SfShipmentRepository sfShipmentRepository;

    /**
     * 分页查询订单。
     * <p>支持按订单号/客户名/手机号/设备SN/牛牛免押号/寄件单号/退货单号模糊搜索、按状态筛选、按日期范围筛选。
     * 普通用户只能看到自己创建的订单（数据权限）。</p>
     */
    public PageVO<RentalOrder> page(PageDTO dto) {
        Page<RentalOrder> page = new Page<>(dto.getCurrent(), dto.getSize());
        LambdaQueryWrapper<RentalOrder> wrapper = buildPageWrapper(dto);
        Page<RentalOrder> result = rentalOrderRepository.selectPage(page, wrapper);
        result.getRecords().forEach(this::calcAndFillProfit);
        rentalRiskEnrichmentService.enrich(result.getRecords());
        attachAccessories(result.getRecords());
        attachEditCapabilities(result.getRecords());
        return PageVO.of(result);
    }

    /** 查询所有未删除订单（受数据范围约束） */
    public List<RentalOrder> list() {
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(RentalOrder::getDeleteStatus, false);
        DataScope.applyOrderOwnerScope(wrapper);
        List<RentalOrder> orders = rentalOrderRepository.selectList(wrapper);
        rentalRiskEnrichmentService.enrich(orders);
        attachEditCapabilities(orders);
        return orders;
    }

    /**
     * 查询指定设备的所有订单（用于租赁日程视图）
     * 按开始日期升序排列
     */
    public List<RentalOrder> listByEquipmentId(Long equipmentId) {
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(RentalOrder::getEquipmentId, equipmentId)
                .eq(RentalOrder::getDeleteStatus, false)
                .orderByDesc(RentalOrder::getCreateTime);
        DataScope.applyOrderOwnerScope(wrapper);
        List<RentalOrder> orders = rentalOrderRepository.selectList(wrapper);
        rentalRiskEnrichmentService.enrich(orders);
        attachEditCapabilities(orders);
        return orders;
    }

    /**
     * 给一批订单挂上配件明细。
     * <p>批量查一次，别在循环里逐单查——列表页一页几十单，逐单查就是几十次往返。</p>
     */
    private void attachAccessories(List<RentalOrder> orders) {
        if (orders == null || orders.isEmpty()) {
            return;
        }
        List<Long> ids = orders.stream()
                .map(RentalOrder::getId)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toList());
        java.util.Map<Long, List<RentalOrderAccessory>> byOrder = orderAccessoryService.findByOrders(ids);
        orders.forEach(o -> o.setAccessories(
                byOrder.getOrDefault(o.getId(), java.util.Collections.emptyList())));
    }

    /** 按 ID 查询单个订单（校验数据范围） */
    public RentalOrder getById(Long id) {
        RentalOrder order = requireAccessibleOrder(id);
        rentalRiskEnrichmentService.enrich(java.util.Collections.singletonList(order));
        order.setAccessories(orderAccessoryService.findByOrder(id));
        attachEditCapabilities(Collections.singletonList(order));
        return order;
    }

    /**
     * 创建新订单（DTO 版本，Controller 直接传 DTO）。
     * <p>自动生成订单号、检测设备时间冲突、初始化状态。</p>
     */
    @Transactional
    public void add(RentalOrderDTO dto) {
        createDtoOrder(dto, false);
    }

    /** Only the joint-placement coordinator calls this after validating its locked FINAL graph. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public RentalOrder createPlacementPending(RentalOrderDTO dto) {
        return createDtoOrder(dto, true);
    }

    private RentalOrder createDtoOrder(RentalOrderDTO dto, boolean placementValidated) {
        RentalOrder order = toEntity(dto);
        String niuniuDepositNo = order.getNiuniuDepositNo();
        Long niuniuSnapshotId = dto.getNiuniuSnapshotId();
        order.setNiuniuDepositNo(null); order.setNiuniuSnapshotId(null);
        // Global order is equipment -> order (when existing) -> accessories; add(order) reuses this lock.
        lockEquipmentRowsForOrderMutation(null, order.getEquipmentId(), true);
        // 配件要在插单之前校验：这里加的行锁会持有到事务提交，
        // 中间不会被别的订单插队抢走最后几件。合计金额也要先算好，
        // 因为它参与免押费率、平台费率、推广佣金和 GMV 四个基数
        List<RentalOrderAccessory> accessoryLines =
                orderAccessoryService.validateAndBuild(dto.getAccessories(), null);
        order.setAccessoryFee(orderAccessoryService.totalFee(accessoryLines));
        if (placementValidated) addValidatedOrder(order, true); else add(order);
        orderAccessoryService.replaceLines(order.getId(), accessoryLines);
        if (StringUtils.hasText(niuniuDepositNo) && niuniuSnapshotId == null)
            throw new IllegalArgumentException("牛牛关联必须提交订单快照ID");
        if (niuniuSnapshotId != null) niuniuOrderLinkService.reconcileRentalOrderLinkBySnapshotId(order.getId(), niuniuSnapshotId);
        return order;
    }

    /**
     * 更新订单（DTO 版本）。
     */
    @Transactional
    public void update(RentalOrderDTO dto) {
        // 先做无锁快照读取。需要状态流转时必须沿用“设备行 -> 订单行”的全局锁序，
        // 避免与闲鱼补全任务形成“订单 -> 设备”/“设备 -> 订单”的锁环。
        RentalOrder snapshot = requireAccessibleOrder(dto.getId());
        RentalOrder order = toEntity(dto);
        order.setId(dto.getId());
        Long requestedEquipmentId = order.getEquipmentId() != null
                ? order.getEquipmentId() : snapshot.getEquipmentId();
        boolean equipmentChangeRequested = order.getEquipmentId() != null
                && !Objects.equals(order.getEquipmentId(), snapshot.getEquipmentId());
        // 所有编辑（包括仅地址/备注）都锁后复核状态；沿用设备 -> 订单锁序。
        RentalOrder exist = lockOrderAfterEquipmentSnapshot(snapshot, requestedEquipmentId, equipmentChangeRequested);
        requireEditableOrder(exist);
        rejectPlannedDirectStatusBypass(exist, dto.getStatus());
        if (dto.getStatus() != null && isStatusOnlyUpdate(dto)) {
            // 状态专用请求与 /status 同语义；重试已取消状态不重算金额或重写关联。
            transitionStatus(exist, dto.getStatus());
            return;
        }
        if (STATUS_COMPLETED.equals(exist.getStatus()) && STATUS_CANCELLED.equals(dto.getStatus())) {
            throw new IllegalArgumentException("取消已完结订单请单独提交状态，其他修改请先保存");
        }
        boolean niuniuLinkChanged = dto.getNiuniuDepositNo() != null || dto.getNiuniuSnapshotId() != null;
        String niuniuDepositNo = dto.getNiuniuDepositNo();
        Long niuniuSnapshotId = dto.getNiuniuSnapshotId();
        order.setNiuniuDepositNo(null);
        // 成本归属只能通过 /api/order/{id}/cost-bindings 修改，普通订单更新忽略这些字段。
        stripCostBindingsForOrdinaryUpdate(order);
        // 改日期/换设备时重新校验冲突
        Long equipmentId = order.getEquipmentId() != null ? order.getEquipmentId() : exist.getEquipmentId();
        LocalDate startDate = order.getStartDate() != null ? order.getStartDate() : exist.getStartDate();
        LocalDate endDate = order.getEndDate() != null ? order.getEndDate() : exist.getEndDate();
        validateRentalPeriod(startDate, endDate);
        order.setRentalDays(calculateRentalDays(startDate, endDate));
        boolean scheduleChanged = (order.getEquipmentId() != null && !order.getEquipmentId().equals(exist.getEquipmentId()))
                || (order.getStartDate() != null && !order.getStartDate().equals(exist.getStartDate()))
                || (order.getEndDate() != null && !order.getEndDate().equals(exist.getEndDate()));
        String existingPickupMethod = normalizePickupMethod(exist.getPickupMethod());
        boolean pickupMethodSupplied = dto.getPickupMethod() != null;
        String effectivePickupMethod = pickupMethodSupplied
                ? normalizePickupMethod(dto.getPickupMethod()) : existingPickupMethod;
        boolean pickupMethodChanged = pickupMethodSupplied
                && !effectivePickupMethod.equals(existingPickupMethod);
        if (pickupMethodChanged && !STATUS_PENDING.equals(exist.getStatus()) && !STATUS_CONFIRMED.equals(exist.getStatus())) {
            throw new IllegalArgumentException("订单已发货或进入后续流程，履约方式只读不可修改");
        }
        if (pickupMethodSupplied) {
            order.setPickupMethod(effectivePickupMethod);
            // 仅在实际切换履约方式时补默认时效。部分更新若只是回传当前方式，
            // 必须保留已保存的人工时效，不能把 4/5 等值重置为 2/2 或 1/1。
            if (pickupMethodChanged) {
                if (order.getSendEstimateDays() == null) {
                    order.setSendEstimateDays(defaultEstimateDays(effectivePickupMethod));
                }
                if (order.getReturnEstimateDays() == null) {
                    order.setReturnEstimateDays(defaultEstimateDays(effectivePickupMethod));
                }
            }
        }
        int effectiveSendDays = order.getSendEstimateDays() != null
                ? normalizeEstimateDays(order.getSendEstimateDays(), "发货时效", effectivePickupMethod)
                : normalizeEstimateDays(exist.getSendEstimateDays(), "发货时效", existingPickupMethod);
        int effectiveReturnDays = order.getReturnEstimateDays() != null
                ? normalizeEstimateDays(order.getReturnEstimateDays(), "退货时效", effectivePickupMethod)
                : normalizeEstimateDays(exist.getReturnEstimateDays(), "退货时效", existingPickupMethod);
        boolean timingChanged = pickupMethodChanged
                || (order.getSendEstimateDays() != null
                && effectiveSendDays != normalizeEstimateDays(exist.getSendEstimateDays(), "发货时效", existingPickupMethod))
                || (order.getReturnEstimateDays() != null
                && effectiveReturnDays != normalizeEstimateDays(exist.getReturnEstimateDays(), "退货时效", existingPickupMethod));
        EquipmentRecommendationEvaluator.Assessment acceptedRecommendation = null;
        RentalOrder scheduleCandidate = null;
        boolean recommendationRequested = order.getEquipmentRecommendation() != null;
        boolean confirmationRequested = STATUS_PENDING.equals(exist.getStatus())
                && STATUS_CONFIRMED.equals(order.getStatus());
        if (requiresEquipmentScheduleValidation(equipmentId, recommendationRequested)
                && (scheduleChanged || timingChanged || recommendationRequested || confirmationRequested)) {
            if ((scheduleChanged || timingChanged) && !recommendationRequested
                    && directPlanService() != null && directPlanService().hasPlannedRelated(exist.getId())) {
                throw new IllegalArgumentException("本单存在有效直发计划，请重新采用设备推荐后再保存排程");
            }
            scheduleCandidate = new RentalOrder();
            scheduleCandidate.setId(exist.getId());
            scheduleCandidate.setEquipmentId(equipmentId);
            scheduleCandidate.setStartDate(startDate);
            scheduleCandidate.setEndDate(endDate);
            scheduleCandidate.setSendEstimateDays(effectiveSendDays);
            scheduleCandidate.setReturnEstimateDays(effectiveReturnDays);
            scheduleCandidate.setPickupMethod(effectivePickupMethod);
            scheduleCandidate.setStatus(confirmationRequested ? STATUS_CONFIRMED : exist.getStatus());
            scheduleCandidate.setSendTime(exist.getSendTime());
            scheduleCandidate.setEquipmentRecommendation(order.getEquipmentRecommendation());
            if (recommendationService() != null) {
                acceptedRecommendation = recommendationService().validateSelection(
                        scheduleCandidate, order.getEquipmentRecommendation(),
                        Objects.equals(equipmentId, exist.getEquipmentId())
                                && EquipmentRecommendationService.initialDispatchCompleted(exist));
            }
        }
        if ((scheduleChanged || confirmationRequested) && equipmentId != null && startDate != null && endDate != null) {
            checkConflict(equipmentId, startDate, endDate, exist.getId());
        }
        if (order.getStatus() != null && !order.getStatus().equals(exist.getStatus())) {
            transitionStatus(exist, order.getStatus(), null, confirmationRequested, equipmentId);
            order.setStatus(null);
        }
        // 只有显式换商户（或旧订单尚无商户快照）才重建快照。普通编辑即使回传相同商户 ID，
        // 也必须保留订单保存时的费率与归属用户，避免商户档案后续调整污染历史订单。
        applyMerchantSelectionChanges(order, exist);
        // accessories 为 null 表示本次不涉及配件（部分更新），与本类既有约定一致；
        // 传空数组才表示「清空配件」
        List<RentalOrderAccessory> accessoryLines = null;
        if (dto.getAccessories() != null) {
            accessoryLines = orderAccessoryService.validateAndBuild(dto.getAccessories(), dto.getId());
            order.setAccessoryFee(orderAccessoryService.totalFee(accessoryLines));
        }
        inheritProfitInputs(order, exist);
        calcAndFillProfit(order);
        update(order);
        if (directPlanService() != null && scheduleCandidate != null) {
            if (recommendationRequested) {
                directPlanService().replacePlannedEdges(scheduleCandidate, acceptedRecommendation);
            } else if (confirmationRequested || (STATUS_PENDING.equals(exist.getStatus()) && (scheduleChanged || timingChanged))) {
                directPlanService().invalidateRelated(exist.getId(), confirmationRequested
                        ? "订单确认时未采用直发方案" : "待确认订单排程已变化");
            }
        }
        if (accessoryLines != null) {
            orderAccessoryService.replaceLines(dto.getId(), accessoryLines);
            // 清空配件时合计要显式置 0：updateById 会跳过值相同的字段，
            // 但 BigDecimal.ZERO 与原值不同则能正常写入，这里补一次兜底
            if (accessoryLines.isEmpty()) {
                rentalOrderRepository.update(null, new LambdaUpdateWrapper<RentalOrder>()
                        .eq(RentalOrder::getId, dto.getId())
                        .set(RentalOrder::getAccessoryFee, java.math.BigDecimal.ZERO));
            }
        }
        // 兼容既有部分更新调用：字段缺失(null)表示保持原关联，空字符串才表示用户主动清空。
        if (niuniuLinkChanged) {
            if (StringUtils.hasText(niuniuDepositNo) && niuniuSnapshotId == null)
                throw new IllegalArgumentException("牛牛关联必须提交订单快照ID");
            niuniuOrderLinkService.reconcileRentalOrderLinkBySnapshotId(dto.getId(), niuniuSnapshotId);
        }
        // 推广员被清空：updateById 跳过 null 字段，需用 wrapper 显式 SET NULL
        if (dto.getPromoterId() == null) {
            rentalOrderRepository.update(null,
                    new LambdaUpdateWrapper<RentalOrder>()
                            .eq(RentalOrder::getId, dto.getId())
                            .set(RentalOrder::getPromoterId, null)
                            .set(RentalOrder::getPromoterName, null)
                            .set(RentalOrder::getPromoterMarkupRate, null)
                            .set(RentalOrder::getPromoterCommissionRate, null));
        }
        // 释放旧设备：切换设备时，将旧设备标记为 AVAILABLE
        Long oldEquipmentId = exist.getEquipmentId();
        Long newEquipmentId = order.getEquipmentId();
        if (oldEquipmentId != null && newEquipmentId != null && !oldEquipmentId.equals(newEquipmentId)) {
            releaseEquipmentIfIdle(oldEquipmentId, dto.getId());
            // 状态流转发生在部分更新落库前；确认时若同时换机，须把最终设备同步为在租。
            if (confirmationRequested) {
                RentalOrder confirmedFinal = new RentalOrder();
                confirmedFinal.setId(dto.getId());
                confirmedFinal.setEquipmentId(newEquipmentId);
                confirmedFinal.setStatus(STATUS_CONFIRMED);
                syncEquipmentStatusByOrder(confirmedFinal, null);
            }
        }
    }

    static boolean requiresEquipmentScheduleValidation(Long equipmentId, boolean recommendationRequested) {
        return recommendationRequested || (equipmentId != null && equipmentId > 0);
    }

    /** 设备无其他活跃订单时，标记为 AVAILABLE */
    private void releaseEquipmentIfIdle(Long equipmentId, Long excludeOrderId) {
        if (equipmentId == null) return;
        Equipment existing = equipmentRepository.selectById(equipmentId);
        if (existing == null || Boolean.TRUE.equals(existing.getSyncReadOnly())) return;
        updateEquipmentStatus(equipmentId, EquipmentRentalStatusPolicy.current(rentalOrderRepository, equipmentId));
    }

    /** DTO → Entity 映射 */
    private RentalOrder toEntity(RentalOrderDTO dto) {
        RentalOrder order = new RentalOrder();
        BeanUtil.copyProperties(dto, order);
        return order;
    }

    /** 履约方式缺省时按邮寄处理，避免接口缺字段时把订单误判成自提。 */
    static String normalizePickupMethod(String value) {
        if (!StringUtils.hasText(value)) return PICKUP_METHOD_EXPRESS;
        String method = value.trim().toUpperCase(Locale.ROOT);
        if (!PICKUP_METHOD_EXPRESS.equals(method) && !PICKUP_METHOD_SELF.equals(method)) {
            throw new IllegalArgumentException("履约方式仅支持邮寄或自提");
        }
        return method;
    }

    static int defaultEstimateDays(String pickupMethod) {
        return PICKUP_METHOD_SELF.equals(normalizePickupMethod(pickupMethod)) ? 1 : 2;
    }

    /** 物流时效：0 表示当天；新建或切换履约方式时按方式补默认值。 */
    static int normalizeEstimateDays(Integer value, String fieldName, String pickupMethod) {
        if (value == null) return defaultEstimateDays(pickupMethod);
        if (value < 0) throw new IllegalArgumentException(fieldName + "必须大于等于0天");
        return value;
    }

    /** 兼容历史调用：旧记录空时效沿用原先的 1 天口径。 */
    static int normalizeEstimateDays(Integer value, String fieldName) {
        if (value == null) return 1;
        if (value < 0) throw new IllegalArgumentException(fieldName + "必须大于等于0天");
        return value;
    }

    static void stripCostBindingsForOrdinaryUpdate(RentalOrder order) {
        order.setIncomeUserId(null);
        order.setExpressUserId(null);
        order.setSoftwareFeeUserId(null);
        order.setDepositFeeUserId(null);
        order.setPromoterCommissionUserId(null);
    }

    void applyMerchantSelectionChanges(RentalOrder update, RentalOrder existing) {
        boolean platformSelectionSupplied = update.getPlatformMerchantId() != null || update.getPlatformId() != null;
        boolean platformChanged = update.getPlatformMerchantId() != null
                ? !Objects.equals(update.getPlatformMerchantId(), existing.getPlatformMerchantId())
                : update.getPlatformId() != null
                && (existing.getPlatformMerchantId() == null
                || !Objects.equals(update.getPlatformId(), existing.getPlatformId()));
        if (platformChanged) {
            applyAuthoritativePlatformMerchant(update);
        } else if (platformSelectionSupplied) {
            update.setPlatformId(null);
            update.setPlatformName(null);
            update.setPlatformMerchantId(null);
            update.setPlatformMerchantName(null);
            update.setPlatformFeeRate(null);
        }

        boolean depositSelectionSupplied = update.getDepositPlatformMerchantId() != null
                || update.getDepositPlatformId() != null;
        boolean depositChanged = update.getDepositPlatformMerchantId() != null
                ? !Objects.equals(update.getDepositPlatformMerchantId(), existing.getDepositPlatformMerchantId())
                : update.getDepositPlatformId() != null
                && (existing.getDepositPlatformMerchantId() == null
                || !Objects.equals(update.getDepositPlatformId(), existing.getDepositPlatformId()));
        if (depositChanged) {
            Long existingDepositPlatformId = existing.getDepositPlatformId();
            if (existingDepositPlatformId == null && existing.getDepositPlatformMerchantId() != null) {
                DepositPlatformMerchant existingMerchant = depositPlatformService.getMerchantById(existing.getDepositPlatformMerchantId());
                if (existingMerchant != null) existingDepositPlatformId = existingMerchant.getDepositPlatformId();
            }
            DepositPlatformMerchant selectedMerchant = update.getDepositPlatformMerchantId() == null
                    ? null : depositPlatformService.getMerchantById(update.getDepositPlatformMerchantId());
            Long selectedDepositPlatformId = selectedMerchant != null
                    ? selectedMerchant.getDepositPlatformId() : update.getDepositPlatformId();
            boolean sameDepositPlatform = existingDepositPlatformId != null
                    && Objects.equals(existingDepositPlatformId, selectedDepositPlatformId);
            BigDecimal fixedFeeSnapshot = existing.getDepositFixedFee() == null
                    ? BigDecimal.ZERO.setScale(3, RoundingMode.HALF_UP) : existing.getDepositFixedFee();
            applyAuthoritativeDepositPlatformMerchant(update);
            if (sameDepositPlatform) update.setDepositFixedFee(fixedFeeSnapshot);
        } else if (depositSelectionSupplied) {
            update.setDepositPlatformId(null);
            update.setDepositPlatformName(null);
            update.setDepositPlatformMerchantId(null);
            update.setDepositPlatformMerchantName(null);
            update.setDepositFeeRate(existing.getDepositFeeRate());
            update.setDepositFixedFee(existing.getDepositFixedFee());
        } else {
            // Ordinary edits cannot resnapshot fees from the mutable platform config.
            update.setDepositFeeRate(existing.getDepositFeeRate());
            update.setDepositFixedFee(existing.getDepositFixedFee());
        }
    }

    /**
     * 创建新订单（内部使用）。
     * <p>自动生成订单号、检测设备时间冲突、初始化状态。</p>
     */
    @Transactional
    public void add(RentalOrder order) {
        addValidatedOrder(order, false);
    }

    private void addValidatedOrder(RentalOrder order, boolean placementValidated) {
        if (order.getOrderNo() == null || order.getOrderNo().isEmpty()) {
            order.setOrderNo(generateOrderNo());
        }
        validateOrderNoAvailable(order.getOrderNo(), null);
        // 校验设备当前状态
        Equipment equipment = equipmentRepository.findByIdForUpdate(order.getEquipmentId());
        if (equipment == null) {
            throw new IllegalArgumentException("设备不存在");
        }
        assertEquipmentAssignable(equipment);
        // 服务端设备锁获取到的档案是来源转入和普通新增订单的唯一可信回显。
        order.setEquipmentSn(equipment.getSn());
        order.setEquipmentName(equipment.getName());
        validateRentalPeriod(order.getStartDate(), order.getEndDate());
        order.setRentalDays(calculateRentalDays(order.getStartDate(), order.getEndDate()));
        order.setPickupMethod(normalizePickupMethod(order.getPickupMethod()));
        order.setSendEstimateDays(normalizeEstimateDays(order.getSendEstimateDays(), "发货时效", order.getPickupMethod()));
        order.setReturnEstimateDays(normalizeEstimateDays(order.getReturnEstimateDays(), "退货时效", order.getPickupMethod()));
        // 新建仅接受 PENDING / CONFIRMED；其他客户端状态继续降级为 PENDING，不能绕过确认和发货校验。
        boolean createConfirmed = STATUS_CONFIRMED.equals(order.getStatus());
        order.setStatus(createConfirmed ? STATUS_CONFIRMED : STATUS_PENDING);
        order.setSendTime(null);
        EquipmentRecommendationEvaluator.Assessment acceptedRecommendation = placementValidated || recommendationService() == null
                ? null : recommendationService().validateSelection(order, order.getEquipmentRecommendation());
        if (!placementValidated) checkConflict(order.getEquipmentId(), order.getStartDate(), order.getEndDate(), null);
        if (order.getDepositStatus() == null) {
            order.setDepositStatus("PENDING");
        }
        // 根据订单号前缀自动匹配平台
        autoSetPlatform(order);
        // 自动匹配免押平台
        autoSetDepositPlatform(order);
        if (createConfirmed) {
            ensureConfirmationMerchantSnapshots(order);
            assignConfirmationOwnership(order, SecurityUtils.getCurrentUserId(),
                    order.getIncomeUserId(), order.getDepositFeeUserId());
        }
        // 不再填充默认用户；若调用方明确指定了归属，则校验后原样保存。
        validateInitialCostBindings(order);
        try {
            rentalOrderRepository.insert(order);
            if(createConfirmed&&payrollCommission!=null)payrollCommission.recordConfirmation(order.getId(),order.getCreateUser());
        } catch (DataIntegrityViolationException e) {
            rethrowOrderNoConflict(e);
        }
        if (!placementValidated && order.getEquipmentRecommendation() != null) {
            if (directPlanService() == null) {
                throw new IllegalStateException("直发计划服务未初始化");
            }
            directPlanService().replacePlannedEdges(order, acceptedRecommendation);
        }
        if (createConfirmed) {
            syncEquipmentStatusByOrder(order, null);
        }
        xianyuSellerOrderLinkService.reconcileByOrderNo(order.getOrderNo());
    }

    /** 根据订单设置运营商户；商户同时决定父平台、费率及收入/软件费归属。 */
    private void autoSetPlatform(RentalOrder order) {
        if (order.getPlatformMerchantId() == null && order.getPlatformId() == null) {
            PlatformMerchant def = platformService.findDefaultMerchant();
            if (def == null) throw new IllegalStateException("未设置默认运营商户");
            order.setPlatformMerchantId(def.getId());
        }
        applyAuthoritativePlatformMerchant(order);
    }

    /** 提交的平台 ID 必须精确存在，名称和费率只信任数据库。 */
    void applyAuthoritativePlatform(RentalOrder order) {
        Platform selected = platformService.getById(order.getPlatformId());
        if (selected == null || Boolean.TRUE.equals(selected.getDeleteStatus())) {
            throw new IllegalArgumentException("运营平台不存在或已停用，请重新选择");
        }
        order.setPlatformName(selected.getName());
        order.setPlatformFeeRate(selected.getFeeRate());
    }

    /** 商户ID、费率和归属用户全部以服务端商户档案为准。 */
    void applyAuthoritativePlatformMerchant(RentalOrder order) {
        PlatformMerchant merchant = order.getPlatformMerchantId() != null
                ? platformService.getMerchantById(order.getPlatformMerchantId())
                : platformService.resolveMerchant(order.getPlatformId(), null);
        if (merchant == null) throw new IllegalArgumentException("运营商户不存在或已停用，请重新选择");
        Platform parent = platformService.getById(merchant.getPlatformId());
        if (parent == null || Boolean.TRUE.equals(parent.getDeleteStatus())) {
            throw new IllegalArgumentException("运营商户所属平台不存在或已停用，请重新选择");
        }
        order.setPlatformId(parent.getId());
        order.setPlatformName(parent.getName());
        order.setPlatformMerchantId(merchant.getId());
        order.setPlatformMerchantName(merchant.getName());
        order.setPlatformFeeRate(merchant.getFeeRate());
        order.setIncomeUserId(merchant.getOwnerUserId());
        order.setSoftwareFeeUserId(merchant.getOwnerUserId());
    }

    /** 自动匹配默认免押平台（下单时未指定则取默认） */
    private void autoSetDepositPlatform(RentalOrder order) {
        if (order.getDepositPlatformMerchantId() != null) {
            applyAuthoritativeDepositPlatformMerchant(order);
            return;
        }
        if (order.getDepositPlatformId() == null) {
            DepositPlatformMerchant def = depositPlatformService.findDefaultMerchant();
            if (def == null) throw new IllegalStateException("未设置默认免押商户");
            order.setDepositPlatformMerchantId(def.getId());
        }
        applyAuthoritativeDepositPlatformMerchant(order);
    }

    /** 提交的免押平台 ID 必须精确存在，名称和费率只信任数据库。 */
    void applyAuthoritativeDepositPlatform(RentalOrder order) {
        DepositPlatform selected = depositPlatformService.getById(order.getDepositPlatformId());
        if (selected == null || Boolean.TRUE.equals(selected.getDeleteStatus())) {
            throw new IllegalArgumentException("免押平台不存在或已停用，请重新选择");
        }
        order.setDepositPlatformName(selected.getName());
        order.setDepositFeeRate(selected.getFeeRate());
        order.setDepositFixedFee(selected.getFixedFee() == null ? BigDecimal.ZERO.setScale(3) : selected.getFixedFee());
    }

    void applyAuthoritativeDepositPlatformMerchant(RentalOrder order) {
        DepositPlatformMerchant merchant = order.getDepositPlatformMerchantId() != null
                ? depositPlatformService.getMerchantById(order.getDepositPlatformMerchantId())
                : depositPlatformService.resolveMerchant(order.getDepositPlatformId(), null);
        if (merchant == null) throw new IllegalArgumentException("免押商户不存在或已停用，请重新选择");
        DepositPlatform parent = depositPlatformService.getById(merchant.getDepositPlatformId());
        if (parent == null || Boolean.TRUE.equals(parent.getDeleteStatus())) {
            throw new IllegalArgumentException("免押商户所属平台不存在或已停用，请重新选择");
        }
        order.setDepositPlatformId(parent.getId());
        order.setDepositPlatformName(parent.getName());
        order.setDepositPlatformMerchantId(merchant.getId());
        order.setDepositPlatformMerchantName(merchant.getName());
        order.setDepositFeeRate(merchant.getFeeRate());
        order.setDepositFixedFee(parent.getFixedFee() == null ? BigDecimal.ZERO.setScale(3) : parent.getFixedFee());
        order.setDepositFeeUserId(merchant.getOwnerUserId());
    }

    /** 身份证人工核验免押：校验通过后将订单切换到身份证免押平台。 */
    @Transactional
    public void waiveDepositByIdCard(Long id, String idCardNo) {
        RentalOrder exist = requireLockedOrderForMutation(id);
        requireEditableOrder(exist);
        RentalOrder update = new RentalOrder();
        update.setId(id);
        String normalized = IdCardValidator.normalize(idCardNo);
        if (!IdCardValidator.isValid(normalized)) {
            throw new IllegalArgumentException("身份证号格式不正确，请核对后重新输入");
        }
        DepositPlatform platform = depositPlatformService.findByCode(DepositPlatform.CODE_ID_CARD);
        if (platform == null) {
            throw new IllegalStateException("未找到身份证免押平台，请先创建代码为 SFZ 的平台");
        }
        update.setCustomerIdCard(normalized);
        update.setDepositType("ID_CARD");
        update.setDepositPlatformId(platform.getId());
        update.setDepositPlatformMerchantId(null);
        applyAuthoritativeDepositPlatformMerchant(update);
        update.setDepositStatus("PAID");
        inheritProfitInputs(update, exist);
        calcAndFillProfit(update);
        rentalOrderRepository.updateById(update);
    }

    /** 更新订单基础信息（不改变状态流） */
    @Transactional
    public void update(RentalOrder order) {
        RentalOrder exist = requireAccessibleOrder(order.getId());
        LegacyHistoryMutationGuard.assertOrderMutable(exist);
        if (order.getPickupMethod() != null) {
            String normalizedPickupMethod = normalizePickupMethod(order.getPickupMethod());
            if (!normalizedPickupMethod.equals(normalizePickupMethod(exist.getPickupMethod()))
                    && !STATUS_PENDING.equals(exist.getStatus()) && !STATUS_CONFIRMED.equals(exist.getStatus())) {
                throw new IllegalArgumentException("订单已发货或进入后续流程，履约方式只读不可修改");
            }
            order.setPickupMethod(normalizedPickupMethod);
        }
        String effectivePickupMethod = order.getPickupMethod() != null ? order.getPickupMethod() : exist.getPickupMethod();
        if (order.getSendEstimateDays() != null) {
            normalizeEstimateDays(order.getSendEstimateDays(), "发货时效", effectivePickupMethod);
        }
        if (order.getReturnEstimateDays() != null) {
            normalizeEstimateDays(order.getReturnEstimateDays(), "退货时效", effectivePickupMethod);
        }
        validateOrderNoLength(order.getOrderNo());
        if (order.getOrderNo() != null && !order.getOrderNo().equals(exist.getOrderNo())) {
            validateOrderNoAvailable(order.getOrderNo(), exist.getId());
        }
        try {
            rentalOrderRepository.updateById(order);
        } catch (DataIntegrityViolationException e) {
            rethrowOrderNoConflict(e);
        }
        String effectiveOrderNo = StringUtils.hasText(order.getOrderNo()) ? order.getOrderNo() : exist.getOrderNo();
        xianyuSellerOrderLinkService.reconcileByOrderNo(effectiveOrderNo);
    }

    /** 独立更新成本归属；支持显式清空推广佣金归属且不改推广员字段。 */
    @Transactional
    public void updateCostBindings(Long id, OrderCostBindingDTO dto) {
        RentalOrder snapshot = requireAccessibleOrder(id);
        RentalOrder current = lockOrderAfterEquipmentSnapshot(snapshot, snapshot.getEquipmentId(), false);
        requireEditableOrder(current);
        if (dto == null) throw new IllegalArgumentException("成本归属参数不能为空");
        validateCostUser(dto.getExpressUserId(), "快递支出归属用户");
        validateCostUser(dto.getPromoterCommissionUserId(), "推广佣金归属用户");
        boolean hasUpdate = dto.getPlatformMerchantId() != null
                || dto.getDepositPlatformMerchantId() != null
                || dto.getExpressUserId() != null
                || dto.getPromoterCommissionUserId() != null
                || Boolean.TRUE.equals(dto.getClearPromoterCommissionUserId());
        if (!hasUpdate) return;
        RentalOrder update = new RentalOrder();
        update.setId(id);
        boolean entityUpdate = false;
        if (dto.getPlatformMerchantId() != null
                && !Objects.equals(dto.getPlatformMerchantId(), current.getPlatformMerchantId())) {
            update.setPlatformMerchantId(dto.getPlatformMerchantId());
            applyAuthoritativePlatformMerchant(update);
            entityUpdate = true;
        }
        if (dto.getDepositPlatformMerchantId() != null
                && !Objects.equals(dto.getDepositPlatformMerchantId(), current.getDepositPlatformMerchantId())) {
            update.setDepositPlatformMerchantId(dto.getDepositPlatformMerchantId());
            applyMerchantSelectionChanges(update, current);
            entityUpdate = true;
        }
        if (dto.getExpressUserId() != null) {
            update.setExpressUserId(dto.getExpressUserId());
            entityUpdate = true;
        }
        if (Boolean.TRUE.equals(dto.getClearPromoterCommissionUserId())) {
            rentalOrderRepository.update(null, new LambdaUpdateWrapper<RentalOrder>()
                    .eq(RentalOrder::getId, id).set(RentalOrder::getPromoterCommissionUserId, null));
        } else if (dto.getPromoterCommissionUserId() != null) {
            update.setPromoterCommissionUserId(dto.getPromoterCommissionUserId());
            entityUpdate = true;
        }
        if (entityUpdate) {
            if (update.getDepositPlatformMerchantId() != null) {
                inheritProfitInputs(update, current);
                calcAndFillProfit(update);
            }
            rentalOrderRepository.updateById(update);
        }
    }

    void validateCostUser(Long userId, String fieldName) {
        if (userId == null) return;
        User user = userRepository.findById(userId);
        if (user == null) {
            throw new IllegalArgumentException(fieldName + "不存在");
        }
        if (!Boolean.TRUE.equals(user.getStatus())) {
            throw new IllegalArgumentException(fieldName + "未启用");
        }
    }

    /** 新增订单不做默认回填，但保留并校验调用方明确指定的人工归属。 */
    void validateInitialCostBindings(RentalOrder order) {
        validateCostUser(order.getIncomeUserId(), "收入归属用户");
        validateCostUser(order.getExpressUserId(), "快递支出归属用户");
        validateCostUser(order.getSoftwareFeeUserId(), "软件服务费归属用户");
        validateCostUser(order.getDepositFeeUserId(), "押金服务费归属用户");
        validateCostUser(order.getPromoterCommissionUserId(), "推广佣金归属用户");
    }

    /**
     * 软删除订单并解除全部来源快照关联。
     *
     * <p>删除行会保留为审计历史；后续人工以同订单号重新转入时应创建新的有效订单，
     * 所以来源快照绝不能继续指向这条已删除记录。</p>
     */
    @Transactional
    public void delete(Long id) {
        RentalOrder snapshot = requireAccessibleOrder(id);
        // 删除与排程保存一致，固定按“设备 -> 订单 -> 直发计划”加锁，避免与档期复核反向死锁。
        lockEquipmentRowsForOrderMutation(snapshot.getEquipmentId(), snapshot.getEquipmentId(), false);
        RentalOrder order = requireAccessibleOrderForUpdate(id);
        if (!Objects.equals(snapshot.getEquipmentId(), order.getEquipmentId())) {
            throw new IllegalStateException("订单设备已被其他操作修改，请重新加载后删除");
        }
        Long rentalOrderId = order.getId();
        if (directPlanService() != null) {
            directPlanService().invalidateRelated(rentalOrderId, "关联订单已删除");
        }
        xianyuSellerOrderLinkService.unlinkByRentalOrderId(rentalOrderId);
        xianguanjiaOrderRepository.update(null,
                new LambdaUpdateWrapper<XianguanjiaOrder>()
                        .eq(XianguanjiaOrder::getRentalOrderId, rentalOrderId)
                        .set(XianguanjiaOrder::getRentalOrderId, null));
        niuniuOrderLinkService.unlinkByRentalOrderId(rentalOrderId);
        rentalOrderRepository.deleteById(rentalOrderId);
    }

    /** 取消订单 */
    @Transactional
    public void cancel(Long id) {
        updateStatus(id, STATUS_CANCELLED);
    }

    /** 兼容旧调用点（不涉及闲管家快递公司/发货地址选择的场景）。 */
    @Transactional
    public void send(Long id, String trackingNoSend, Integer sendEstimateDays, BigDecimal sendCost) {
        send(id, trackingNoSend, sendEstimateDays, sendCost, null, null, null);
    }

    /**
     * 发货：录入快递单号、寄件成本、预估天数、发货时间，状态 → SHIPPED。
     *
     * <p>如果这张订单来自闲管家（API 正规方案，不是 Cookie 抓取那套），去程发货不能只改本系统的状态——
     * 得同一个动作里把发货信息也推给闲管家，不然闲鱼那边的订单会一直卡在"待发货"，运营还得记得
     * 再去闲管家店铺页面单独点一次发货，容易漏：</p>
     * <ul>
     *   <li>填了寄件单号：闲管家"订单物流发货"接口 waybill_no/express_code/express_name 全部必填
     *       （OpenAPI 规范确认过），express_code 必须是闲管家"查询快递公司"接口给的正式编码，
     *       所以这种情况下 xianguanjiaExpressCode/xianguanjiaExpressName 也必须有值，前端要求
     *       运营先选快递公司；</li>
     *   <li>没填寄件单号（同城直送/手递手等场景，本系统允许留空）：改走"无需物流发货"，
     *       只推进闲鱼订单状态，不需要快递公司信息。</li>
     * </ul>
     * <p>调用闲管家接口失败直接抛异常回滚，不能本系统显示"已发货"而闲鱼那边其实没收到。</p>
     */
    @Transactional
    public void send(Long id, String trackingNoSend, Integer sendEstimateDays, BigDecimal sendCost,
                      String xianguanjiaExpressCode, String xianguanjiaExpressName, Long xianguanjiaSenderAddressId) {
        sendInternal(id, trackingNoSend, sendEstimateDays, sendCost,
                xianguanjiaExpressCode, xianguanjiaExpressName, xianguanjiaSenderAddressId, false);
    }

    private void sendInternal(Long id, String trackingNoSend, Integer sendEstimateDays, BigDecimal sendCost,
                              String xianguanjiaExpressCode, String xianguanjiaExpressName,
                              Long xianguanjiaSenderAddressId, boolean plannedDirectShip) {
        sendInternal(id, trackingNoSend, sendEstimateDays, sendCost, xianguanjiaExpressCode,
                xianguanjiaExpressName, xianguanjiaSenderAddressId, plannedDirectShip, null);
    }

    private void sendInternal(Long id, String trackingNoSend, Integer sendEstimateDays, BigDecimal sendCost,
                              String xianguanjiaExpressCode, String xianguanjiaExpressName,
                              Long xianguanjiaSenderAddressId, boolean plannedDirectShip,
                              LocalDateTime actualSendAt) {
        RentalOrder exist = requireLockedOrderForMutation(id);
        if (!plannedDirectShip && directPlanService() != null
                && directPlanService().findPlannedIncomingForUpdate(id) != null) {
            throw new IllegalArgumentException("该订单已安排上一租客直发，请录入直发单号，仓库不要重复发货");
        }
        if (STATUS_PENDING.equals(exist.getStatus())) {
            throw new IllegalArgumentException("待确认订单请先确认并通过档期校验后再发货");
        }
        if (!STATUS_SHIPPED.equals(exist.getStatus())
                && !OrderStatusRules.isTransitionAllowed(exist.getStatus(), STATUS_SHIPPED)) {
            throw new IllegalArgumentException("订单状态已变化，当前状态不可发货");
        }
        BigDecimal effectiveSendCost = sendCost != null ? sendCost : exist.getSendCost();
        if (effectiveSendCost != null && effectiveSendCost.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("寄件成本不能小于0");
        }
        if (effectiveSendCost != null && effectiveSendCost.compareTo(MAX_SEND_COST) > 0) {
            throw new IllegalArgumentException("寄件成本不能超过20元");
        }
        if (!STATUS_SHIPPED.equals(exist.getStatus())
                && !OrderStatusRules.isTransitionAllowed(exist.getStatus(), STATUS_SHIPPED)) {
            throw new IllegalArgumentException("当前订单状态不支持发货");
        }
        int effectiveSendEstimateDays = normalizeEstimateDays(sendEstimateDays, "发货时效", exist.getPickupMethod());
        com.dji.entity.XianguanjiaOrder xianguanjiaSnapshot = xianguanjiaOrderRepository.findByRentalOrderId(id);
        if (xianguanjiaSnapshot != null && !com.dji.service.scan.ScanMutationContext.remoteHandled(id)) {
            xianguanjiaOrderSyncService.ship(xianguanjiaSnapshot.getOrderNo(),
                    xianguanjiaExpressCode, xianguanjiaExpressName,
                    trackingNoSend != null ? trackingNoSend.trim() : null, xianguanjiaSenderAddressId);
        }
        if (trackingNoSend != null && !trackingNoSend.trim().isEmpty()) {
            exist.setTrackingNoSend(trackingNoSend.trim());
        } else {
            exist.setTrackingNoSend(null);
        }
        if (sendCost != null) {
            exist.setSendCost(sendCost);
        }
        exist.setSendEstimateDays(effectiveSendEstimateDays);
        exist.setSendTime(actualSendAt == null ? java.time.LocalDateTime.now() : actualSendAt);
        calcAndFillProfit(exist);
        transitionStatus(exist, STATUS_SHIPPED);
        rentalOrderRepository.updateById(exist);
        if (trackingNoSend == null || trackingNoSend.trim().isEmpty()) {
            rentalOrderRepository.update(null, new LambdaUpdateWrapper<RentalOrder>()
                    .eq(RentalOrder::getId, id).set(RentalOrder::getTrackingNoSend, null));
        }
    }

    /** 确认送达 → DELIVERED */
    @Transactional
    public void deliver(Long id) {
        RentalOrder exist = requireLockedOrderForMutation(id);
        transitionStatus(exist, STATUS_DELIVERED);
        rentalOrderRepository.updateById(exist);
    }

    /**
     * 确认客户自提：自提不是无物流的普通发货按钮，而是一笔已完成交接的履约事实。
     * 仍通过 CONFIRMED → SHIPPED → DELIVERED 两段既有状态机推进，以复用设备持有人和状态联动。
     */
    @Transactional
    public void confirmSelfPickup(Long id) {
        RentalOrder exist = requireLockedOrderForMutation(id);
        if (!PICKUP_METHOD_SELF.equals(normalizePickupMethod(exist.getPickupMethod()))) {
            throw new IllegalArgumentException("仅自提订单可确认已自提");
        }
        if (STATUS_DELIVERED.equals(exist.getStatus())) {
            return;
        }
        if (STATUS_SHIPPED.equals(exist.getStatus())) {
            transitionStatus(exist, STATUS_DELIVERED);
            auditLogService.record("租赁订单", "确认自提", "订单 " + exist.getOrderNo(),
                    "{\"orderId\":\"" + exist.getId() + "\",\"pickupMethod\":\"SELF\",\"toStatus\":\"DELIVERED\"}");
            return;
        }
        if (!STATUS_CONFIRMED.equals(exist.getStatus())) {
            throw new IllegalArgumentException("当前订单状态不支持确认自提");
        }
        int effectiveDays = normalizeEstimateDays(exist.getSendEstimateDays(), "发货时效", PICKUP_METHOD_SELF);
        com.dji.entity.XianguanjiaOrder xianguanjiaSnapshot = xianguanjiaOrderRepository.findByRentalOrderId(id);
        if (xianguanjiaSnapshot != null && !com.dji.service.scan.ScanMutationContext.remoteHandled(id)) {
            // 闲管家已关联订单走其「无需物流发货」同步；失败时事务不会推进本地状态。
            xianguanjiaOrderSyncService.ship(xianguanjiaSnapshot.getOrderNo(), null, null, null, null);
        }
        exist.setTrackingNoSend(null);
        exist.setSendEstimateDays(effectiveDays);
        exist.setSendTime(LocalDateTime.now());
        transitionStatus(exist, STATUS_SHIPPED);
        transitionStatus(exist, STATUS_DELIVERED);
        auditLogService.record("租赁订单", "确认自提", "订单 " + exist.getOrderNo(),
                "{\"orderId\":\"" + exist.getId() + "\",\"pickupMethod\":\"SELF\",\"fromStatus\":\"CONFIRMED\",\"toStatus\":\"DELIVERED\"}");
    }

    /**
     * 物流任务专用送达入口。该入口不依赖登录上下文，但只允许把现场仍匹配的 SHIPPED 订单推进一次。
     * 查询物流发生在事务外；这里按设备 -> 订单的既有顺序加锁并二次校验，防止扫描期间换单号、换设备、
     * 删除/取消订单，或与人工送达并发时发生状态回退。
     */
    @Transactional
    public boolean autoDeliverFromLogistics(Long id, Long expectedEquipmentId, String expectedTrackingNo) {
        if (id == null || expectedEquipmentId == null || expectedTrackingNo == null
                || expectedTrackingNo.trim().isEmpty()) {
            return false;
        }
        RentalOrder snapshot = rentalOrderRepository.findById(id);
        if (!matchesAutomaticDelivery(snapshot, expectedEquipmentId, expectedTrackingNo)) {
            return false;
        }
        lockEquipmentRowsForOrderMutation(snapshot.getEquipmentId(), snapshot.getEquipmentId(), false);
        RentalOrder locked = rentalOrderRepository.findByIdForUpdate(id);
        if (!matchesAutomaticDelivery(locked, expectedEquipmentId, expectedTrackingNo)) {
            return false;
        }
        transitionStatus(locked, STATUS_DELIVERED);
        return true;
    }

    private static boolean matchesAutomaticDelivery(RentalOrder order, Long expectedEquipmentId,
                                                     String expectedTrackingNo) {
        return order != null
                && !LegacyHistoryMutationGuard.isImported(order.getHistorySourceSite())
                && !Boolean.TRUE.equals(order.getDeleteStatus())
                && STATUS_SHIPPED.equals(order.getStatus())
                && expectedEquipmentId.equals(order.getEquipmentId())
                && order.getTrackingNoSend() != null
                && expectedTrackingNo.trim().equalsIgnoreCase(order.getTrackingNoSend().trim());
    }

    /** 归还设备 → RETURNING（填写退货单号） */
    @Transactional
    public void returnOrder(Long id, String trackingNoReturn, Integer returnEstimateDays) {
        RentalOrder exist = requireLockedOrderForMutation(id);
        if (directPlanService() != null && directPlanService().findPlannedOutgoingForUpdate(id) != null) {
            throw new IllegalArgumentException("本单已安排直发下一租客，请改用直发流程录入共享运单号");
        }
        int effectiveReturnEstimateDays = normalizeEstimateDays(returnEstimateDays, "退货时效", exist.getPickupMethod());
        exist.setTrackingNoReturn(trackingNoReturn == null || trackingNoReturn.trim().isEmpty()
                ? null : trackingNoReturn.trim());
        exist.setReturnEstimateDays(effectiveReturnEstimateDays);
        exist.setReturnTime(java.time.LocalDateTime.now());
        transitionStatus(exist, STATUS_RETURNING);
        rentalOrderRepository.updateById(exist);
        if (trackingNoReturn == null || trackingNoReturn.trim().isEmpty()) {
            rentalOrderRepository.update(null, new LambdaUpdateWrapper<RentalOrder>()
                    .eq(RentalOrder::getId, id).set(RentalOrder::getTrackingNoReturn, null));
        }
    }

    /** 更新物流单号（不改订单状态，仅更新单号字段） */
    @Transactional
    public void updateTrackingNo(Long id, String trackingNoSend, String trackingNoReturn) {
        RentalOrder exist = requireLockedOrderForMutation(id);
        requireEditableOrder(exist);
        RentalOrder update = new RentalOrder();
        update.setId(id);
        if (trackingNoSend != null) {
            update.setTrackingNoSend(trackingNoSend);
        }
        if (trackingNoReturn != null) {
            update.setTrackingNoReturn(trackingNoReturn);
        }
        rentalOrderRepository.updateById(update);
    }

    /**
     * 取这台设备上「本单之后的下一单」，供直发时展示与校验。
     *
     * <p>排序口径与运营计划的相邻租客一致：开始日期 → 结束日期 → id，
     * 两处若各写一套，运营在计划页看到的下一位和直发时选中的可能不是同一单。</p>
     */
    public RentalOrder findNextRenterOrder(Long orderId) {
        RentalOrder current = requireAccessibleOrder(orderId);
        if (current.getEquipmentId() == null || current.getStartDate() == null) {
            return null;
        }
        List<RentalOrder> timeline = rentalOrderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                        .eq(RentalOrder::getEquipmentId, current.getEquipmentId())
                        .eq(RentalOrder::getDeleteStatus, false)
                        .ne(RentalOrder::getStatus, STATUS_CANCELLED))
                .stream()
                .filter(o -> o.getStartDate() != null)
                .sorted(Comparator.comparing(RentalOrder::getStartDate)
                        .thenComparing(RentalOrder::getEndDate, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(RentalOrder::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .collect(java.util.stream.Collectors.toList());
        for (int i = 0; i < timeline.size(); i++) {
            if (java.util.Objects.equals(orderId, timeline.get(i).getId())) {
                return i + 1 < timeline.size() ? timeline.get(i + 1) : null;
            }
        }
        return null;
    }

    /**
     * 租客直发下一单：机器不回仓库，由本单客户直接寄给下一位客户。
     *
     * <p>做两件事，缺一不可：</p>
     * <ul>
     *   <li>下一单按正常发货处理——机器确实已经在寄往那位客户的路上了；</li>
     *   <li>本单<b>不完结</b>，只打一个直发标记。机器还没验过，
     *       万一下一位客户收到发现有损伤，责任在本单客户，
     *       免押担保必须留着才能扣款。</li>
     * </ul>
     *
     * <p>本单会一直停在退货中，直到有人真正验过机。那两个直发字段是它
     * 停在那里的唯一解释——不落库的话，运营看到一张卡住的单只能猜。</p>
     */
    @Transactional
    public void directShipToNext(Long orderId, Long nextOrderId, String trackingNo, Integer sendEstimateDays) {
        directShipToNext(orderId, nextOrderId, trackingNo, sendEstimateDays, null, null, null);
    }

    /** 重载：下一单来自闲管家店铺且需要闲管家快递公司/发货地址信息时用这个。 */
    @Transactional
    public void directShipToNext(Long orderId, Long nextOrderId, String trackingNo, Integer sendEstimateDays,
                                  String xianguanjiaExpressCode, String xianguanjiaExpressName,
                                  Long xianguanjiaSenderAddressId) {
        directShipToNext(orderId, nextOrderId, null, trackingNo, sendEstimateDays, null, null,
                xianguanjiaExpressCode, xianguanjiaExpressName, xianguanjiaSenderAddressId);
    }

    /** 已保存直发计划的联动执行入口。 */
    @Transactional
    public void directShipToNext(Long orderId, Long nextOrderId, Long directShipPlanId,
                                 String trackingNo, Integer sendEstimateDays, Integer returnEstimateDays,
                                 BigDecimal sendCost, String xianguanjiaExpressCode,
                                 String xianguanjiaExpressName, Long xianguanjiaSenderAddressId) {
        directShipToNextInternal(orderId, nextOrderId, directShipPlanId, trackingNo, sendEstimateDays,
                returnEstimateDays, sendCost, null, null, false, xianguanjiaExpressCode,
                xianguanjiaExpressName, xianguanjiaSenderAddressId);
    }

    /** 已保存直发计划的兼容联动入口，实际发出日期沿用业务当天。 */
    @Transactional
    public void directShipToNext(Long orderId, Long nextOrderId, Long directShipPlanId,
                                 String trackingNo, Integer sendEstimateDays, Integer returnEstimateDays,
                                 BigDecimal sendCost, LocalDate expectedDeliveryDate,
                                 String xianguanjiaExpressCode, String xianguanjiaExpressName,
                                 Long xianguanjiaSenderAddressId) {
        directShipToNext(orderId, nextOrderId, directShipPlanId, trackingNo, sendEstimateDays,
                returnEstimateDays, sendCost, LocalDate.now(DirectShipHandoffPolicy.BUSINESS_ZONE), expectedDeliveryDate,
                xianguanjiaExpressCode, xianguanjiaExpressName, xianguanjiaSenderAddressId);
    }

    /** 已保存直发计划的联动执行入口，支持运营补录实际发出日期与确认预计送达日期。 */
    @Transactional
    public void directShipToNext(Long orderId, Long nextOrderId, Long directShipPlanId,
                                 String trackingNo, Integer sendEstimateDays, Integer returnEstimateDays,
                                 BigDecimal sendCost, LocalDate actualShipDate, LocalDate expectedDeliveryDate,
                                 String xianguanjiaExpressCode, String xianguanjiaExpressName,
                                 Long xianguanjiaSenderAddressId) {
        directShipToNextInternal(orderId, nextOrderId, directShipPlanId, trackingNo, sendEstimateDays,
                returnEstimateDays, sendCost, actualShipDate, expectedDeliveryDate, true, xianguanjiaExpressCode,
                xianguanjiaExpressName, xianguanjiaSenderAddressId);
    }

    private void directShipToNextInternal(Long orderId, Long nextOrderId, Long directShipPlanId,
                                          String trackingNo, Integer sendEstimateDays, Integer returnEstimateDays,
                                          BigDecimal sendCost, LocalDate actualShipDate, LocalDate expectedDeliveryDate,
                                          boolean expectedDeliveryRequired,
                                          String xianguanjiaExpressCode, String xianguanjiaExpressName,
                                          Long xianguanjiaSenderAddressId) {
        if (orderId == null || nextOrderId == null) {
            throw new IllegalArgumentException("直发的上一单与下一单不能为空");
        }
        if (Objects.equals(orderId, nextOrderId)) {
            throw new IllegalArgumentException("直发的上一单与下一单不能相同");
        }
        RentalOrder currentSnapshot = requireAccessibleOrder(orderId);
        RentalOrder nextSnapshot = requireAccessibleOrder(nextOrderId);
        // 固定按设备ID、订单ID升序加锁，再锁直发计划，和排程保存保持同一顺序。
        lockEquipmentRowsForOrderMutation(currentSnapshot.getEquipmentId(), nextSnapshot.getEquipmentId(), false);
        List<Long> directOrderIds = new ArrayList<>(Arrays.asList(orderId, nextOrderId));
        Collections.sort(directOrderIds);
        Map<Long, RentalOrder> lockedOrders = new HashMap<>();
        for (Long directOrderId : directOrderIds) {
            lockedOrders.put(directOrderId, requireAccessibleOrderForUpdate(directOrderId));
        }
        RentalOrder current = lockedOrders.get(orderId);
        RentalOrder next = lockedOrders.get(nextOrderId);
        if (!Objects.equals(currentSnapshot.getEquipmentId(), current.getEquipmentId())
                || !Objects.equals(nextSnapshot.getEquipmentId(), next.getEquipmentId())) {
            throw new IllegalStateException("直发订单设备已被其他操作修改，请刷新后重试");
        }
        if (!StringUtils.hasText(trackingNo)) {
            throw new IllegalArgumentException("请填写寄给下一位客户的快递单号");
        }
        String normalizedTrackingNo = trackingNo.trim();
        // 必须是同一台设备，否则就是选错了单——直发的前提就是「同一台机器换个人」
        if (!java.util.Objects.equals(current.getEquipmentId(), next.getEquipmentId())) {
            throw new IllegalArgumentException("下一单不是同一台设备，无法直发");
        }

        if (current.getDirectShipToOrderId() != null) {
            boolean sameExecutionDates = expectedDeliveryRequired
                    ? directPlanService() != null && directPlanService().isExecutedEdgeForUpdate(
                    directShipPlanId, current, next, actualShipDate, expectedDeliveryDate)
                    : directPlanService() != null && directPlanService().isExecutedEdgeForUpdate(
                    directShipPlanId, current, next);
            boolean sameResult = Objects.equals(current.getDirectShipToOrderId(), nextOrderId)
                    && normalizedTrackingNo.equals(current.getTrackingNoReturn())
                    && normalizedTrackingNo.equals(next.getTrackingNoSend())
                    && sameExecutionDates;
            if (sameResult) return;
            throw new IllegalArgumentException("本单已经直发过了，且提交信息与已执行记录不一致");
        }
        if (expectedDeliveryRequired && actualShipDate == null) {
            throw new IllegalArgumentException("请确认实际发出日期");
        }
        if (expectedDeliveryRequired && expectedDeliveryDate == null) {
            throw new IllegalArgumentException("请确认预计送达日期");
        }
        if (directShipPlanId == null) {
            throw new IllegalArgumentException("仅排机看板绿色直发计划可执行直发，请按普通寄回和仓库发货处理");
        }
        if (!STATUS_DELIVERED.equals(current.getStatus())) {
            throw new IllegalArgumentException("上一单需为已送达且尚未寄回，才能执行直发");
        }
        if (DirectShipHandoffPolicy.hasOrdinaryReturnStarted(current)) {
            throw new IllegalArgumentException("上一单已登记普通寄回，不能再执行直发");
        }
        if (!STATUS_CONFIRMED.equals(next.getStatus())) {
            throw new IllegalArgumentException("下一单当前状态需为已确认，请先确认并通过档期校验后再接收直发");
        }
        EquipmentDirectShipPlan acceptedPlan = directPlanService() == null
                ? null : directPlanService().requirePlannedEdgeForUpdate(directShipPlanId, current, next);
        if (acceptedPlan == null) {
            throw new IllegalArgumentException("直发计划已失效，请刷新运营计划");
        }
        if (sfShipmentRepository != null && sfShipmentRepository.findActiveByOrderIdForUpdate(nextOrderId) != null) {
            throw new IllegalArgumentException("下一单已有活动顺丰寄件，请先核实并取消仓库寄件后再直发");
        }
        LocalDateTime submissionTime = LocalDateTime.now(DirectShipHandoffPolicy.BUSINESS_ZONE);
        LocalDate actualDate = actualShipDate == null ? submissionTime.toLocalDate() : actualShipDate;
        LocalDateTime actualShipAt = actualDate.equals(submissionTime.toLocalDate())
                ? submissionTime : actualDate.atTime(submissionTime.toLocalTime());
        int effectiveSendEstimateDays;
        int effectiveReturnEstimateDays;
        if (expectedDeliveryDate != null) {
            int directTransitDays = directPlanService().validateActualDirectShipWithExpectedDelivery(
                    current, next, expectedDeliveryDate, actualShipAt);
            // 直发只有一段真实运输，上一单寄回与下一单寄出必须回写同一实际时效。
            effectiveSendEstimateDays = directTransitDays;
            effectiveReturnEstimateDays = directTransitDays;
        } else {
            effectiveSendEstimateDays = normalizeEstimateDays(sendEstimateDays, "发货时效", next.getPickupMethod());
            effectiveReturnEstimateDays = normalizeEstimateDays(returnEstimateDays, "退货时效", current.getPickupMethod());
            current.setReturnEstimateDays(effectiveReturnEstimateDays);
            directPlanService().validateActualDirectShip(current, next, effectiveSendEstimateDays, LocalDate.now());
        }
        current.setReturnEstimateDays(effectiveReturnEstimateDays);

        if (STATUS_RETURNING.equals(current.getStatus()) && StringUtils.hasText(current.getTrackingNoReturn())
                && !normalizedTrackingNo.equals(current.getTrackingNoReturn().trim())) {
            throw new IllegalArgumentException("上一单已登记其他寄回单号，请核实后再执行直发");
        }
        current.setTrackingNoReturn(normalizedTrackingNo);
        if (current.getReturnTime() == null) current.setReturnTime(actualShipAt);
        if (STATUS_DELIVERED.equals(current.getStatus())) {
            transitionStatus(current, STATUS_RETURNING);
        } else {
            rentalOrderRepository.updateById(current);
        }

        // 下一单走正常发货：状态机、设备状态、持有人的副作用都要跑，不能绕过
        BigDecimal effectiveSendCost = sendCost == null ? new BigDecimal("8.00") : sendCost;
        sendInternal(nextOrderId, normalizedTrackingNo, effectiveSendEstimateDays, effectiveSendCost,
                xianguanjiaExpressCode, xianguanjiaExpressName, xianguanjiaSenderAddressId, true, actualShipAt);

        // 本单只打标记，状态保持退货中
        current.setDirectShipToOrderId(nextOrderId);
        current.setDirectShipAt(actualShipAt);
        rentalOrderRepository.updateById(current);
        if (expectedDeliveryDate == null) {
            // 兼容仍在使用旧内部重载的调用方；新直发接口始终传入人工确认日期。
            directPlanService().markExecuted(acceptedPlan);
        } else {
            directPlanService().markExecuted(acceptedPlan, actualDate, expectedDeliveryDate);
        }
        auditLogService.record("租赁订单", "执行直发", "订单 " + current.getOrderNo(),
                "{\"directShipPlanId\":" + directShipPlanId
                        + ",\"fromOrderId\":" + orderId + ",\"toOrderId\":" + nextOrderId
                        + ",\"actualShipDate\":\"" + actualDate + "\""
                        + ",\"expectedDeliveryDate\":\"" + (expectedDeliveryDate == null ? "" : expectedDeliveryDate) + "\""
                        + ",\"operatedAt\":\"" + submissionTime + "\""
                        + ",\"transitDays\":" + effectiveSendEstimateDays
                        + ",\"sendCost\":" + effectiveSendCost + "}");
    }

    /** Read-only local closeout gate BEFORE touching an irreversible deposit. */
    @Transactional(readOnly = true)
    public void preflightComplete(Long id, Long holderUserId) {
        RentalOrder order = requireAccessibleOrder(id);
        if (!STATUS_COMPLETED.equals(order.getStatus())
                && !OrderStatusRules.isTransitionAllowed(order.getStatus(), STATUS_COMPLETED)) {
            throw new IllegalArgumentException("当前订单状态不支持完成");
        }
        // Preserve legacy idempotent completion and direct-shipment holder behavior.
        if (!STATUS_COMPLETED.equals(order.getStatus()) && currentHoldingOrder(order.getEquipmentId(), id) == null) {
            resolveHolderUser(holderUserId);
        }
    }

    /** 完成订单 → COMPLETED，同时计算并回写利润 */
    @Transactional
    public void complete(Long id) {
        complete(id, null);
    }

    /** 完成订单 → COMPLETED，同时计算并回写利润，设备持有人归还给指定员工 */
    @Transactional
    public void complete(Long id, Long holderUserId) {
        RentalOrder exist = requireLockedOrderForMutation(id);
        calcAndFillProfit(exist);
        transitionStatus(exist, STATUS_COMPLETED, holderUserId);
    }

    /** 获取订单利润计算明细（含归属人、描述文案） */
    public ProfitDetailVO getProfitDetail(Long id) {
        RentalOrder order = requireAccessibleOrder(id);
        OrderProfitBreakdown breakdown = orderProfitCalculator.calculate(order, true);

        ProfitDetailVO vo = new ProfitDetailVO();
        // 明细里的「总租金」必须是实收（租金 + 配件），和利润公式的基数一致。
        // 只报租金的话，A、D 两行会出现「140 × 1.6% 却算进了按 160 得出的利润」这种自相矛盾
        BigDecimal revenue = OrderAmounts.revenue(order);
        vo.setTotalRentalFee(revenue);
        vo.setAccessoryFee(OrderAmounts.nvl(order.getAccessoryFee()));
        vo.setSendCost(order.getSendCost());
        vo.setNiuniuCost(order.getNiuniuCost());
        vo.setOrderProfit(order.getOrderProfit());
        vo.setDepositFeeRate(order.getDepositFeeRate());
        vo.setDepositRateCost(breakdown.getDepositRateCost());
        vo.setDepositFixedFee(breakdown.getDepositFixedFee());
        BigDecimal rate = order.getDepositFeeRate();
        BigDecimal fixedFee = breakdown.getDepositFixedFee();
        String depositPlatformLabel = order.getDepositPlatformMerchantName() != null
                ? order.getDepositPlatformMerchantName() : order.getDepositPlatformName();
        if (rate != null && rate.compareTo(BigDecimal.ZERO) > 0 && fixedFee.compareTo(BigDecimal.ZERO) > 0) {
            vo.setADesc(revenue + " × " + rate.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString()
                    + "% + ¥" + fixedFee.toPlainString() + "/单（" + (depositPlatformLabel == null ? "免押平台" : depositPlatformLabel) + "）");
        } else if (rate != null && rate.compareTo(BigDecimal.ZERO) > 0) {
            vo.setADesc(revenue + " × " + rate.multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP)
                    + "%（" + (depositPlatformLabel == null ? "免押平台" : depositPlatformLabel) + "）");
        } else if (fixedFee.compareTo(BigDecimal.ZERO) > 0) {
            vo.setADesc("¥" + fixedFee.toPlainString() + "/单固定免押费用（"
                    + (depositPlatformLabel == null ? "免押平台" : depositPlatformLabel) + "）");
        } else {
            vo.setADesc("-");
        }
        vo.setDepositPlatformName(order.getDepositPlatformName());
        vo.setDepositPlatformMerchantName(order.getDepositPlatformMerchantName());
        vo.setCashCost(order.getCashCost());
        vo.setFeeRate(order.getPlatformFeeRate());
        BigDecimal feeRate = order.getPlatformFeeRate();
        if (feeRate != null && feeRate.compareTo(BigDecimal.ZERO) > 0) {
            vo.setDDesc(revenue + " × " + feeRate.multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP) + "%（" + (order.getPlatformMerchantName() != null ? order.getPlatformMerchantName() : order.getPlatformName()) + "）");
        } else {
            vo.setDDesc("-");
        }
        vo.setPlatformName(order.getPlatformName());
        vo.setPlatformMerchantName(order.getPlatformMerchantName());
        vo.setIncomeUserName(getUserName(resolveUserId(order.getIncomeUserId(), order.getCreateUser())));
        vo.setExpressUserName(getUserName(resolveUserId(order.getExpressUserId(), order.getCreateUser())));
        vo.setDepositFeeUserName(getUserName(resolveUserId(order.getDepositFeeUserId(), order.getCreateUser())));
        vo.setSoftwareFeeUserName(getUserName(resolveUserId(order.getSoftwareFeeUserId(), order.getCreateUser())));
        // 推广佣金
        vo.setPromoterCommission(order.getPromoterCommission());
        vo.setPromoterName(order.getPromoterName());
        vo.setPromoterCommissionRate(order.getPromoterCommissionRate());
        vo.setPromoterCommissionUserName(getUserName(order.getPromoterCommissionUserId()));
        if (order.getPromoterCommission() != null && order.getPromoterCommission().compareTo(BigDecimal.ZERO) > 0
                && order.getPromoterCommissionRate() != null && order.getTotalRentalFee() != null) {
            vo.setEDesc(order.getTotalRentalFee() + " × " + order.getPromoterCommissionRate().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP) + "%（" + (order.getPromoterName() != null ? order.getPromoterName() : "推广员") + "）");
        } else {
            vo.setEDesc("-");
        }
        return vo;
    }

    /** 计算并填充利润字段（不持久化，只设值） */
    public void calcAndFillProfit(RentalOrder order) {
        orderProfitCalculator.fill(order);
    }

    private static void inheritProfitInputs(RentalOrder update, RentalOrder existing) {
        if (update.getTotalRentalFee() == null) update.setTotalRentalFee(existing.getTotalRentalFee());
        if (update.getAccessoryFee() == null) update.setAccessoryFee(existing.getAccessoryFee());
        if (update.getSendCost() == null) update.setSendCost(existing.getSendCost());
        if (update.getPlatformFeeRate() == null) update.setPlatformFeeRate(existing.getPlatformFeeRate());
        if (update.getPromoterCommissionRate() == null) update.setPromoterCommissionRate(existing.getPromoterCommissionRate());
        if (update.getPromoterCommission() == null) update.setPromoterCommission(existing.getPromoterCommission());
        if (update.getDepositFeeRate() == null) update.setDepositFeeRate(existing.getDepositFeeRate());
        if (update.getDepositFixedFee() == null) update.setDepositFixedFee(existing.getDepositFixedFee());
    }

    /** 取绑定用户 ID，为 null 时 fallback createUser */
    private Long resolveUserId(Long userId, Long createUser) {
        return userId != null ? userId : createUser;
    }

    /** 根据用户 ID 查姓名 */
    private String getUserName(Long userId) {
        if (userId == null) return null;
        User user = userRepository.selectById(userId);
        if (user == null) return String.valueOf(userId);
        return user.getName() != null ? user.getName() : user.getUsername();
    }

    /** 通用状态更新（用于前台直接切换状态，如 PENDING → CONFIRMED） */
    @Transactional
    public void updateStatus(Long id, String status) {
        updateStatus(id, status, null);
    }

    @Transactional
    public void updateStatus(Long id, String status, EquipmentRecommendationSelectionDTO selection) {
        RentalOrder snapshot = requireAccessibleOrder(id);
        RentalOrder exist = lockOrderAfterEquipmentSnapshot(snapshot, snapshot.getEquipmentId(), false);
        rejectPlannedDirectStatusBypass(exist, status);
        boolean confirming = STATUS_PENDING.equals(exist.getStatus()) && STATUS_CONFIRMED.equals(status);
        EquipmentRecommendationSelectionDTO effectiveSelection = selection;
        if (confirming && effectiveSelection == null && directPlanService() != null) {
            // Editing a pending order persists an explicitly adopted handoff as DRAFT.
            // The list-page confirm action is a separate request without the form DTO,
            // so recover that locked choice and validate it against the fresh schedule.
            effectiveSelection = directPlanService().findSavedSelectionForUpdate(exist);
        }
        EquipmentRecommendationEvaluator.Assessment accepted = null;
        if (confirming && recommendationService() != null) {
            accepted = recommendationService().validateSelection(exist, effectiveSelection);
        }
        transitionStatus(exist, status, null, confirming);
        if (confirming && directPlanService() != null) {
            if (effectiveSelection != null) directPlanService().replacePlannedEdges(exist, accepted);
            else directPlanService().invalidateRelated(exist.getId(), "订单确认时未采用直发方案");
        }
    }

    /**
     * 已保存的直发计划只能由原子直发接口执行，不能通过通用状态更新伪造单边发货/寄回。
     */
    private void rejectPlannedDirectStatusBypass(RentalOrder order, String targetStatus) {
        if (order == null || targetStatus == null || targetStatus.equals(order.getStatus())
                || directPlanService() == null) {
            return;
        }
        if (STATUS_SHIPPED.equals(targetStatus)
                && directPlanService().findPlannedIncomingForUpdate(order.getId()) != null) {
            throw new IllegalArgumentException("该订单已安排上一租客直发，请录入直发单号，仓库不要重复发货");
        }
        if (STATUS_RETURNING.equals(targetStatus)
                && directPlanService().findPlannedOutgoingForUpdate(order.getId()) != null) {
            throw new IllegalArgumentException("本单已安排直发下一租客，请改用直发流程录入共享运单号");
        }
    }

    private RentalOrder requireLockedOrderForMutation(Long id) {
        RentalOrder snapshot = requireAccessibleOrder(id);
        LegacyHistoryMutationGuard.assertOrderMutable(snapshot);
        return lockOrderAfterEquipmentSnapshot(snapshot, snapshot.getEquipmentId(), false);
    }

    private boolean isStatusOnlyUpdate(RentalOrderDTO dto) {
        return BeanUtil.beanToMap(dto).entrySet().stream().noneMatch(entry ->
                entry.getValue() != null && !"id".equals(entry.getKey()) && !"status".equals(entry.getKey()));
    }

    private boolean canEditCompletedOrders() {
        return SecurityUtils.getCurrentUserId() != null && SecurityUtils.isAdmin();
    }

    private void requireEditableOrder(RentalOrder order) {
        LegacyHistoryMutationGuard.assertOrderMutable(order);
        if (STATUS_COMPLETED.equals(order.getStatus()) && !canEditCompletedOrders()) {
            throw new IllegalStateException("已完结订单仅超级管理员可编辑，请刷新订单列表");
        }
    }

    private void attachEditCapabilities(List<RentalOrder> orders) {
        boolean allowed = canEditCompletedOrders();
        orders.forEach(order -> order.setCompletedEditAllowed(allowed));
    }

    private void transitionStatus(RentalOrder order, String targetStatus) {
        transitionStatus(order, targetStatus, null, false);
    }

    private void transitionStatus(RentalOrder order, String targetStatus, Long holderUserId) {
        transitionStatus(order, targetStatus, holderUserId, false);
    }

    private void transitionStatus(RentalOrder order, String targetStatus, Long holderUserId,
                                  boolean confirmationScheduleValidated) {
        transitionStatus(order, targetStatus, holderUserId, confirmationScheduleValidated, order.getEquipmentId());
    }

    private void transitionStatus(RentalOrder order, String targetStatus, Long holderUserId,
                                  boolean confirmationScheduleValidated, Long finalEquipmentId) {
        if (targetStatus == null || targetStatus.trim().isEmpty()) {
            throw new IllegalArgumentException("订单状态不能为空");
        }
        String currentStatus = order.getStatus();
        if (currentStatus == null) {
            throw new IllegalArgumentException("订单当前状态异常");
        }
        if (currentStatus.equals(targetStatus)) {
            // 幂等完成/取消也顺手清理早期版本遗留的 PLANNED 计划。
            if ((STATUS_CANCELLED.equals(targetStatus) || STATUS_COMPLETED.equals(targetStatus))
                    && directPlanService() != null) {
                directPlanService().invalidateRelated(order.getId(), STATUS_CANCELLED.equals(targetStatus)
                        ? "关联订单已取消" : "关联订单已完成，直发计划失效");
            }
            return;
        }
        boolean completedCancellation = STATUS_COMPLETED.equals(currentStatus)
                && STATUS_CANCELLED.equals(targetStatus) && canEditCompletedOrders();
        if (!completedCancellation && !OrderStatusRules.isTransitionAllowed(currentStatus, targetStatus)) {
            throw new IllegalArgumentException("订单状态不允许从" + currentStatus + "变更为" + targetStatus);
        }

        if (STATUS_CANCELLED.equals(targetStatus)) {
            sfShipmentCancellationGuard.assertNoActiveShipment(order.getId());
        }

        if (STATUS_PENDING.equals(currentStatus) && STATUS_CONFIRMED.equals(targetStatus)) {
            Equipment confirmationEquipment = equipmentRepository.findByIdForUpdate(finalEquipmentId);
            if (confirmationEquipment == null) throw new IllegalArgumentException("设备不存在");
            assertEquipmentAssignable(confirmationEquipment);
            if (!confirmationScheduleValidated && recommendationService() != null) {
                recommendationService().validateSelection(order, null);
            }
            ensureConfirmationMerchantSnapshots(order);
            assignConfirmationOwnership(order, SecurityUtils.getCurrentUserId(),
                    order.getIncomeUserId(), order.getDepositFeeUserId());
        }

        order.setStatus(targetStatus);
        if (STATUS_CANCELLED.equals(targetStatus)) {
            order.setCancelledAt(LocalDateTime.now());
        }
        if (STATUS_CANCELLED.equals(targetStatus) || STATUS_COMPLETED.equals(targetStatus)) {
            if (directPlanService() != null) {
                directPlanService().invalidateRelated(order.getId(), STATUS_CANCELLED.equals(targetStatus)
                        ? "关联订单已取消" : "关联订单已完成，直发计划失效");
            }
        }
        rentalOrderRepository.updateById(order);
        if(STATUS_PENDING.equals(currentStatus)&&STATUS_CONFIRMED.equals(targetStatus)&&payrollCommission!=null)payrollCommission.recordConfirmation(order.getId(),order.getCreateUser());
        if (completedCancellation) {
            // 完结和取消都不占档；历史纠错不再驱动设备状态/持有人，也不调用免押或退款。
            auditLogService.record("租赁订单", "取消", "订单 " + order.getOrderNo(),
                    "{\"orderId\":\"" + order.getId() + "\",\"operatorId\":\""
                            + SecurityUtils.getCurrentUserId() + "\",\"fromStatus\":\"COMPLETED\",\"toStatus\":\"CANCELLED\"}");
        } else {
            syncEquipmentStatusByOrder(order, holderUserId);
        }
    }

    private boolean isStatusTransitionAllowed(String fromStatus, String toStatus) {
        return OrderStatusRules.isTransitionAllowed(fromStatus, toStatus);
    }

    private void syncEquipmentStatusByOrder(RentalOrder order, Long holderUserId) {
        if (order == null || order.getEquipmentId() == null) {
            return;
        }
        Equipment equipment = equipmentRepository.selectById(order.getEquipmentId());
        if (equipment == null) {
            return;
        }
        if (!EquipmentStatusRules.isAutomatedMutationProtected(equipment.getStatus())) {
            updateEquipmentStatus(order.getEquipmentId(),
                    EquipmentRentalStatusPolicy.current(rentalOrderRepository, order.getEquipmentId()));
        }

        syncEquipmentHolderByOrder(order, holderUserId);
    }

    private void updateEquipmentStatus(Long equipmentId, String status) {
        equipmentRepository.update(null, new LambdaUpdateWrapper<Equipment>()
                .eq(Equipment::getId, equipmentId)
                .notIn(Equipment::getStatus, EquipmentStatusRules.MAINTENANCE, EquipmentStatusRules.BROKEN,
                        EquipmentStatusRules.DISABLED, EquipmentStatusRules.SOLD)
                .set(Equipment::getStatus, status));
    }

    private void syncEquipmentHolderByOrder(RentalOrder order, Long holderUserId) {
        if (STATUS_SHIPPED.equals(order.getStatus())) {
            updateEquipmentHolder(order.getEquipmentId(), HOLDER_CUSTOMER, null, order.getCustomerName());
            return;
        }
        if (STATUS_COMPLETED.equals(order.getStatus())) {
            // 完成订单不代表机器回到了仓库：常见的是从上一位客户直接寄给下一位客户，
            // 运营只是事后补点这一下。此时若把持有人改成操作的员工，设备档案就会显示错误的名字。
            // 先看有没有别的订单此刻正握着这台机器，有就记那位客户。
            RentalOrder holdingOrder = currentHoldingOrder(order.getEquipmentId(), order.getId());
            if (holdingOrder != null) {
                updateEquipmentHolder(order.getEquipmentId(), HOLDER_CUSTOMER, null, holdingOrder.getCustomerName());
                return;
            }
            User holder = resolveHolderUser(holderUserId);
            updateEquipmentHolder(order.getEquipmentId(), HOLDER_EMPLOYEE, holder.getId(), getUserDisplayName(holder));
        }
    }

    /**
     * 这台设备此刻是否已经在另一位客户手上（排除本单）。
     * <p>口径与 EquipmentHolderSyncTask 一致，都走 {@link EquipmentHolderResolver}，
     * 免得「完成那一刻」和「下一次定时任务」算出两个不同的持有人。</p>
     */
    private RentalOrder currentHoldingOrder(Long equipmentId, Long excludeOrderId) {
        if (equipmentId == null) {
            return null;
        }
        List<RentalOrder> others = rentalOrderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getEquipmentId, equipmentId)
                .ne(excludeOrderId != null, RentalOrder::getId, excludeOrderId)
                .eq(RentalOrder::getDeleteStatus, false)
                .in(RentalOrder::getStatus, RENTAL_ACTIVE_STATUSES));
        return equipmentHolderResolver.resolveHolderOrder(others, LocalDate.now());
    }

    private User resolveHolderUser(Long holderUserId) {
        Long resolvedUserId = holderUserId != null ? holderUserId : SecurityUtils.getCurrentUserId();
        if (resolvedUserId == null) {
            throw new IllegalArgumentException("请选择设备持有人");
        }
        User user = userRepository.findById(resolvedUserId);
        if (user == null || Boolean.FALSE.equals(user.getStatus())) {
            throw new IllegalArgumentException("持有人不存在或已禁用");
        }
        return user;
    }

    private void updateEquipmentHolder(Long equipmentId, String holderType, Long holderUserId, String holderName) {
        equipmentRepository.update(null, new UpdateWrapper<Equipment>()
                .eq("id", equipmentId)
                .set("current_holder_type", holderType)
                .set("current_holder_user_id", holderUserId)
                .set("current_holder_name", holderName));
    }

    private String getUserDisplayName(User user) {
        return user.getName() != null && !user.getName().trim().isEmpty()
                ? user.getName()
                : user.getUsername();
    }

    private boolean hasOtherActiveRentalOrder(Long equipmentId, Long excludeOrderId) {
        LambdaQueryWrapper<RentalOrder> check = new LambdaQueryWrapper<>();
        check.eq(RentalOrder::getEquipmentId, equipmentId)
                .ne(excludeOrderId != null, RentalOrder::getId, excludeOrderId)
                .in(RentalOrder::getStatus, RENTAL_ACTIVE_STATUSES)
                .eq(RentalOrder::getDeleteStatus, false);
        return rentalOrderRepository.selectCount(check) > 0;
    }

    private boolean isRentalStatus(String status) {
        return RENTAL_ACTIVE_STATUSES.contains(status);
    }

    private boolean isTerminalStatus(String status) {
        return STATUS_COMPLETED.equals(status) || STATUS_CANCELLED.equals(status);
    }

    /**
     * 公开创建订单（闲鱼客户用，无需登录）。
     * 自动生成订单号，状态默认为 PENDING（待确认）。
     * 如有推广码，自动匹配推广员并应用涨价/佣金。
     */
    @Transactional
    public RentalOrder createPublicOrder(RentalOrderDTO dto) {
        return createPublicOrder(dto, null);
    }

    @Transactional
    public RentalOrder createPublicOrder(RentalOrderDTO dto, String payloadHash) {
        RentalOrder order = new RentalOrder();
        order.setOrderNo(generateOrderNo());
        order.setEquipmentId(dto.getEquipmentId() != null ? dto.getEquipmentId() : 0L);
        order.setEquipmentName(dto.getEquipmentName());
        order.setCustomerName(dto.getCustomerName());
        order.setUserNickname(dto.getUserNickname());
        order.setCustomerMobile(dto.getCustomerMobile());
        // 闲鱼下单 agent 自动回填店铺/买家昵称；本系统内部同步（闲鱼卖家订单/闲管家）走各自的同步服务，不经过这条公开下单路径
        order.setSourceShopName(dto.getSourceShopName());
        order.setXianyuBuyerNick(dto.getXianyuBuyerNick());
        order.setStartDate(dto.getStartDate());
        order.setEndDate(dto.getEndDate());
        order.setRentalDays(dto.getRentalDays());
        order.setDepositType(dto.getDepositType());
        // 公开入口可以传商户 ID；名称、费率和归属仍由服务端商户档案覆盖。
        order.setPlatformId(dto.getPlatformId());
        order.setPlatformMerchantId(dto.getPlatformMerchantId());
        order.setDepositPlatformId(dto.getDepositPlatformId());
        order.setDepositPlatformMerchantId(dto.getDepositPlatformMerchantId());
        String pickupMethod = normalizePickupMethod(dto.getPickupMethod());
        order.setPickupMethod(pickupMethod);
        Integer publicSendDays = dto.getSendEstimateDays();
        Integer publicReturnDays = dto.getReturnEstimateDays();
        if (publicSendDays != null && publicSendDays < 0) throw new IllegalArgumentException("发货时效必须大于等于0天");
        if (publicReturnDays != null && publicReturnDays < 0) throw new IllegalArgumentException("退货时效必须大于等于0天");
        // 公开邮寄入口传的是可信报价的在途天数，沿用原有 +1 排期口径；默认和短报价都不低于 2 天。
        if (PICKUP_METHOD_EXPRESS.equals(pickupMethod)) {
            publicSendDays = publicSendDays == null ? null : Math.max(2, publicSendDays + 1);
            publicReturnDays = publicReturnDays == null ? null : Math.max(2, publicReturnDays + 1);
        }
        order.setSendEstimateDays(normalizeEstimateDays(publicSendDays, "发货时效", pickupMethod));
        order.setReturnEstimateDays(normalizeEstimateDays(publicReturnDays, "退货时效", pickupMethod));
        order.setStatus("PENDING");
        order.setDepositStatus("PENDING");
        // 回填设备sn和设备名称
        Equipment equipment = equipmentRepository.findByIdForUpdate(order.getEquipmentId());
        if (equipment == null) {
            throw new RuntimeException("设备不存在 (ID=" + order.getEquipmentId() + ")");
        }
        assertEquipmentAssignable(equipment);
        order.setEquipmentSn(equipment.getSn());
        order.setEquipmentName(equipment.getName());
        if (order.getStartDate() == null || order.getEndDate() == null) {
            throw new IllegalArgumentException("租赁起止日期不能为空");
        }
        if (order.getEndDate().isBefore(order.getStartDate())) {
            throw new IllegalArgumentException("租赁结束日期不能早于开始日期");
        }
        // Public callers must never control the price basis independently of the reserved range.
        order.setRentalDays((int) (order.getEndDate().toEpochDay() - order.getStartDate().toEpochDay()) + 1);
        // 服务端计价：忽略客户端租金/押金/运费，按分类定价重算
        Map<String, Object> price = categoryService.calcPrice(
                equipment.getCategoryId(), order.getRentalDays(), null);
        Object baseTotal = price.get("baseTotal") != null ? price.get("baseTotal") : price.get("total");
        if (baseTotal == null) {
            throw new RuntimeException("无法计算租金，请检查分类定价");
        }
        order.setTotalRentalFee(new BigDecimal(baseTotal.toString()).setScale(2, RoundingMode.HALF_UP));
        Category category = categoryService.getById(equipment.getCategoryId());
        if (category != null) {
            BigDecimal deposit = category.getDepositAmount() != null
                    ? category.getDepositAmount()
                    : category.getDepositPrice();
            order.setDepositAmount(deposit);
        }
        // 运费仍可采用客户端时效报价（非租金攻击面），但若未传则置 0
        if (dto.getSendCost() != null && dto.getSendCost().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("寄件成本不能小于0");
        }
        order.setSendCost(dto.getSendCost() != null ? dto.getSendCost() : BigDecimal.ZERO);
        // 公开下单也走同一档期评估，不能绕过已确认的直发链路或运输时效。
        if (recommendationService() != null) {
            recommendationService().validateSelection(order, null);
        }
        checkConflict(order.getEquipmentId(), order.getStartDate(), order.getEndDate(), null);
        if (dto.getIdempotencyKey() != null && !dto.getIdempotencyKey().trim().isEmpty()) {
            order.setIdempotencyKey(dto.getIdempotencyKey().trim());
            order.setIdempotencyPayloadHash(payloadHash);
        }
        // 根据订单号前缀自动匹配平台
        autoSetPlatform(order);
        // 自动匹配免押平台
        autoSetDepositPlatform(order);
        // 处理推广码：匹配推广员，涨价后才是总租金
        if (dto.getPromoterCode() != null && !dto.getPromoterCode().isEmpty()) {
            Promoter promoter = promoterService.findByCode(dto.getPromoterCode());
            if (promoter != null && promoter.getMarkupRate() != null
                    && promoter.getMarkupRate().compareTo(BigDecimal.ZERO) > 0) {
                if (order.getTotalRentalFee() == null) {
                    throw new RuntimeException("租金金额不能为空");
                }
                BigDecimal baseFee = order.getTotalRentalFee();
                BigDecimal markupFactor = BigDecimal.ONE.add(promoter.getMarkupRate());
                BigDecimal markedUpFee = baseFee.multiply(markupFactor).setScale(2, RoundingMode.HALF_UP);
                order.setTotalRentalFee(markedUpFee);
            }
            order.setPromoterId(promoter != null ? promoter.getId() : null);
            order.setPromoterName(promoter != null ? promoter.getName() : null);
            order.setPromoterMarkupRate(promoter != null ? promoter.getMarkupRate() : null);
            order.setPromoterCommissionRate(promoter != null ? promoter.getCommissionRate() : null);
        }
        rentalOrderRepository.insert(order);
        // 公开订单创建人置空（MyBatis Plus 自动填充会填入当前登录用户 ID）
        rentalOrderRepository.update(null, new LambdaUpdateWrapper<RentalOrder>()
                .set(RentalOrder::getCreateUser, null)
                .set(RentalOrder::getExpressUserId, null)
                .eq(RentalOrder::getId, order.getId()));
        order.setCreateUser(null);
        // 回填推广佣金（需要在插入后计算，因为依赖于持久化的 totalRentalFee）
        if (order.getPromoterId() != null) {
            calcAndFillPromoterCommission(order);
            rentalOrderRepository.updateById(order);
        }
        return order;
    }

    public RentalOrder findByIdempotencyKey(String key) {
        if (key == null || key.trim().isEmpty()) return null;
        return rentalOrderRepository.findByIdempotencyKey(key.trim());
    }

    /** 计算并填充推广佣金 */
    private void calcAndFillPromoterCommission(RentalOrder order) {
        if (order.getPromoterCommissionRate() == null
                || order.getPromoterCommissionRate().compareTo(BigDecimal.ZERO) <= 0) {
            order.setPromoterCommission(BigDecimal.ZERO);
            return;
        }
        BigDecimal fee = order.getTotalRentalFee() != null ? order.getTotalRentalFee() : BigDecimal.ZERO;
        BigDecimal commission = fee.multiply(order.getPromoterCommissionRate()).setScale(2, RoundingMode.HALF_UP);
        order.setPromoterCommission(commission);
    }

    // ═══════════════════════════════════════════════
    //  私有方法
    // ═══════════════════════════════════════════════

    /** 加载订单并校验数据范围，防止按 ID 越权 */
    private RentalOrder requireAccessibleOrder(Long id) {
        RentalOrder order = rentalOrderRepository.findById(id);
        if (order == null) {
            throw new IllegalArgumentException("订单不存在");
        }
        if (!DataScope.canViewOrder(order)) {
            throw new IllegalArgumentException("无权限访问该订单");
        }
        return order;
    }

    /** 状态确认必须锁定最新订单行，避免与人工成本绑定或并发确认互相覆盖。 */
    private RentalOrder requireAccessibleOrderForUpdate(Long id) {
        RentalOrder order = rentalOrderRepository.findByIdForUpdate(id);
        if (order == null) {
            throw new IllegalArgumentException("订单不存在");
        }
        if (!DataScope.canViewOrder(order)) {
            throw new IllegalArgumentException("无权限访问该订单");
        }
        LegacyHistoryMutationGuard.assertOrderMutable(order);
        return order;
    }

    /**
     * 先锁快照中的设备及请求目标设备，再锁订单；锁定后复核设备引用，防止无锁读取期间被并发换机。
     */
    private RentalOrder lockOrderAfterEquipmentSnapshot(RentalOrder snapshot, Long requestedEquipmentId,
                                                         boolean requestedEquipmentMustBeActive) {
        lockEquipmentRowsForOrderMutation(
                snapshot.getEquipmentId(), requestedEquipmentId, requestedEquipmentMustBeActive);
        RentalOrder locked = requireAccessibleOrderForUpdate(snapshot.getId());
        if (!Objects.equals(snapshot.getEquipmentId(), locked.getEquipmentId())) {
            throw new IllegalStateException("订单设备已被其他操作修改，请重新加载后操作");
        }
        return locked;
    }

    /**
     * 按 ID 排序锁定旧设备与目标设备。历史旧设备可能已经软删除或物理缺失，此时不阻断订单取消/换机；
     * 与旧设备不同的新目标必须仍为有效设备。
     */
    private void lockEquipmentRowsForOrderMutation(Long historicalEquipmentId, Long requestedEquipmentId,
                                                    boolean requestedEquipmentMustBeActive) {
        List<Long> ids = new ArrayList<>();
        if (historicalEquipmentId != null && historicalEquipmentId > 0) ids.add(historicalEquipmentId);
        if (requestedEquipmentId != null && requestedEquipmentId > 0 && !ids.contains(requestedEquipmentId)) {
            ids.add(requestedEquipmentId);
        }
        Collections.sort(ids);
        for (Long id : ids) {
            boolean isNewRequiredTarget = requestedEquipmentMustBeActive
                    && Objects.equals(id, requestedEquipmentId)
                    && !Objects.equals(id, historicalEquipmentId);
            Equipment equipment = isNewRequiredTarget
                    ? equipmentRepository.findByIdForUpdate(id)
                    : equipmentRepository.findAnyByIdForUpdate(id);
            if (isNewRequiredTarget && equipment == null) {
                throw new IllegalArgumentException("设备不存在 (ID=" + id + ")");
            }
            if (isNewRequiredTarget) {
                assertEquipmentAssignable(equipment);
            }
        }
    }

    private static void assertEquipmentAssignable(Equipment equipment) {
        if (equipment != null && !EquipmentStatusRules.isAssignable(equipment.getStatus())) {
            throw new IllegalArgumentException("设备处于维修、故障、禁用或已卖出状态，请选择其他设备");
        }
    }

    void ensureConfirmationMerchantSnapshots(RentalOrder order) {
        if (order.getPlatformMerchantId() == null) {
            PlatformMerchant merchant = platformService.findDefaultMerchant();
            if (merchant == null) throw new IllegalStateException("未设置默认运营商户");
            order.setPlatformMerchantId(merchant.getId());
            applyAuthoritativePlatformMerchant(order);
        } else if (order.getIncomeUserId() == null || order.getSoftwareFeeUserId() == null) {
            applyAuthoritativePlatformMerchant(order);
        }
        if (order.getDepositPlatformMerchantId() == null) {
            DepositPlatformMerchant merchant = depositPlatformService.findDefaultMerchant();
            if (merchant == null) throw new IllegalStateException("未设置默认免押商户");
            BigDecimal priorFixedFeeSnapshot = fixedFeeSnapshotOrZero(order.getDepositFixedFee());
            order.setDepositPlatformMerchantId(merchant.getId());
            applyAuthoritativeDepositPlatformMerchant(order);
            if (priorFixedFeeSnapshot != null) order.setDepositFixedFee(priorFixedFeeSnapshot);
        } else if (order.getDepositFeeUserId() == null) {
            BigDecimal priorFixedFeeSnapshot = fixedFeeSnapshotOrZero(order.getDepositFixedFee());
            applyAuthoritativeDepositPlatformMerchant(order);
            order.setDepositFixedFee(priorFixedFeeSnapshot);
        }
    }

    private static BigDecimal fixedFeeSnapshotOrZero(BigDecimal snapshot) {
        return snapshot == null ? BigDecimal.ZERO.setScale(3, RoundingMode.HALF_UP) : snapshot;
    }

    /** PENDING → CONFIRMED：创建人/快递归操作人，结算归属来自商户快照。 */
    static void assignConfirmationOwnership(RentalOrder order, Long currentUserId,
                                            Long platformOwnerUserId, Long depositOwnerUserId) {
        if (currentUserId == null) {
            throw new IllegalStateException("确认订单需要有效的登录操作人");
        }
        if (platformOwnerUserId == null || depositOwnerUserId == null) {
            throw new IllegalStateException("确认订单需要有效的商户归属用户");
        }
        if (order.getCreateUser() == null) order.setCreateUser(currentUserId);
        if (order.getIncomeUserId() == null) order.setIncomeUserId(platformOwnerUserId);
        if (order.getExpressUserId() == null) order.setExpressUserId(currentUserId);
        if (order.getSoftwareFeeUserId() == null) order.setSoftwareFeeUserId(platformOwnerUserId);
        if (order.getDepositFeeUserId() == null) order.setDepositFeeUserId(depositOwnerUserId);
    }

    static void validateOrderNoLength(String orderNo) {
        if (orderNo != null && orderNo.length() > 50) {
            throw new IllegalArgumentException("订单号不能超过50个字符");
        }
    }

    /**
     * 仅有效订单参与唯一性预检；已逻辑删除的同号历史只用于审计，不阻止重新创建。
     */
    private void validateOrderNoAvailable(String orderNo, Long currentOrderId) {
        validateOrderNoLength(orderNo);
        if (orderNo == null) {
            return;
        }
        RentalOrder duplicate = rentalOrderRepository.findActiveByOrderNo(orderNo);
        if (duplicate == null || (currentOrderId != null && currentOrderId.equals(duplicate.getId()))) {
            return;
        }
        throw new IllegalArgumentException("订单号已存在，请使用新的订单号");
    }

    /**
     * 预检和写入之间仍可能发生并发竞争，由 active_order_no 的唯一索引作最终保障。
     */
    private static void rethrowOrderNoConflict(DataIntegrityViolationException error) {
        if (isOrderNoUniqueViolation(error)) {
            throw new IllegalArgumentException("订单号已存在，请使用新的订单号");
        }
        throw error;
    }

    static boolean isOrderNoUniqueViolation(Throwable error) {
        Throwable current = error;
        while (current != null) {
            String message = current.getMessage();
            if (message != null) {
                String lower = message.toLowerCase();
                if (lower.contains("rental_order.active_order_no")
                        || lower.contains("for key 'uk_rental_order_active_order_no'")
                        || lower.contains("for key 'order_no'")
                        || lower.contains("uk_rental_order_no")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private static void validateRentalPeriod(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null) {
            throw new IllegalArgumentException("租赁起止日期不能为空");
        }
        if (endDate.isBefore(startDate)) {
            throw new IllegalArgumentException("租赁结束日期不能早于开始日期");
        }
    }

    private static int calculateRentalDays(LocalDate startDate, LocalDate endDate) {
        return (int) (endDate.toEpochDay() - startDate.toEpochDay()) + 1;
    }

    private EquipmentRecommendationService recommendationService() {
        return equipmentRecommendationService;
    }

    private EquipmentDirectShipPlanService directPlanService() {
        return equipmentDirectShipPlanService;
    }

    /** 检测设备租赁时间冲突；未绑机（null/≤0）不参与冲突 */
    private void checkConflict(Long equipmentId, LocalDate startDate, LocalDate endDate, Long excludeId) {
        if (equipmentId == null || equipmentId <= 0 || startDate == null || endDate == null) {
            return;
        }
        LambdaQueryWrapper<RentalOrder> wrapper = buildConflictWrapper(equipmentId, startDate, endDate);
        if (excludeId != null) wrapper.ne(RentalOrder::getId, excludeId);
        RentalOrder conflict = rentalOrderRepository.selectList(wrapper).stream().findFirst().orElse(null);
        if (conflict == null) return;
        throw new IllegalArgumentException(OrderDateConflict.buildConflictMessage(
                startDate, endDate, conflict.getStartDate(), conflict.getEndDate()));
    }

    /** 按固定 ID 顺序锁设备行，确保同一设备的“检查档期 + 写订单”串行且避免换机死锁。 */
    private void lockEquipmentRows(Long... equipmentIds) {
        List<Long> ids = new ArrayList<>();
        if (equipmentIds != null) {
            for (Long id : equipmentIds) if (id != null && id > 0 && !ids.contains(id)) ids.add(id);
        }
        Collections.sort(ids);
        for (Long id : ids) {
            if (equipmentRepository.findByIdForUpdate(id) == null) {
                throw new IllegalArgumentException("设备不存在 (ID=" + id + ")");
            }
        }
    }

    /** 构建分页查询条件 */
    private LambdaQueryWrapper<RentalOrder> buildPageWrapper(PageDTO dto) {
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<>();
        if (dto.getKeyword() != null && !dto.getKeyword().isEmpty()) {
            wrapper.and(w -> w.like(RentalOrder::getOrderNo, dto.getKeyword())
                    .or().like(RentalOrder::getCustomerName, dto.getKeyword())
                    .or().like(RentalOrder::getCustomerMobile, dto.getKeyword())
                    .or().like(RentalOrder::getEquipmentSn, dto.getKeyword())
                    .or().like(RentalOrder::getNiuniuDepositNo, dto.getKeyword())
                    .or().like(RentalOrder::getTrackingNoSend, dto.getKeyword())
                    .or().like(RentalOrder::getTrackingNoReturn, dto.getKeyword()));
        }
        if (dto.getStatus() != null && !dto.getStatus().isEmpty()) {
            wrapper.eq(RentalOrder::getStatus, dto.getStatus());
        }
        if (dto.getFilterGroup() != null && !dto.getFilterGroup().isEmpty()) {
            if ("RENTING".equals(dto.getFilterGroup())) {
                wrapper.in(RentalOrder::getStatus, Arrays.asList("CONFIRMED", "SHIPPED", "DELIVERED", "RETURNING"));
            } else if ("COMPLETED".equals(dto.getFilterGroup())) {
                wrapper.eq(RentalOrder::getStatus, "COMPLETED");
            }
        }
        if (dto.getStartDate() != null) {
            wrapper.ge(RentalOrder::getStartDate, dto.getStartDate());
        }
        if (dto.getEndDate() != null) {
            wrapper.le(RentalOrder::getEndDate, dto.getEndDate());
        }
        List<Long> platformMerchantIds = resolvePlatformMerchantFilterIds(
                dto.getPlatformMerchantIds(), dto.getOwnerUserIds());
        if (platformMerchantIds != null) {
            if (platformMerchantIds.isEmpty()) {
                // MyBatis 的空 IN 会被跳过；这里必须显式保持“无归属商户即无结果”的语义。
                wrapper.apply("1 = 0");
            } else {
                wrapper.in(RentalOrder::getPlatformMerchantId, platformMerchantIds);
            }
        }
        // 数据权限：无 view-all / 非管理员 → 仅本人创建，或待确认且创建人为空
        com.dji.security.DataScope.applyOrderOwnerScope(wrapper);
        wrapper.eq(RentalOrder::getDeleteStatus, false);
        if ("LEGACY".equalsIgnoreCase(dto.getHistorySource())) {
            wrapper.isNotNull(RentalOrder::getHistorySourceSite);
        } else if ("LOCAL".equalsIgnoreCase(dto.getHistorySource())) {
            wrapper.isNull(RentalOrder::getHistorySourceSite);
        }
        if (dto.getSortProp() != null && dto.getSortOrder() != null
                && !dto.getSortProp().isEmpty() && !dto.getSortOrder().isEmpty()) {
            boolean asc = "asc".equalsIgnoreCase(dto.getSortOrder());
            if ("startDate".equals(dto.getSortProp())) {
                wrapper.orderBy(true, asc, RentalOrder::getStartDate);
            } else if ("endDate".equals(dto.getSortProp())) {
                wrapper.orderBy(true, asc, RentalOrder::getEndDate);
            }
        } else {
            wrapper.orderByDesc(RentalOrder::getCreateTime);
        }
        return wrapper;
    }

    /**
     * 将两个可选筛选条件归一到订单的运营商户快照 ID。
     * 同一筛选内取并集；同时选择商户与归属用户时取交集。用户归属始终从当前商户档案读取。
     */
    List<Long> resolvePlatformMerchantFilterIds(List<Long> selectedMerchantIds, List<Long> ownerUserIds) {
        List<Long> merchants = normalizePositiveIds(selectedMerchantIds);
        List<Long> owners = normalizePositiveIds(ownerUserIds);
        boolean merchantFilterPresent = !merchants.isEmpty();
        boolean ownerFilterPresent = !owners.isEmpty();
        if (!merchantFilterPresent && !ownerFilterPresent) return null;
        if (!ownerFilterPresent) return merchants;

        List<Long> ownerMerchants = normalizePositiveIds(platformService.findMerchantIdsByOwnerUserIds(owners));
        if (!merchantFilterPresent) return ownerMerchants;
        if (ownerMerchants.isEmpty()) return Collections.emptyList();

        Set<Long> ownerMerchantSet = new HashSet<>(ownerMerchants);
        List<Long> intersection = new ArrayList<>();
        for (Long merchantId : merchants) {
            if (ownerMerchantSet.contains(merchantId)) intersection.add(merchantId);
        }
        return intersection;
    }

    private static List<Long> normalizePositiveIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return Collections.emptyList();
        LinkedHashSet<Long> normalized = new LinkedHashSet<>();
        for (Long id : ids) if (id != null && id > 0) normalized.add(id);
        return new ArrayList<>(normalized);
    }

    /** 构建冲突订单查询条件 */
    private LambdaQueryWrapper<RentalOrder> buildConflictWrapper(Long equipmentId, LocalDate startDate, LocalDate endDate) {
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(RentalOrder::getEquipmentId, equipmentId)
                .in(RentalOrder::getStatus, OrderStatusRules.scheduleOccupyingStatuses())
                .eq(RentalOrder::getDeleteStatus, false)
                .le(RentalOrder::getStartDate, endDate)
                .ge(RentalOrder::getEndDate, startDate);
        return wrapper;
    }

    public RentalOrder getByOrderNo(String orderNo) {
        return rentalOrderRepository.findByOrderNo(orderNo);
    }

    /** 生成订单号：AA + yyyyMMdd + 8 位随机大写 */
    private String generateOrderNo() {
        String prefix = "AA" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String uuid = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return prefix + uuid;
    }
}
