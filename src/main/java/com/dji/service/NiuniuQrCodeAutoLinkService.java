package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.dji.entity.NiuniuOrderSnapshot;
import com.dji.entity.NiuniuQrCodeRequest;
import com.dji.entity.RentalOrder;
import com.dji.entity.AuditLog;
import com.dji.repository.AuditLogRepository;
import com.dji.repository.NiuniuOrderSnapshotRepository;
import com.dji.repository.NiuniuQrCodeRequestRepository;
import com.dji.repository.RentalOrderRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** ERP免押码业务意图与牛牛订单快照的自动关联协调器。 */
@Service
@RequiredArgsConstructor
public class NiuniuQrCodeAutoLinkService {

    private final NiuniuOrderSnapshotRepository snapshotRepository;
    private final NiuniuQrCodeRequestRepository qrCodeRequestRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final AuditLogRepository auditLogRepository;
    private final NiuniuOrderLinkService orderLinkService;
    private final ObjectMapper objectMapper;

    @Transactional
    public boolean reconcileSnapshot(String externalOrderNo) { return reconcileSnapshot(null, externalOrderNo); }
    public boolean reconcileSnapshot(Long accountId, String externalOrderNo) {
        if (!StringUtils.hasText(externalOrderNo)) return false;
        if (accountId == null) throw new IllegalArgumentException("二维码自动关联必须指定牛牛账号");
        NiuniuOrderSnapshot snapshot = snapshotRepository.findByAccountIdAndExternalOrderNo(accountId, externalOrderNo.trim());
        if (!isActiveAndComplete(snapshot)) return false;

        List<NiuniuQrCodeRequest> matchingRequests = unresolvedRequests().stream()
                .filter(request -> matches(snapshot, request))
                .collect(Collectors.toList());
        if (matchingRequests.isEmpty()) return false;
        matchingRequests.sort(Comparator.comparing(NiuniuQrCodeRequest::getId));
        List<NiuniuQrCodeRequest> lockedMatches = new ArrayList<>();
        for (NiuniuQrCodeRequest request : matchingRequests) {
            NiuniuQrCodeRequest locked = qrCodeRequestRepository.findByIdForUpdate(request.getId());
            if (isUnresolved(locked) && matches(snapshot, locked)) lockedMatches.add(locked);
        }
        if (lockedMatches.isEmpty()) return false;
        if (lockedMatches.size() > 1) {
            lockedMatches.forEach(request -> mark(request, "CONFLICT", null,
                    "匹配到多个免押码生成记录，请人工确认"));
            return false;
        }

        NiuniuQrCodeRequest lockedRequest = lockedMatches.get(0);
        List<NiuniuOrderSnapshot> matchingSnapshots = eligibleSnapshots(snapshot, lockedRequest).stream()
                .filter(candidate -> matches(candidate, lockedRequest))
                .collect(Collectors.toList());
        if (matchingSnapshots.size() != 1) {
            mark(lockedRequest, "CONFLICT", null, matchingSnapshots.isEmpty()
                    ? "没有匹配到有效牛牛订单" : "匹配到多个牛牛订单，请人工确认");
            return false;
        }

        return reconcileLockedCandidate(snapshot, lockedRequest);
    }

    private boolean reconcileLockedCandidate(NiuniuOrderSnapshot snapshot,
                                              NiuniuQrCodeRequest lockedRequest) {
        RentalOrder rentalOrder = rentalOrderRepository.findByIdForUpdate(lockedRequest.getRentalOrderId());
        if (rentalOrder == null || Boolean.TRUE.equals(rentalOrder.getDeleteStatus())) {
            mark(lockedRequest, "SKIPPED", null, "租赁订单不存在或已删除");
            return false;
        }
        if ("CANCELLED".equals(rentalOrder.getStatus()) || rentalOrder.getCancelledAt() != null) {
            mark(lockedRequest, "SKIPPED", null, "租赁订单已取消");
            return false;
        }
        if (StringUtils.hasText(rentalOrder.getNiuniuDepositNo())
                && !snapshot.getExternalOrderNo().equals(rentalOrder.getNiuniuDepositNo())) {
            mark(lockedRequest, "CONFLICT", null, "租赁订单已关联其他牛牛订单");
            return false;
        }
        if (snapshot.getRentalOrderId() != null
                && !lockedRequest.getRentalOrderId().equals(snapshot.getRentalOrderId())) {
            mark(lockedRequest, "CONFLICT", null, "牛牛订单已关联其他租赁订单");
            return false;
        }

        boolean associationCreated = !lockedRequest.getRentalOrderId().equals(snapshot.getRentalOrderId())
                || !snapshot.getExternalOrderNo().equals(rentalOrder.getNiuniuDepositNo());
        if (associationCreated) {
            orderLinkService.reconcileRentalOrderLinkBySnapshotId(lockedRequest.getRentalOrderId(), snapshot.getId());
        }
        applyDepositStatus(rentalOrder, snapshot.getExternalStatus());
        mark(lockedRequest, "LINKED", snapshot.getExternalOrderNo(), null);
        return associationCreated;
    }

    @Transactional
    public int reconcilePendingRequests() {
        List<NiuniuQrCodeRequest> requests = unresolvedRequests();
        if (requests.isEmpty()) return 0;
        List<NiuniuOrderSnapshot> snapshots = snapshotRepository.selectList(
                new QueryWrapper<NiuniuOrderSnapshot>()
                        .eq("delete_status", false)
                        .and(wrapper -> wrapper.isNull("external_status")
                                .or().ne("external_status", 0)));
        Map<MatchKey, List<NiuniuQrCodeRequest>> requestsByKey = new LinkedHashMap<>();
        for (NiuniuQrCodeRequest request : requests) {
            MatchKey key = MatchKey.from(request);
            if (key != null) requestsByKey.computeIfAbsent(key, ignored -> new ArrayList<>()).add(request);
        }
        Map<MatchKey, List<NiuniuOrderSnapshot>> snapshotsByKey = new HashMap<>();
        for (NiuniuOrderSnapshot snapshot : snapshots) {
            MatchKey key = MatchKey.from(snapshot, this);
            if (key != null) snapshotsByKey.computeIfAbsent(key, ignored -> new ArrayList<>()).add(snapshot);
        }
        int linked = 0;
        for (Map.Entry<MatchKey, List<NiuniuQrCodeRequest>> entry : requestsByKey.entrySet()) {
            List<NiuniuQrCodeRequest> sameRequests = entry.getValue();
            List<NiuniuOrderSnapshot> sameSnapshots = snapshotsByKey.get(entry.getKey());
            if (sameSnapshots == null || sameSnapshots.isEmpty()) continue;
            if (sameRequests.size() != 1 || sameSnapshots.size() != 1) {
                sameRequests.sort(Comparator.comparing(NiuniuQrCodeRequest::getId));
                for (NiuniuQrCodeRequest request : sameRequests) {
                    NiuniuQrCodeRequest locked = qrCodeRequestRepository.findByIdForUpdate(request.getId());
                    if (isUnresolved(locked)) {
                        mark(locked, "CONFLICT", null, sameRequests.size() > 1
                                ? "匹配到多个免押码生成记录，请人工确认"
                                : "匹配到多个牛牛订单，请人工确认");
                    }
                }
                continue;
            }
            NiuniuQrCodeRequest request = sameRequests.get(0);
            NiuniuOrderSnapshot snapshot = sameSnapshots.get(0);
            if (!matches(snapshot, request)) continue;
            NiuniuQrCodeRequest locked = qrCodeRequestRepository.findByIdForUpdate(request.getId());
            if (!isUnresolved(locked)) continue;
        if (snapshot.getNiuniuAccountId() == null) continue;
            NiuniuOrderSnapshot fresh = snapshotRepository.findByAccountIdAndExternalOrderNo(snapshot.getNiuniuAccountId(), snapshot.getExternalOrderNo());
            if (!matches(fresh, locked)) continue;
            if (reconcileLockedCandidate(fresh, locked)) linked++;
        }
        return linked;
    }

    @Transactional
    public int backfillHistoricalRequests() {
        List<NiuniuQrCodeRequest> requests = qrCodeRequestRepository.selectList(
                new QueryWrapper<NiuniuQrCodeRequest>()
                        .eq("delete_status", false)
                        .eq("status", "SUCCEEDED")
                        .and(wrapper -> wrapper.isNull("link_status")
                                .or().in("link_status", "PENDING", "CONFLICT"))
                        .and(wrapper -> wrapper.isNull("rental_order_id")
                                .or().isNull("deposit_amount")
                                .or().isNull("total_rent_price")
                                .or().isNull("rent_start_date")
                                .or().isNull("rent_end_date")
                                .or().isNull("guarantee_days"))
                        .orderByAsc("create_time")
                        .last("LIMIT 500"));
        if (requests.isEmpty()) return 0;
        List<String> requestKeys = requests.stream()
                .map(NiuniuQrCodeRequest::getRequestKey)
                .filter(StringUtils::hasText)
                .distinct()
                .collect(Collectors.toList());
        List<AuditLog> audits = auditLogRepository.selectList(new QueryWrapper<AuditLog>()
                .eq("delete_status", false)
                .eq("module", "牛牛免押")
                .eq("action", "生成牛牛免押二维码")
                .in("JSON_UNQUOTE(JSON_EXTRACT(detail, '$.requestKey'))", requestKeys)
                .orderByDesc("create_time"));
        Map<String, JsonNode> detailByRequestKey = new HashMap<>();
        for (AuditLog audit : audits) {
            if (!StringUtils.hasText(audit.getDetail())) continue;
            try {
                JsonNode detail = objectMapper.readTree(audit.getDetail());
                String requestKey = detail.path("requestKey").asText();
                if (StringUtils.hasText(requestKey)) detailByRequestKey.putIfAbsent(requestKey, detail);
            } catch (Exception ignored) {
                // 非JSON历史审计不参与免押码回填。
            }
        }
        int updated = 0;
        for (NiuniuQrCodeRequest request : requests) {
            JsonNode detail = detailByRequestKey.get(request.getRequestKey());
            if (detail == null) {
                markBackfillSkipped(request, "未找到对应的历史审计记录，停止自动回填");
                updated++;
                continue;
            }
            boolean changed;
            try {
                changed = fillMissingFromAudit(request, detail);
            } catch (Exception ignored) {
                markBackfillSkipped(request, "历史审计字段格式错误，停止自动回填");
                updated++;
                continue;
            }
            if (changed) {
                if (qrCodeRequestRepository.updateById(request) != 1) {
                    throw new IllegalStateException("历史免押码生成记录回填失败，请稍后重试");
                }
                updated++;
            }
        }
        return updated;
    }

    private List<NiuniuQrCodeRequest> unresolvedRequests() {
        return qrCodeRequestRepository.selectList(new QueryWrapper<NiuniuQrCodeRequest>()
                .eq("delete_status", false)
                .eq("status", "SUCCEEDED")
                .isNotNull("rental_order_id")
                .isNull("linked_external_order_no")
                .and(wrapper -> wrapper.isNull("link_status")
                        .or().in("link_status", "PENDING", "CONFLICT")));
    }

    private List<NiuniuOrderSnapshot> eligibleSnapshots(NiuniuOrderSnapshot current,
                                                         NiuniuQrCodeRequest request) {
        return snapshotRepository.selectList(new QueryWrapper<NiuniuOrderSnapshot>()
                .eq("delete_status", false)
                .eq("niuniu_account_id", current.getNiuniuAccountId())
                .and(wrapper -> wrapper.isNull("external_status")
                        .or().ne("external_status", 0))
                .eq("deposit_amount", request.getDepositAmount())
                .eq("total_rent_price", request.getTotalRentPrice())
                .eq("day_num", request.getGuaranteeDays())
                .and(wrapper -> wrapper.isNull("rental_order_id")
                        .or().eq("id", current.getId())));
    }

    private boolean isActiveAndComplete(NiuniuOrderSnapshot snapshot) {
        return snapshot != null && !Boolean.TRUE.equals(snapshot.getDeleteStatus())
                && (snapshot.getExternalStatus() == null || snapshot.getExternalStatus() != 0)
                && snapshot.getDepositAmount() != null && snapshot.getTotalRentPrice() != null
                && snapshot.getDayNum() != null && datePart(snapshot.getRentStartTime()) != null
                && datePart(snapshot.getRentEndTime()) != null;
    }

    private boolean isUnresolved(NiuniuQrCodeRequest request) {
        return request != null && "SUCCEEDED".equals(request.getStatus())
                && request.getRentalOrderId() != null
                && !StringUtils.hasText(request.getLinkedExternalOrderNo())
                && (!StringUtils.hasText(request.getLinkStatus())
                    || "PENDING".equals(request.getLinkStatus())
                    || "CONFLICT".equals(request.getLinkStatus()));
    }

    private boolean matches(NiuniuOrderSnapshot snapshot, NiuniuQrCodeRequest request) {
        if (!isActiveAndComplete(snapshot) || !isUnresolved(request)
                || !java.util.Objects.equals(snapshot.getNiuniuAccountId(), request.getNiuniuAccountId())
                || request.getDepositAmount() == null || request.getTotalRentPrice() == null
                || request.getRentStartDate() == null || request.getRentEndDate() == null
                || request.getGuaranteeDays() == null) return false;
        if (!sameAmount(snapshot.getDepositAmount(), request.getDepositAmount())
                || !sameAmount(snapshot.getTotalRentPrice(), request.getTotalRentPrice())
                || !request.getGuaranteeDays().equals(snapshot.getDayNum())
                || !request.getRentStartDate().equals(datePart(snapshot.getRentStartTime()))
                || !request.getRentEndDate().equals(datePart(snapshot.getRentEndTime()))) return false;
        LocalDateTime sourceCreatedAt = dateTime(snapshot.getSourceCreateTime());
        return sourceCreatedAt != null && request.getCreateTime() != null
                && !sourceCreatedAt.isBefore(request.getCreateTime());
    }

    private boolean sameAmount(BigDecimal left, BigDecimal right) {
        return left != null && right != null && left.compareTo(right) == 0;
    }

    private LocalDate datePart(String value) {
        if (!StringUtils.hasText(value) || value.trim().length() < 10) return null;
        try {
            return LocalDate.parse(value.trim().substring(0, 10));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private LocalDateTime dateTime(String value) {
        if (!StringUtils.hasText(value) || value.trim().length() < 19) return null;
        try {
            return LocalDateTime.parse(value.trim().substring(0, 19).replace(' ', 'T'));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private void mark(NiuniuQrCodeRequest request, String status,
                      String externalOrderNo, String reason) {
        request.setLinkStatus(status);
        request.setLinkedExternalOrderNo(externalOrderNo);
        request.setLinkedAt("LINKED".equals(status) ? LocalDateTime.now() : null);
        request.setConflictReason(reason);
        if (qrCodeRequestRepository.updateById(request) != 1) {
            throw new IllegalStateException("免押码关联结果更新失败，请稍后重试");
        }
    }

    private void applyDepositStatus(RentalOrder order, Integer externalStatus) {
        String mapped = externalStatus != null && externalStatus == 1 ? "PAID"
                : externalStatus != null && externalStatus == 2 ? "RETURNED" : null;
        if (mapped == null || mapped.equals(order.getDepositStatus())) return;
        int updated = rentalOrderRepository.update(null, new UpdateWrapper<RentalOrder>()
                .eq("id", order.getId())
                .set("deposit_status", mapped));
        if (updated != 1) throw new IllegalStateException("租赁订单免押状态更新失败，请稍后重试");
        order.setDepositStatus(mapped);
    }

    private boolean fillMissingFromAudit(NiuniuQrCodeRequest request, JsonNode detail) {
        boolean changed = false;
        if (request.getRentalOrderId() == null && detail.path("rentalOrderId").canConvertToLong()) {
            request.setRentalOrderId(detail.path("rentalOrderId").asLong());
            changed = true;
        }
        if (request.getDepositAmount() == null && detail.hasNonNull("amount")) {
            request.setDepositAmount(detail.path("amount").decimalValue());
            changed = true;
        }
        if (request.getTotalRentPrice() == null && detail.hasNonNull("totalRentPrice")) {
            request.setTotalRentPrice(detail.path("totalRentPrice").decimalValue());
            changed = true;
        }
        if (request.getRentStartDate() == null && StringUtils.hasText(detail.path("rentStartTime").asText())) {
            request.setRentStartDate(LocalDate.parse(detail.path("rentStartTime").asText()));
            changed = true;
        }
        if (request.getRentEndDate() == null && StringUtils.hasText(detail.path("rentEndTime").asText())) {
            request.setRentEndDate(LocalDate.parse(detail.path("rentEndTime").asText()));
            changed = true;
        }
        if (request.getGuaranteeDays() == null && detail.path("day").canConvertToInt()) {
            request.setGuaranteeDays(detail.path("day").asInt());
            changed = true;
        }
        if (!StringUtils.hasText(request.getOrderTitle())
                && StringUtils.hasText(detail.path("orderTitle").asText())) {
            request.setOrderTitle(detail.path("orderTitle").asText());
            changed = true;
        }
        if (!StringUtils.hasText(request.getLinkStatus())) {
            boolean erpIntent = request.getRentalOrderId() != null;
            request.setLinkStatus(erpIntent ? "PENDING" : "SKIPPED");
            if (!erpIntent) request.setConflictReason("历史免押码生成记录未绑定ERP租赁订单");
            changed = true;
        }
        return changed;
    }

    private void markBackfillSkipped(NiuniuQrCodeRequest request, String reason) {
        request.setLinkStatus("SKIPPED");
        request.setConflictReason(reason);
        if (qrCodeRequestRepository.updateById(request) != 1) {
            throw new IllegalStateException("历史免押码生成记录结案失败，请稍后重试");
        }
    }

    private static final class MatchKey {
        private final Long accountId;
        private final String depositAmount;
        private final String totalRentPrice;
        private final LocalDate rentStartDate;
        private final LocalDate rentEndDate;
        private final Integer guaranteeDays;

        private MatchKey(Long accountId, BigDecimal depositAmount, BigDecimal totalRentPrice,
                         LocalDate rentStartDate, LocalDate rentEndDate, Integer guaranteeDays) {
            this.accountId = accountId;
            this.depositAmount = normalize(depositAmount);
            this.totalRentPrice = normalize(totalRentPrice);
            this.rentStartDate = rentStartDate;
            this.rentEndDate = rentEndDate;
            this.guaranteeDays = guaranteeDays;
        }

        static MatchKey from(NiuniuQrCodeRequest request) {
            if (request.getDepositAmount() == null || request.getTotalRentPrice() == null
                    || request.getRentStartDate() == null || request.getRentEndDate() == null
                    || request.getGuaranteeDays() == null) return null;
            return new MatchKey(request.getNiuniuAccountId(), request.getDepositAmount(), request.getTotalRentPrice(),
                    request.getRentStartDate(), request.getRentEndDate(), request.getGuaranteeDays());
        }

        static MatchKey from(NiuniuOrderSnapshot snapshot, NiuniuQrCodeAutoLinkService service) {
            if (!service.isActiveAndComplete(snapshot)) return null;
            return new MatchKey(snapshot.getNiuniuAccountId(), snapshot.getDepositAmount(), snapshot.getTotalRentPrice(),
                    service.datePart(snapshot.getRentStartTime()), service.datePart(snapshot.getRentEndTime()),
                    snapshot.getDayNum());
        }

        private static String normalize(BigDecimal value) {
            return value.stripTrailingZeros().toPlainString();
        }

        @Override
        public boolean equals(Object value) {
            if (this == value) return true;
            if (!(value instanceof MatchKey)) return false;
            MatchKey other = (MatchKey) value;
            return java.util.Objects.equals(accountId, other.accountId)
                    && depositAmount.equals(other.depositAmount)
                    && totalRentPrice.equals(other.totalRentPrice)
                    && rentStartDate.equals(other.rentStartDate)
                    && rentEndDate.equals(other.rentEndDate)
                    && guaranteeDays.equals(other.guaranteeDays);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(accountId, depositAmount, totalRentPrice,
                    rentStartDate, rentEndDate, guaranteeDays);
        }
    }
}
