package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.EquipmentStatusRules;
import com.dji.common.dto.EquipmentRecommendationRequest;
import com.dji.common.dto.EquipmentRecommendationSelectionDTO;
import com.dji.common.dto.ScheduleOptimizationApplyDTO;
import com.dji.common.vo.EquipmentRecommendationVO;
import com.dji.entity.Equipment;
import com.dji.entity.RentalOrder;
import com.dji.entity.ScheduleOptimizationAudit;
import com.dji.entity.ScheduleOptimizationNotice;
import com.dji.entity.ScheduleOptimizationRun;
import com.dji.entity.ScheduleOptimizationSuggestion;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.ScheduleOptimizationAuditRepository;
import com.dji.repository.ScheduleOptimizationNoticeRepository;
import com.dji.repository.ScheduleOptimizationRunRepository;
import com.dji.repository.ScheduleOptimizationSuggestionRepository;
import com.dji.repository.SfShipmentRepository;
import com.dji.security.DataScope;
import com.dji.security.SecurityUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ScheduleOptimizationService {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    public static final String PENDING = "PENDING";
    public static final String APPLIED = "APPLIED";
    public static final String IGNORED = "IGNORED";
    public static final String INVALID = "INVALID";

    private final RentalOrderRepository orderRepository;
    private final EquipmentRepository equipmentRepository;
    private final SfShipmentRepository sfShipmentRepository;
    private final EquipmentRecommendationService recommendationService;
    private final EquipmentDirectShipPlanService directShipPlanService;
    private final ScheduleOptimizationPlanner planner;
    private final ScheduleOptimizationSuggestionRepository suggestionRepository;
    private final ScheduleOptimizationRunRepository runRepository;
    private final ScheduleOptimizationNoticeRepository noticeRepository;
    private final ScheduleOptimizationAuditRepository auditRepository;
    private final ObjectMapper objectMapper;

    @Value("${schedule.optimization.alert-enabled:false}")
    private boolean alertEnabled;
    @Value("${schedule.optimization.apply-enabled:false}")
    private boolean applyEnabled;
    @Value("${schedule.optimization.scan-limit:1000}")
    private int scanLimit;
    @Autowired(required = false)
    private PlatformTransactionManager transactionManager;
    @Autowired private ScheduleMoveGuard moveGuard;
    @Autowired(required=false) private ScheduleTwoOrderSwapPlanner swapPlanner;
    @Autowired(required=false) private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Value("${schedule.optimization.consolidation-enabled:false}") private boolean consolidationEnabled;
    @Value("${schedule.optimization.consolidation-apply-enabled:false}") private boolean consolidationApplyEnabled;
    @Value("${schedule.optimization.consolidation-alert-enabled:false}") private boolean consolidationAlertEnabled;

    /** A complete scan invalidates older pending versions only after every candidate was evaluated. */
    public Map<String, Object> runOnce() {
        String runId = UUID.randomUUID().toString();
        ScheduleOptimizationRun run = new ScheduleOptimizationRun();
        run.setRunId(runId);
        run.setStatus("RUNNING");
        run.setStartedAt(LocalDateTime.now(SHANGHAI));
        run.setScannedCount(0);
        run.setSuggestionCount(0);
        run.setInvalidatedCount(0);
        run.setDeleteStatus(false);
        runRepository.insert(run);
        int scanned = 0;
        int suggestions = 0;
        try {
            List<ScanFinding> findings = new ArrayList<>();
            Map<Long, EquipmentRecommendationService.CategorySnapshot> snapshots = new LinkedHashMap<>();
            LocalDate scanDate = LocalDate.now(SHANGHAI);
            long afterId = 0L;
            int batchSize = Math.max(1, scanLimit);
            while (true) {
                List<RentalOrder> candidates = orderRepository.findScheduleOptimizationCandidateBatch(
                        scanDate, afterId, batchSize);
                if (candidates == null || candidates.isEmpty()) break;
                long nextAfterId = afterId;
                for (RentalOrder order : candidates) {
                    if (order != null && order.getId() != null) nextAfterId = Math.max(nextAfterId, order.getId());
                    scanned++;
                    if (!isEligibleTarget(order, scanDate)) continue;
                    Equipment equipment = equipmentRepository.selectById(order.getEquipmentId());
                    if (equipment == null || isBlockedEquipment(equipment.getStatus())) continue;
                    EquipmentRecommendationService.CategorySnapshot snapshot = snapshots.computeIfAbsent(
                            equipment.getCategoryId(), recommendationService::loadSnapshot);
                    RentalOrder snapshotOrder = snapshot.getOrders().stream()
                            .filter(o -> Objects.equals(o.getId(), order.getId())).findFirst().orElse(null);
                    Equipment snapshotEquipment = snapshot.getEquipment().stream()
                            .filter(e -> snapshotOrder != null && Objects.equals(e.getId(), snapshotOrder.getEquipmentId()))
                            .findFirst().orElse(null);
                    if (!isEligibleTarget(snapshotOrder, scanDate) || snapshotEquipment == null
                            || isBlockedEquipment(snapshotEquipment.getStatus())) continue;
                    ScheduleOptimizationPlanner.Decision decision = evaluate(snapshotOrder, snapshotEquipment, snapshot);
                    if (decision != null) findings.add(new ScanFinding(snapshotOrder, decision));
                }
                if (nextAfterId <= afterId) throw new IllegalStateException("排机优化扫描游标没有前进");
                afterId = nextAfterId;
            }
            List<ScheduleOptimizationSuggestion> ignored = suggestionRepository.findIgnored();
            findings = selectRound(findings, snapshots, ignored);
            if (consolidationEnabled) findings = mergeSwapFindings(findings, snapshots, ignored);
            suggestions = findings.size();
            int invalidated = publishSuccessfulScan(run, runId, findings, ignoredFingerprint(ignored), scanned);
            return report(runId, "SUCCESS", scanned, run.getSuggestionCount(), invalidated, null);
        } catch (RuntimeException error) {
            finish(run, "FAILED", scanned, suggestions, 0, compact(error.getMessage()));
            // Deliberately keep the previous pending set. The task records the failed run as stale.
            return report(runId, "FAILED", scanned, suggestions, 0, compact(error.getMessage()));
        }
    }

    /** Publish only after evaluation completed; the short transaction prevents failed scans leaking partial results. */
    private int publishSuccessfulScan(ScheduleOptimizationRun run, String runId, List<ScanFinding> findings,
                                      String ignoredBasis, int scanned) {
        if (transactionManager == null) {
            return doPublishSuccessfulScan(run, runId, findings, ignoredBasis, scanned);
        }
        Integer result = new TransactionTemplate(transactionManager).execute(status ->
                doPublishSuccessfulScan(run, runId, findings, ignoredBasis, scanned));
        if (result == null) throw new IllegalStateException("排机优化发布事务未返回结果");
        return result;
    }

    private int doPublishSuccessfulScan(ScheduleOptimizationRun run, String runId, List<ScanFinding> findings,
                                        String ignoredBasis, int scanned) {
        // Lock the existing pending rows before checking ignores. Concurrent ignore either wins here,
        // or commits after publication and schedules another complete round after commit.
        List<ScheduleOptimizationSuggestion> history = suggestionRepository.findSelectionHistoryForUpdate();
        if (!Objects.equals(ignoredBasis, ignoredFingerprint(history)))
            throw new IllegalStateException("检测期间忽略集合已变化，等待重新检测");
        for (ScanFinding finding : findings) upsertVersion(runId, finding.order, finding.decision);
        int suggestions = findings.size();
        int invalidated = suggestionRepository.invalidatePendingNotSeen(runId);
        finish(run, "SUCCESS", scanned, suggestions, invalidated, null);
        return invalidated;
    }

    public List<Map<String, Object>> list(String status, String type) {
        LambdaQueryWrapper<ScheduleOptimizationSuggestion> query = new LambdaQueryWrapper<>();
        query.eq(ScheduleOptimizationSuggestion::getDeleteStatus, false);
        if (StringUtils.hasText(status)) query.eq(ScheduleOptimizationSuggestion::getStatus, status);
        if (StringUtils.hasText(type)) query.eq(ScheduleOptimizationSuggestion::getSuggestionType, type);
        query.orderByAsc(ScheduleOptimizationSuggestion::getSuggestionType)
                .orderByDesc(ScheduleOptimizationSuggestion::getDetectedAt);
        return suggestionRepository.selectList(query).stream()
                .map(this::visibleView).filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(v -> ((Number) v.get("selectionRank")).intValue()))
                .collect(Collectors.toList());
    }

    public Map<String, Object> unreadSummary() {
        List<ScheduleOptimizationSuggestion> visible = suggestionRepository.findPending().stream()
                .filter(this::isVisible).collect(Collectors.toList());
        Long userId = SecurityUtils.getCurrentUserId();
        List<Map<String, Object>> notify = new ArrayList<>();
        if (alertEnabled && userId != null) {
            for (ScheduleOptimizationSuggestion item : visible) {
                if("CONSOLIDATION".equals(item.getSuggestionType()) && !consolidationAlertEnabled)continue;
                if (noticeRepository.findVersion(item.getId(), userId, item.getBasisHash()) == null) {
                    notify.add(toView(item));
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", visible.size());
        result.put("conflictCount", visible.stream().filter(s -> "CONFLICT_RESOLUTION".equals(s.getSuggestionType())).count());
        result.put("consolidationCount", visible.stream().filter(s -> "CONSOLIDATION".equals(s.getSuggestionType())).count());
        result.put("directShipCount", visible.stream().filter(s -> "DIRECT_SHIP".equals(s.getSuggestionType())).count());
        result.put("alertsEnabled", alertEnabled);
        result.put("applyEnabled", applyEnabled);
        result.put("notifyItems", notify.stream().limit(3).collect(Collectors.toList()));
        result.putAll(scanStatus());
        return result;
    }

    public Map<String, Object> scanStatus() {
        ScheduleOptimizationRun latest = runRepository.findLatest();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("detectionStale", latest != null && "FAILED".equals(latest.getStatus()));
        result.put("lastDetectionStatus", latest == null ? null : latest.getStatus());
        result.put("lastDetectedAt", latest == null ? null
                : (latest.getFinishedAt() == null ? latest.getStartedAt() : latest.getFinishedAt()));
        result.put("lastDetectionError", latest == null ? null : latest.getErrorMessage());
        return result;
    }

    @Transactional
    public void markNotified(List<Long> ids) {
        Long userId = SecurityUtils.getCurrentUserId();
        if (userId == null || ids == null) return;
        Set<Long> unique = new LinkedHashSet<>(ids);
        for (Long id : unique) {
            ScheduleOptimizationSuggestion item = suggestionRepository.selectById(id);
            if (item == null || !PENDING.equals(item.getStatus()) || !isVisible(item)) continue;
            if (noticeRepository.findVersion(id, userId, item.getBasisHash()) != null) continue;
            ScheduleOptimizationNotice notice = new ScheduleOptimizationNotice();
            notice.setSuggestionId(id);
            notice.setUserId(userId);
            notice.setBasisHash(item.getBasisHash());
            notice.setNotifiedAt(LocalDateTime.now(SHANGHAI));
            notice.setDeleteStatus(false);
            try { noticeRepository.insert(notice); } catch (DataIntegrityViolationException ignored) { }
        }
    }

    public Map<String, Object> preview(Long id, Long requestedEquipmentId) {
        ScheduleOptimizationSuggestion stored = requireVisible(id);
        if (!PENDING.equals(stored.getStatus())) throw new IllegalArgumentException("建议已处理或失效");
        if (isSwap(stored)) return previewSwap(stored);
        Fresh fresh = fresh(stored, requestedEquipmentId);
        if (!stored.getBasisHash().equals(fresh.basisHash)) {
            invalidate(stored.getId(), "订单、设备或档期已经变化");
            throw new IllegalArgumentException("建议已失效，请重新检测后再预览");
        }
        Map<String, Object> result = toView(stored);
        result.put("before", orderSnapshot(fresh.order));
        Map<String, Object> after = new LinkedHashMap<>(orderSnapshot(fresh.order));
        after.put("equipmentId", fresh.candidate == null ? fresh.order.getEquipmentId() : fresh.candidate.getEquipmentId());
        after.put("equipmentName", fresh.candidate == null ? fresh.order.getEquipmentName() : fresh.candidate.getEquipmentName());
        after.put("equipmentSn", fresh.candidate == null ? fresh.order.getEquipmentSn() : fresh.candidate.getEquipmentSn());
        after.put("directShipPlanned", fresh.candidate != null
                && (fresh.candidate.isPreviousDirectShipRequired() || fresh.candidate.isNextDirectShipRequired()));
        result.put("after", after);
        if(fresh.candidate!=null){
            Equipment source=equipmentRepository.selectById(fresh.order.getEquipmentId());
            EquipmentRecommendationService.CategorySnapshot snap=recommendationService.loadSnapshot(source.getCategoryId());
            result.put("sourceScheduleBefore",timeline(snap.getOrders(),fresh.order.getEquipmentId(),null));
            result.put("sourceScheduleAfter",timeline(snap.getOrders(),fresh.order.getEquipmentId(),fresh.order.getId()));
            result.put("targetScheduleBefore",timeline(snap.getOrders(),fresh.candidate.getEquipmentId(),fresh.order.getId()));
            List<RentalOrder> afterOrders=new ArrayList<>(snap.getOrders());afterOrders.removeIf(o->Objects.equals(o.getId(),fresh.order.getId()));
            afterOrders.add(scheduleCandidate(fresh.order,fresh.candidate.getEquipmentId()));
            result.put("targetScheduleAfter",timeline(afterOrders,fresh.candidate.getEquipmentId(),null));
            if(Objects.equals(fresh.order.getEquipmentId(),fresh.candidate.getEquipmentId()))
                result.put("sourceScheduleAfter",result.get("targetScheduleAfter"));
        }
        result.put("warning", "日期可行只代表排程通过，仍需运营确认租客交接与物流时效");
        return result;
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Map<String, Object> apply(Long id, ScheduleOptimizationApplyDTO request) {
        if (!applyEnabled) throw new IllegalStateException("排机优化一键调整开关尚未启用");
        if (request == null || !StringUtils.hasText(request.getIdempotencyKey())) {
            throw new IllegalArgumentException("请提供本次调整幂等键");
        }
        if (auditRepository.findAppliedIdempotency(id, request.getIdempotencyKey()) != null) {
            ScheduleOptimizationSuggestion existing = requireVisible(id);
            return toView(existing);
        }
        ScheduleOptimizationSuggestion pre = requireVisible(id);
        if("CONSOLIDATION".equals(pre.getSuggestionType()) && !consolidationApplyEnabled)throw new IllegalStateException("租期集中当前仅供预览，尚未开放采用");
        if (!Objects.equals(pre.getBasisHash(), request.getBasisHash())) {
            throw new IllegalArgumentException("建议版本不一致，请刷新后重试");
        }
        if (isSwap(pre)) return applySwap(id, request, pre);
        Long targetId = request.getEquipmentId() == null ? pre.getRecommendedEquipmentId() : request.getEquipmentId();
        List<Long> equipmentIds = new ArrayList<>();
        equipmentIds.add(pre.getCurrentEquipmentId());
        if (targetId != null && !equipmentIds.contains(targetId)) equipmentIds.add(targetId);
        Equipment preEquipment=equipmentRepository.selectById(pre.getCurrentEquipmentId());
        if(preEquipment!=null && consolidationEnabled){
            for(Equipment item:equipmentRepository.selectList(new LambdaQueryWrapper<Equipment>().eq(Equipment::getCategoryId,preEquipment.getCategoryId()).eq(Equipment::getDeleteStatus,false)))
                if(!equipmentIds.contains(item.getId()))equipmentIds.add(item.getId());
        }
        equipmentIds.sort(Comparator.naturalOrder());
        Map<Long, Equipment> lockedEquipment = new LinkedHashMap<>();
        for (Long equipmentId : equipmentIds) {
            Equipment locked = equipmentRepository.findByIdForUpdate(equipmentId);
            if (locked == null || ((Objects.equals(equipmentId,pre.getCurrentEquipmentId()) || Objects.equals(equipmentId,targetId)) && isBlockedEquipment(locked.getStatus()))) {
                throw new IllegalArgumentException("设备已不可用，请刷新建议");
            }
            lockedEquipment.put(equipmentId, locked);
        }
        ScheduleOptimizationSuggestion stored = suggestionRepository.findByIdForUpdate(id);
        if (stored == null) {
            throw new IllegalArgumentException("建议已处理或失效");
        }
        if (!PENDING.equals(stored.getStatus())) {
            if (auditRepository.findAppliedIdempotency(id, request.getIdempotencyKey()) != null) {
                return toView(stored);
            }
            throw new IllegalArgumentException("建议已处理或失效");
        }
        RentalOrder order = orderRepository.findByIdForUpdate(stored.getRentalOrderId());
        requireVisibleOrder(order);
        if (!isEligibleTarget(order, LocalDate.now(SHANGHAI))) throw new IllegalArgumentException("订单已发货或状态已变化");
        if (StringUtils.hasText(order.getTrackingNoSend()) || sfShipmentRepository.findActiveByOrderIdForUpdate(order.getId()) != null) {
            throw new IllegalArgumentException("订单已有有效寄件或寄出单号，请先处理寄件后再调整");
        }
        Fresh fresh = fresh(stored, targetId, order);
        if (!stored.getBasisHash().equals(fresh.basisHash)) {
            throw new IllegalArgumentException("建议现场已变化，请刷新后重新检测");
        }
        if (fresh.candidate == null) throw new IllegalArgumentException("该冲突暂无可一键采用的设备");
        Equipment target = lockedEquipment.get(fresh.candidate.getEquipmentId());
        Equipment current = lockedEquipment.get(order.getEquipmentId());
        if (current == null || !Objects.equals(current.getCategoryId(), target.getCategoryId())) {
            throw new IllegalArgumentException("推荐设备与原订单机型不一致，配件适配需转普通编辑处理");
        }
        if(moveGuard!=null)moveGuard.require(order,target.getCategoryId());
        requireAffectedOrderScope(fresh.candidate);
        RentalOrder scheduleCandidate = scheduleCandidate(order, target.getId());
        EquipmentRecommendationSelectionDTO selection = selection(fresh.candidate);
        EquipmentRecommendationEvaluator.Assessment assessment = recommendationService.validateSelection(
                scheduleCandidate, selection);
        Map<String, Object> before = orderSnapshot(order);
        int updated = orderRepository.update(null, new LambdaUpdateWrapper<RentalOrder>()
                .eq(RentalOrder::getId, order.getId())
                .eq(RentalOrder::getStatus, "CONFIRMED")
                .isNull(RentalOrder::getSendTime)
                .set(RentalOrder::getEquipmentId, target.getId())
                .set(RentalOrder::getEquipmentSn, target.getSn())
                .set(RentalOrder::getEquipmentName, target.getName()));
        if (updated != 1) throw new IllegalStateException("订单状态已变化，排机调整未写入");
        scheduleCandidate.setEquipmentSn(target.getSn());
        scheduleCandidate.setEquipmentName(target.getName());
        directShipPlanService.replacePlannedEdges(scheduleCandidate, assessment);

        stored.setStatus(APPLIED);
        stored.setAppliedAt(LocalDateTime.now(SHANGHAI));
        stored.setHandledBy(SecurityUtils.getCurrentUserId());
        suggestionRepository.updateById(stored);
        Map<String, Object> after = orderSnapshot(scheduleCandidate);
        after.put("directShipPlanned", assessment.isPreviousDirectShipRequired() || assessment.isNextDirectShipRequired());
        audit(stored, "APPLY", before, after, request.getIdempotencyKey());
        invalidateRelatedEquipment(lockedEquipment.keySet(),stored.getId());
        Map<String, Object> result = toView(stored);
        result.put("before", before);
        result.put("after", after);
        return result;
    }

    private Map<String, Object> previewSwap(ScheduleOptimizationSuggestion stored) {
        SwapFresh fresh = freshSwap(stored);
        if (!Objects.equals(stored.getBasisHash(), fresh.basisHash)) {
            invalidate(stored.getId(), "双单互换涉及的订单、设备或档期已经变化");
            throw new IllegalArgumentException("双单互换建议已失效，请重新检测后再预览");
        }
        Map<String, Object> result = toView(stored);
        List<Map<String, Object>> before = new ArrayList<>(), after = new ArrayList<>();
        List<RentalOrder> afterOrders = new ArrayList<>();
        for (RentalOrder source : fresh.snapshot.getOrders()) {
            RentalOrder copy = new RentalOrder();
            org.springframework.beans.BeanUtils.copyProperties(source, copy);
            afterOrders.add(copy);
        }
        for (com.dji.common.vo.SchedulePlacementPreviewVO.Move move : fresh.plan.getMoves()) {
            RentalOrder order = fresh.orders.get(move.getOrderId());
            before.add(orderSnapshot(order));
            Map<String, Object> changed = new LinkedHashMap<>(orderSnapshot(order));
            changed.put("equipmentId", move.getToEquipmentId());
            changed.put("equipmentName", move.getToEquipmentName());
            changed.put("equipmentSn", move.getToEquipmentSn());
            changed.put("directShipPlanned", Boolean.TRUE.equals(move.getSelection().getPreviousDirectShip())
                    || Boolean.TRUE.equals(move.getSelection().getNextDirectShip()));
            after.add(changed);
            afterOrders.stream().filter(item -> Objects.equals(item.getId(), move.getOrderId())).findFirst()
                    .ifPresent(item -> { item.setEquipmentId(move.getToEquipmentId());
                        item.setEquipmentName(move.getToEquipmentName()); item.setEquipmentSn(move.getToEquipmentSn()); });
        }
        result.put("beforeMoves", before);
        result.put("afterMoves", after);
        List<Map<String, Object>> timelines = new ArrayList<>();
        Set<Long> devices = new TreeSet<>();
        for (com.dji.common.vo.SchedulePlacementPreviewVO.Move move : fresh.plan.getMoves()) {
            devices.add(move.getFromEquipmentId()); devices.add(move.getToEquipmentId());
        }
        for (Long equipmentId : devices) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("equipmentId", equipmentId);
            row.put("before", timeline(fresh.snapshot.getOrders(), equipmentId, null));
            row.put("after", timeline(afterOrders, equipmentId, null));
            timelines.add(row);
        }
        result.put("deviceTimelines", timelines);
        result.put("directShipRequired", fresh.plan.isDirectShipmentRequired());
        result.put("warning", fresh.plan.isDirectShipmentRequired()
                ? "互换后需要租客直发；请核对交接对象和运输天数后再确认"
                : "双单将作为一个事务同时换机，任一步失败均不会写入");
        return result;
    }

    private Map<String, Object> applySwap(Long id, ScheduleOptimizationApplyDTO request,
                                          ScheduleOptimizationSuggestion pre) {
        if (!consolidationApplyEnabled) throw new IllegalStateException("租期集中当前仅供预览，尚未开放采用");
        com.dji.common.vo.SchedulePlacementPreviewVO.Plan persisted = readSwapPlan(pre);
        SortedSet<Long> equipmentIds = new TreeSet<>();
        for (com.dji.common.vo.SchedulePlacementPreviewVO.Move move : persisted.getMoves()) {
            equipmentIds.add(move.getFromEquipmentId()); equipmentIds.add(move.getToEquipmentId());
        }
        Map<Long, Equipment> lockedEquipment = new LinkedHashMap<>();
        for (Long equipmentId : equipmentIds) {
            Equipment equipment = equipmentRepository.findByIdForUpdate(equipmentId);
            if (equipment == null || isBlockedEquipment(equipment.getStatus()))
                throw new IllegalArgumentException("互换设备已不可用，请重新检测");
            lockedEquipment.put(equipmentId, equipment);
        }
        ScheduleOptimizationSuggestion stored = suggestionRepository.findByIdForUpdate(id);
        if (stored == null || !PENDING.equals(stored.getStatus())) {
            if (auditRepository.findAppliedIdempotency(id, request.getIdempotencyKey()) != null)
                return stored == null ? toView(pre) : toView(stored);
            throw new IllegalArgumentException("双单互换建议已处理或失效");
        }
        SortedSet<Long> orderIds = persisted.getMoves().stream()
                .map(com.dji.common.vo.SchedulePlacementPreviewVO.Move::getOrderId)
                .collect(Collectors.toCollection(TreeSet::new));
        SortedSet<Long> allOrderIds = new TreeSet<>(orderIds);
        for (com.dji.common.vo.SchedulePlacementPreviewVO.Move move : persisted.getMoves()) {
            EquipmentRecommendationSelectionDTO selection = move.getSelection();
            if (Boolean.TRUE.equals(selection.getPreviousDirectShip()) && selection.getPreviousOrderId() != null)
                allOrderIds.add(selection.getPreviousOrderId());
            if (Boolean.TRUE.equals(selection.getNextDirectShip()) && selection.getNextOrderId() != null)
                allOrderIds.add(selection.getNextOrderId());
        }
        Map<Long, RentalOrder> lockedOrders = new LinkedHashMap<>();
        for (Long orderId : allOrderIds) {
            RentalOrder order = orderRepository.findByIdForUpdate(orderId);
            requireVisibleOrder(order);
            if (orderIds.contains(orderId) && !isEligibleTarget(order, LocalDate.now(SHANGHAI)))
                throw new IllegalArgumentException("互换订单已发货或状态已变化");
            if (orderIds.contains(orderId) && (StringUtils.hasText(order.getTrackingNoSend())
                    || sfShipmentRepository.findActiveByOrderIdForUpdate(order.getId()) != null))
                throw new IllegalArgumentException("互换订单已有有效寄件，请重新检测");
            if (orderIds.contains(orderId)) lockedOrders.put(orderId, order);
        }
        SwapFresh fresh = freshSwap(stored);
        if (!Objects.equals(stored.getBasisHash(), fresh.basisHash)
                || !Objects.equals(persisted.getVersion(), fresh.plan.getVersion()))
            throw new IllegalArgumentException("双单互换方案已变化，请重新预览");
        if (fresh.plan.isDirectShipmentRequired() && !Boolean.TRUE.equals(request.getDirectShipConfirmed()))
            throw new IllegalArgumentException("请先确认互换所需的租客直发与运输时效");

        List<Map<String, Object>> beforeMoves = new ArrayList<>(), afterMoves = new ArrayList<>();
        for (com.dji.common.vo.SchedulePlacementPreviewVO.Move move : fresh.plan.getMoves()) {
            RentalOrder order = lockedOrders.get(move.getOrderId());
            Equipment target = lockedEquipment.get(move.getToEquipmentId());
            if (!Objects.equals(order.getEquipmentId(), move.getFromEquipmentId())
                    || target == null) throw new IllegalArgumentException("双单互换现场已变化，请重新检测");
            moveGuard.require(order, target.getCategoryId());
            beforeMoves.add(orderSnapshot(order));
        }
        for (com.dji.common.vo.SchedulePlacementPreviewVO.Move move : fresh.plan.getMoves()) {
            RentalOrder order = lockedOrders.get(move.getOrderId());
            Equipment target = lockedEquipment.get(move.getToEquipmentId());
            int updated = orderRepository.update(null, new LambdaUpdateWrapper<RentalOrder>()
                    .eq(RentalOrder::getId, order.getId())
                    .eq(RentalOrder::getEquipmentId, move.getFromEquipmentId())
                    .eq(RentalOrder::getStatus, "CONFIRMED")
                    .isNull(RentalOrder::getSendTime)
                    .set(RentalOrder::getEquipmentId, target.getId())
                    .set(RentalOrder::getEquipmentSn, target.getSn())
                    .set(RentalOrder::getEquipmentName, target.getName()));
            if (updated != 1) throw new IllegalStateException("双单互换期间订单状态变化，整组已回滚");
            order.setEquipmentId(target.getId()); order.setEquipmentSn(target.getSn()); order.setEquipmentName(target.getName());
        }
        List<com.dji.entity.EquipmentDirectShipPlan> createdPlans = new ArrayList<>();
        for (com.dji.common.vo.SchedulePlacementPreviewVO.Move move : fresh.plan.getMoves()) {
            RentalOrder order = lockedOrders.get(move.getOrderId());
            createdPlans.addAll(directShipPlanService.replacePlannedEdgesFromSelection(order, move.getSelection()));
            Map<String, Object> after = orderSnapshot(order);
            after.put("directShipPlanned", Boolean.TRUE.equals(move.getSelection().getPreviousDirectShip())
                    || Boolean.TRUE.equals(move.getSelection().getNextDirectShip()));
            afterMoves.add(after);
        }
        stored.setStatus(APPLIED); stored.setAppliedAt(LocalDateTime.now(SHANGHAI));
        stored.setHandledBy(SecurityUtils.getCurrentUserId()); suggestionRepository.updateById(stored);
        Map<String, Object> before = new LinkedHashMap<>(), after = new LinkedHashMap<>();
        before.put("planKind", ScheduleTwoOrderSwapPlanner.PLAN_KIND); before.put("moves", beforeMoves);
        after.put("planKind", ScheduleTwoOrderSwapPlanner.PLAN_KIND); after.put("moves", afterMoves);
        after.put("version", fresh.plan.getVersion());
        after.put("directShipPlans", createdPlans);
        audit(stored, "APPLY", before, after, request.getIdempotencyKey());
        invalidateRelatedEquipment(equipmentIds, stored.getId());
        Map<String, Object> result = toView(stored); result.put("beforeMoves", beforeMoves); result.put("afterMoves", afterMoves);
        return result;
    }

    @Transactional
    public void ignore(Long id) {
        ScheduleOptimizationSuggestion item = suggestionRepository.findByIdForUpdate(id);
        if (item == null || Boolean.TRUE.equals(item.getDeleteStatus()) || !isVisible(item)) {
            throw new IllegalArgumentException("排机优化建议不存在或无权查看");
        }
        if (!PENDING.equals(item.getStatus())) return;
        item.setStatus(IGNORED);
        item.setIgnoredAt(LocalDateTime.now(SHANGHAI));
        item.setHandledBy(SecurityUtils.getCurrentUserId());
        suggestionRepository.updateById(item);
        audit(item, "IGNORE", null, null, null);
        if (eventPublisher != null) eventPublisher.publishEvent(new ScheduleOptimizationChangedEvent());
    }

    /** Board decoration uses the same scoped, pending set as the drawer. */
    public Map<Long, Map<String, Object>> pendingByEquipment(Set<Long> equipmentIds) {
        if (equipmentIds == null || equipmentIds.isEmpty()) return Collections.emptyMap();
        Map<Long, Map<String, Object>> result = new LinkedHashMap<>();
        for (ScheduleOptimizationSuggestion item : suggestionRepository.findPending()) {
            if (!equipmentIds.contains(item.getCurrentEquipmentId()) || !isVisible(item)) continue;
            Map<String, Object> current = result.get(item.getCurrentEquipmentId());
            if (current == null || "CONFLICT_RESOLUTION".equals(item.getSuggestionType())
                    || ("CONSOLIDATION".equals(item.getSuggestionType()) && "DIRECT_SHIP".equals(current.get("type")))) {
                Map<String, Object> marker = new LinkedHashMap<>();
                marker.put("id", item.getId());
                marker.put("type", item.getSuggestionType());
                marker.put("orderId", item.getRentalOrderId());
                marker.put("count", current==null?1:((Number)current.getOrDefault("count",1)).intValue()+1);
                result.put(item.getCurrentEquipmentId(), marker);
            } else current.put("count",((Number)current.getOrDefault("count",1)).intValue()+1);
        }
        return result;
    }

    private Fresh fresh(ScheduleOptimizationSuggestion stored, Long requestedEquipmentId) {
        return fresh(stored, requestedEquipmentId, orderRepository.findById(stored.getRentalOrderId()));
    }

    private SwapFresh freshSwap(ScheduleOptimizationSuggestion stored) {
        com.dji.common.vo.SchedulePlacementPreviewVO.Plan persisted = readSwapPlan(stored);
        if (persisted.getMoves() == null || persisted.getMoves().size() != 2)
            throw new IllegalArgumentException("双单互换方案结构异常，请重新检测");
        SortedSet<Long> ids = persisted.getMoves().stream()
                .map(com.dji.common.vo.SchedulePlacementPreviewVO.Move::getOrderId)
                .collect(Collectors.toCollection(TreeSet::new));
        Map<Long, RentalOrder> orders = new LinkedHashMap<>();
        Long categoryId = null;
        for (Long orderId : ids) {
            RentalOrder order = orderRepository.findById(orderId);
            requireVisibleOrder(order);
            Equipment equipment = equipmentRepository.selectById(order.getEquipmentId());
            if (equipment == null || isBlockedEquipment(equipment.getStatus()))
                throw new IllegalArgumentException("双单互换设备已变化，请重新检测");
            if (categoryId == null) categoryId = equipment.getCategoryId();
            if (!Objects.equals(categoryId, equipment.getCategoryId()))
                throw new IllegalArgumentException("双单互换订单已不属于同一机型");
            orders.put(orderId, order);
        }
        EquipmentRecommendationService.CategorySnapshot snapshot = recommendationService.loadSnapshot(categoryId);
        Set<Long> allowed = new TreeSet<>();
        // Rebuild with the same complete movable set used by the scanner. Limiting this to
        // the selected pair changes the planner context/version even when no schedule changed.
        for (RentalOrder candidate : snapshot.getOrders()) {
            if (!isEligibleTarget(candidate, snapshot.getToday())) continue;
            String reason = moveGuard == null ? null : moveGuard.reason(candidate, categoryId, false);
            if (reason == null) allowed.add(candidate.getId());
        }
        if (!allowed.containsAll(ids))
            throw new IllegalArgumentException("双单互换订单已发货、受保护或状态已变化");
        ScheduleTwoOrderSwapPlanner swaps = swapPlanner == null ? new ScheduleTwoOrderSwapPlanner() : swapPlanner;
        com.dji.common.vo.SchedulePlacementPreviewVO.Plan plan = swaps.rebuild(snapshot, allowed, persisted.getPairKey());
        ScanFinding finding = swapFinding(snapshot, plan);
        return new SwapFresh(snapshot, orders, plan, basisHash(finding.order, finding.decision));
    }

    private boolean isSwap(ScheduleOptimizationSuggestion item) {
        return item != null && ScheduleTwoOrderSwapPlanner.PLAN_KIND.equals(
                read(item.getBestPlanJson()).path("planKind").asText());
    }

    private com.dji.common.vo.SchedulePlacementPreviewVO.Plan readSwapPlan(ScheduleOptimizationSuggestion item) {
        try {
            com.dji.common.vo.SchedulePlacementPreviewVO.Plan plan = objectMapper.treeToValue(
                    read(item.getBestPlanJson()), com.dji.common.vo.SchedulePlacementPreviewVO.Plan.class);
            if (!ScheduleTwoOrderSwapPlanner.PLAN_KIND.equals(plan.getPlanKind()))
                throw new IllegalArgumentException("建议不是双单互换方案");
            return plan;
        } catch (JsonProcessingException error) {
            throw new IllegalArgumentException("双单互换方案数据异常，请重新检测", error);
        }
    }

    private Fresh fresh(ScheduleOptimizationSuggestion stored, Long requestedEquipmentId, RentalOrder order) {
        requireVisibleOrder(order);
        Equipment current = equipmentRepository.selectById(order.getEquipmentId());
        if (current == null) throw new IllegalArgumentException("订单当前设备不存在");
        if (!PENDING.equals(stored.getStatus()) || !isEligibleTarget(order, LocalDate.now(SHANGHAI)))
            throw new IllegalArgumentException("建议已处理或订单状态已变化");
        EquipmentRecommendationService.CategorySnapshot snapshot = recommendationService.loadSnapshot(current.getCategoryId());
        List<ScanFinding> raw = new ArrayList<>();
        for (RentalOrder candidate : snapshot.getOrders()) {
            if (!isEligibleTarget(candidate, snapshot.getToday())) continue;
            Equipment source = snapshot.getEquipment().stream()
                    .filter(e -> Objects.equals(e.getId(), candidate.getEquipmentId())).findFirst().orElse(null);
            if (source == null || isBlockedEquipment(source.getStatus())) continue;
            ScheduleOptimizationPlanner.Decision planned = evaluate(candidate, source, snapshot);
            if (planned != null) raw.add(new ScanFinding(candidate, planned));
        }
        ScheduleOptimizationPlanner.Decision decision = selectRound(raw,
                Collections.singletonMap(current.getCategoryId(), snapshot), suggestionRepository.findIgnored())
                .stream().filter(f -> Objects.equals(f.order.getId(), order.getId())
                        && Objects.equals(f.decision.getType(), stored.getSuggestionType()))
                .map(f -> f.decision).findFirst().orElseThrow(() -> new IllegalArgumentException("建议已不属于当前兼容集合，请重新检测"));
        EquipmentRecommendationVO.Candidate selected = choose(decision, requestedEquipmentId);
        String basis = basisHash(order, decision);
        return new Fresh(order, decision, selected, basis);
    }

    private ScheduleOptimizationPlanner.Decision evaluate(RentalOrder order, Equipment equipment,
            EquipmentRecommendationService.CategorySnapshot snapshot) {
        EquipmentRecommendationVO recommendation = recommendationService.recommend(request(order, equipment), snapshot);
        ScheduleOptimizationPlanner.Decision decision = planner.plan(order, recommendation, consolidationEnabled);
        if (decision == null) return null;
        String moveReason = moveGuard == null ? null : moveGuard.reason(order, equipment.getCategoryId(), false);
        if (moveReason != null) {
            if (!"CONFLICT_RESOLUTION".equals(decision.getType())) return null;
            decision.setBest(null); decision.setRecommendedEquipmentId(null); decision.setEquipmentChangeRequired(false);
            decision.setAlternatives(Collections.emptyList()); decision.setReason(moveReason);
        }
        if ("DIRECT_SHIP".equals(decision.getType()) && directShipPlanService.hasPlannedRelated(order.getId())) return null;
        // Raw basis precedes filtering, marginal scoring and publication metadata.
        decision.setCandidateBasisHash(basisHash(order, decision));
        return decision;
    }

    private List<ScanFinding> selectRound(List<ScanFinding> raw,
            Map<Long, EquipmentRecommendationService.CategorySnapshot> snapshots,
            List<ScheduleOptimizationSuggestion> history) {
        Set<String> ignored = new LinkedHashSet<>();
        if (history != null) for (ScheduleOptimizationSuggestion item : history) {
            if (!IGNORED.equals(item.getStatus())) continue;
            String basis = read(item.getBestPlanJson()).path("candidateBasisHash").asText(item.getBasisHash());
            ignored.add(item.getSuggestionKey() + ":" + basis);
        }
        List<ScanFinding> result = new ArrayList<>();
        List<Long> categories = new ArrayList<>(snapshots.keySet()); categories.sort(Comparator.naturalOrder());
        for (Long category : categories) {
            EquipmentRecommendationService.CategorySnapshot snapshot = snapshots.get(category);
            Set<Long> orderIds = snapshot.getOrders().stream().map(RentalOrder::getId).collect(Collectors.toSet());
            List<ScheduleRoundSelector.Entry> entries = raw.stream()
                    .filter(f -> orderIds.contains(f.order.getId()))
                    .filter(f -> !ignored.contains("ORDER:" + f.order.getId() + ":" + f.decision.getType() + ":" + f.decision.getCandidateBasisHash()))
                    .map(f -> new ScheduleRoundSelector.Entry(f.order, f.decision)).collect(Collectors.toList());
            for (ScheduleRoundSelector.Entry entry : new ScheduleRoundSelector(recommendationService).select(snapshot, entries))
                result.add(new ScanFinding(entry.getOrder(), entry.getDecision()));
        }
        return result;
    }

    /** Adds simultaneous swaps after the legacy single-order selector has built its compatible round. */
    private List<ScanFinding> mergeSwapFindings(List<ScanFinding> selected,
            Map<Long, EquipmentRecommendationService.CategorySnapshot> snapshots,
            List<ScheduleOptimizationSuggestion> history) {
        ScheduleTwoOrderSwapPlanner swaps = swapPlanner == null ? new ScheduleTwoOrderSwapPlanner() : swapPlanner;
        Set<String> ignored = new HashSet<>();
        if (history != null) for (ScheduleOptimizationSuggestion item : history) {
            if (!IGNORED.equals(item.getStatus())) continue;
            ignored.add(item.getSuggestionKey() + ":"
                    + read(item.getBestPlanJson()).path("candidateBasisHash").asText(item.getBasisHash()));
        }
        List<ScanFinding> result = new ArrayList<>(selected);
        for (EquipmentRecommendationService.CategorySnapshot snapshot : snapshots.values()) {
            Set<Long> movable = new TreeSet<>();
            for (RentalOrder order : snapshot.getOrders()) {
                if (!isEligibleTarget(order, snapshot.getToday())) continue;
                String blocked = moveGuard == null ? null : moveGuard.reason(order, snapshot.getCategoryId(), false);
                if (blocked == null) movable.add(order.getId());
            }
            for (com.dji.common.vo.SchedulePlacementPreviewVO.Plan plan : swaps.find(snapshot, movable)) {
                String key = "SWAP:" + plan.getPairKey() + ":CONSOLIDATION";
                if (ignored.contains(key + ":" + plan.getVersion())) continue;
                ScanFinding group = swapFinding(snapshot, plan);
                List<ScanFinding> overlap = result.stream().filter(item -> overlaps(item.decision, plan))
                        .collect(Collectors.toList());
                boolean better = overlap.isEmpty() || overlap.stream().allMatch(item ->
                        item.decision.getBest() != null
                                && item.decision.getBest().getConsolidationBenefit() != null
                                && ScheduleConsolidationScorer.compare(plan.getAfter(),
                                item.decision.getBest().getConsolidationBenefit().getAfter()) < 0);
                if (!better) continue;
                result.removeAll(overlap);
                if (result.stream().noneMatch(item -> overlaps(item.decision, plan))) result.add(group);
            }
        }
        result.sort(Comparator.comparing((ScanFinding item) -> item.decision.getSelectionRank())
                .thenComparing(item -> findingKey(item.decision)));
        for (int index = 0; index < result.size(); index++) result.get(index).decision.setSelectionRank(index + 1);
        return result;
    }

    private ScanFinding swapFinding(EquipmentRecommendationService.CategorySnapshot snapshot,
                                    com.dji.common.vo.SchedulePlacementPreviewVO.Plan plan) {
        RentalOrder anchor = snapshot.getOrders().stream()
                .filter(order -> Objects.equals(order.getId(), plan.getMoves().get(0).getOrderId()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("双单互换锚点订单不存在"));
        ScheduleOptimizationPlanner.Decision decision = new ScheduleOptimizationPlanner.Decision();
        decision.setType("CONSOLIDATION");
        decision.setPlanKind(ScheduleTwoOrderSwapPlanner.PLAN_KIND);
        decision.setGroupPlan(plan);
        decision.setOrderId(anchor.getId());
        decision.setCurrentEquipmentId(plan.getMoves().get(0).getFromEquipmentId());
        decision.setRecommendedEquipmentId(plan.getMoves().get(0).getToEquipmentId());
        decision.setEquipmentChangeRequired(true);
        decision.setReason("双单互换可减少碎片空档并延长连续空闲");
        decision.setCandidateBasisHash(plan.getVersion());
        decision.setSelectionVersion(plan.getVersion());
        decision.setCategoryBasisHash(plan.getVersion());
        decision.setAlgorithmVersion(plan.getAlgorithmVersion());
        return new ScanFinding(anchor, decision);
    }

    private static boolean overlaps(ScheduleOptimizationPlanner.Decision single,
                                    com.dji.common.vo.SchedulePlacementPreviewVO.Plan swap) {
        Set<Long> swapOrders = new HashSet<>(), swapEquipment = new HashSet<>();
        collectSwapResources(swap, swapOrders, swapEquipment);
        Set<Long> singleOrders = new HashSet<>(), singleEquipment = new HashSet<>();
        if (single.getGroupPlan() != null) {
            collectSwapResources(single.getGroupPlan(), singleOrders, singleEquipment);
        } else {
            singleOrders.add(single.getOrderId());
            singleEquipment.add(single.getCurrentEquipmentId());
            singleEquipment.add(single.getRecommendedEquipmentId());
            if (single.getBest() != null) collectCandidateResources(single.getBest(), singleOrders, singleEquipment);
            if (single.getAlternatives() != null) for (EquipmentRecommendationVO.Candidate candidate : single.getAlternatives())
                collectCandidateResources(candidate, singleOrders, singleEquipment);
        }
        swapOrders.remove(null); swapEquipment.remove(null);
        singleOrders.remove(null); singleEquipment.remove(null);
        return !Collections.disjoint(swapOrders, singleOrders) || !Collections.disjoint(swapEquipment, singleEquipment);
    }

    private static void collectSwapResources(com.dji.common.vo.SchedulePlacementPreviewVO.Plan plan,
                                             Set<Long> orders, Set<Long> equipment) {
        for (com.dji.common.vo.SchedulePlacementPreviewVO.Move move : plan.getMoves()) {
            orders.add(move.getOrderId()); equipment.add(move.getFromEquipmentId()); equipment.add(move.getToEquipmentId());
            EquipmentRecommendationSelectionDTO selection = move.getSelection();
            if (selection == null) continue;
            if (Boolean.TRUE.equals(selection.getPreviousDirectShip())) orders.add(selection.getPreviousOrderId());
            if (Boolean.TRUE.equals(selection.getNextDirectShip())) orders.add(selection.getNextOrderId());
        }
    }

    private static void collectCandidateResources(EquipmentRecommendationVO.Candidate candidate,
                                                  Set<Long> orders, Set<Long> equipment) {
        if (candidate == null) return;
        equipment.add(candidate.getEquipmentId());
        if (candidate.isPreviousDirectShipRequired() && candidate.getPrevious() != null) orders.add(candidate.getPrevious().getOrderId());
        if (candidate.isNextDirectShipRequired() && candidate.getNext() != null) orders.add(candidate.getNext().getOrderId());
    }

    private static String findingKey(ScheduleOptimizationPlanner.Decision decision) {
        return decision.getGroupPlan() == null ? "ORDER:" + decision.getOrderId()
                : "SWAP:" + decision.getGroupPlan().getPairKey();
    }

    private String ignoredFingerprint(List<ScheduleOptimizationSuggestion> history) {
        if (history == null) return sha256("");
        return sha256(history.stream().filter(item -> IGNORED.equals(item.getStatus()))
                .map(item -> item.getSuggestionKey() + ":" + read(item.getBestPlanJson()).path("candidateBasisHash").asText(item.getBasisHash()))
                .sorted().collect(Collectors.joining("\n")));
    }

    private String writePlan(ScheduleOptimizationPlanner.Decision decision) {
        com.fasterxml.jackson.databind.node.ObjectNode value = decision.getGroupPlan() != null
                ? objectMapper.valueToTree(decision.getGroupPlan())
                : decision.getBest() == null
                ? objectMapper.createObjectNode() : objectMapper.valueToTree(decision.getBest());
        value.put("candidateBasisHash", decision.getCandidateBasisHash());
        value.put("selectionVersion", decision.getSelectionVersion());
        value.put("selectionRank", decision.getSelectionRank());
        return write(value);
    }

    private void upsertVersion(String runId, RentalOrder order, ScheduleOptimizationPlanner.Decision decision) {
        String key = decision.getGroupPlan() == null ? "ORDER:" + order.getId() + ":" + decision.getType()
                : "SWAP:" + decision.getGroupPlan().getPairKey() + ":" + decision.getType();
        String basis = basisHash(order, decision);
        ScheduleOptimizationSuggestion existing = suggestionRepository.findVersion(key, basis);
        if (existing != null) {
            if (INVALID.equals(existing.getStatus())) {
                existing.setStatus(PENDING);
                existing.setBestPlanJson(writePlan(decision));
                existing.setAlternativesJson(write(decision.getAlternatives()));
                existing.setReason(decision.getReason());
            }
            existing.setScanRunId(runId);
            existing.setLastSeenAt(LocalDateTime.now(SHANGHAI));
            suggestionRepository.updateById(existing);
            return;
        }
        ScheduleOptimizationSuggestion value = new ScheduleOptimizationSuggestion();
        value.setSuggestionKey(key);
        value.setBasisHash(basis);
        value.setScanRunId(runId);
        value.setSuggestionType(decision.getType());
        value.setStatus(PENDING);
        value.setRentalOrderId(order.getId());
        value.setCurrentEquipmentId(order.getEquipmentId());
        value.setRecommendedEquipmentId(decision.getRecommendedEquipmentId());
        value.setReason(decision.getReason());
        value.setBestPlanJson(writePlan(decision));
        value.setAlternativesJson(write(decision.getAlternatives()));
        value.setDetectedAt(LocalDateTime.now(SHANGHAI));
        value.setLastSeenAt(value.getDetectedAt());
        value.setDeleteStatus(false);
        try { suggestionRepository.insert(value); }
        catch (DataIntegrityViolationException duplicate) {
            ScheduleOptimizationSuggestion raced = suggestionRepository.findVersion(key, basis);
            if (raced == null) throw duplicate;
            raced.setScanRunId(runId);
            raced.setLastSeenAt(LocalDateTime.now(SHANGHAI));
            suggestionRepository.updateById(raced);
        }
    }

    private EquipmentRecommendationRequest request(RentalOrder order, Equipment equipment) {
        EquipmentRecommendationRequest request = new EquipmentRecommendationRequest();
        request.setCategoryId(equipment.getCategoryId());
        request.setStartDate(order.getStartDate());
        request.setEndDate(order.getEndDate());
        request.setSendEstimateDays(order.getSendEstimateDays());
        request.setReturnEstimateDays(order.getReturnEstimateDays());
        request.setExcludeOrderId(order.getId());
        request.setPickupMethod(order.getPickupMethod());
        return request;
    }

    private static EquipmentRecommendationSelectionDTO selection(EquipmentRecommendationVO.Candidate source) {
        EquipmentRecommendationSelectionDTO value = new EquipmentRecommendationSelectionDTO();
        value.setEquipmentId(source.getEquipmentId());
        value.setPreviousOrderId(source.getPrevious() == null ? null : source.getPrevious().getOrderId());
        value.setNextOrderId(source.getNext() == null ? null : source.getNext().getOrderId());
        value.setPreviousDirectShip(source.isPreviousDirectShipRequired());
        value.setNextDirectShip(source.isNextDirectShipRequired());
        value.setPreviousTransportDays(source.getPreviousTransportDays());
        value.setNextTransportDays(source.getNextTransportDays());
        return value;
    }

    private static RentalOrder scheduleCandidate(RentalOrder source, Long equipmentId) {
        RentalOrder value = new RentalOrder();
        value.setId(source.getId());
        value.setOrderNo(source.getOrderNo());
        value.setEquipmentId(equipmentId);
        value.setEquipmentName(source.getEquipmentName());
        value.setEquipmentSn(source.getEquipmentSn());
        value.setStartDate(source.getStartDate());
        value.setEndDate(source.getEndDate());
        value.setSendEstimateDays(source.getSendEstimateDays());
        value.setReturnEstimateDays(source.getReturnEstimateDays());
        value.setPickupMethod(source.getPickupMethod());
        value.setStatus(source.getStatus());
        value.setSendTime(source.getSendTime());
        return value;
    }

    private void requireAffectedOrderScope(EquipmentRecommendationVO.Candidate candidate) {
        if (candidate.isPreviousDirectShipRequired()) requireVisibleNeighbor(candidate.getPrevious());
        if (candidate.isNextDirectShipRequired()) requireVisibleNeighbor(candidate.getNext());
    }

    private void requireVisibleNeighbor(EquipmentRecommendationVO.Neighbor neighbor) {
        if (neighbor == null || neighbor.getOrderId() == null) {
            throw new IllegalArgumentException("直发衔接订单已经变化，请刷新建议");
        }
        RentalOrder affected = orderRepository.findById(neighbor.getOrderId());
        if (affected == null || !DataScope.canViewOrder(affected)) {
            throw new IllegalArgumentException("无权调整全部直发衔接订单，请联系管理员处理");
        }
    }

    private EquipmentRecommendationVO.Candidate choose(ScheduleOptimizationPlanner.Decision decision, Long id) {
        if (id == null) return decision.getBest();
        return decision.getAlternatives().stream().filter(c -> Objects.equals(c.getEquipmentId(), id))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("所选设备不在当前可行方案中"));
    }

    private String basisHash(RentalOrder order, ScheduleOptimizationPlanner.Decision decision) {
        // The plan version already covers both orders, devices, surrounding schedules and
        // fulfillment constraints. Publication rank may change when unrelated suggestions
        // appear, so it must not make an otherwise identical grouped plan stale at preview.
        if (decision.getGroupPlan() != null) return sha256("SWAP|" + decision.getGroupPlan().getVersion());
        return sha256(order.getId() + "|" + order.getEquipmentId() + "|" + order.getStartDate() + "|"
                + order.getEndDate() + "|" + order.getSendEstimateDays() + "|" + order.getReturnEstimateDays()
                + "|" + order.getPickupMethod() + "|" + order.getStatus()
                + "|" + write(canonicalDecision(decision)));
    }

    /** Excludes permission-dependent labels so scanner and operator see the same suggestion version. */
    private static Map<String, Object> canonicalDecision(ScheduleOptimizationPlanner.Decision decision) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("type", decision.getType());
        value.put("candidateBasisHash", decision.getCandidateBasisHash());
        value.put("selectionVersion", decision.getSelectionVersion());
        // Display rank differs across category/global publication and is not a business version.
        value.put("categoryBasisHash", decision.getCategoryBasisHash());
        value.put("algorithmVersion", decision.getAlgorithmVersion());
        value.put("orderId", decision.getOrderId());
        value.put("currentEquipmentId", decision.getCurrentEquipmentId());
        value.put("recommendedEquipmentId", decision.getRecommendedEquipmentId());
        value.put("planKind", decision.getPlanKind());
        value.put("groupPlan", decision.getGroupPlan());
        List<Map<String, Object>> alternatives = new ArrayList<>();
        if (decision.getAlternatives() != null) {
            for (EquipmentRecommendationVO.Candidate candidate : decision.getAlternatives()) {
                alternatives.add(canonicalCandidate(candidate));
            }
        }
        value.put("alternatives", alternatives);
        return value;
    }

    private static Map<String, Object> canonicalCandidate(EquipmentRecommendationVO.Candidate candidate) {
        Map<String, Object> value = new LinkedHashMap<>();
        if (candidate == null) return value;
        value.put("equipmentId", candidate.getEquipmentId());
        value.put("eligible", candidate.isEligible());
        value.put("previousOrderId", candidate.getPrevious() == null ? null : candidate.getPrevious().getOrderId());
        value.put("previousStart", candidate.getPrevious() == null ? null : candidate.getPrevious().getStartDate());
        value.put("previousEnd", candidate.getPrevious() == null ? null : candidate.getPrevious().getEndDate());
        value.put("previousStatus", candidate.getPrevious() == null ? null : candidate.getPrevious().getStatus());
        value.put("nextOrderId", candidate.getNext() == null ? null : candidate.getNext().getOrderId());
        value.put("nextStart", candidate.getNext() == null ? null : candidate.getNext().getStartDate());
        value.put("nextEnd", candidate.getNext() == null ? null : candidate.getNext().getEndDate());
        value.put("nextStatus", candidate.getNext() == null ? null : candidate.getNext().getStatus());
        value.put("previousDirect", candidate.isPreviousDirectShipRequired());
        value.put("nextDirect", candidate.isNextDirectShipRequired());
        value.put("previousTransportDays", candidate.getPreviousTransportDays());
        value.put("nextTransportDays", candidate.getNextTransportDays());
        value.put("previousTemporaryKey", candidate.getPreviousTemporaryKey());
        value.put("nextTemporaryKey", candidate.getNextTemporaryKey());
        return value;
    }

    private ScheduleOptimizationSuggestion requireVisible(Long id) {
        ScheduleOptimizationSuggestion item = suggestionRepository.selectById(id);
        if (item == null || Boolean.TRUE.equals(item.getDeleteStatus()) || !isVisible(item)) {
            throw new IllegalArgumentException("排机优化建议不存在或无权查看");
        }
        return item;
    }

    private boolean isVisible(ScheduleOptimizationSuggestion item) {
        if (item == null || !DataScope.canViewOrder(orderRepository.findById(item.getRentalOrderId()))) return false;
        JsonNode plan = read(item.getBestPlanJson());
        if (!ScheduleTwoOrderSwapPlanner.PLAN_KIND.equals(plan.path("planKind").asText())) return true;
        for (JsonNode move : plan.path("moves")) {
            RentalOrder order = orderRepository.findById(move.path("orderId").asLong());
            if (order == null || !DataScope.canViewOrder(order)) return false;
            JsonNode selection = move.path("selection");
            if (selection.path("previousDirectShip").asBoolean(false)
                    && !canViewRelatedOrder(selection.path("previousOrderId"))) return false;
            if (selection.path("nextDirectShip").asBoolean(false)
                    && !canViewRelatedOrder(selection.path("nextOrderId"))) return false;
        }
        return true;
    }

    private boolean canViewRelatedOrder(JsonNode orderIdNode) {
        if (orderIdNode == null || orderIdNode.isNull()) return false;
        long orderId;
        try {
            orderId = orderIdNode.isIntegralNumber()
                    ? orderIdNode.longValue()
                    : Long.parseLong(orderIdNode.asText());
        } catch (NumberFormatException error) {
            return false;
        }
        return orderId > 0L && DataScope.canViewOrder(orderRepository.findById(orderId));
    }

    private Map<String, Object> visibleView(ScheduleOptimizationSuggestion item) {
        return isVisible(item) ? toView(item) : null;
    }

    private void requireVisibleOrder(RentalOrder order) {
        if (order == null || !DataScope.canViewOrder(order)) {
            throw new IllegalArgumentException("订单不存在或无权操作");
        }
    }

    private Map<String, Object> toView(ScheduleOptimizationSuggestion item) {
        RentalOrder order = orderRepository.findById(item.getRentalOrderId());
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.getId());
        value.put("basisHash", item.getBasisHash());
        value.put("type", item.getSuggestionType());
        value.put("status", item.getStatus());
        value.put("applyEnabled", applyEnabled && (!"CONSOLIDATION".equals(item.getSuggestionType()) || consolidationApplyEnabled));
        value.put("orderId", item.getRentalOrderId());
        value.put("orderNo", order == null ? null : order.getOrderNo());
        value.put("currentEquipmentId", item.getCurrentEquipmentId());
        value.put("currentEquipmentName", order == null ? null : order.getEquipmentName());
        value.put("recommendedEquipmentId", item.getRecommendedEquipmentId());
        value.put("reason", item.getReason());
        JsonNode plan = read(item.getBestPlanJson());
        value.put("selectionVersion", plan.path("selectionVersion").asText(null));
        value.put("selectionRank", plan.path("selectionRank").asInt(Integer.MAX_VALUE));
        value.put("candidateBasisHash", plan.path("candidateBasisHash").asText(null));
        value.put("planKind", plan.path("planKind").asText(null));
        value.put("bestPlan", plan.hasNonNull("equipmentId") || plan.hasNonNull("planKind") ? scopedPlans(plan) : null);
        value.put("alternatives", scopedPlans(read(item.getAlternativesJson())));
        value.put("detectedAt", item.getDetectedAt());
        value.put("lastSeenAt", item.getLastSeenAt());
        return value;
    }

    private List<Map<String,Object>> timeline(List<RentalOrder> orders,Long equipmentId,Long exclude) {
        return orders.stream().filter(o->Objects.equals(o.getEquipmentId(),equipmentId) && !Objects.equals(o.getId(),exclude))
                .map(o->{Map<String,Object> row;
                    if(DataScope.canViewOrder(o)) row=orderSnapshot(o);
                    else {row=new LinkedHashMap<>();row.put("startDate",o.getStartDate());row.put("endDate",o.getEndDate());row.put("detailsVisible",false);}
                    row.put("sendEstimateDays",o.getSendEstimateDays());row.put("returnEstimateDays",o.getReturnEstimateDays());return row;}).collect(Collectors.toList());
    }

    private static Map<String, Object> orderSnapshot(RentalOrder order) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("orderId", order.getId());
        value.put("orderNo", order.getOrderNo());
        value.put("equipmentId", order.getEquipmentId());
        value.put("equipmentName", order.getEquipmentName());
        value.put("equipmentSn", order.getEquipmentSn());
        value.put("startDate", order.getStartDate());
        value.put("endDate", order.getEndDate());
        value.put("status", order.getStatus());
        value.put("sendEstimateDays",order.getSendEstimateDays());value.put("returnEstimateDays",order.getReturnEstimateDays());value.put("pickupMethod",order.getPickupMethod());
        value.put("hasOutboundWaybill", StringUtils.hasText(order.getTrackingNoSend()));
        return value;
    }

    private void audit(ScheduleOptimizationSuggestion item, String action, Object before, Object after, String key) {
        ScheduleOptimizationAudit audit = new ScheduleOptimizationAudit();
        audit.setSuggestionId(item.getId());
        audit.setAction(action);
        audit.setRentalOrderId(item.getRentalOrderId());
        audit.setBeforeJson(write(before));
        audit.setAfterJson(write(after));
        audit.setIdempotencyKey(key);
        audit.setDeleteStatus(false);
        auditRepository.insert(audit);
    }

    public void invalidateRelatedEquipment(Set<Long> equipmentIds,Long except) {
        if(equipmentIds==null || equipmentIds.isEmpty())return;
        suggestionRepository.update(null,new LambdaUpdateWrapper<ScheduleOptimizationSuggestion>()
            .eq(ScheduleOptimizationSuggestion::getStatus,PENDING)
            .ne(except!=null,ScheduleOptimizationSuggestion::getId,except)
            .in(ScheduleOptimizationSuggestion::getCurrentEquipmentId,equipmentIds)
            .set(ScheduleOptimizationSuggestion::getStatus,INVALID)
            .set(ScheduleOptimizationSuggestion::getInvalidatedAt,LocalDateTime.now(SHANGHAI)));
        if(eventPublisher!=null)eventPublisher.publishEvent(new ScheduleOptimizationChangedEvent());
    }

    private void invalidate(Long id, String reason) {
        suggestionRepository.update(null, new LambdaUpdateWrapper<ScheduleOptimizationSuggestion>()
                .eq(ScheduleOptimizationSuggestion::getId, id)
                .eq(ScheduleOptimizationSuggestion::getStatus, PENDING)
                .set(ScheduleOptimizationSuggestion::getStatus, INVALID)
                .set(ScheduleOptimizationSuggestion::getInvalidatedAt, LocalDateTime.now(SHANGHAI))
                .set(ScheduleOptimizationSuggestion::getReason, reason));
    }

    private void finish(ScheduleOptimizationRun run, String status, int scanned, int suggestions,
                        int invalidated, String error) {
        run.setStatus(status);
        run.setScannedCount(scanned);
        run.setSuggestionCount(suggestions);
        run.setInvalidatedCount(invalidated);
        run.setErrorMessage(error);
        run.setFinishedAt(LocalDateTime.now(SHANGHAI));
        runRepository.updateById(run);
    }

    private static Map<String, Object> report(String id, String status, int scanned, int suggestions,
                                              int invalidated, String error) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("runId", id);
        value.put("status", status);
        value.put("scanned", scanned);
        value.put("suggestions", suggestions);
        value.put("invalidated", invalidated);
        value.put("error", error);
        return value;
    }

    private static boolean isEligibleTarget(RentalOrder order, LocalDate today) {
        return order != null && !Boolean.TRUE.equals(order.getDeleteStatus())
                && "CONFIRMED".equals(order.getStatus()) && order.getSendTime() == null
                && order.getEndDate() != null && !order.getEndDate().isBefore(today);
    }

    private static boolean isBlockedEquipment(String status) {
        return "DISABLED".equalsIgnoreCase(status) || "MAINTENANCE".equalsIgnoreCase(status)
                || "BROKEN".equalsIgnoreCase(status) || EquipmentStatusRules.SOLD.equalsIgnoreCase(status);
    }

    private String write(Object value) {
        if (value == null) return null;
        try { return objectMapper.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw new IllegalStateException("排机优化快照序列化失败", e); }
    }

    private JsonNode read(String value) {
        if (!StringUtils.hasText(value)) return objectMapper.nullNode();
        try { return objectMapper.readTree(value); }
        catch (JsonProcessingException e) { throw new IllegalStateException("排机优化快照解析失败", e); }
    }

    private JsonNode scopedPlans(JsonNode node) {
        if(node==null || node.isNull())return node;
        if(node.isObject() && node.has("detailsVisible") && node.hasNonNull("orderId")) {
            com.fasterxml.jackson.databind.node.ObjectNode object=(com.fasterxml.jackson.databind.node.ObjectNode)node;
            RentalOrder order=orderRepository.findById(node.path("orderId").asLong());
            boolean visible=DataScope.canViewOrder(order);
            object.put("detailsVisible",visible);
            if(visible)object.put("orderNo",order.getOrderNo());else object.remove("orderNo");
        }
        for(JsonNode child:node)scopedPlans(child);
        return node;
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(64);
            for (byte b : digest) out.append(String.format("%02x", b & 0xff));
            return out.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256不可用", e);
        }
    }

    private static String compact(String value) {
        if (value == null) return "unknown";
        return value.length() <= 500 ? value : value.substring(0, 500);
    }

    private static class Fresh {
        final RentalOrder order;
        final ScheduleOptimizationPlanner.Decision decision;
        final EquipmentRecommendationVO.Candidate candidate;
        final String basisHash;
        Fresh(RentalOrder order, ScheduleOptimizationPlanner.Decision decision,
              EquipmentRecommendationVO.Candidate candidate, String basisHash) {
            this.order = order;
            this.decision = decision;
            this.candidate = candidate;
            this.basisHash = basisHash;
        }
    }

    private static class SwapFresh {
        final EquipmentRecommendationService.CategorySnapshot snapshot;
        final Map<Long, RentalOrder> orders;
        final com.dji.common.vo.SchedulePlacementPreviewVO.Plan plan;
        final String basisHash;
        SwapFresh(EquipmentRecommendationService.CategorySnapshot snapshot, Map<Long, RentalOrder> orders,
                  com.dji.common.vo.SchedulePlacementPreviewVO.Plan plan, String basisHash) {
            this.snapshot = snapshot; this.orders = orders; this.plan = plan; this.basisHash = basisHash;
        }
    }

    private static class ScanFinding {
        final RentalOrder order;
        final ScheduleOptimizationPlanner.Decision decision;
        ScanFinding(RentalOrder order, ScheduleOptimizationPlanner.Decision decision) {
            this.order = order;
            this.decision = decision;
        }
    }
}
