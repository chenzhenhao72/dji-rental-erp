package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageVO;
import com.dji.common.dto.niuniu.NiuniuOrderQueryDTO;
import com.dji.common.dto.niuniu.NiuniuQrCodeCreateDTO;
import com.dji.common.vo.NiuniuModuleStatusVO;
import com.dji.common.vo.NiuniuDashboardOverviewVO;
import com.dji.common.vo.NiuniuDashboardSnapshotVO;
import com.dji.common.vo.NiuniuOrderOptionVO;
import com.dji.common.vo.NiuniuRentalOrderCandidateVO;
import com.dji.common.vo.NiuniuQrCodeVO;
import com.dji.common.vo.NiuniuSyncResultVO;
import com.dji.config.NiuniuProperties;
import com.dji.entity.NiuniuOrderSnapshot;
import com.dji.entity.NiuniuDashboardSnapshot;
import com.dji.entity.NiuniuAccountConfig;
import com.dji.entity.DepositPlatformMerchant;
import com.dji.entity.NiuniuQrCodeRequest;
import com.dji.common.OrderAmounts;
import com.dji.entity.RentalOrder;
import com.dji.repository.NiuniuOrderSnapshotRepository;
import com.dji.repository.NiuniuDashboardSnapshotRepository;
import com.dji.repository.NiuniuQrCodeRequestRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.security.DataScope;
import com.dji.security.SecurityUtils;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.Iterator;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class NiuniuOrderService {

    /** Result used by the rental-order closeout coordinator. */
    public enum LinkedCloseoutResult {
        NOT_LINKED,
        COMPLETED,
        ALREADY_COMPLETED
    }

    private final NiuniuApiClient apiClient;
    private final NiuniuProperties properties;
    private final NiuniuAccountConfigService accountConfigService;
    private final NiuniuOrderSnapshotRepository snapshotRepository;
    private final NiuniuQrCodeRequestRepository qrCodeRequestRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final NiuniuOrderLinkService orderLinkService;
    private final NiuniuQrCodeAutoLinkService qrCodeAutoLinkService;
    private NiuniuDashboardSnapshotRepository dashboardSnapshotRepository;
    private final ConcurrentHashMap<Long, Object> dashboardRefreshLocks = new ConcurrentHashMap<>();

    @Autowired
    void setDashboardSnapshotRepository(NiuniuDashboardSnapshotRepository dashboardSnapshotRepository) {
        this.dashboardSnapshotRepository = dashboardSnapshotRepository;
    }

    public PageVO<NiuniuOrderSnapshot> page(NiuniuOrderQueryDTO dto) {
        long current = dto.getCurrent() == null || dto.getCurrent() < 1 ? 1 : dto.getCurrent();
        long size = dto.getSize() == null ? 10 : Math.min(Math.max(dto.getSize(), 1), 100);
        LambdaQueryWrapper<NiuniuOrderSnapshot> wrapper = new LambdaQueryWrapper<>();
        applyMultiFieldKeyword(wrapper, dto.getKeyword());
        if (dto.getStatus() != null) {
            wrapper.eq(NiuniuOrderSnapshot::getExternalStatus, dto.getStatus());
        }
        if (dto.getNiuniuAccountId() != null) wrapper.eq(NiuniuOrderSnapshot::getNiuniuAccountId, dto.getNiuniuAccountId());
        if (dto.getLinked() != null) {
            if (dto.getLinked()) wrapper.isNotNull(NiuniuOrderSnapshot::getRentalOrderId);
            else wrapper.isNull(NiuniuOrderSnapshot::getRentalOrderId)
                    .and(w -> w.isNull(NiuniuOrderSnapshot::getExternalStatus)
                            .or().ne(NiuniuOrderSnapshot::getExternalStatus, 0));
        }
        wrapper.orderByDesc(NiuniuOrderSnapshot::getSourceCreateTime)
                .orderByDesc(NiuniuOrderSnapshot::getLastSyncTime);
        Page<NiuniuOrderSnapshot> result = snapshotRepository.selectPage(new Page<>(current, size), wrapper);
        fillRentalOrderSummaries(result.getRecords());
        return PageVO.of(result);
    }

    /**
     * 租赁订单表单按免押号、备注、客户资料查询可关联的牛牛订单。
     * 编辑时保留当前订单已经关联的快照；精确免押号查询仅用于初始化回显。
     */
    public List<NiuniuOrderOptionVO> findLinkOptions(String keyword,
                                                      Long rentalOrderId,
                                                      String externalOrderNo) {
        LambdaQueryWrapper<NiuniuOrderSnapshot> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(NiuniuOrderSnapshot::getDeleteStatus, false);
        boolean exactInitialization = StringUtils.hasText(externalOrderNo);
        if (exactInitialization) {
            wrapper.eq(NiuniuOrderSnapshot::getExternalOrderNo, externalOrderNo.trim());
        } else if (StringUtils.hasText(keyword)) {
            applyMultiFieldKeyword(wrapper, keyword);
        } else {
            return Collections.emptyList();
        }
        if (rentalOrderId == null) {
            wrapper.isNull(NiuniuOrderSnapshot::getRentalOrderId);
        } else {
            wrapper.and(w -> w.isNull(NiuniuOrderSnapshot::getRentalOrderId)
                    .or().eq(NiuniuOrderSnapshot::getRentalOrderId, rentalOrderId));
        }
        if (exactInitialization && rentalOrderId != null) {
            // 已关联的历史未生效项仅用于编辑回显；其它未生效项不进入可选列表。
            wrapper.and(w -> w.isNull(NiuniuOrderSnapshot::getExternalStatus)
                    .or().ne(NiuniuOrderSnapshot::getExternalStatus, 0)
                    .or().eq(NiuniuOrderSnapshot::getRentalOrderId, rentalOrderId));
        } else {
            wrapper.and(w -> w.isNull(NiuniuOrderSnapshot::getExternalStatus)
                    .or().ne(NiuniuOrderSnapshot::getExternalStatus, 0));
        }
        wrapper.orderByDesc(NiuniuOrderSnapshot::getGuaranteeStartTime)
                .orderByDesc(NiuniuOrderSnapshot::getSourceCreateTime)
                .orderByDesc(NiuniuOrderSnapshot::getLastSyncTime)
                .last("LIMIT 20");
        return snapshotRepository.selectList(wrapper).stream()
                .map(this::toLinkOption)
                .collect(Collectors.toList());
    }

    private NiuniuOrderOptionVO toLinkOption(NiuniuOrderSnapshot snapshot) {
        String deviceRemark = snapshot.getOrderTitle();
        if (deviceRemark != null) {
            deviceRemark = deviceRemark.replaceAll("\\s*\\[ERP#[^\\]]+\\]", "").trim();
        }
        return new NiuniuOrderOptionVO(snapshot.getId(), snapshot.getExternalOrderNo(),
                snapshot.getRentStartTime(), snapshot.getRentEndTime(), snapshot.getTotalRentPrice(),
                deviceRemark, snapshot.getGuaranteeStartTime(), snapshot.getExternalStatus(),
                snapshot.getCustomerName(), firstNonBlank(snapshot.getCustomerMobileMasked(), snapshot.getCustomerMobile(),
                snapshot.getReceiverMobile()), snapshot.getReceiverName(), snapshot.getReceiverMobile(),
                snapshot.getReceiverAddress());
    }

    /** Shared fuzzy contract for the order list and both order-association pickers. */
    public static void applyMultiFieldKeyword(LambdaQueryWrapper<NiuniuOrderSnapshot> wrapper, String rawKeyword) {
        if (!StringUtils.hasText(rawKeyword)) return;
        String keyword = rawKeyword.trim();
        wrapper.and(w -> w.like(NiuniuOrderSnapshot::getExternalOrderNo, keyword)
                .or().like(NiuniuOrderSnapshot::getOrderTitle, keyword)
                .or().like(NiuniuOrderSnapshot::getCustomerName, keyword)
                .or().like(NiuniuOrderSnapshot::getReceiverName, keyword)
                .or().like(NiuniuOrderSnapshot::getCustomerMobile, keyword)
                .or().like(NiuniuOrderSnapshot::getCustomerMobileMasked, keyword)
                .or().like(NiuniuOrderSnapshot::getCustomerAlipayMobile, keyword)
                .or().like(NiuniuOrderSnapshot::getCustomerAlipayMobileMasked, keyword)
                .or().like(NiuniuOrderSnapshot::getReceiverMobile, keyword));
    }

    /**
     * 牛牛订单页人工关联候选：空关键字返回全部金额、租期完全一致项；有关键字时扩展搜索未占用订单。
     */
    public List<NiuniuRentalOrderCandidateVO> findRentalOrderCandidates(Long snapshotId, String keyword) {
        NiuniuOrderSnapshot snapshot = requireSnapshot(snapshotId);
        if (Integer.valueOf(0).equals(snapshot.getExternalStatus())) {
            return Collections.emptyList();
        }

        LocalDate rentStartDate = parseNiuniuRentDate(snapshot.getRentStartTime());
        LocalDate rentEndDate = parseNiuniuRentDate(snapshot.getRentEndTime());
        boolean expandedSearch = StringUtils.hasText(keyword);
        if (!expandedSearch && (snapshot.getTotalRentPrice() == null
                || rentStartDate == null || rentEndDate == null)) {
            return Collections.emptyList();
        }

        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(RentalOrder::getDeleteStatus, false)
                .ne(RentalOrder::getStatus, "CANCELLED")
                .and(w -> w.isNull(RentalOrder::getNiuniuDepositNo)
                        .or().eq(RentalOrder::getNiuniuDepositNo, ""))
                .notExists("SELECT 1 FROM niuniu_order_snapshot nos "
                        + "WHERE nos.delete_status = 0 AND nos.rental_order_id = rental_order.id");
        if (expandedSearch) {
            String trimmed = keyword.trim();
            wrapper.and(w -> w.like(RentalOrder::getOrderNo, trimmed)
                    .or().like(RentalOrder::getCustomerName, trimmed)
                    .or().like(RentalOrder::getEquipmentName, trimmed)
                    .or().like(RentalOrder::getEquipmentSn, trimmed));
        } else {
            // 比的是订单实收（租金 + 配件），因为发给牛牛的总租金就是这个数。
            // 库里没有「实收」这一列，只能在 SQL 里现加；IFNULL 兜住历史数据的 NULL
            wrapper.apply("(total_rental_fee + IFNULL(accessory_fee, 0)) = {0}",
                            snapshot.getTotalRentPrice())
                    .eq(RentalOrder::getStartDate, rentStartDate)
                    .eq(RentalOrder::getEndDate, rentEndDate);
        }
        DataScope.applyOrderOwnerScope(wrapper);
        wrapper.orderByDesc(RentalOrder::getCreateTime);

        List<RentalOrder> orders = rentalOrderRepository.selectList(wrapper);
        if (expandedSearch) {
            final LocalDate expectedStart = rentStartDate;
            final LocalDate expectedEnd = rentEndDate;
            final BigDecimal expectedAmount = snapshot.getTotalRentPrice();
            orders.sort((left, right) -> compareCandidates(left, right,
                    expectedAmount, expectedStart, expectedEnd));
            if (orders.size() > 20) {
                orders = orders.subList(0, 20);
            }
        }
        final LocalDate expectedStart = rentStartDate;
        final LocalDate expectedEnd = rentEndDate;
        final BigDecimal expectedAmount = snapshot.getTotalRentPrice();
        return orders.stream()
                .map(order -> toRentalOrderCandidate(order, expectedAmount, expectedStart, expectedEnd))
                .collect(Collectors.toList());
    }

    private int compareCandidates(RentalOrder left, RentalOrder right, BigDecimal amount,
                                  LocalDate startDate, LocalDate endDate) {
        int result = Boolean.compare(isExactMatch(right, amount, startDate, endDate),
                isExactMatch(left, amount, startDate, endDate));
        if (result != 0) return result;
        result = Boolean.compare(isPeriodMatch(right, startDate, endDate),
                isPeriodMatch(left, startDate, endDate));
        if (result != 0) return result;
        result = Boolean.compare(isAmountMatch(right, amount), isAmountMatch(left, amount));
        if (result != 0) return result;
        result = Comparator.nullsLast(Comparator.<LocalDateTime>reverseOrder())
                .compare(left.getCreateTime(), right.getCreateTime());
        if (result != 0) return result;
        return Comparator.nullsLast(Comparator.<Long>reverseOrder()).compare(left.getId(), right.getId());
    }

    private NiuniuRentalOrderCandidateVO toRentalOrderCandidate(RentalOrder order, BigDecimal amount,
                                                                 LocalDate startDate, LocalDate endDate) {
        boolean amountMatched = isAmountMatch(order, amount);
        boolean periodMatched = isPeriodMatch(order, startDate, endDate);
        return new NiuniuRentalOrderCandidateVO(order.getId(), order.getOrderNo(),
                order.getCustomerName(), order.getEquipmentName(), order.getStartDate(), order.getEndDate(),
                OrderAmounts.revenue(order), amountMatched, periodMatched, amountMatched && periodMatched);
    }

    private boolean isExactMatch(RentalOrder order, BigDecimal amount,
                                 LocalDate startDate, LocalDate endDate) {
        return isAmountMatch(order, amount) && isPeriodMatch(order, startDate, endDate);
    }

    /** 与牛牛比对的是订单实收（租金 + 配件），口径见 {@link OrderAmounts} */
    private boolean isAmountMatch(RentalOrder order, BigDecimal amount) {
        return amount != null && order.getTotalRentalFee() != null
                && amount.compareTo(OrderAmounts.revenue(order)) == 0;
    }

    private boolean isPeriodMatch(RentalOrder order, LocalDate startDate, LocalDate endDate) {
        return startDate != null && endDate != null
                && startDate.equals(order.getStartDate()) && endDate.equals(order.getEndDate());
    }

    private LocalDate parseNiuniuRentDate(String value) {
        if (!StringUtils.hasText(value) || value.trim().length() < 10) return null;
        try {
            return LocalDate.parse(value.trim().substring(0, 10), DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    public NiuniuModuleStatusVO getModuleStatus() {
        NiuniuModuleStatusVO status = new NiuniuModuleStatusVO();
        status.setConfigured(accountConfigService.isConfigured());
        status.setAccountCount((long) accountConfigService.list().size());
        status.setScheduledSyncEnabled(properties.isSyncEnabled());
        status.setTotalOrders(snapshotRepository.selectCount(new LambdaQueryWrapper<NiuniuOrderSnapshot>()));
        status.setLinkedOrders(snapshotRepository.selectCount(
                new LambdaQueryWrapper<NiuniuOrderSnapshot>()
                        .isNotNull(NiuniuOrderSnapshot::getRentalOrderId)));
        status.setUnlinkedOrders(snapshotRepository.selectCount(
                new LambdaQueryWrapper<NiuniuOrderSnapshot>()
                        .isNull(NiuniuOrderSnapshot::getRentalOrderId)
                        .and(w -> w.isNull(NiuniuOrderSnapshot::getExternalStatus)
                                .or().ne(NiuniuOrderSnapshot::getExternalStatus, 0))));
        NiuniuOrderSnapshot latest = snapshotRepository.selectOne(
                new LambdaQueryWrapper<NiuniuOrderSnapshot>()
                        .orderByDesc(NiuniuOrderSnapshot::getLastSyncTime)
                        .last("LIMIT 1"));
        status.setLastSyncTime(latest == null ? null : latest.getLastSyncTime());
        return status;
    }

    public synchronized NiuniuQrCodeVO createQrCode(NiuniuQrCodeCreateDTO dto) {
        NiuniuAccountConfig account = resolveQrAccount(dto);
        dto.setNiuniuAccountId(account.getId());
        validateQrCodeDates(dto);
        String payloadHash = qrCodePayloadHash(dto);
        NiuniuQrCodeRequest existing = qrCodeRequestRepository.findByAccountIdAndRequestKey(account.getId(), dto.getRequestKey());
        if (existing != null) {
            verifyPayload(existing, payloadHash);
            if (existing.getRentalOrderId() != null && dto.getRentalOrderId() != null
                    && !existing.getRentalOrderId().equals(dto.getRentalOrderId())) {
                throw new IllegalArgumentException("生成请求标识已被其他租赁订单使用，请重新生成请求标识");
            }
            if (populateQrCodeIntentIfMissing(existing, dto)) {
                qrCodeRequestRepository.updateById(existing);
            }
            if ("SUCCEEDED".equals(existing.getStatus()) && StringUtils.hasText(existing.getResultBase64())) {
                return new NiuniuQrCodeVO(existing.getResultBase64());
            }
            if ("RETRYABLE_PRE_SUBMISSION_FAILURE".equals(existing.getStatus())) {
                return submitQrCode(existing, dto);
            }
            throw new IllegalStateException("该免押码生成请求正在确认中，请勿重复提交；如长时间未恢复请人工核对牛牛后台");
        }
        NiuniuQrCodeRequest request = new NiuniuQrCodeRequest();
        request.setRequestKey(dto.getRequestKey());
        request.setNiuniuAccountId(account.getId()); request.setNiuniuAccountName(account.getUsername());
        request.setPayloadHash(payloadHash);
        request.setStatus("PREPARING_SUBMISSION");
        populateQrCodeIntentIfMissing(request, dto);
        request.setDeleteStatus(false);
        try {
            qrCodeRequestRepository.insert(request);
        } catch (DuplicateKeyException e) {
            // Another request with the same key won the race. Never issue a second external QR code.
            return resolveExistingQrCode(account.getId(), dto.getRequestKey());
        }
        return submitQrCode(request, dto);
    }

    private NiuniuQrCodeVO submitQrCode(NiuniuQrCodeRequest request, NiuniuQrCodeCreateDTO dto) {
        request.setStatus("PREPARING_SUBMISSION");
        qrCodeRequestRepository.updateById(request);
        try {
            // Login failures occur before the create endpoint is called, so retrying is safe.
            if (request.getNiuniuAccountId() == null) apiClient.ensureAuthenticated();
            else apiClient.ensureAuthenticated(request.getNiuniuAccountId());
        } catch (RuntimeException e) {
            request.setStatus("RETRYABLE_PRE_SUBMISSION_FAILURE");
            qrCodeRequestRepository.updateById(request);
            throw e;
        }

        // From this point onward, a timeout is an uncertain remote-write outcome.
        request.setStatus("PENDING_CONFIRMATION");
        qrCodeRequestRepository.updateById(request);
        JsonNode data = request.getNiuniuAccountId() == null
                ? apiClient.createQrCode(dto) : apiClient.createQrCode(request.getNiuniuAccountId(), dto);
        String base64 = data == null ? null : data.path("base64").asText();
        if (!StringUtils.hasText(base64)) {
            throw new IllegalStateException("牛牛免押二维码生成失败：接口未返回二维码");
        }
        if (!base64.startsWith("data:image")) {
            base64 = "data:image/png;base64," + base64;
        }
        request.setStatus("SUCCEEDED");
        request.setResultBase64(base64);
        qrCodeRequestRepository.updateById(request);
        return new NiuniuQrCodeVO(base64);
    }

    private NiuniuQrCodeVO resolveExistingQrCode(Long accountId, String requestKey) {
        NiuniuQrCodeRequest existing = qrCodeRequestRepository.findByAccountIdAndRequestKey(accountId, requestKey);
        if (existing != null && "SUCCEEDED".equals(existing.getStatus())
                && StringUtils.hasText(existing.getResultBase64())) {
            return new NiuniuQrCodeVO(existing.getResultBase64());
        }
        throw new IllegalStateException("该免押码生成请求正在确认中，请勿重复提交；如长时间未恢复请人工核对牛牛后台");
    }

    public JsonNode getQrCodeHistory(Long accountId) { return apiClient.getQrCodeHistory(accountIdOrDefault(accountId)); }
    public JsonNode getQrCodeHistory() { return getQrCodeHistory(null); }

    public List<NiuniuQrCodeRequest> pendingQrCodeRequests() {
        return qrCodeRequestRepository.selectList(new LambdaQueryWrapper<NiuniuQrCodeRequest>()
                .eq(NiuniuQrCodeRequest::getStatus, "PENDING_CONFIRMATION")
                .orderByDesc(NiuniuQrCodeRequest::getCreateTime));
    }

    @Transactional
    public void resolveQrCodeRequest(String requestKey, String status, String resultBase64) {
        resolveQrCodeRequest(requestKey, null, status, resultBase64);
    }

    @Transactional
    public void resolveQrCodeRequest(String requestKey, Long niuniuAccountId, String status, String resultBase64) {
        if (niuniuAccountId == null && qrCodeRequestRepository.countByRequestKey(requestKey) > 1) {
            throw new IllegalArgumentException("该免押码请求标识存在多个牛牛账号，请选择具体账号后再处理");
        }
        NiuniuQrCodeRequest request = niuniuAccountId == null
                ? qrCodeRequestRepository.findByRequestKey(requestKey)
                : qrCodeRequestRepository.findByAccountIdAndRequestKey(niuniuAccountId, requestKey);
        if (request == null || !"PENDING_CONFIRMATION".equals(request.getStatus())) {
            throw new IllegalArgumentException("待核对免押码请求不存在或已处理");
        }
        if ("SUCCEEDED".equals(status)) {
            if (!StringUtils.hasText(resultBase64)) throw new IllegalArgumentException("确认成功时必须提供二维码内容");
            request.setResultBase64(resultBase64.startsWith("data:image")
                    ? resultBase64 : "data:image/png;base64," + resultBase64);
        } else if (!"VOID".equals(status)) {
            throw new IllegalArgumentException("处理结果仅支持 SUCCEEDED 或 VOID");
        }
        request.setStatus(status);
        qrCodeRequestRepository.updateById(request);
    }

    public JsonNode getDashboardStat() { return getDashboardStat(null); }
    public JsonNode getDashboardStat(Long accountId) { return apiClient.getOrderStat(accountIdOrDefault(accountId)); }

    /**
     * Dashboard order figures are entirely local.  Keeping this separate from
     * the remote balance request lets the UI replace a previous account at
     * once instead of waiting for the third-party endpoint.
     */
    public NiuniuDashboardOverviewVO getDashboardOverview(Long accountId) {
        NiuniuDashboardOverviewVO result = new NiuniuDashboardOverviewVO();
        result.setNiuniuAccountId(accountId);
        LambdaQueryWrapper<NiuniuOrderSnapshot> base = dashboardOrderScope(accountId);
        result.setTotalOrders(snapshotRepository.selectCount(base));
        result.setRunningOrders(snapshotRepository.selectCount(dashboardOrderScope(accountId)
                .eq(NiuniuOrderSnapshot::getExternalStatus, 1)));
        result.setLinkedOrders(snapshotRepository.selectCount(dashboardOrderScope(accountId)
                .isNotNull(NiuniuOrderSnapshot::getRentalOrderId)));
        result.setUnlinkedOrders(snapshotRepository.selectCount(dashboardOrderScope(accountId)
                .isNull(NiuniuOrderSnapshot::getRentalOrderId)
                .and(w -> w.isNull(NiuniuOrderSnapshot::getExternalStatus)
                        .or().ne(NiuniuOrderSnapshot::getExternalStatus, 0))));
        List<NiuniuOrderSnapshot> recent = snapshotRepository.selectList(dashboardOrderScope(accountId)
                .orderByDesc(NiuniuOrderSnapshot::getSourceCreateTime)
                .orderByDesc(NiuniuOrderSnapshot::getLastSyncTime)
                .last("LIMIT 6"));
        fillRentalOrderSummaries(recent);
        result.setRecentOrders(recent);
        NiuniuOrderSnapshot latest = snapshotRepository.selectOne(dashboardOrderScope(accountId)
                .orderByDesc(NiuniuOrderSnapshot::getLastSyncTime)
                .last("LIMIT 1"));
        result.setLastSyncTime(latest == null ? null : latest.getLastSyncTime());
        return result;
    }

    /** Read the current account's stored balance values; this method never reaches the remote provider. */
    public List<NiuniuDashboardSnapshotVO> getDashboardSnapshots(Long accountId) {
        requireDashboardSnapshotRepository();
        LambdaQueryWrapper<NiuniuDashboardSnapshot> wrapper = new LambdaQueryWrapper<NiuniuDashboardSnapshot>()
                .eq(accountId != null, NiuniuDashboardSnapshot::getNiuniuAccountId, accountId)
                .orderByAsc(NiuniuDashboardSnapshot::getNiuniuAccountId);
        return dashboardSnapshotRepository.selectList(wrapper).stream()
                .map(this::toDashboardSnapshotVO)
                .collect(Collectors.toList());
    }

    /**
     * Refresh one account's remote balance.  Concurrent callers for the same
     * account share one short deduplication window, while the account's last
     * successful values remain readable after an error.
     */
    public NiuniuDashboardSnapshotVO refreshDashboardSnapshot(Long accountId) {
        requireDashboardSnapshotRepository();
        NiuniuAccountConfig account = accountConfigService.requireEnabled(accountId);
        Long stableAccountId = account.getId();
        Object lock = dashboardRefreshLocks.computeIfAbsent(stableAccountId, ignored -> new Object());
        synchronized (lock) {
            try {
                NiuniuDashboardSnapshot existing = dashboardSnapshotRepository.findByAccountId(stableAccountId);
                LocalDateTime now = LocalDateTime.now();
                if (existing != null && existing.getLastAttemptTime() != null
                        && existing.getLastAttemptTime().plusSeconds(10).isAfter(now)) {
                    return toDashboardSnapshotVO(existing);
                }
                long started = System.nanoTime();
                try {
                    JsonNode payload = apiClient.getOrderStat(stableAccountId);
                    NiuniuDashboardSnapshot snapshot = existing == null ? new NiuniuDashboardSnapshot() : existing;
                    JsonNode shop = payload == null ? null : payload.path("shop_info");
                    snapshot.setNiuniuAccountId(stableAccountId);
                    snapshot.setPayloadJson(payload == null ? null : sanitizeDashboardPayload(payload).toString());
                    snapshot.setScore(decimalValue(shop, "score"));
                    snapshot.setBalanceScore(decimalValue(shop, "balance_score"));
                    snapshot.setFaceScore(decimalValue(shop, "face_score"));
                    snapshot.setContractScore(decimalValue(shop, "contract_score"));
                    snapshot.setLastAttemptTime(now);
                    snapshot.setLastSuccessTime(now);
                    snapshot.setLastError(null);
                    saveDashboardSnapshot(snapshot);
                    log.info("牛牛控制台余额刷新成功: accountId={}, elapsedMs={}", stableAccountId,
                            (System.nanoTime() - started) / 1_000_000L);
                    return toDashboardSnapshotVO(snapshot);
                } catch (RuntimeException e) {
                    NiuniuDashboardSnapshot snapshot = existing == null ? new NiuniuDashboardSnapshot() : existing;
                    snapshot.setNiuniuAccountId(stableAccountId);
                    snapshot.setLastAttemptTime(now);
                    String errorCategory = dashboardErrorCategory(e);
                    snapshot.setLastError(dashboardErrorSummary(errorCategory));
                    saveDashboardSnapshot(snapshot);
                    log.warn("牛牛控制台余额刷新失败: accountId={}, elapsedMs={}, category={}, type={}", stableAccountId,
                            (System.nanoTime() - started) / 1_000_000L, errorCategory, e.getClass().getSimpleName());
                    return toDashboardSnapshotVO(snapshot);
                }
            } finally {
                dashboardRefreshLocks.remove(stableAccountId, lock);
            }
        }
    }

    private LambdaQueryWrapper<NiuniuOrderSnapshot> dashboardOrderScope(Long accountId) {
        return new LambdaQueryWrapper<NiuniuOrderSnapshot>()
                .eq(accountId != null, NiuniuOrderSnapshot::getNiuniuAccountId, accountId);
    }

    private void requireDashboardSnapshotRepository() {
        if (dashboardSnapshotRepository == null) {
            throw new IllegalStateException("牛牛控制台快照仓储尚未初始化");
        }
    }

    private String dashboardErrorCategory(RuntimeException error) {
        String message = Optional.ofNullable(error.getMessage()).orElse("").toLowerCase(Locale.ROOT);
        if (message.contains("timeout") || message.contains("timed out") || message.contains("超时")) {
            return "TIMEOUT";
        }
        if (message.contains("401") || message.contains("403") || message.contains("auth") || message.contains("登录")) {
            return "AUTHENTICATION";
        }
        return "REMOTE_ERROR";
    }

    private String dashboardErrorSummary(String category) {
        if ("TIMEOUT".equals(category)) {
            return "牛牛余额读取超时";
        }
        if ("AUTHENTICATION".equals(category)) {
            return "牛牛账号认证失败";
        }
        return "牛牛余额读取失败";
    }

    private void saveDashboardSnapshot(NiuniuDashboardSnapshot snapshot) {
        if (snapshot.getId() == null) {
            snapshot.setDeleteStatus(false);
            dashboardSnapshotRepository.insert(snapshot);
        } else {
            dashboardSnapshotRepository.updateById(snapshot);
        }
    }

    private NiuniuDashboardSnapshotVO toDashboardSnapshotVO(NiuniuDashboardSnapshot snapshot) {
        NiuniuDashboardSnapshotVO result = new NiuniuDashboardSnapshotVO();
        result.setNiuniuAccountId(snapshot.getNiuniuAccountId());
        result.setScore(snapshot.getScore());
        result.setBalanceScore(snapshot.getBalanceScore());
        result.setFaceScore(snapshot.getFaceScore());
        result.setContractScore(snapshot.getContractScore());
        result.setLastSuccessTime(snapshot.getLastSuccessTime());
        result.setLastAttemptTime(snapshot.getLastAttemptTime());
        result.setLastError(snapshot.getLastError());
        result.setStale(snapshot.getLastSuccessTime() == null
                || snapshot.getLastSuccessTime().plusMinutes(5).isBefore(LocalDateTime.now()));
        return result;
    }

    private BigDecimal decimalValue(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.get(field) == null || node.get(field).isNull()) return null;
        try {
            return new BigDecimal(node.get(field).asText());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private JsonNode sanitizeDashboardPayload(JsonNode payload) {
        JsonNode copy = payload.deepCopy();
        sanitizeDashboardNode(copy);
        return copy;
    }

    private void sanitizeDashboardNode(JsonNode node) {
        if (node == null) return;
        if (node.isObject()) {
            List<String> fieldsToRemove = new java.util.ArrayList<>();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                String field = entry.getKey().toLowerCase();
                if (field.contains("token") || field.contains("password") || field.contains("authorization")) {
                    fieldsToRemove.add(entry.getKey());
                } else {
                    sanitizeDashboardNode(entry.getValue());
                }
            }
            for (String field : fieldsToRemove) ((com.fasterxml.jackson.databind.node.ObjectNode) node).remove(field);
        } else if (node.isArray()) {
            for (JsonNode child : node) sanitizeDashboardNode(child);
        }
    }

    @Transactional
    public JsonNode getOrderDetail(Long snapshotId) {
        NiuniuOrderSnapshot snapshot = requireSnapshot(snapshotId);
        JsonNode detail = apiClient.getOrderDetail(accountIdOrDefault(snapshot.getNiuniuAccountId()), requireExternalId(snapshotId));
        persistDetail(snapshot, detail);
        return detail;
    }

    /** 按免押号（RentalOrder.niuniuDepositNo，即牛牛 out_order_no）查详情，供租赁订单页"查看免押详情"直接跳转用 */
    public JsonNode getOrderDetailByExternalOrderNo(String orderNo) {
        return getOrderDetailByExternalOrderNo(orderNo, null);
    }

    public JsonNode getOrderDetailByExternalOrderNo(String orderNo, Long accountId) {
        NiuniuOrderSnapshot snapshot = requireSnapshotByExternalOrderNo(orderNo, accountId,
                "该免押订单尚未同步到本地，请稍后重试（系统最多 5 分钟自动同步一次）");
        if (snapshot == null) {
            throw new IllegalArgumentException("该免押订单尚未同步到本地，请稍后重试（系统最多 5 分钟自动同步一次）");
        }
        if (!StringUtils.hasText(snapshot.getExternalId())) {
            throw new IllegalStateException("牛牛订单缺少远端ID，请先同步订单");
        }
        JsonNode detail = apiClient.getOrderDetail(accountIdOrDefault(snapshot.getNiuniuAccountId()), snapshot.getExternalId());
        persistDetail(snapshot, detail);
        return detail;
    }

    /**
     * 完结（解冻）牛牛免押订单。
     *
     * <p>不可逆：牛牛侧完结后不能再发起扣款，所以这里做了三道拦截——
     * 本地快照已是「已完结」直接拒绝；调用前再向牛牛查一次实时状态，
     * 避免拿着过期快照重复解冻；调用后立刻把最新状态写回本地。</p>
     *
     * <p>刻意不做重试：请求超时不代表牛牛没执行，重试可能造成重复操作，
     * 这种情况提示人工去牛牛后台核对。</p>
     */
    public synchronized void completeOrder(Long snapshotId) {
        LinkedCloseoutResult result = doCompleteOrder(requireSnapshot(snapshotId));
        if (result == LinkedCloseoutResult.ALREADY_COMPLETED) {
            throw new IllegalStateException("该免押订单已完结，无需重复操作");
        }
    }

    /**
     * Complete only the Niuniu snapshot that is fully and bidirectionally bound
     * to this rental order.  A display-only deposit number is never sufficient
     * because more than one Niuniu account may have the same external number.
     */
    public synchronized String completeLinkedRentalOrder(RentalOrder order) {
        NiuniuOrderSnapshot snapshot = validateLinkedCompletion(order);
        if (snapshot == null) return LinkedCloseoutResult.NOT_LINKED.name();
        if (Integer.valueOf(2).equals(snapshot.getExternalStatus())) return LinkedCloseoutResult.ALREADY_COMPLETED.name();
        return doCompleteOrder(snapshot).name();
    }

    /** Local reads only: no completion claim, provider query, mutation or remote effect. */
    public void preflightLinkedRentalOrderCompletion(RentalOrder order) {
        try {
            validateLinkedCompletion(order);
        } catch (LocalCompletionRejectedException rejected) {
            // Only definite domain rejections become terminal scanner REJECTED.
            // Database/transport/infrastructure exceptions are intentionally not translated.
            throw new IllegalArgumentException(rejected.getMessage(), rejected);
        }
    }

    /** A stale one-way snapshot must never complete a different bound deposit. */
    public void preflightCompleteOrder(Long snapshotId) {
        NiuniuOrderSnapshot snapshot = requireSnapshot(snapshotId);
        if (snapshot.getRentalOrderId() == null) throw new IllegalArgumentException("牛牛订单关联已变化，请重新操作");
        RentalOrder order = rentalOrderRepository.findById(snapshot.getRentalOrderId());
        if (order == null || !snapshotId.equals(order.getNiuniuSnapshotId())) {
            throw new IllegalArgumentException("牛牛关联与当前租赁订单不一致，请先修复关联后再完成订单");
        }
        preflightLinkedRentalOrderCompletion(order);
        // Standalone completeOrder rejects duplicates, unlike the linked rental closeout's
        // idempotent ALREADY_COMPLETED result. Reject locally before durable ownership.
        if (Integer.valueOf(2).equals(snapshot.getExternalStatus())) {
            throw new IllegalArgumentException("该免押订单已完结，无需重复操作");
        }
    }

    private static final class LocalCompletionRejectedException extends IllegalStateException {
        private LocalCompletionRejectedException(String message) { super(message); }
    }

    private NiuniuOrderSnapshot validateLinkedCompletion(RentalOrder order) {
        if (order == null || order.getId() == null) {
            throw new IllegalArgumentException("租赁订单不存在");
        }
        boolean hasAnyIdentity = order.getNiuniuSnapshotId() != null
                || order.getNiuniuAccountId() != null
                || StringUtils.hasText(order.getNiuniuDepositNo());
        if (!hasAnyIdentity) {
            return null;
        }
        if (order.getNiuniuSnapshotId() == null || order.getNiuniuAccountId() == null
                || !StringUtils.hasText(order.getNiuniuDepositNo())) {
            throw new LocalCompletionRejectedException("牛牛关联身份不完整，请先同步并修复关联后再完成订单");
        }

        NiuniuOrderSnapshot snapshot = requireSnapshot(order.getNiuniuSnapshotId());
        if (Boolean.TRUE.equals(snapshot.getDeleteStatus())
                || !order.getId().equals(snapshot.getRentalOrderId())
                || !order.getNiuniuAccountId().equals(snapshot.getNiuniuAccountId())
                || !order.getNiuniuDepositNo().trim().equals(String.valueOf(snapshot.getExternalOrderNo()).trim())) {
            throw new LocalCompletionRejectedException("牛牛关联与当前租赁订单不一致，请先修复关联后再完成订单");
        }

        String completionState = snapshot.getCompletionState();
        if ("PROCESSING".equals(completionState) || "UNCERTAIN".equals(completionState)) {
            throw new LocalCompletionRejectedException("牛牛免押订单正在处理或结果待核对，本地订单尚未完成");
        }
        if (Integer.valueOf(2).equals(snapshot.getExternalStatus())) {
            return snapshot;
        }
        if (Integer.valueOf(0).equals(snapshot.getExternalStatus())) {
            throw new LocalCompletionRejectedException("牛牛免押订单尚未生效，本地订单尚未完成");
        }
        if (!Integer.valueOf(1).equals(snapshot.getExternalStatus())) {
            throw new LocalCompletionRejectedException("牛牛免押订单状态待核对，本地订单尚未完成");
        }
        if (completionState != null && !"READY".equals(completionState)) {
            throw new LocalCompletionRejectedException("牛牛免押完结状态待核对，本地订单尚未完成");
        }
        if (!StringUtils.hasText(snapshot.getExternalId())) {
            throw new LocalCompletionRejectedException("牛牛订单缺少远端ID，请先同步订单");
        }
        if (!SecurityUtils.hasPermission("niuniu:complete")) {
            throw new LocalCompletionRejectedException("缺少牛牛免押完结权限，本地订单尚未完成");
        }

        return snapshot;
    }


    private NiuniuOrderSnapshot requireSnapshotByExternalOrderNo(String orderNo, Long accountId, String missingMessage) {
        if (!StringUtils.hasText(orderNo)) throw new IllegalArgumentException("免押号不能为空");
        if (accountId == null) throw new IllegalArgumentException("查询牛牛订单必须指定牛牛账号");
        NiuniuOrderSnapshot snapshot = snapshotRepository.findByAccountIdAndExternalOrderNo(accountId, orderNo.trim());
        if (snapshot == null) throw new IllegalArgumentException(missingMessage);
        return snapshot;
    }

    @Transactional
    private LinkedCloseoutResult doCompleteOrder(NiuniuOrderSnapshot snapshot) {
        if (!StringUtils.hasText(snapshot.getExternalId())) throw new IllegalStateException("牛牛订单缺少远端ID，请先同步订单");
        if (snapshot.getExternalStatus() != null && snapshot.getExternalStatus() == 2) return LinkedCloseoutResult.ALREADY_COMPLETED;
        // Database CAS is the cross-instance ownership boundary for irreversible completion.
        if (snapshotRepository.claimCompletion(snapshot.getId()) != 1) {
            throw new IllegalStateException("该免押订单正在处理或结果待核对，请刷新后重试");
        }
        try {
            JsonNode remote = apiClient.getOrderDetail(accountIdOrDefault(snapshot.getNiuniuAccountId()), snapshot.getExternalId());
            Integer remoteStatus = remote == null || remote.path("status").isMissingNode() ? null : remote.path("status").asInt();
            if (remoteStatus != null && remoteStatus == 2) {
                if (snapshotRepository.finishCompletion(snapshot.getId(), "COMPLETED", 2) != 1) {
                    throw new IllegalStateException("牛牛已完结但本地状态回写失败，请立即核对");
                }
                return LinkedCloseoutResult.ALREADY_COMPLETED;
            }
            if (remoteStatus != null && remoteStatus == 0) {
                snapshotRepository.finishCompletion(snapshot.getId(), "READY", snapshot.getExternalStatus());
                throw new IllegalStateException("该免押订单尚未生效，不能完结");
            }
            if (remoteStatus == null || remoteStatus != 1) {
                throw new IllegalStateException("牛牛免押订单状态待核对，不能完结");
            }
            apiClient.unfreezeOrder(accountIdOrDefault(snapshot.getNiuniuAccountId()), snapshot.getExternalId());
            if (snapshotRepository.finishCompletion(snapshot.getId(), "COMPLETED", 2) != 1) {
                throw new IllegalStateException("牛牛已完结但本地状态回写失败，请立即核对");
            }
            log.info("牛牛免押订单已完结: externalOrderNo={}", snapshot.getExternalOrderNo());
            return LinkedCloseoutResult.COMPLETED;
        } catch (IllegalStateException e) {
            // Known pre-submit states were explicitly returned to READY above. Any
            // remote/auth/transport ambiguity is intentionally retained for review.
            if (!e.getMessage().contains("尚未生效") && !e.getMessage().contains("后台已完结"))
                snapshotRepository.finishCompletion(snapshot.getId(), "UNCERTAIN", snapshot.getExternalStatus());
            throw e;
        } catch (RuntimeException e) {
            snapshotRepository.finishCompletion(snapshot.getId(), "UNCERTAIN", snapshot.getExternalStatus());
            throw e;
        }
    }

    /** 完结后立刻回写本地状态，避免界面还显示「进行中」诱导再点一次 */
    private void applyExternalStatus(NiuniuOrderSnapshot snapshot, int externalStatus) {
        snapshotRepository.update(null, new UpdateWrapper<NiuniuOrderSnapshot>()
                .eq("id", snapshot.getId())
                .set("external_status", externalStatus)
                .set("last_sync_time", LocalDateTime.now()));
    }

    public JsonNode getSharedRisk(Long snapshotId) {
        NiuniuOrderSnapshot snapshot = requireSnapshot(snapshotId);
        return apiClient.getSharedRisk(accountIdOrDefault(snapshot.getNiuniuAccountId()), requireExternalId(snapshotId));
    }

    public JsonNode getOrderRiskHistory(Long snapshotId) {
        NiuniuOrderSnapshot snapshot = requireSnapshot(snapshotId);
        return apiClient.getOrderRiskHistory(accountIdOrDefault(snapshot.getNiuniuAccountId()), requireExternalId(snapshotId));
    }

    public synchronized NiuniuSyncResultVO syncOrders() {
        List<NiuniuAccountConfig> accounts = accountConfigService.enabledAccounts();
        if (accounts.isEmpty()) throw new IllegalStateException("牛牛免押账号尚未配置或无启用账号");
        int fetched=0, inserted=0, updated=0, autoLinked=0, failed=0;
        List<NiuniuSyncResultVO.AccountResult> accountResults = new java.util.ArrayList<>();
        for (NiuniuAccountConfig account : accounts) {
            try {
                NiuniuSyncResultVO one = syncOrders(account.getId()); fetched+=one.getFetched(); inserted+=one.getInserted(); updated+=one.getUpdated(); autoLinked+=one.getAutoLinked();
                accountConfigService.recordSync(account.getId(), true, null);
                accountResults.add(new NiuniuSyncResultVO.AccountResult(account.getId(), "SUCCESS", null, one.getFetched(), one.getInserted(), one.getUpdated(), one.getAutoLinked()));
            } catch (Exception e) {
                failed++; accountConfigService.recordSync(account.getId(), false, e.getMessage());
                accountResults.add(new NiuniuSyncResultVO.AccountResult(account.getId(), "FAILED", limit(e.getMessage(), 500), 0, 0, 0, 0));
                log.error("牛牛账号同步失败: accountId={}, reason={}", account.getId(), e.getMessage());
            }
        }
        String status = failed == 0 ? "SUCCESS" : (failed == accounts.size() ? "FAILED" : "PARTIAL");
        return new NiuniuSyncResultVO(fetched,inserted,updated,autoLinked,status,accountResults);
    }

    public synchronized NiuniuSyncResultVO syncOrders(Long accountId) {
        // A null request is explicitly the configured default, never an anonymous
        // legacy session; every snapshot therefore receives an account identity.
        NiuniuAccountConfig account = accountId == null ? accountConfigService.requireDefault()
                : accountConfigService.requireEnabled(accountId);
        accountId = account.getId();
        int pageSize = Math.min(Math.max(properties.getPageSize(), 10), 200);
        int maxPages = Math.max(properties.getMaxPages(), 1);
        int fetched = 0;
        int inserted = 0;
        int updated = 0;
        int autoLinked = 0;

        // 先补齐旧版二维码记录，再处理本轮远端快照；回填失败只影响对应脏数据，
        // 不改变牛牛远端同步本身的幂等语义。
        qrCodeAutoLinkService.backfillHistoricalRequests();

        for (int current = 1; current <= maxPages; current++) {
            JsonNode data = apiClient.getOrderPage(accountId, current, pageSize);
            JsonNode records = findRecords(data);
            if (records == null || !records.isArray() || records.size() == 0) break;

            for (JsonNode record : records) {
                String orderNo = text(record, "out_order_no");
                if (!StringUtils.hasText(orderNo)) continue;
                fetched++;
                NiuniuOrderSnapshot snapshot = snapshotRepository.findAnyByAccountIdAndExternalOrderNo(accountId, orderNo);
                if (snapshot != null && Boolean.TRUE.equals(snapshot.getDeleteStatus())) {
                    if (snapshotRepository.restoreDeletedById(snapshot.getId()) != 1) {
                        throw new IllegalStateException("牛牛订单快照恢复失败，请重试");
                    }
                    snapshot.setDeleteStatus(false);
                    snapshot.setRentalOrderId(null);
                }
                boolean isNew = snapshot == null;
                if (isNew) {
                    snapshot = new NiuniuOrderSnapshot();
                    snapshot.setExternalOrderNo(orderNo);
                    snapshot.setDeleteStatus(false);
                }
                if (account != null) {
                    snapshot.setNiuniuAccountId(account.getId()); snapshot.setNiuniuAccountName(account.getUsername());
                    snapshot.setDepositPlatformMerchantId(account.getDepositPlatformMerchantId());
                    snapshot.setDepositPlatformMerchantName(accountConfigService.merchantName(account));
                }
                mapRemoteOrder(snapshot, record);
                snapshot.setLastSyncTime(LocalDateTime.now());
                if (isNew) {
                    try {
                        snapshotRepository.insert(snapshot);
                        inserted++;
                    } catch (DuplicateKeyException e) {
                        // Another node inserted the same external order first. Refresh
                        // remote fields on that row instead of aborting the entire sync.
                        NiuniuOrderSnapshot winner = snapshotRepository.findByAccountIdAndExternalOrderNo(accountId, orderNo);
                        if (winner == null) throw e;
                        mapRemoteOrder(winner, record);
                        winner.setLastSyncTime(LocalDateTime.now());
                        updateSnapshotWithConflictRetry(winner, record);
                        snapshot = winner;
                        updated++;
                    }
                } else {
                    updateSnapshotWithConflictRetry(snapshot, record);
                    updated++;
                }

                // 先持久化远端快照，再通过统一事务协调器同时维护两端关联；关联失败不会留下单边引用。
                NiuniuOrderSnapshot persisted = snapshotRepository.findByAccountIdAndExternalOrderNo(accountId, orderNo);
                if (persisted == null) throw new IllegalStateException("牛牛订单同步后记录不存在");
                // 收货信息以列表为准；详情只补列表没有的完整资料。
                if (needsDetailRefresh(persisted, isNew)) {
                    try {
                        JsonNode detail = apiClient.getOrderDetail(accountId, persisted.getExternalId());
                        persistDetail(persisted, detail);
                    } catch (RuntimeException detailError) {
                        markDetailFailure(persisted, detailError);
                        log.warn("牛牛详情同步降级: accountId={}, snapshotId={}, category={}", accountId, persisted.getId(), detailError.getClass().getSimpleName());
                    }
                }
                RentalOrder linkedOrder = persisted.getRentalOrderId() == null
                        ? null : rentalOrderRepository.findById(persisted.getRentalOrderId());
                if (linkedOrder == null && persisted.getRentalOrderId() == null) {
                    RentalOrder candidate = matchByEmbeddedOrderNo(persisted.getOrderTitle());
                    if (candidate != null) {
                        try {
                            orderLinkService.reconcileRentalOrderLinkBySnapshotId(candidate.getId(), persisted.getId());
                            linkedOrder = candidate;
                            autoLinked++;
                        } catch (IllegalArgumentException | IllegalStateException e) {
                            log.warn("牛牛订单自动关联跳过: orderNo={}, reason={}", orderNo, e.getMessage());
                        }
                    }
                }
                if (linkedOrder != null) applyDepositStatus(linkedOrder, persisted.getExternalStatus());
            }

            long total = data == null ? 0L : data.path("total").asLong(0L);
            if (records.size() < pageSize || (total > 0 && (long) current * pageSize >= total)) break;
        }
        autoLinked += qrCodeAutoLinkService.reconcilePendingRequests();
        log.info("牛牛免押订单同步完成: fetched={}, inserted={}, updated={}, autoLinked={}",
                fetched, inserted, updated, autoLinked);
        return new NiuniuSyncResultVO(fetched, inserted, updated, autoLinked);
    }

    /**
     * 刷新已关联、仍可操作订单的只读风险摘要。单条失败只记录错误，保留上次成功结果。
     */
    public synchronized int refreshRiskCache() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(Math.max(1, properties.getRiskCacheMinutes()));
        List<NiuniuOrderSnapshot> snapshots = snapshotRepository.selectList(
                new LambdaQueryWrapper<NiuniuOrderSnapshot>()
                        .eq(NiuniuOrderSnapshot::getDeleteStatus, false)
                        .isNotNull(NiuniuOrderSnapshot::getRentalOrderId)
                        .isNotNull(NiuniuOrderSnapshot::getExternalId));
        int refreshed = 0;
        for (NiuniuOrderSnapshot snapshot : snapshots) {
            if (snapshot.getRiskLastAttemptAt() != null && snapshot.getRiskLastAttemptAt().isAfter(cutoff)) continue;
            RentalOrder order = rentalOrderRepository.findById(snapshot.getRentalOrderId());
            if (order == null || !isRiskActionableStatus(order.getStatus())) continue;
            snapshot.setRiskLastAttemptAt(LocalDateTime.now());
            try {
                JsonNode sharedData = apiClient.getSharedRisk(accountIdOrDefault(snapshot.getNiuniuAccountId()), snapshot.getExternalId());
                JsonNode historyData = apiClient.getOrderRiskHistory(accountIdOrDefault(snapshot.getNiuniuAccountId()), snapshot.getExternalId());
                boolean sharedRisk = hasSharedRisk(sharedData);
                boolean deepRisk = hasDeepRisk(historyData);
                snapshot.setSharedRiskFlag(sharedRisk);
                snapshot.setDeepRiskFlag(deepRisk);
                snapshot.setRiskLevel(findRiskLevel(historyData));
                snapshot.setRiskSummary(buildRiskSummary(sharedRisk, deepRisk, sharedData, historyData));
                snapshot.setRiskCheckedAt(LocalDateTime.now());
                snapshot.setRiskCheckError(null);
                refreshed++;
            } catch (Exception e) {
                snapshot.setRiskCheckError(limit(e.getMessage(), 500));
                log.warn("牛牛风险摘要刷新失败: snapshotId={}, reason={}", snapshot.getId(), e.getMessage());
            }
            snapshotRepository.updateById(snapshot);
            // MyBatis-Plus skips null fields in updateById. Explicitly clear a stale
            // error after a successful refresh so the UI cannot show old failures.
            if (snapshot.getRiskCheckError() == null) {
                snapshotRepository.update(null,
                        new UpdateWrapper<NiuniuOrderSnapshot>()
                                .eq("id", snapshot.getId())
                                .set("risk_check_error", null));
            }
        }
        return refreshed;
    }

    static boolean isRiskActionableStatus(String status) {
        return "PENDING".equals(status) || "CONFIRMED".equals(status)
                || "SHIPPED".equals(status) || "DELIVERED".equals(status)
                || "RETURNING".equals(status);
    }

    static boolean hasSharedRisk(JsonNode data) {
        JsonNode risk = data == null ? null : data.path("zuandunInfo");
        if (risk == null || risk.isMissingNode() || risk.isNull()) risk = data;
        if (risk == null) return false;
        return risk.path("day_applied_rent_val").asInt(0) > 0
                || risk.path("seven_applied_rent_val").asInt(0) > 0
                || risk.path("thirty_applied_rent_val").asInt(0) > 0;
    }

    static boolean hasDeepRisk(JsonNode data) {
        JsonNode records = riskRecords(data);
        if (records == null || !records.isArray()) return false;
        for (JsonNode record : records) {
            String types = nodeText(record, "models_risk_types");
            if (StringUtils.hasText(types) && !"[]".equals(types) && !"无".equals(types)) return true;
            String level = nodeText(record, "risk_level");
            if (StringUtils.hasText(level) && !isNoRiskLevel(level)) return true;
        }
        return false;
    }

    private static JsonNode riskRecords(JsonNode data) {
        if (data == null) return null;
        if (data.path("orderRiskListData").isArray()) return data.path("orderRiskListData");
        if (data.path("records").isArray()) return data.path("records");
        return data.isArray() ? data : null;
    }

    private static boolean isNoRiskLevel(String level) {
        String normalized = level.trim().toLowerCase();
        return "0".equals(normalized) || "low".equals(normalized)
                || "none".equals(normalized) || "正常".equals(normalized)
                || "无风险".equals(normalized) || "低风险".equals(normalized);
    }

    private static String nodeText(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.path(field);
        return value == null || value.isMissingNode() || value.isNull() ? null : value.asText().trim();
    }

    private static String findRiskLevel(JsonNode data) {
        JsonNode records = riskRecords(data);
        if (records == null || !records.isArray()) return null;
        for (JsonNode record : records) {
            String level = nodeText(record, "risk_level");
            if (StringUtils.hasText(level)) return level.length() > 32 ? level.substring(0, 32) : level;
        }
        return null;
    }

    private static String buildRiskSummary(boolean sharedRisk, boolean deepRisk,
                                           JsonNode sharedData, JsonNode historyData) {
        StringBuilder summary = new StringBuilder();
        if (sharedRisk) {
            JsonNode risk = sharedData != null && sharedData.path("zuandunInfo").isObject()
                    ? sharedData.path("zuandunInfo") : sharedData;
            summary.append("共租申请: 当日").append(risk == null ? 0 : risk.path("day_applied_rent_val").asInt(0))
                    .append("/7日").append(risk == null ? 0 : risk.path("seven_applied_rent_val").asInt(0))
                    .append("/30日").append(risk == null ? 0 : risk.path("thirty_applied_rent_val").asInt(0));
        }
        if (deepRisk) {
            if (summary.length() > 0) summary.append("; ");
            summary.append("存在深度风控记录");
            String level = findRiskLevel(historyData);
            if (StringUtils.hasText(level)) summary.append("(").append(level).append(")");
        }
        String value = summary.toString();
        return value.length() > 500 ? value.substring(0, 500) : value;
    }

    public void link(Long snapshotId, Long rentalOrderId) {
        NiuniuOrderSnapshot snapshot = requireSnapshot(snapshotId);
        orderLinkService.reconcileRentalOrderLinkBySnapshotId(rentalOrderId, snapshotId);
    }

    public void unlink(Long snapshotId) {
        orderLinkService.unlinkSnapshot(snapshotId);
    }

    /**
     * 从租赁订单表单新增、切换或清空牛牛关联，保证两端引用在同一事务内一致。
     */
    @Transactional
    public void reconcileRentalOrderLink(Long rentalOrderId, String externalOrderNo) {
        orderLinkService.reconcileRentalOrderLink(rentalOrderId, externalOrderNo);
    }

    private NiuniuOrderSnapshot requireSnapshot(Long id) {
        NiuniuOrderSnapshot snapshot = snapshotRepository.selectById(id);
        if (snapshot == null) throw new IllegalArgumentException("牛牛订单不存在");
        return snapshot;
    }

    private NiuniuOrderSnapshot requireSnapshotForUpdate(Long id) {
        NiuniuOrderSnapshot snapshot = snapshotRepository.findByIdForUpdate(id);
        if (snapshot == null) throw new IllegalArgumentException("牛牛订单不存在");
        return snapshot;
    }

    private String requireExternalId(Long snapshotId) {
        NiuniuOrderSnapshot snapshot = requireSnapshot(snapshotId);
        if (!StringUtils.hasText(snapshot.getExternalId())) {
            throw new IllegalStateException("牛牛订单缺少远端ID，请先同步订单");
        }
        return snapshot.getExternalId();
    }

    private void fillRentalOrderSummaries(List<NiuniuOrderSnapshot> snapshots) {
        Set<Long> ids = snapshots.stream().map(NiuniuOrderSnapshot::getRentalOrderId)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) return;
        Map<Long, RentalOrder> orders = rentalOrderRepository.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(RentalOrder::getId, order -> order));
        snapshots.forEach(snapshot -> {
            RentalOrder order = orders.get(snapshot.getRentalOrderId());
            if (order != null) {
                snapshot.setRentalOrderNo(order.getOrderNo());
                snapshot.setEquipmentName(order.getEquipmentName());
            }
        });
    }

    /**
     * A concurrent link changes the same snapshot. Retry from a fresh row so a
     * sync refreshes remote fields without writing an obsolete rentalOrderId back.
     */
    private void updateSnapshotWithConflictRetry(NiuniuOrderSnapshot snapshot, JsonNode record) {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (snapshotRepository.updateById(snapshot) == 1) return;
            NiuniuOrderSnapshot fresh = snapshotRepository.selectById(snapshot.getId());
            if (fresh == null) throw new IllegalStateException("牛牛订单同步时记录已不存在");
            mapRemoteOrder(fresh, record);
            fresh.setLastSyncTime(LocalDateTime.now());
            snapshot = fresh;
        }
        throw new IllegalStateException("牛牛订单同步与关联操作冲突，请稍后重试");
    }

    private void validateQrCodeDates(NiuniuQrCodeCreateDTO dto) {
        try {
            java.time.LocalDate start = java.time.LocalDate.parse(dto.getRentStartTime());
            java.time.LocalDate end = java.time.LocalDate.parse(dto.getRentEndTime());
            if (end.isBefore(start)) throw new IllegalArgumentException("租赁结束日期不能早于开始日期");
            // 牛牛的授权天数可以长于实际租期（例如覆盖归还、售后期），因此 day 不按租期强制计算。
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("租赁日期格式不正确");
        }
    }

    private void verifyPayload(NiuniuQrCodeRequest request, String payloadHash) {
        if (StringUtils.hasText(request.getPayloadHash()) && !payloadHash.equals(request.getPayloadHash())) {
            throw new IllegalArgumentException("生成请求标识已被其他免押码参数使用，请重新生成请求标识");
        }
    }

    /** 保存ERP生成免押码时的原始业务意图；重试只补空值，不覆盖第一次提交。 */
    private boolean populateQrCodeIntentIfMissing(NiuniuQrCodeRequest request,
                                                   NiuniuQrCodeCreateDTO dto) {
        boolean changed = false;
        if (request.getRentalOrderId() == null && dto.getRentalOrderId() != null) {
            request.setRentalOrderId(dto.getRentalOrderId());
            changed = true;
        }
        if (request.getDepositAmount() == null) {
            request.setDepositAmount(dto.getAmount());
            changed = true;
        }
        if (request.getTotalRentPrice() == null) {
            request.setTotalRentPrice(dto.getTotalRentPrice());
            changed = true;
        }
        if (request.getRentStartDate() == null) {
            request.setRentStartDate(LocalDate.parse(dto.getRentStartTime()));
            changed = true;
        }
        if (request.getRentEndDate() == null) {
            request.setRentEndDate(LocalDate.parse(dto.getRentEndTime()));
            changed = true;
        }
        if (request.getGuaranteeDays() == null) {
            request.setGuaranteeDays(dto.getDay());
            changed = true;
        }
        if (!StringUtils.hasText(request.getOrderTitle())) {
            request.setOrderTitle(dto.getOrderTitle());
            changed = true;
        }
        if (!StringUtils.hasText(request.getLinkStatus())) {
            boolean erpIntent = request.getRentalOrderId() != null;
            request.setLinkStatus(erpIntent ? "PENDING" : "SKIPPED");
            if (!erpIntent) request.setConflictReason("生成免押码时未绑定ERP租赁订单");
            changed = true;
        }
        return changed;
    }

    private NiuniuAccountConfig resolveQrAccount(NiuniuQrCodeCreateDTO dto) {
        if (dto.getRentalOrderId() != null) {
            RentalOrder order = rentalOrderRepository.findById(dto.getRentalOrderId());
            if (order != null && order.getDepositPlatformMerchantId() != null) {
                NiuniuAccountConfig bound = accountConfigService.findEnabledByMerchantId(order.getDepositPlatformMerchantId());
                if (bound == null) throw new IllegalStateException("订单免押商户未绑定启用的牛牛账号");
                if (dto.getNiuniuAccountId() != null && !dto.getNiuniuAccountId().equals(bound.getId())) throw new IllegalArgumentException("订单已按免押商户固定牛牛账号，不能切换");
                return bound;
            }
        }
        NiuniuAccountConfig account;
        try {
            account = dto.getNiuniuAccountId() == null
                    ? accountConfigService.requireDefault() : accountConfigService.requireEnabled(dto.getNiuniuAccountId());
        } catch (IllegalStateException e) {
            // 环境变量配置是只读兼容通道；不能用它创建新的二维码业务。
            if (properties.isConfigured()) throw e;
            account = null;
        }
        if (account != null) return account;
        // This is reachable only for the old environment-only configuration.  Once a
        // database account exists, requireDefault/requireEnabled is authoritative.
        // The branch also keeps old unit fixtures that model a configured client
        // without a persisted account; real environment-only configuration was
        // rejected above and is read-only by design.
        if (accountConfigService.isConfigured() && !properties.isConfigured()) return new NiuniuAccountConfig();
        throw new IllegalStateException("牛牛免押账号尚未配置，请在账号管理中新增账号");
    }
    private Long accountIdOrDefault(Long accountId) { return accountId == null ? accountConfigService.requireDefault().getId() : accountId; }

    private String qrCodePayloadHash(NiuniuQrCodeCreateDTO dto) {
        String payload = dto.getGoodsType() + "|" + dto.getQrMode() + "|" + dto.getEffectiveMinute() + "|"
                + dto.getAmount().stripTrailingZeros().toPlainString() + "|"
                + dto.getTotalRentPrice().stripTrailingZeros().toPlainString() + "|" + dto.getRentStartTime() + "|"
                + dto.getRentEndTime() + "|" + dto.getDay() + "|" + dto.getOrderTitle().trim();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder value = new StringBuilder(64);
            for (byte item : digest) value.append(String.format("%02x", item));
            return value.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法初始化免押码请求校验", e);
        }
    }

    private JsonNode findRecords(JsonNode data) {
        if (data == null || data.isMissingNode() || data.isNull()) return null;
        if (data.path("records").isArray()) return data.path("records");
        if (data.path("list").isArray()) return data.path("list");
        if (data.isArray()) return data;
        Iterator<JsonNode> values = data.elements();
        while (values.hasNext()) {
            JsonNode value = values.next();
            if (value != null && value.isArray()) return value;
        }
        return null;
    }

    /** 历史标题标签只用于兼容旧记录；新生成请求不再添加该后缀。 */
    private static final Pattern ERP_ORDER_TAG_PATTERN = Pattern.compile("\\[ERP#([A-Za-z0-9_-]+)]");

    /** 按 [ERP#xxx] 标签从免押订单标题里反查未关联的租赁订单，找到则不覆盖已有绑定 */
    private RentalOrder matchByEmbeddedOrderNo(String orderTitle) {
        if (!StringUtils.hasText(orderTitle)) return null;
        Matcher matcher = ERP_ORDER_TAG_PATTERN.matcher(orderTitle);
        if (!matcher.find()) return null;
        RentalOrder order = rentalOrderRepository.findByOrderNo(matcher.group(1));
        if (order == null || StringUtils.hasText(order.getNiuniuDepositNo())) {
            // 未匹配到订单，或该订单已绑定其它牛牛免押号，不覆盖
            return null;
        }
        long occupied = snapshotRepository.selectCount(new LambdaQueryWrapper<NiuniuOrderSnapshot>()
                .eq(NiuniuOrderSnapshot::getRentalOrderId, order.getId()));
        return occupied > 0 ? null : order;
    }

    /** 免押生效后回填押金状态：0=未生效不改动，1=进行中→已付押金，2=已完结→已退押金 */
    private void applyDepositStatus(RentalOrder order, Integer externalStatus) {
        if (order == null || externalStatus == null) return;
        String mapped;
        if (externalStatus == 1) {
            mapped = "PAID";
        } else if (externalStatus == 2) {
            mapped = "RETURNED";
        } else {
            return;
        }
        if (!mapped.equals(order.getDepositStatus())) {
            // 同步读取到的订单实体可能已过期；只更新押金状态，避免覆盖刚切换的牛牛关联或其它订单字段。
            rentalOrderRepository.update(null, new UpdateWrapper<RentalOrder>()
                    .eq("id", order.getId())
                    .set("deposit_status", mapped));
        }
    }

    private void mapRemoteOrder(NiuniuOrderSnapshot target, JsonNode source) {
        target.setExternalId(text(source, "id"));
        target.setExternalUserId(text(source, "uid"));
        target.setOrderTitle(limit(text(source, "order_title"), 200));
        target.setDepositAmount(decimal(source, "amount"));
        target.setTotalRentPrice(decimal(source, "total_rent_price"));
        target.setDeductedAmount(decimal(source, "dedu_amount_total"));
        target.setDayNum(integer(source, "day_num"));
        target.setRentStartTime(limit(firstText(source, "rent_start_time", "start_time"), 32));
        target.setRentEndTime(limit(firstText(source, "rent_end_time", "end_time"), 32));
        target.setExternalStatus(integer(source, "status"));
        target.setExternalOrderStatus(integer(source, "order_status"));
        target.setCustomerName(limit(text(source, "name"), 80));
        target.setCustomerMobileMasked(limit(text(source, "mobile"), 32));
        target.setCustomerAlipayMobileMasked(limit(text(source, "zfb_mobile"), 32));
        target.setCustomerIdCardMasked(limit(text(source, "id_card"), 40));
        target.setCustomerGender(limit(firstText(source, "id_card_sex_text", "sex"), 8));
        // getOrderFreeList now supplies delivery data directly. Only merge nonblank
        // values: later lifecycle states may omit it, which must not erase a prior snapshot.
        String receiverName = firstText(source, "user_address_name", "receiver_name", "receive_name", "consignee_name");
        if (StringUtils.hasText(receiverName)) target.setReceiverName(limit(receiverName, 80));
        String receiverMobile = firstText(source, "user_address_mobile", "receiver_mobile", "receive_mobile", "receiver_phone", "consignee_mobile");
        if (StringUtils.hasText(receiverMobile)) target.setReceiverMobile(limit(receiverMobile, 32));
        String receiverAddress = firstText(source, "full_address", "receiver_address", "receive_address", "shipping_address", "address");
        if (StringUtils.hasText(receiverAddress)) target.setReceiverAddress(limit(receiverAddress, 500));
        target.setGuaranteeStartTime(limit(text(source, "start_time"), 32));
        target.setGuaranteeEndTime(limit(text(source, "end_time"), 32));
        target.setElapsedDays(integer(source, "diff_days_num"));
        target.setPaidStatus(integer(source, "is_pay"));
        target.setFaceCertifiedStatus(integer(source, "is_face_cert"));
        target.setTradeType(integer(source, "trade_type"));
        target.setSourceCreateTime(limit(text(source, "create_time"), 32));
        target.setSourcePayTime(limit(text(source, "pay_time"), 32));
    }

    /** 详情只补列表无法稳定提供的完整资料，失败绝不清空已有快照。 */
    @Transactional
    void persistDetail(NiuniuOrderSnapshot snapshot, JsonNode detail) {
        if (detail == null || detail.isNull()) throw new IllegalStateException("牛牛详情为空");
        mapRemoteOrder(snapshot, detail);
        snapshot.setCustomerMobile(limit(firstNestedText(detail, "mobile", "customer_mobile", "phone"), 32));
        snapshot.setCustomerAlipayMobile(limit(firstNestedText(detail, "zfb_mobile", "zfb_alipay", "alipay_mobile"), 32));
        snapshot.setCustomerIdCard(limit(firstNestedText(detail, "id_card", "idcard", "customer_id_card"), 40));
        // Details do not consistently include delivery fields. Keep a value obtained
        // from the list response instead of replacing it with null on every refresh.
        String receiverName = firstNestedText(detail, "user_address_name", "receiver_name", "receive_name", "consignee_name");
        if (StringUtils.hasText(receiverName)) snapshot.setReceiverName(limit(receiverName, 80));
        String receiverMobile = firstNestedText(detail, "user_address_mobile", "receiver_mobile", "receive_mobile", "receiver_phone", "consignee_mobile");
        if (StringUtils.hasText(receiverMobile)) snapshot.setReceiverMobile(limit(receiverMobile, 32));
        String receiverAddress = firstNestedText(detail, "full_address", "receiver_address", "receive_address", "shipping_address", "address");
        if (StringUtils.hasText(receiverAddress)) snapshot.setReceiverAddress(limit(receiverAddress, 500));
        snapshot.setDetailSyncTime(LocalDateTime.now());
        snapshot.setDetailSyncStatus("SUCCESS");
        snapshot.setDetailSyncError(null);
        snapshotRepository.updateById(snapshot);
    }

    private void markDetailFailure(NiuniuOrderSnapshot snapshot, RuntimeException error) {
        snapshotRepository.update(null, new UpdateWrapper<NiuniuOrderSnapshot>().eq("id", snapshot.getId())
                .set("detail_sync_time", LocalDateTime.now()).set("detail_sync_status", "FAILED")
                .set("detail_sync_error", limit(error.getClass().getSimpleName(), 120)));
    }

    private boolean needsDetailRefresh(NiuniuOrderSnapshot snapshot, boolean isNew) {
        return isNew || snapshot.getDetailSyncTime() == null
                || !StringUtils.hasText(snapshot.getCustomerIdCard());
    }

    /** detailFreezeOrder may nest receiver fields; aliases intentionally avoid retaining raw response. */
    private String firstNestedText(JsonNode source, String... fields) {
        String direct = firstText(source, fields);
        if (StringUtils.hasText(direct)) return direct;
        String[] containers = {"receiver", "receiver_info", "receive_info", "shipping", "address_info", "data"};
        for (String container : containers) {
            JsonNode child = source.path(container);
            if (!child.isMissingNode() && !child.isNull()) {
                String value = firstText(child, fields);
                if (StringUtils.hasText(value)) return value;
            }
        }
        return null;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) if (StringUtils.hasText(value)) return value.trim();
        return null;
    }

    private String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = text(node, field);
            if (StringUtils.hasText(value)) return value;
        }
        return null;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) return null;
        String text = value.asText();
        return StringUtils.hasText(text) ? text.trim() : null;
    }

    private BigDecimal decimal(JsonNode node, String field) {
        String value = text(node, field);
        if (!StringUtils.hasText(value)) return null;
        try { return new BigDecimal(value); } catch (NumberFormatException ignored) { return null; }
    }

    private Integer integer(JsonNode node, String field) {
        String value = text(node, field);
        if (!StringUtils.hasText(value)) return null;
        try { return Integer.valueOf(value); } catch (NumberFormatException ignored) { return null; }
    }

    private String limit(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) return value;
        return value.substring(0, maxLength);
    }
}
