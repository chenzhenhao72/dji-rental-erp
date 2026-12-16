package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.dto.*;
import com.dji.common.vo.SchedulePlacementPreviewVO;
import com.dji.entity.*;
import com.dji.repository.*;
import com.dji.security.DataScope;
import com.dji.security.SecurityUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;

/** Preview is read-only. Adoption is a single transaction over the final simultaneous graph. */
@Service @RequiredArgsConstructor
public class SchedulePlacementService {
    private final EquipmentRecommendationService recommendations;
    private final EquipmentRepository equipmentRepository;
    private final RentalOrderRepository orderRepository;
    private final RentalOrderService rentalOrders;
    private final ScheduleMoveGuard guard;
    private final SchedulePlacementOperationRepository operations;
    private final EquipmentDirectShipPlanRepository directPlans;
    private final SfShipmentRepository shipments;
    private final AccessoryRepository accessories;
    private final RentalOrderAccessoryRepository accessoryLines;
    private final AccessoryCategoryRepository accessoryCategories;
    private final AccessoryStockResolver stock;
    private final SchedulePlacementPlanner planner;
    private final ScheduleOptimizationService optimization;
    private final ObjectMapper json;
    @Value("${schedule.placement.enabled:false}") private boolean enabled;
    @Value("${schedule.placement.apply-enabled:false}") private boolean applyEnabled;
    private static final String DRAFT = "PLACEMENT_DRAFT";

    public SchedulePlacementPreviewVO preview(SchedulePlacementDraftDTO input) {
        SchedulePlacementPreviewVO out = new SchedulePlacementPreviewVO();
        out.setEnabled(enabled); out.setApplyEnabled(enabled && applyEnabled);
        if (!enabled) { out.setSearchStatus("DISABLED"); out.setMessage("联合腾位尚未开放"); return out; }
        requirePermissions();
        SchedulePlacementDraftDTO draft = normalizedDraft(input);
        EquipmentRecommendationService.CategorySnapshot snapshot = recommendations.loadSnapshot(draft.getCategoryId());
        Dependencies deps = dependencies(draft, snapshot);
        validateDraftAccessories(draft, deps);
        out = planner.preview(draft, snapshot, deps.movable);
        out.setEnabled(true); out.setApplyEnabled(applyEnabled);
        if (out.getPlan() != null) {
            if (!affectedScope(out.getPlan(), snapshot)) {
                out.setPlan(null); out.setMessage("关联订单不在当前操作范围内");
            } else out.getPlan().setVersion(bind(out.getPlan().getVersion(), deps.fingerprint));
        }
        return out;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public Map<String,Object> create(SchedulePlacementCreateDTO request) {
        requirePermissions();
        if (request == null || !Boolean.TRUE.equals(request.getConfirmed())
                || !StringUtils.hasText(request.getIdempotencyKey()) || !request.getIdempotencyKey().matches("[A-Za-z0-9._:-]{1,80}"))
            throw new IllegalArgumentException("请确认联合调整并提供有效幂等键");
        Long actor = SecurityUtils.getCurrentUserId();
        String hash = requestHash(request);
        SchedulePlacementOperation existing = operations.findByActorAndKey(actor, request.getIdempotencyKey());
        if (existing != null) return replay(existing, hash);
        if (!enabled || !applyEnabled) throw new IllegalStateException("联合腾位目前仅供预览，尚未开放采用");
        SchedulePlacementDraftDTO draft = normalizedDraft(request.getDraft());
        validateCreate(request, draft);
        // Every scheduling writer takes equipment before order before accessories. Lock the whole category
        // in ascending order so dependent moves and cycles are protected as one graph.
        EquipmentRecommendationService.CategorySnapshot initial = recommendations.loadSnapshot(draft.getCategoryId());
        List<Long> equipmentIds = initial.getEquipment().stream().map(Equipment::getId).sorted().collect(Collectors.toList());
        for (Long id : equipmentIds) {
            Equipment row = equipmentRepository.findByIdForUpdate(id);
            if (row == null || !Objects.equals(row.getCategoryId(), draft.getCategoryId())) throw stale();
        }
        // The first adopter may have committed while this transaction waited for the category locks.
        existing = operations.findByActorAndKey(actor, request.getIdempotencyKey());
        if (existing != null) return replay(existing, hash);
        EquipmentRecommendationService.CategorySnapshot locked = recommendations.loadSnapshot(draft.getCategoryId());
        if (!equipmentIds.equals(locked.getEquipment().stream().map(Equipment::getId).sorted().collect(Collectors.toList()))) throw stale();
        List<Long> orderIds = locked.getOrders().stream().map(RentalOrder::getId).filter(Objects::nonNull).sorted().collect(Collectors.toList());
        for (Long id : orderIds) if (orderRepository.findByIdForUpdate(id) == null) throw stale();
        for (Long id : orderIds) shipments.findActiveByOrderIdForUpdate(id);
        for (Long id : equipmentIds) directPlans.findPlannedByEquipmentIdForUpdate(id);
        List<Long> accessoryIds = accessoryIds(draft, locked);
        if (!accessoryIds.isEmpty()) accessories.lockByIds(accessoryIds);
        EquipmentRecommendationService.CategorySnapshot fresh = recommendations.loadSnapshot(draft.getCategoryId());
        Dependencies deps = dependencies(draft, fresh);
        SchedulePlacementPreviewVO.Plan submitted = json.convertValue(request.getPlan(), SchedulePlacementPreviewVO.Plan.class);
        String version = submitted.getVersion();
        int separator = version == null ? -1 : version.lastIndexOf('.');
        if (separator < 1 || !Objects.equals(version.substring(separator + 1), deps.fingerprint)) throw stale();
        submitted.setVersion(version.substring(0, separator));
        SchedulePlacementPreviewVO.Plan canonical = planner.validatePlan(draft, fresh, deps.movable, submitted);
        if (!affectedScope(canonical, fresh)) throw new IllegalArgumentException("无权调整全部关联订单");
        validateDraftAccessories(draft, deps);
        Map<Long,RentalOrder> beforeOrders = fresh.getOrders().stream().collect(Collectors.toMap(RentalOrder::getId, o -> o));
        Map<Long,Equipment> equipment = fresh.getEquipment().stream().collect(Collectors.toMap(Equipment::getId, e -> e));
        List<Map<String,Object>> before = new ArrayList<>();
        for (SchedulePlacementPreviewVO.Move move : canonical.getMoves()) {
            RentalOrder old = beforeOrders.get(move.getOrderId());
            if (old == null || !Objects.equals(old.getEquipmentId(), move.getFromEquipmentId())
                    || !deps.movable.contains(old.getId())) throw stale();
            before.add(scheduleImage(old));
        }
        SchedulePlacementOperation operation = new SchedulePlacementOperation();
        operation.setActorId(actor); operation.setIdempotencyKey(request.getIdempotencyKey());
        operation.setRequestHash(hash); operation.setPlanVersion(version); operation.setDeleteStatus(false);
        operation.setBeforeJson(write(before));
        try { operations.insert(operation); }
        catch (DuplicateKeyException race) {
            SchedulePlacementOperation won = operations.findByActorAndKey(actor, request.getIdempotencyKey());
            if (won == null) throw race;
            return replay(won, hash);
        }
        List<Map<String,Object>> after = new ArrayList<>();
        // No single-move apply or conflict check here: every assignment is validated against FINAL graph.
        for (SchedulePlacementPreviewVO.Move move : canonical.getMoves()) {
            RentalOrder old = beforeOrders.get(move.getOrderId());
            Equipment target = equipment.get(move.getToEquipmentId());
            if (target == null) throw stale();
            int changed = orderRepository.update(null, new LambdaUpdateWrapper<RentalOrder>()
                    .eq(RentalOrder::getId, old.getId()).eq(RentalOrder::getEquipmentId, old.getEquipmentId())
                    .eq(RentalOrder::getStatus, "CONFIRMED").isNull(RentalOrder::getSendTime)
                    .eq(RentalOrder::getDeleteStatus, false)
                    .set(RentalOrder::getEquipmentId, target.getId()).set(RentalOrder::getEquipmentName, target.getName())
                    .set(RentalOrder::getEquipmentSn, target.getSn()));
            if (changed != 1) throw stale();
            Map<String,Object> image = scheduleImage(old); image.put("equipmentId", target.getId()); image.put("equipmentName", target.getName()); image.put("equipmentSn", target.getSn()); after.add(image);
        }
        RentalOrderDTO dto = json.convertValue(request.getOrder(), RentalOrderDTO.class);
        dto.setEquipmentId(canonical.getEquipmentId()); dto.setPickupMethod(draft.getPickupMethod());
        dto.setSendEstimateDays(draft.getSendEstimateDays()); dto.setReturnEstimateDays(draft.getReturnEstimateDays());
        dto.setEquipmentRecommendation(null); dto.setIdempotencyKey(null); dto.setStatus("PENDING");
        RentalOrder created = rentalOrders.createPlacementPending(dto);
        if (created == null || created.getId() == null || !"PENDING".equals(created.getStatus()))
            throw new IllegalStateException("联合建单未返回待确认订单");
        List<EquipmentDirectShipPlan> newEdges = collectEdges(canonical, created.getId());
        for (EquipmentDirectShipPlan edge : newEdges) {
            // Existing protected edges remain untouched; a unique-slot collision aborts the entire group.
            if (directPlans.insert(edge) != 1) throw new IllegalStateException("直发计划写入失败");
        }
        after.add(scheduleImage(created));
        Map<String,Object> audit = new LinkedHashMap<>(); audit.put("orders", after);
        audit.put("directEdges", newEdges.stream().map(e -> Arrays.asList(e.getEquipmentId(), e.getFromOrderId(), e.getToOrderId(), e.getMinTransportDays())).collect(Collectors.toList()));
        operation.setRentalOrderId(created.getId()); operation.setAfterJson(write(audit));
        if (operations.updateById(operation) != 1) throw new IllegalStateException("联合建单审计写入失败");
        optimization.invalidateRelatedEquipment(new LinkedHashSet<>(equipmentIds), null);
        return result(operation, false);
    }

    private Dependencies dependencies(SchedulePlacementDraftDTO draft, EquipmentRecommendationService.CategorySnapshot snapshot) {
        Map<String,Object> state = new LinkedHashMap<>(); state.put("actor", SecurityUtils.getCurrentUserId());
        List<Object> orderState = new ArrayList<>(); Set<Long> movable = new LinkedHashSet<>();
        for (RentalOrder order : snapshot.getOrders().stream().sorted(Comparator.comparing(RentalOrder::getId)).collect(Collectors.toList())) {
            List<SfShipment> ss = shipments.findByOrderId(order.getId());
            List<Object> shipmentState = new ArrayList<>();
            if (ss != null) for (SfShipment s : ss.stream().sorted(Comparator.comparing(SfShipment::getId)).collect(Collectors.toList()))
                shipmentState.add(Arrays.asList(s.getId(), s.getStatus(), s.getWaybillNo(), s.getRequestHash(), s.getTrackingFillStatus(), s.getModifyTime(), s.getDeleteStatus()));
            List<RentalOrderAccessory> ls = lines(order.getId());
            String reason = guard.reason(order, draft.getCategoryId(), false);
            boolean visible = DataScope.canViewOrder(order);
            orderState.add(Arrays.asList(order.getId(), order.getStatus(), order.getSendTime(), order.getTrackingNoSend(),
                    order.getDirectShipToOrderId(), order.getCreateUser(), visible, reason, shipmentState, ls));
            if (visible && reason == null) movable.add(order.getId());
        }
        state.put("orders", orderState);
        List<Long> ids = accessoryIds(draft, snapshot);
        List<Accessory> archive = ids.isEmpty() ? Collections.emptyList() : accessories.selectList(new LambdaQueryWrapper<Accessory>().in(Accessory::getId, ids).eq(Accessory::getDeleteStatus, false));
        List<AccessoryCategory> fits = ids.isEmpty() ? Collections.emptyList() : accessoryCategories.selectList(new LambdaQueryWrapper<AccessoryCategory>().in(AccessoryCategory::getAccessoryId, ids));
        archive = new ArrayList<>(archive); archive.sort(Comparator.comparing(Accessory::getId));
        fits = new ArrayList<>(fits); fits.sort(Comparator.comparing(AccessoryCategory::getAccessoryId).thenComparing(AccessoryCategory::getCategoryId));
        Map<Long,Integer> occupied = ids.isEmpty() ? Collections.emptyMap() : stock.occupiedQty(ids, null);
        state.put("accessories", archive); state.put("fits", fits); state.put("occupied", new TreeMap<>(occupied));
        state.put("draftAccessories", normalizedAccessories(draft.getAccessories()));
        return new Dependencies(movable, digest(write(state)), archive, fits, occupied);
    }
    private List<RentalOrderAccessory> lines(Long orderId) {
        List<RentalOrderAccessory> rows = accessoryLines.findByOrderId(orderId);
        if (rows == null) return Collections.emptyList();
        return rows.stream().sorted(Comparator.comparing(RentalOrderAccessory::getId, Comparator.nullsLast(Comparator.naturalOrder()))).collect(Collectors.toList());
    }
    private List<Long> accessoryIds(SchedulePlacementDraftDTO draft, EquipmentRecommendationService.CategorySnapshot snapshot) {
        Set<Long> ids = new TreeSet<>(normalizedAccessories(draft.getAccessories()).keySet());
        for (RentalOrder order : snapshot.getOrders()) for (RentalOrderAccessory line : lines(order.getId()))
            if (line.getAccessoryId() != null) ids.add(line.getAccessoryId());
        return new ArrayList<>(ids);
    }
    private void validateDraftAccessories(SchedulePlacementDraftDTO draft, Dependencies deps) {
        for (Map.Entry<Long,Integer> line : normalizedAccessories(draft.getAccessories()).entrySet()) {
            Accessory a = deps.archive.stream().filter(x -> Objects.equals(x.getId(), line.getKey())).findFirst().orElse(null);
            if (a == null || !Boolean.TRUE.equals(a.getStatus())) throw new IllegalArgumentException("草稿配件不存在或已停用");
            if (!Boolean.TRUE.equals(a.getFitAll()) && deps.fits.stream().noneMatch(f -> Objects.equals(f.getAccessoryId(), a.getId()) && Objects.equals(f.getCategoryId(), draft.getCategoryId())))
                throw new IllegalArgumentException("草稿配件与设备分类不兼容");
            if ((a.getTotalQty() == null ? 0 : a.getTotalQty()) - deps.occupied.getOrDefault(a.getId(), 0) < line.getValue())
                throw new IllegalArgumentException("草稿配件库存不足");
        }
    }
    private boolean affectedScope(SchedulePlacementPreviewVO.Plan plan, EquipmentRecommendationService.CategorySnapshot snapshot) {
        Set<Long> affected = new LinkedHashSet<>();
        for (SchedulePlacementPreviewVO.Move m : plan.getMoves()) { affected.add(m.getOrderId()); addAffected(affected, m.getSelection()); }
        addAffected(affected, plan.getDraftSelection());
        for (Long id : affected) if (snapshot.getOrders().stream().filter(o -> Objects.equals(o.getId(), id)).noneMatch(DataScope::canViewOrder)) return false;
        return true;
    }
    private static void addAffected(Set<Long> ids, EquipmentRecommendationSelectionDTO s) {
        if (s == null) throw new IllegalArgumentException("联合方案交接参数缺失");
        // Ordinary neighbours are returned in the canonical selection too; do not leak their IDs.
        if (s.getPreviousOrderId() != null) ids.add(s.getPreviousOrderId());
        if (s.getNextOrderId() != null) ids.add(s.getNextOrderId());
    }
    List<EquipmentDirectShipPlan> collectEdges(SchedulePlacementPreviewVO.Plan plan, Long draftId) {
        Map<String,EquipmentDirectShipPlan> edges = new TreeMap<>();
        addEdges(edges, draftId, plan.getDraftSelection(), draftId);
        for (SchedulePlacementPreviewVO.Move move : plan.getMoves()) addEdges(edges, move.getOrderId(), move.getSelection(), draftId);
        return new ArrayList<>(edges.values());
    }
    private void addEdges(Map<String,EquipmentDirectShipPlan> edges, Long current, EquipmentRecommendationSelectionDTO selection, Long draftId) {
        if (Boolean.TRUE.equals(selection.getPreviousDirectShip())) addEdge(edges, selection.getEquipmentId(), resolve(selection.getPreviousOrderId(), selection.getPreviousTemporaryKey(), draftId), current, selection.getPreviousTransportDays(), draftId);
        if (Boolean.TRUE.equals(selection.getNextDirectShip())) addEdge(edges, selection.getEquipmentId(), current, resolve(selection.getNextOrderId(), selection.getNextTemporaryKey(), draftId), selection.getNextTransportDays(), draftId);
    }
    private static Long resolve(Long id, String key, Long draftId) {
        if (DRAFT.equals(key) && id == null) return draftId;
        if (StringUtils.hasText(key) || id == null || id <= 0) throw new IllegalArgumentException("联合方案相邻订单无效");
        return id;
    }
    private static void addEdge(Map<String,EquipmentDirectShipPlan> edges, Long equipment, Long from, Long to, Integer days, Long draftId) {
        if (equipment == null || from.equals(to) || days == null || days < 2) throw new IllegalArgumentException("直发衔接至少需要两整天运输");
        String key = equipment + ":" + from + ":" + to;
        EquipmentDirectShipPlan prior = edges.get(key);
        if (prior != null) { if (!Objects.equals(prior.getMinTransportDays(), days)) throw new IllegalArgumentException("共享直发衔接时效不一致"); return; }
        EquipmentDirectShipPlan e = new EquipmentDirectShipPlan(); e.setEquipmentId(equipment); e.setFromOrderId(from); e.setToOrderId(to);
        e.setMinTransportDays(days);
        e.setStatus(Objects.equals(from, draftId) || Objects.equals(to, draftId) ? "DRAFT" : "PLANNED");
        e.setDeleteStatus(false); edges.put(key, e);
    }
    private SchedulePlacementDraftDTO normalizedDraft(SchedulePlacementDraftDTO input) {
        if (input == null) throw new IllegalArgumentException("请提供新订单草稿");
        SchedulePlacementDraftDTO d = json.convertValue(input, SchedulePlacementDraftDTO.class);
        if (d.getCategoryId() == null || d.getStartDate() == null || d.getEndDate() == null || d.getEndDate().isBefore(d.getStartDate())
                || d.getExcludeOrderId() != null || (d.getTemporaryOccupancies() != null && !d.getTemporaryOccupancies().isEmpty())
                || !("SELF".equals(d.getPickupMethod()) || "EXPRESS".equals(d.getPickupMethod()))
                || d.getSendEstimateDays() == null || d.getReturnEstimateDays() == null || d.getSendEstimateDays() < 0 || d.getReturnEstimateDays() < 0)
            throw new IllegalArgumentException("联合腾位仅接受完整有效的新订单草稿");
        if ("SELF".equals(d.getPickupMethod())) { d.setSendEstimateDays(0); d.setReturnEstimateDays(0); }
        normalizedAccessories(d.getAccessories()); return d;
    }
    private void validateCreate(SchedulePlacementCreateDTO r, SchedulePlacementDraftDTO d) {
        RentalOrderDTO o = r.getOrder();
        if (o == null || o.getId() != null || !StringUtils.hasText(o.getCustomerName()) || r.getPlan() == null
                || !Objects.equals(o.getEquipmentId(), r.getPlan().getEquipmentId())
                || !Objects.equals(o.getStartDate(), d.getStartDate()) || !Objects.equals(o.getEndDate(), d.getEndDate())
                || !Objects.equals(o.getPickupMethod(), d.getPickupMethod()) || o.getSendEstimateDays() == null || o.getReturnEstimateDays() == null
                || o.getSendEstimateDays() < 0 || o.getReturnEstimateDays() < 0
                || !Objects.equals("SELF".equals(o.getPickupMethod()) ? 0 : o.getSendEstimateDays(), d.getSendEstimateDays())
                || !Objects.equals("SELF".equals(o.getPickupMethod()) ? 0 : o.getReturnEstimateDays(), d.getReturnEstimateDays())
                || !normalizedAccessories(o.getAccessories()).equals(normalizedAccessories(d.getAccessories()))
                || StringUtils.hasText(o.getTrackingNoSend()) || o.getSendTime() != null || o.getReturnTime() != null)
            throw new IllegalArgumentException("新订单与预览草稿不一致，请重新预览");
    }
    private static Map<Long,Integer> normalizedAccessories(List<OrderAccessoryDTO> lines) {
        Map<Long,Integer> out = new TreeMap<>();
        if (lines != null) for (OrderAccessoryDTO l : lines) {
            if (l == null || l.getAccessoryId() == null || l.getQty() == null || l.getQty() <= 0) throw new IllegalArgumentException("配件数量必须为正整数");
            try { out.put(l.getAccessoryId(), Math.addExact(out.getOrDefault(l.getAccessoryId(), 0), l.getQty())); }
            catch (ArithmeticException e) { throw new IllegalArgumentException("配件数量超限"); }
        }
        return out;
    }
    private static void requirePermissions() {
        if (SecurityUtils.getCurrentUserId() == null || !SecurityUtils.hasPermission("rental-order:create") || !SecurityUtils.hasPermission("rental-order:update"))
            throw new IllegalArgumentException("联合腾位需要新建和修改订单权限");
    }
    String requestHash(SchedulePlacementCreateDTO request) { return digest(write(canonical(json.valueToTree(request)))); }
    private Object canonical(JsonNode node) {
        if (node.isObject()) { Map<String,Object> sorted = new TreeMap<>(); node.fields().forEachRemaining(e -> sorted.put(e.getKey(), canonical(e.getValue()))); return sorted; }
        if (node.isArray()) { List<Object> values = new ArrayList<>(); node.forEach(x -> values.add(canonical(x))); return values; }
        return node;
    }
    private Map<String,Object> replay(SchedulePlacementOperation o, String hash) {
        if (!Objects.equals(o.getRequestHash(), hash)) throw new IllegalArgumentException("同一幂等键已用于不同请求");
        if (o.getRentalOrderId() == null) throw new IllegalStateException("联合建单尚未完成，请稍后重试");
        return result(o, true);
    }
    private static Map<String,Object> result(SchedulePlacementOperation o, boolean replayed) {
        Map<String,Object> out = new LinkedHashMap<>(); out.put("orderId", o.getRentalOrderId()); out.put("operationId", o.getId()); out.put("replayed", replayed); return out;
    }
    private static Map<String,Object> scheduleImage(RentalOrder o) {
        Map<String,Object> image = new LinkedHashMap<>(); image.put("orderId", o.getId()); image.put("equipmentId", o.getEquipmentId());
        image.put("equipmentName", o.getEquipmentName()); image.put("equipmentSn", o.getEquipmentSn());
        image.put("status", o.getStatus()); image.put("startDate", o.getStartDate()); image.put("endDate", o.getEndDate());
        image.put("sendEstimateDays", o.getSendEstimateDays()); image.put("returnEstimateDays", o.getReturnEstimateDays()); image.put("pickupMethod", o.getPickupMethod()); return image;
    }
    private String write(Object value) { try { return json.writeValueAsString(value); } catch (Exception e) { throw new IllegalStateException("联合排程序列化失败", e); } }
    private static String digest(String s) { try { StringBuilder out = new StringBuilder(); for (byte b : MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))) out.append(String.format("%02x", b & 255)); return out.toString(); } catch (Exception e) { throw new IllegalStateException(e); } }
    private static String bind(String plannerVersion, String dependencies) { return plannerVersion + "." + dependencies; }
    private static IllegalArgumentException stale() { return new IllegalArgumentException("订单、设备、寄件或配件已变化，请重新预览联合腾位"); }
    private static class Dependencies {
        final Set<Long> movable; final String fingerprint; final List<Accessory> archive; final List<AccessoryCategory> fits; final Map<Long,Integer> occupied;
        Dependencies(Set<Long> movable, String fingerprint, List<Accessory> archive, List<AccessoryCategory> fits, Map<Long,Integer> occupied) {
            this.movable=movable; this.fingerprint=fingerprint; this.archive=archive; this.fits=fits; this.occupied=occupied;
        }
    }
}
