package com.dji.service.logisticsbill;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.dto.logisticsbill.LogisticsBillQueryDTO;
import com.dji.common.vo.logisticsbill.LogisticsBillBatchDetailVO;
import com.dji.common.vo.logisticsbill.LogisticsBillPageVO;
import com.dji.common.vo.logisticsbill.LogisticsBillPreviewVO;
import com.dji.common.vo.logisticsbill.LogisticsBillOrderStatusVO;
import com.dji.common.vo.logisticsbill.LogisticsBillSummaryVO;
import com.dji.entity.LogisticsBillBatch;
import com.dji.entity.LogisticsBillItem;
import com.dji.entity.RentalOrder;
import com.dji.repository.LogisticsBillBatchRepository;
import com.dji.repository.LogisticsBillItemRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.service.logisticsbill.LogisticsBillParser.ParsedBill;
import com.dji.service.logisticsbill.LogisticsBillParser.ParsedRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** 物流账单台账、导入预览和人工匹配。 */
@Service
@RequiredArgsConstructor
public class LogisticsBillService {
    private static final String CARRIER_SF = "SF";
    private static final String SOURCE_SF_APP = "SF_APP_BILL";
    private final LogisticsBillParser parser;
    private final LogisticsBillBatchRepository batchRepository;
    private final LogisticsBillItemRepository itemRepository;
    private final RentalOrderRepository orderRepository;

    public LogisticsBillPageVO page(LogisticsBillQueryDTO dto) {
        long current = positive(dto.getCurrent(), 1L);
        long size = Math.min(100L, positive(dto.getSize(), 20L));
        Page<LogisticsBillItem> result = itemRepository.selectPage(new Page<>(current, size), itemFilter(dto));
        List<LogisticsBillItem> all = itemRepository.selectList(itemFilter(dto));
        LogisticsBillPageVO page = new LogisticsBillPageVO();
        page.setRecords(result.getRecords());
        page.setTotal(result.getTotal());
        page.setCurrent(result.getCurrent());
        page.setSize(result.getSize());
        page.setSummary(summarize(all));
        return page;
    }

    public LogisticsBillItem detail(Long id) {
        LogisticsBillItem item = itemRepository.selectById(id);
        if (item == null || Boolean.TRUE.equals(item.getDeleteStatus())) throw new IllegalArgumentException("账单明细不存在");
        return item;
    }

    public List<LogisticsBillOrderStatusVO> orderStatuses(Long orderId) {
        return itemRepository.findByOrderId(orderId).stream()
                .map(LogisticsBillOrderStatusVO::from)
                .collect(java.util.stream.Collectors.toList());
    }

    public PageVO<LogisticsBillBatch> batches(PageDTO dto) {
        long current = positive(dto.getCurrent(), 1L);
        long size = Math.min(100L, positive(dto.getSize(), 20L));
        LambdaQueryWrapper<LogisticsBillBatch> wrapper = new LambdaQueryWrapper<LogisticsBillBatch>()
                .eq(LogisticsBillBatch::getDeleteStatus, false)
                .orderByDesc(LogisticsBillBatch::getCreateTime);
        if (StringUtils.hasText(dto.getKeyword())) wrapper.and(q -> q.like(LogisticsBillBatch::getOriginalFileName, dto.getKeyword().trim())
                .or().like(LogisticsBillBatch::getBatchNo, dto.getKeyword().trim()));
        if (StringUtils.hasText(dto.getStatus())) wrapper.eq(LogisticsBillBatch::getStatus, dto.getStatus().trim());
        return PageVO.of(batchRepository.selectPage(new Page<>(current, size), wrapper));
    }

    public LogisticsBillBatchDetailVO batch(Long id) {
        LogisticsBillBatch batch = batchRepository.selectById(id);
        if (batch == null || Boolean.TRUE.equals(batch.getDeleteStatus())) throw new IllegalArgumentException("导入批次不存在");
        LogisticsBillBatchDetailVO result = new LogisticsBillBatchDetailVO();
        result.setBatch(batch);
        result.setItems(itemsByBatch(id));
        return result;
    }

    @Transactional
    public LogisticsBillPreviewVO preview(MultipartFile file) {
        ParsedBill parsed = parser.parse(file);
        LogisticsBillBatch duplicate = batchRepository.findByFileHash(CARRIER_SF, SOURCE_SF_APP, parsed.getFileSha256());
        if (duplicate != null) return preview(duplicate, true);

        LogisticsBillBatch batch = new LogisticsBillBatch();
        batch.setBatchNo("LB-" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT));
        batch.setCarrierCode(CARRIER_SF);
        batch.setSourceType(SOURCE_SF_APP);
        batch.setOriginalFileName(cleanFileName(file.getOriginalFilename()));
        batch.setFileSha256(parsed.getFileSha256());
        batch.setStatementStartDate(parsed.getStatementStartDate());
        batch.setStatementEndDate(parsed.getStatementEndDate());
        batch.setStatus("PREVIEWED");
        batch.setTotalCount(parsed.getRows().size());
        batch.setTotalAmount(BigDecimal.ZERO);
        batch.setDeleteStatus(false);
        if (batchRepository.insert(batch) != 1) throw new IllegalStateException("导入批次创建失败");

        int eligible = 0, unmatched = 0, conflict = 0, excluded = 0, manual = 0;
        BigDecimal total = BigDecimal.ZERO;
        for (ParsedRow row : parsed.getRows()) {
            LogisticsBillItem item = toItem(batch, row);
            if ("ELIGIBLE".equals(row.getParseStatus()) && row.getTotalAmount() != null
                    && row.getTotalAmount().compareTo(BigDecimal.ZERO) > 0) total = total.add(row.getTotalAmount());
            if ("ELIGIBLE".equals(row.getParseStatus())) {
                LogisticsBillItem duplicateItem = itemRepository.findActiveByFingerprint(item.getSourceFingerprint());
                if (duplicateItem != null) {
                    item.setStatus("EXCLUDED");
                    item.setReasonCode("DUPLICATE_BILL_ROW");
                    item.setReasonMessage("该消费明细已在其他批次导入");
                } else {
                    LogisticsBillPolicy.MatchDecision decision = LogisticsBillPolicy.classify(item.getWaybillNo(),
                            orderRepository.findActiveByExactTrackingNoSend(item.getWaybillNo()));
                    applyDecision(item, decision, "EXACT");
                }
            }
            if (itemRepository.insert(item) != 1) throw new IllegalStateException("账单明细写入失败");
            switch (item.getStatus()) {
                case "PENDING_CONFIRMATION": eligible++; break;
                case "UNMATCHED": unmatched++; break;
                case "MATCH_CONFLICT": conflict++; break;
                case "EXCLUDED": excluded++; break;
                case "MANUAL_REVIEW": manual++; break;
                default: break;
            }
        }
        batch.setEligibleCount(eligible);
        batch.setUnmatchedCount(unmatched);
        batch.setConflictCount(conflict);
        batch.setExcludedCount(excluded);
        batch.setManualReviewCount(manual);
        batch.setAppliedCount(0);
        batch.setTotalAmount(total);
        if (batchRepository.updateById(batch) != 1) throw new IllegalStateException("导入批次汇总失败");
        return preview(batch, false);
    }

    @Transactional
    public LogisticsBillItem bind(Long itemId, Long rentalOrderId) {
        LogisticsBillItem item = itemRepository.findByIdForUpdate(itemId);
        if (item == null) throw new IllegalArgumentException("账单明细不存在");
        if (!Arrays.asList("UNMATCHED", "MANUAL_REVIEW", "MATCH_CONFLICT").contains(item.getStatus()))
            throw new IllegalStateException("当前状态不允许重新绑定");
        RentalOrder order = orderRepository.findByIdForUpdate(rentalOrderId);
        if (order == null || Boolean.TRUE.equals(order.getDeleteStatus())) throw new IllegalArgumentException("租赁订单不存在");
        if ("CANCELLED".equals(order.getStatus())) throw new IllegalStateException("已取消订单不允许绑定");
        String currentWaybill = LogisticsBillPolicy.normalizeWaybill(order.getTrackingNoSend());
        if (!currentWaybill.isEmpty() && !currentWaybill.equals(item.getWaybillNo()))
            throw new IllegalStateException("订单已有其他寄出运单，已阻止绑定");
        item.setRentalOrderId(order.getId());
        item.setRentalOrderNo(order.getOrderNo());
        item.setMatchType("MANUAL");
        if (order.getSendCost() == null) {
            item.setStatus("MANUAL_REVIEW");
            item.setReasonCode("NULL_SEND_COST");
            item.setReasonMessage("订单寄件成本为空，请先核对订单");
        } else if (order.getSendCost().compareTo(BigDecimal.ZERO) != 0) {
            item.setStatus("EXISTING_COST");
            item.setReasonCode("ORDER_ALREADY_HAS_COST");
            item.setReasonMessage("订单已有非零寄件成本，不覆盖");
        } else {
            item.setStatus("PENDING_CONFIRMATION");
            item.setReasonCode(null);
            item.setReasonMessage(null);
        }
        if (itemRepository.updateById(item) != 1) throw new IllegalStateException("账单绑定失败");
        refreshBatchCounts(item.getBatchId());
        return item;
    }

    private LogisticsBillPreviewVO preview(LogisticsBillBatch batch, boolean duplicate) {
        LogisticsBillPreviewVO result = new LogisticsBillPreviewVO();
        result.setBatch(batch);
        result.setItems(itemsByBatch(batch.getId()));
        result.setDuplicateFile(duplicate);
        return result;
    }

    private List<LogisticsBillItem> itemsByBatch(Long batchId) {
        return itemRepository.selectList(new LambdaQueryWrapper<LogisticsBillItem>()
                .eq(LogisticsBillItem::getDeleteStatus, false)
                .eq(LogisticsBillItem::getBatchId, batchId)
                .orderByAsc(LogisticsBillItem::getSourceRowNo));
    }

    private LogisticsBillItem toItem(LogisticsBillBatch batch, ParsedRow row) {
        LogisticsBillItem item = new LogisticsBillItem();
        item.setBatchId(batch.getId());
        item.setCarrierCode(CARRIER_SF);
        item.setSourceType(SOURCE_SF_APP);
        item.setSourceReference(batch.getBatchNo() + ":" + row.getSourceRowNo());
        item.setSourceRowNo(row.getSourceRowNo());
        item.setWaybillNo(row.getWaybillNo());
        item.setTransactionTime(row.getTransactionTime());
        item.setTransactionType(row.getTransactionType());
        item.setPaymentMethod(row.getPaymentMethod());
        item.setTotalAmount(row.getTotalAmount());
        item.setPrincipalAmount(row.getPrincipalAmount());
        item.setGiftAmount(row.getGiftAmount());
        item.setCardSuffix(row.getCardSuffix());
        item.setProductType(row.getProductType());
        item.setBilledWeight(row.getBilledWeight());
        item.setSourcePayloadJson(row.getPayloadJson());
        item.setStatus("ELIGIBLE".equals(row.getParseStatus()) ? "UNMATCHED" : row.getParseStatus());
        item.setReasonCode(row.getReasonCode());
        item.setReasonMessage(row.getReasonMessage());
        item.setSourceFingerprint(LogisticsBillParser.sha256((CARRIER_SF + "|" + SOURCE_SF_APP + "|"
                + item.getWaybillNo() + "|" + item.getTransactionTime() + "|" + item.getTransactionType() + "|"
                + item.getPaymentMethod() + "|" + item.getTotalAmount()).getBytes(StandardCharsets.UTF_8)));
        item.setDeleteStatus(false);
        return item;
    }

    private static void applyDecision(LogisticsBillItem item, LogisticsBillPolicy.MatchDecision decision, String matchType) {
        item.setStatus(decision.getStatus());
        item.setReasonCode(decision.getReasonCode());
        item.setMatchType(matchType);
        RentalOrder order = decision.getOrder();
        if (order != null) {
            item.setRentalOrderId(order.getId());
            item.setRentalOrderNo(order.getOrderNo());
        }
        if (decision.getReasonCode() != null) item.setReasonMessage(reasonMessage(decision.getReasonCode()));
    }

    private void refreshBatchCounts(Long batchId) {
        LogisticsBillBatch batch = batchRepository.findByIdForUpdate(batchId);
        if (batch == null) return;
        List<LogisticsBillItem> items = itemsByBatch(batchId);
        batch.setEligibleCount(count(items, "PENDING_CONFIRMATION"));
        batch.setUnmatchedCount(count(items, "UNMATCHED"));
        batch.setConflictCount(count(items, "MATCH_CONFLICT"));
        batch.setExcludedCount(count(items, "EXCLUDED"));
        batch.setManualReviewCount(count(items, "MANUAL_REVIEW"));
        batch.setAppliedCount(count(items, "APPLIED"));
        batchRepository.updateById(batch);
    }

    private LambdaQueryWrapper<LogisticsBillItem> itemFilter(LogisticsBillQueryDTO dto) {
        LambdaQueryWrapper<LogisticsBillItem> wrapper = new LambdaQueryWrapper<LogisticsBillItem>()
                .eq(LogisticsBillItem::getDeleteStatus, false);
        if (StringUtils.hasText(dto.getCarrierCode())) wrapper.eq(LogisticsBillItem::getCarrierCode, dto.getCarrierCode().trim());
        if (StringUtils.hasText(dto.getSourceType())) wrapper.eq(LogisticsBillItem::getSourceType, dto.getSourceType().trim());
        if (StringUtils.hasText(dto.getStatus())) wrapper.eq(LogisticsBillItem::getStatus, dto.getStatus().trim());
        if (StringUtils.hasText(dto.getWaybillNo())) wrapper.like(LogisticsBillItem::getWaybillNo, dto.getWaybillNo().trim());
        if (StringUtils.hasText(dto.getOrderNo())) wrapper.like(LogisticsBillItem::getRentalOrderNo, dto.getOrderNo().trim());
        if (dto.getBatchId() != null) wrapper.eq(LogisticsBillItem::getBatchId, dto.getBatchId());
        if (dto.getStartDate() != null) wrapper.ge(LogisticsBillItem::getTransactionTime, dto.getStartDate().atStartOfDay());
        if (dto.getEndDate() != null) wrapper.lt(LogisticsBillItem::getTransactionTime, dto.getEndDate().plusDays(1).atStartOfDay());
        return wrapper.orderByDesc(LogisticsBillItem::getTransactionTime).orderByDesc(LogisticsBillItem::getId);
    }

    private static LogisticsBillSummaryVO summarize(List<LogisticsBillItem> items) {
        LogisticsBillSummaryVO summary = new LogisticsBillSummaryVO();
        for (LogisticsBillItem item : items) {
            if (item.getTotalAmount() != null && !"EXCLUDED".equals(item.getStatus()))
                summary.setTotalAmount(summary.getTotalAmount().add(item.getTotalAmount()));
            if ("APPLIED".equals(item.getStatus())) summary.setApplied(summary.getApplied() + 1);
            if ("UNMATCHED".equals(item.getStatus())) summary.setUnmatched(summary.getUnmatched() + 1);
            if ("MATCH_CONFLICT".equals(item.getStatus())) summary.setConflict(summary.getConflict() + 1);
            if ("MANUAL_REVIEW".equals(item.getStatus())) summary.setManualReview(summary.getManualReview() + 1);
        }
        return summary;
    }

    private static int count(List<LogisticsBillItem> items, String status) {
        int count = 0;
        for (LogisticsBillItem item : items) if (status.equals(item.getStatus())) count++;
        return count;
    }

    private static String reasonMessage(String code) {
        switch (code) {
            case "NO_EXACT_ORDER": return "没有精确匹配完整寄出运单号的订单";
            case "MULTIPLE_EXACT_ORDERS": return "多个有效订单使用同一寄出运单号";
            case "ORDER_TERMINAL": return "已取消订单不参与回填";
            case "NULL_SEND_COST": return "订单寄件成本为空，需要人工核对";
            case "ORDER_ALREADY_HAS_COST": return "订单已有非零寄件成本，不覆盖";
            default: return code;
        }
    }

    private static long positive(Long value, long fallback) { return value == null || value <= 0 ? fallback : value; }

    private static String cleanFileName(String name) {
        String value = name == null ? "账单" : name.replace("\\", "/");
        value = value.substring(value.lastIndexOf('/') + 1).replaceAll("[\\r\\n\\t]", "_");
        return value.length() > 255 ? value.substring(0, 255) : value;
    }
}
