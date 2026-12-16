package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.dto.sourceorder.SourceOrderImportConfirmItemDTO;
import com.dji.common.dto.sourceorder.SourceOrderImportConfirmRequest;
import com.dji.common.dto.sourceorder.SourceOrderImportItemDTO;
import com.dji.common.dto.sourceorder.SourceOrderImportPreviewRequest;
import com.dji.entity.Platform;
import com.dji.entity.PlatformMerchant;
import com.dji.entity.DepositPlatform;
import com.dji.entity.DepositPlatformMerchant;
import com.dji.entity.NiuniuAccountConfig;
import com.dji.entity.NiuniuOrderSnapshot;
import com.dji.entity.RentalOrder;
import com.dji.entity.XianguanjiaAccount;
import com.dji.entity.XianguanjiaOrder;
import com.dji.entity.XianyuSellerAccount;
import com.dji.entity.XianyuSellerOrder;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.NiuniuOrderSnapshotRepository;
import com.dji.repository.XianguanjiaOrderRepository;
import com.dji.repository.XianyuSellerOrderRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 手动把卖家订单、闲管家订单快照协调为一张租赁订单。
 *
 * <p>快照同步与 ERP 建单严格分离：本服务只由人工勾选后的预览/确认入口调用；
 * 同订单号的两个来源在确认前先按字段规则合并，避免由到达顺序决定最终订单资料。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SourceOrderImportCoordinatorService {
    public static final String SELLER = "SELLER";
    public static final String XIANGUANJIA = "XIANGUANJIA";

    private final XianyuSellerOrderRepository sellerOrderRepository;
    private final XianguanjiaOrderRepository xianguanjiaOrderRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final XianyuSellerAccountService sellerAccountService;
    private final XianguanjiaAccountService xianguanjiaAccountService;
    private final PlatformService platformService;
    private final DefaultCostUserService defaultCostUserService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    private final RentalOrderService rentalOrderService;
    private final NiuniuOrderLinkService niuniuOrderLinkService;
    private final NiuniuAccountConfigService niuniuAccountConfigService;
    private final NiuniuOrderSnapshotRepository niuniuOrderSnapshotRepository;
    private final DepositPlatformService depositPlatformService;
    private final PlatformTransactionManager transactionManager;

    /** 预览只读；不创建 ERP 订单，也不写来源关联。 */
    public Map<String, Object> preview(SourceOrderImportPreviewRequest request) {
        if (request == null || request.getItems() == null || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("请选择需要转入的订单");
        }
        LinkedHashMap<String, SourcePair> groups = new LinkedHashMap<>();
        for (SourceOrderImportItemDTO item : request.getItems()) {
            if (item == null || item.getSnapshotId() == null) throw new IllegalArgumentException("来源快照不能为空");
            String type = normalizeType(item.getSourceType());
            SourcePair pair = loadPair(type, item.getSnapshotId());
            SourcePair grouped = groups.get(pair.orderNo);
            if (grouped == null) groups.put(pair.orderNo, pair);
            else grouped.merge(pair);
        }
        List<Map<String, Object>> previews = new ArrayList<>();
        for (SourcePair pair : groups.values()) previews.add(buildPreview(pair));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groups", previews);
        out.put("total", previews.size());
        out.put("confirmRequired", previews.stream().anyMatch(p -> Boolean.TRUE.equals(p.get("requiresConfirmation"))));
        return out;
    }

    /** 确认用户在预览中的字段选择；每个订单号在独立事务中执行，避免内层校验异常污染全局事务。 */
    public Map<String, Object> confirm(SourceOrderImportConfirmRequest request) {
        if (request == null || !StringUtils.hasText(request.getIdempotencyKey())) {
            throw new IllegalArgumentException("请携带本次转入的幂等键");
        }
        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new IllegalArgumentException("请选择需要确认的订单");
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        if (request.getItems().size() == 1) {
            SourceOrderImportConfirmItemDTO item = request.getItems().get(0);
            return tx.execute(status -> {
                SourcePair pair = loadPairForConfirm(item);
                ensurePreviewFresh(pair, item.getPreviewVersion());
                Map<String, Object> singleResult = confirmOne(pair, item, request.getItems());
                Map<String, Object> out = new LinkedHashMap<>();
                int created = "CREATED".equals(singleResult.get("status")) ? 1 : 0;
                int linked = "LINKED".equals(singleResult.get("status")) ? 1 : 0;
                out.put("created", created);
                out.put("linked", linked);
                out.put("failed", 0);
                out.put("results", Collections.singletonList(singleResult));
                return out;
            });
        }
        List<Map<String, Object>> results = new ArrayList<>();
        int created = 0, linked = 0, failed = 0;
        Set<String> seen = new HashSet<>();
        for (SourceOrderImportConfirmItemDTO item : request.getItems()) {
            Map<String, Object> result = new LinkedHashMap<>();
            try {
                result = tx.execute(status -> {
                    SourcePair pair = loadPairForConfirm(item);
                    if (!seen.add(pair.orderNo)) {
                        Map<String, Object> skipped = new LinkedHashMap<>();
                        skipped.put("orderNo", pair.orderNo);
                        skipped.put("status", "SKIPPED");
                        skipped.put("message", "批次中订单号重复，已合并处理");
                        return skipped;
                    }
                    ensurePreviewFresh(pair, item.getPreviewVersion());
                    return confirmOne(pair, item, request.getItems());
                });
                String status = String.valueOf(result.get("status"));
                if ("CREATED".equals(status)) created++;
                else if ("LINKED".equals(status)) linked++;
            } catch (Exception e) {
                failed++;
                log.warn("确认转入单笔订单失败: orderNo={}", item != null ? item.getOrderNo() : null, e);
                result.put("orderNo", item != null ? item.getOrderNo() : null);
                result.put("status", "FAILED");
                result.put("message", safeMessage(e));
            }
            results.add(result);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("created", created); out.put("linked", linked); out.put("failed", failed); out.put("results", results);
        return out;
    }

    private Map<String, Object> confirmOne(SourcePair pair, SourceOrderImportConfirmItemDTO item,
                                           List<SourceOrderImportConfirmItemDTO> batch) {
        Map<String, Object> preview = buildPreview(pair);
        if (!Boolean.TRUE.equals(preview.get("importable"))) {
            throw new IllegalStateException(String.valueOf(preview.get("blockedReason")));
        }
        boolean linkXianguanjia = !pair.hasXianguanjia() || !Boolean.FALSE.equals(item.getLinkXianguanjia());
        if (XIANGUANJIA.equals(normalizeType(item.getPrimarySourceType())) && !linkXianguanjia) {
            throw new IllegalArgumentException("闲管家作为当前转入来源时必须保留其关联");
        }
        // 来源绑定只提供默认值，提交值允许运营人工调整；名称、费率和归属仍由 RentalOrderService 统一校验回填。
        resolveCommonMerchant(pair);
        RentalOrder existing = rentalOrderRepository.findByOrderNo(pair.orderNo);
        if (existing != null) {
            // 已有订单只补来源关联，绝不以本次表单值覆盖历史设备、商户或金额快照。
            linkSnapshots(existing.getId(), pair, linkXianguanjia);
            audit(pair, existing.getId(), item, "关联已有租赁订单");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("orderNo", pair.orderNo); out.put("status", "LINKED"); out.put("rentalOrderId", existing.getId());
            out.put("message", "已关联已有租赁订单，历史业务快照未修改");
            return out;
        }

        PlatformMerchant merchant = requirePlatformMerchant(item.getPlatformMerchantId());
        ResolvedFields fields = resolveFields(pair, item);
        applyManualProfile(fields, item);
        RentalOrder order = buildOrder(pair, merchant, fields, item);
        Map<String, List<LocalDate>> resolvedBatchPeriods = resolveBatchPeriods(batch);
        // 当前卡片直接使用刚刚创建订单所采用的同一份租期，防止再次解析时被来源变化影响。
        resolvedBatchPeriods.put(item.getOrderNo().trim(), Arrays.asList(fields.start, fields.end));
        order.setRecommendationTemporaryOccupancies(
                SourceOrderBatchOccupancyFactory.forItem(batch, item, resolvedBatchPeriods));
        try {
            rentalOrderService.add(order);
        } catch (DuplicateKeyException e) {
            RentalOrder raced = rentalOrderRepository.findByOrderNo(pair.orderNo);
            if (raced == null) throw e;
            requireExistingMatchesMerchant(raced, merchant);
            linkSnapshots(raced.getId(), pair, linkXianguanjia);
            audit(pair, raced.getId(), item, "并发后关联已有租赁订单");
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("orderNo", pair.orderNo); out.put("status", "LINKED"); out.put("rentalOrderId", raced.getId());
            out.put("message", "并发创建已完成，已补齐来源关联");
            return out;
        }
        linkSnapshots(order.getId(), pair, linkXianguanjia);
        linkNiuniuSnapshot(order.getId(), item.getNiuniuSnapshotId(), item.getDepositPlatformMerchantId());
        audit(pair, order.getId(), item, "人工确认转入租赁订单");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("orderNo", pair.orderNo); out.put("status", "CREATED"); out.put("rentalOrderId", order.getId());
        out.put("message", "已创建待确认租赁订单");
        return out;
    }

    private SourcePair loadPairForConfirm(SourceOrderImportConfirmItemDTO item) {
        if (item == null || !StringUtils.hasText(item.getOrderNo())) throw new IllegalArgumentException("订单号不能为空");
        SourcePair pair = new SourcePair(item.getOrderNo().trim());
        if (item.getSellerSnapshotId() != null) pair.seller = requireSeller(item.getSellerSnapshotId());
        if (item.getXianguanjiaSnapshotId() != null) pair.xianguanjia = requireXianguanjia(item.getXianguanjiaSnapshotId());
        if (!pair.hasSeller() && !pair.hasXianguanjia()) throw new IllegalArgumentException("至少选择一个来源快照");
        if (pair.hasSeller() && !pair.orderNo.equals(pair.seller.getOrderId())) throw new IllegalArgumentException("卖家订单快照已变化，请重新预览");
        if (pair.hasXianguanjia() && !pair.orderNo.equals(pair.xianguanjia.getOrderNo())) throw new IllegalArgumentException("闲管家订单快照已变化，请重新预览");
        // 确认时再补查另一来源，避免预览后新到数据被静默忽略；由用户下次预览明确处理。
        return pair;
    }

    private SourcePair loadPair(String type, Long snapshotId) {
        if (SELLER.equals(type)) {
            XianyuSellerOrder seller = requireSeller(snapshotId);
            SourcePair pair = new SourcePair(seller.getOrderId());
            pair.seller = seller;
            pair.xianguanjia = findXianguanjia(seller.getOrderId());
            return pair;
        }
        XianguanjiaOrder xianguanjia = requireXianguanjia(snapshotId);
        SourcePair pair = new SourcePair(xianguanjia.getOrderNo());
        pair.xianguanjia = xianguanjia;
        pair.seller = findSeller(xianguanjia.getOrderNo());
        return pair;
    }

    private Map<String, Object> buildPreview(SourcePair pair) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("orderNo", pair.orderNo);
        out.put("sellerSnapshot", sellerView(pair.seller));
        out.put("xianguanjiaSnapshot", xianguanjiaView(pair.xianguanjia));
        out.put("previewVersion", previewVersion(pair));
        RentalOrder existing = rentalOrderRepository.findByOrderNo(pair.orderNo);
        if (existing != null) out.put("existingRentalOrderId", existing.getId());

        String blocked = validatePair(pair);
        out.put("importable", blocked == null);
        out.put("blockedReason", blocked);
        Map<String, Object> fields = compareFields(pair);
        out.put("fields", fields);
        out.put("sellerAmount", sellerAmountView(pair.seller));
        out.put("sellerAmountRequiresManual", pair.seller != null && rentalAmount(pair.seller) == null);
        out.put("amountRequiresManual", requiresManualRentalFee(pair, fields));
        appendImportDefaults(out, pair, fields);
        boolean hasConflict = fields.values().stream().filter(Map.class::isInstance).map(Map.class::cast)
                .anyMatch(m -> Boolean.TRUE.equals(m.get("conflict")));
        out.put("requiresConfirmation", hasConflict || existing != null || pair.hasXianguanjia());
        out.put("xianguanjiaLinkNotice", pair.hasXianguanjia()
                ? "关联闲管家后，ERP 发货会同步调用闲管家接口" : null);
        return out;
    }

    private Map<String, Object> compareFields(SourcePair pair) {
        Map<String, Object> fields = new LinkedHashMap<>();
        // 卖家订单的 amount 是实付总额，不能直接作为 ERP 租金；只接收已验证的 rentalAmount。
        fields.put("amount", field("租金", rentalAmount(pair.seller), amount(pair.xianguanjia), SELLER, XIANGUANJIA));
        fields.put("rentalPeriod", periodField(pair));
        fields.put("receiver", receiverField(pair));
        // 标题、买家昵称和封面不是结算或履约字段：卖家订单有值时稳定优先，
        // 不把两个来源的文案差异升级成需要人工决策的冲突。
        fields.put("title", preferredField("商品标题", text(pair.seller == null ? null : pair.seller.getTitle()), text(pair.xianguanjia == null ? null : pair.xianguanjia.getTitle())));
        return fields;
    }

    private Map<String, Object> field(String label, Object sellerValue, Object xgjValue, String sellerSource, String xgjSource) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("label", label); field.put("seller", sellerValue); field.put("xianguanjia", xgjValue);
        boolean sellerPresent = present(sellerValue), xgjPresent = present(xgjValue);
        boolean conflict = sellerPresent && xgjPresent && !same(sellerValue, xgjValue);
        field.put("conflict", conflict);
        field.put("recommendedSource", sellerPresent ? sellerSource : (xgjPresent ? xgjSource : null));
        return field;
    }

    private Map<String, Object> preferredField(String label, Object sellerValue, Object xgjValue) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("label", label); field.put("seller", sellerValue); field.put("xianguanjia", xgjValue);
        field.put("conflict", false);
        field.put("recommendedSource", present(sellerValue) ? SELLER : (present(xgjValue) ? XIANGUANJIA : null));
        return field;
    }

    private Map<String, Object> periodField(SourcePair pair) {
        String sellerPeriod = period(pair.seller == null ? null : pair.seller.getRentalStartDate(), pair.seller == null ? null : pair.seller.getRentalEndDate());
        String xgjPeriod = period(pair.xianguanjia == null ? null : toDate(pair.xianguanjia.getLeaseStartTime()), pair.xianguanjia == null ? null : toDate(pair.xianguanjia.getLeaseEndTime()));
        return field("租期", sellerPeriod, xgjPeriod, SELLER, XIANGUANJIA);
    }

    private Map<String, Object> receiverField(SourcePair pair) {
        String seller = receiver(pair.seller == null ? null : pair.seller.getReceiverName(), pair.seller == null ? null : pair.seller.getReceiverMobile(), pair.seller == null ? null : pair.seller.getReceiverAddress());
        String xgj = receiver(pair.xianguanjia == null ? null : pair.xianguanjia.getReceiverName(), pair.xianguanjia == null ? null : pair.xianguanjia.getReceiverMobile(), pair.xianguanjia == null ? null : pair.xianguanjia.getReceiverAddress());
        Map<String, Object> field = field("收件信息", seller, xgj, SELLER, XIANGUANJIA);
        boolean sellerMasked = pair.seller != null && (Boolean.TRUE.equals(pair.seller.getReceiverInfoMasked()) || masked(seller));
        boolean xgjMasked = masked(xgj);
        if (present(xgj) && !xgjMasked && (sellerMasked || !present(seller))) field.put("recommendedSource", XIANGUANJIA);
        field.put("sellerMasked", sellerMasked); field.put("xianguanjiaMasked", xgjMasked);
        return field;
    }

    private ResolvedFields resolveFields(SourcePair pair, SourceOrderImportConfirmItemDTO item) {
        Map<String, String> choices = item.getFieldSelections() == null ? Collections.<String, String>emptyMap() : item.getFieldSelections();
        Map<String, Object> fields = compareFields(pair);
        String amountChoice = requiredChoice("amount", fields, choices);
        String periodChoice = requiredChoice("rentalPeriod", fields, choices);
        String receiverChoice = requiredChoice("receiver", fields, choices);
        ResolvedFields out = new ResolvedFields();
        out.amount = SELLER.equals(amountChoice) ? rentalAmount(pair.seller) : amount(pair.xianguanjia);
        if (out.amount == null && item.getManualRentalFee() != null
                && item.getManualRentalFee().compareTo(BigDecimal.ZERO) >= 0) {
            out.amount = item.getManualRentalFee();
        }
        if (out.amount == null) {
            throw new IllegalArgumentException(SELLER.equals(amountChoice)
                    ? "卖家订单金额待核对，请填写租金后再转入"
                    : "来源订单缺少租金");
        }
        LocalDate start = SELLER.equals(periodChoice) && pair.seller != null ? pair.seller.getRentalStartDate()
                : pair.xianguanjia == null ? null : toDate(pair.xianguanjia.getLeaseStartTime());
        LocalDate end = SELLER.equals(periodChoice) && pair.seller != null ? pair.seller.getRentalEndDate()
                : pair.xianguanjia == null ? null : toDate(pair.xianguanjia.getLeaseEndTime());
        if (start == null || end == null || end.isBefore(start)) {
            start = parseDate(item.getManualStartDate(), "租期开始日");
            end = parseDate(item.getManualEndDate(), "租期结束日");
        }
        if (end.isBefore(start)) throw new IllegalArgumentException("租期结束日早于开始日");
        out.start = start; out.end = end; out.days = (int) ChronoUnit.DAYS.between(start, end) + 1;
        if (SELLER.equals(receiverChoice) && pair.seller != null) {
            out.customerName = firstText(pair.seller.getReceiverName(), pair.seller.getBuyerNick(), "闲鱼买家");
            out.customerMobile = firstText(pair.seller.getReceiverMobile(), "00000000000");
            out.customerAddress = text(pair.seller.getReceiverAddress());
        } else if (pair.xianguanjia != null) {
            out.customerName = firstText(pair.xianguanjia.getReceiverName(), pair.xianguanjia.getBuyerNick(), "闲鱼买家");
            out.customerMobile = firstText(pair.xianguanjia.getReceiverMobile(), "00000000000");
            out.customerAddress = text(pair.xianguanjia.getReceiverAddress());
        }
        out.buyerNick = firstText(pair.seller == null ? null : pair.seller.getBuyerNick(), pair.xianguanjia == null ? null : pair.xianguanjia.getBuyerNick());
        out.title = firstText(pair.seller == null ? null : pair.seller.getTitle(), pair.xianguanjia == null ? null : pair.xianguanjia.getTitle());
        out.cover = firstText(pair.seller == null ? null : pair.seller.getCoverImageUrl(), pair.xianguanjia == null ? null : pair.xianguanjia.getCoverImageUrl());
        return out;
    }

    /**
     * 按同一套字段来源选择重建每张卡片的最终租期。无法创建的其他卡片不构成临时占用，
     * 因为它们随后也不会落库；当前卡片由调用处以已解析结果覆盖。
     */
    private Map<String, List<LocalDate>> resolveBatchPeriods(List<SourceOrderImportConfirmItemDTO> batch) {
        Map<String, List<LocalDate>> result = new LinkedHashMap<>();
        if (batch == null) return result;
        for (SourceOrderImportConfirmItemDTO candidate : batch) {
            if (candidate == null || !StringUtils.hasText(candidate.getOrderNo())) continue;
            try {
                ResolvedFields resolved = resolveFields(loadPairForConfirm(candidate), candidate);
                if (resolved.start != null && resolved.end != null && !resolved.end.isBefore(resolved.start)) {
                    result.put(candidate.getOrderNo().trim(), Arrays.asList(resolved.start, resolved.end));
                }
            } catch (RuntimeException ignored) {
                // 该卡片将由自己的确认流程返回字段错误，不能用不完整猜测日期占用设备。
            }
        }
        return result;
    }

    private String requiredChoice(String key, Map<String, Object> fields, Map<String, String> choices) {
        Map<String, Object> field = (Map<String, Object>) fields.get(key);
        String chosen = normalizeOptionalType(choices.get(key));
        if (chosen == null) chosen = normalizeOptionalType((String) field.get("recommendedSource"));
        if (Boolean.TRUE.equals(field.get("conflict")) && chosen == null) throw new IllegalArgumentException("请确认" + field.get("label") + "来源");
        if (chosen == null) {
            Object seller = field.get("seller"); Object xgj = field.get("xianguanjia");
            chosen = present(seller) ? SELLER : (present(xgj) ? XIANGUANJIA : null);
        }
        if (chosen == null) return SELLER;
        return chosen;
    }

    private RentalOrder buildOrder(SourcePair pair, PlatformMerchant merchant, ResolvedFields fields, SourceOrderImportConfirmItemDTO item) {
        Platform parent = platformService.getById(merchant.getPlatformId());
        if (parent == null) throw new IllegalStateException("运营商户所属平台不存在");
        RentalOrder order = new RentalOrder();
        order.setOrderNo(pair.orderNo);
        if (item.getEquipmentId() == null) throw new IllegalArgumentException("请选择可用设备");
        if (item.getDepositPlatformMerchantId() == null) throw new IllegalArgumentException("请选择免押商户");
        DepositPlatformMerchant depositMerchant = depositPlatformService.getMerchantById(item.getDepositPlatformMerchantId());
        if (depositMerchant == null) throw new IllegalArgumentException("免押商户不存在或已停用，请重新选择");
        DepositPlatform depositPlatform = depositPlatformService.getById(depositMerchant.getDepositPlatformId());
        if (depositPlatform == null || Boolean.TRUE.equals(depositPlatform.getDeleteStatus())) {
            throw new IllegalArgumentException("免押商户所属平台不存在或已停用，请重新选择");
        }
        order.setEquipmentId(item.getEquipmentId());
        order.setCustomerName(fields.customerName);
        order.setCustomerMobile(fields.customerMobile);
        order.setCustomerAddress(fields.customerAddress);
        order.setCustomerIdCard(fields.customerIdCard);
        order.setSendEstimateDays(item.getSendEstimateDays());
        order.setReturnEstimateDays(item.getReturnEstimateDays());
        order.setPickupMethod(item.getPickupMethod());
        order.setEquipmentRecommendation(item.getEquipmentRecommendation());
        order.setDepositPlatformMerchantId(depositMerchant.getId());
        order.setDepositPlatformId(depositPlatform.getId());
        order.setDepositPlatformName(depositPlatform.getName());
        order.setDepositPlatformMerchantName(depositMerchant.getName());
        order.setDepositFeeRate(depositMerchant.getFeeRate());
        order.setDepositFixedFee(depositPlatform.getFixedFee() == null
                ? java.math.BigDecimal.ZERO.setScale(3, java.math.RoundingMode.HALF_UP) : depositPlatform.getFixedFee());
        order.setDepositType(depositTypeFor(depositPlatform.getCode()));
        order.setUserNickname(fields.buyerNick);
        order.setXianyuBuyerNick(fields.buyerNick);
        order.setCoverImageUrl(fields.cover);
        order.setSourceShopName(primaryAccountName(pair, item.getPrimarySourceType()));
        order.setStatus("PENDING");
        order.setDepositStatus("PENDING");
        order.setTotalRentalFee(fields.amount);
        order.setStartDate(fields.start); order.setEndDate(fields.end); order.setRentalDays(fields.days);
        order.setPlatformId(parent.getId()); order.setPlatformName(parent.getName());
        order.setPlatformMerchantId(merchant.getId()); order.setPlatformMerchantName(merchant.getName());
        order.setPlatformFeeRate(merchant.getFeeRate()); order.setIncomeUserId(merchant.getOwnerUserId()); order.setSoftwareFeeUserId(merchant.getOwnerUserId());
        Long defaultUser = defaultCostUserService.requireActiveDefaultUserId();
        order.setCreateUser(null); order.setExpressUserId(defaultUser); order.setDepositFeeUserId(defaultUser); order.setPromoterCommissionUserId(null);
        order.setRemark("人工从来源订单转入" + (fields.title == null ? "" : "：" + fields.title));
        return order;
    }

    /** 免押商户可属于任意已启用的免押平台；牛牛订单仅是其中一种可选资料来源。 */
    private String depositTypeFor(String platformCode) {
        if (DepositPlatform.CODE_NIUNIU.equalsIgnoreCase(platformCode)) return "NIUNIU";
        if (DepositPlatform.CODE_ID_CARD.equalsIgnoreCase(platformCode)) return "ID_CARD";
        if (DepositPlatform.CODE_XIANYU_CASH.equalsIgnoreCase(platformCode)) return "CASH";
        return "FREE";
    }

    private PlatformMerchant requirePlatformMerchant(Long merchantId) {
        if (merchantId == null) throw new IllegalArgumentException("归属店铺为必填项");
        PlatformMerchant merchant = platformService.getMerchantById(merchantId);
        if (merchant == null || Boolean.TRUE.equals(merchant.getDeleteStatus())) {
            throw new IllegalArgumentException("归属店铺不存在或已停用，请重新选择");
        }
        return merchant;
    }

    private void appendImportDefaults(Map<String, Object> out, SourcePair pair, Map<String, Object> fields) {
        PlatformMerchant merchant;
        try { merchant = resolveCommonMerchant(pair); } catch (RuntimeException ignored) { return; }
        out.put("defaultPlatformMerchantId", merchant.getId());
        out.put("defaultPlatformMerchantName", merchant.getName());
        List<NiuniuAccountConfig> accounts = niuniuAccountConfigService.findEnabledByOwnerUserId(merchant.getOwnerUserId());
        if (accounts.size() == 1) {
            NiuniuAccountConfig account = accounts.get(0);
            out.put("defaultDepositPlatformMerchantId", account.getDepositPlatformMerchantId());
            out.put("defaultNiuniuAccountId", account.getId());
            out.put("defaultDepositPlatformMerchantName", niuniuAccountConfigService.merchantName(account));
        } else {
            out.put("defaultDepositPlatformMerchantId", null);
            out.put("defaultNiuniuAccountId", null);
            out.put("depositDefaultHint", accounts.isEmpty() ? "请选择本单使用的免押商户；未绑定牛牛账号时仍可正常转入" : "该归属用户存在多个牛牛账号，请选择免押商户");
        }
        ResolvedFields draft = resolveFieldsForDraft(pair, fields);
        Map<String, Object> customer = new LinkedHashMap<>();
        customer.put("name", draft.customerName); customer.put("mobile", draft.customerMobile);
        customer.put("address", draft.customerAddress); customer.put("idCard", null);
        out.put("customerDraft", customer);
        out.put("equipmentHint", draft.title);
        out.put("defaultStartDate", draft.start == null ? null : draft.start.toString());
        out.put("defaultEndDate", draft.end == null ? null : draft.end.toString());
    }

    private ResolvedFields resolveFieldsForDraft(SourcePair pair, Map<String, Object> fields) {
        SourceOrderImportConfirmItemDTO item = new SourceOrderImportConfirmItemDTO();
        item.setFieldSelections(new LinkedHashMap<String, String>());
        for (Map.Entry<String, Object> e : fields.entrySet()) {
            if (e.getValue() instanceof Map) {
                Object source = ((Map<?, ?>) e.getValue()).get("recommendedSource");
                if (source != null) item.getFieldSelections().put(e.getKey(), String.valueOf(source));
            }
        }
        try { return resolveFields(pair, item); }
        catch (RuntimeException ignored) { return new ResolvedFields(); }
    }

    /** 人工值只补/覆盖本次草稿，不改变来源快照。 */
    private void applyManualProfile(ResolvedFields fields, SourceOrderImportConfirmItemDTO item) {
        if (StringUtils.hasText(item.getCustomerName())) fields.customerName = item.getCustomerName().trim();
        if (StringUtils.hasText(item.getCustomerMobile())) fields.customerMobile = item.getCustomerMobile().trim();
        if (StringUtils.hasText(item.getCustomerIdCard())) fields.customerIdCard = item.getCustomerIdCard().trim();
        if (StringUtils.hasText(item.getCustomerAddress())) fields.customerAddress = item.getCustomerAddress().trim();
    }

    private void linkNiuniuSnapshot(Long rentalOrderId, Long snapshotId, Long merchantId) {
        if (snapshotId == null) return;
        NiuniuOrderSnapshot snapshot = niuniuOrderSnapshotRepository.selectById(snapshotId);
        if (snapshot == null || Boolean.TRUE.equals(snapshot.getDeleteStatus())) throw new IllegalArgumentException("牛牛订单快照不存在");
        if (!Objects.equals(snapshot.getDepositPlatformMerchantId(), merchantId)) throw new IllegalArgumentException("牛牛订单不属于所选免押商户");
        if (Objects.equals(snapshot.getExternalStatus(), 0)) throw new IllegalArgumentException("牛牛订单尚未生效，不能关联");
        niuniuOrderLinkService.reconcileRentalOrderLinkBySnapshotId(rentalOrderId, snapshotId);
    }

    /** 按选定免押商户返回未占用有效牛牛订单，并标记唯一强匹配。未绑定牛牛账号不影响选择该免押商户。 */
    public Map<String, Object> niuniuOptions(Long depositPlatformMerchantId, String customerName,
                                              String customerMobile, String startDate, String endDate) {
        return niuniuOptions(depositPlatformMerchantId, customerName, customerMobile, startDate, endDate, null);
    }

    /** Manual picker keyword is scoped to the selected merchant's enabled 牛牛 account. */
    public Map<String, Object> niuniuOptions(Long depositPlatformMerchantId, String customerName,
                                              String customerMobile, String startDate, String endDate, String keyword) {
        if (depositPlatformMerchantId == null) throw new IllegalArgumentException("请选择免押商户");
        NiuniuAccountConfig account = niuniuAccountConfigService.findEnabledByMerchantId(depositPlatformMerchantId);
        if (account == null) {
            Map<String,Object> out = new LinkedHashMap<>();
            out.put("niuniuAccountId", null); out.put("candidates", Collections.emptyList()); out.put("autoSelectedId", null);
            out.put("matchHint", "所选免押商户未绑定启用的牛牛账号；无需关联牛牛订单，仍可正常转入");
            return out;
        }
        LocalDate start = StringUtils.hasText(startDate) ? parseDate(startDate, "租期开始日") : null;
        LocalDate end = StringUtils.hasText(endDate) ? parseDate(endDate, "租期结束日") : null;
        LambdaQueryWrapper<NiuniuOrderSnapshot> wrapper = new LambdaQueryWrapper<NiuniuOrderSnapshot>()
                .eq(NiuniuOrderSnapshot::getDeleteStatus, false).eq(NiuniuOrderSnapshot::getNiuniuAccountId, account.getId())
                .isNull(NiuniuOrderSnapshot::getRentalOrderId)
                .and(w -> w.isNull(NiuniuOrderSnapshot::getExternalStatus).or().ne(NiuniuOrderSnapshot::getExternalStatus, 0));
        if (StringUtils.hasText(keyword)) NiuniuOrderService.applyMultiFieldKeyword(wrapper, keyword);
        List<NiuniuOrderSnapshot> rows = niuniuOrderSnapshotRepository.selectList(wrapper
                .orderByDesc(NiuniuOrderSnapshot::getLastSyncTime).last("LIMIT 30"));
        List<Map<String, Object>> candidates = new ArrayList<>(); List<Long> strong = new ArrayList<>();
        for (NiuniuOrderSnapshot row : rows) {
            boolean mobileMatch = StringUtils.hasText(customerMobile) && customerMobile.trim().equals(row.getCustomerMobile());
            boolean nameDateMatch = StringUtils.hasText(customerName) && customerName.trim().equals(row.getCustomerName())
                    && start != null && end != null && start.toString().equals(dateOnly(row.getRentStartTime())) && end.toString().equals(dateOnly(row.getRentEndTime()));
            Map<String,Object> value = new LinkedHashMap<>(); value.put("id", row.getId()); value.put("externalOrderNo", row.getExternalOrderNo());
            value.put("customerName", row.getCustomerName()); value.put("customerMobile", row.getCustomerMobile()); value.put("customerMobileMasked", displayMobile(row)); value.put("customerIdCard", row.getCustomerIdCard());
            value.put("receiverName", row.getReceiverName()); value.put("receiverMobile", row.getReceiverMobile()); value.put("receiverAddress", row.getReceiverAddress());
            value.put("orderTitle", row.getOrderTitle()); value.put("deviceRemark", displayDeviceRemark(row.getOrderTitle()));
            value.put("guaranteeStartTime", row.getGuaranteeStartTime()); value.put("rentStartTime", row.getRentStartTime()); value.put("rentEndTime", row.getRentEndTime()); value.put("totalRentPrice", row.getTotalRentPrice()); value.put("strongMatch", mobileMatch || nameDateMatch);
            candidates.add(value); if (!StringUtils.hasText(keyword) && (mobileMatch || nameDateMatch)) strong.add(row.getId());
        }
        Map<String,Object> out = new LinkedHashMap<>(); out.put("niuniuAccountId", account.getId()); out.put("candidates", candidates);
        out.put("autoSelectedId", strong.size() == 1 ? strong.get(0) : null); out.put("matchHint", strong.size() == 1 ? "已按客户资料匹配牛牛订单" : (strong.size() > 1 ? "存在多条强匹配，请手动选择" : "没有唯一强匹配，请手动选择")); return out;
    }
    private String displayMobile(NiuniuOrderSnapshot row) {
        String value = firstText(row.getCustomerMobileMasked(), row.getCustomerMobile(), row.getReceiverMobile());
        if (!StringUtils.hasText(value) || value.contains("*") || value.contains("＊")) return value;
        String digits = value.trim();
        return digits.matches("\\d{11}") ? digits.substring(0, 3) + "****" + digits.substring(7) : digits;
    }

    private String displayDeviceRemark(String title) {
        return title == null ? null : title.replaceAll("\\s*\\[ERP#[^\\]]+\\]", "").trim();
    }

    private String dateOnly(String value) { return value == null ? null : (value.length() >= 10 ? value.substring(0, 10) : value); }

    private String validatePair(SourcePair pair) {
        if (isNotSyncable(pair.seller) || isNotSyncable(pair.xianguanjia)) return "来源订单已退款或关闭，请先刷新来源状态";
        try { resolveCommonMerchant(pair); } catch (RuntimeException e) { return safeMessage(e); }
        return null;
    }

    private PlatformMerchant resolveCommonMerchant(SourcePair pair) {
        PlatformMerchant sellerMerchant = pair.seller == null ? null : resolveSellerMerchant(pair.seller);
        PlatformMerchant xgjMerchant = pair.xianguanjia == null ? null : resolveXianguanjiaMerchant(pair.xianguanjia);
        if (sellerMerchant != null && xgjMerchant != null && !Objects.equals(sellerMerchant.getId(), xgjMerchant.getId())) {
            throw new IllegalStateException("同订单号来源绑定的运营商户不一致，请先处理账号或店铺绑定");
        }
        PlatformMerchant merchant = sellerMerchant != null ? sellerMerchant : xgjMerchant;
        if (merchant == null) throw new IllegalStateException("来源订单未关联有效运营商户");
        return merchant;
    }

    private PlatformMerchant resolveSellerMerchant(XianyuSellerOrder order) {
        if (order.getAccountId() == null) throw new IllegalStateException("卖家订单未关联来源账号");
        XianyuSellerAccount account = sellerAccountService.requireById(order.getAccountId());
        if (account.getPlatformMerchantId() == null) throw new IllegalStateException("卖家账号未关联运营商户");
        PlatformMerchant merchant = platformService.getMerchantById(account.getPlatformMerchantId());
        if (merchant == null) throw new IllegalStateException("卖家账号关联的运营商户不存在或已停用");
        return merchant;
    }

    private PlatformMerchant resolveXianguanjiaMerchant(XianguanjiaOrder order) {
        if (order.getAccountId() == null) throw new IllegalStateException("闲管家订单未关联来源店铺");
        XianguanjiaAccount account = xianguanjiaAccountService.requireById(order.getAccountId());
        if (account.getPlatformMerchantId() == null) throw new IllegalStateException("闲管家店铺未关联运营商户");
        PlatformMerchant merchant = platformService.getMerchantById(account.getPlatformMerchantId());
        if (merchant == null) throw new IllegalStateException("闲管家店铺关联的运营商户不存在或已停用");
        return merchant;
    }

    private void requireExistingMatchesMerchant(RentalOrder existing, PlatformMerchant merchant) {
        Platform parent = platformService.getById(merchant.getPlatformId());
        boolean matches = parent != null && Objects.equals(existing.getPlatformId(), parent.getId())
                && Objects.equals(existing.getPlatformMerchantId(), merchant.getId())
                && Objects.equals(existing.getPlatformFeeRate(), merchant.getFeeRate())
                && Objects.equals(existing.getIncomeUserId(), merchant.getOwnerUserId())
                && Objects.equals(existing.getSoftwareFeeUserId(), merchant.getOwnerUserId());
        if (!matches) throw new IllegalStateException("已有租赁订单的运营商户或结算快照不一致，未建立关联");
    }

    private void linkSnapshots(Long rentalOrderId, SourcePair pair, boolean linkXianguanjia) {
        if (pair.seller != null && pair.seller.getRentalOrderId() == null) {
            pair.seller.setRentalOrderId(rentalOrderId); sellerOrderRepository.updateById(pair.seller);
        }
        if (linkXianguanjia && pair.xianguanjia != null && pair.xianguanjia.getRentalOrderId() == null) {
            pair.xianguanjia.setRentalOrderId(rentalOrderId); xianguanjiaOrderRepository.updateById(pair.xianguanjia);
        }
    }

    private void ensurePreviewFresh(SourcePair pair, String version) {
        if (!StringUtils.hasText(version) || !Objects.equals(previewVersion(pair), version)) {
            throw new IllegalStateException("来源订单已变化，请重新预览后确认");
        }
    }

    private String previewVersion(SourcePair pair) {
        String raw = pair.orderNo + "|" + fingerprint(pair.seller) + "|" + fingerprint(pair.xianguanjia);
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(); for (byte b : bytes) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private String fingerprint(Object source) {
        if (source == null) return "-";
        if (source instanceof XianyuSellerOrder) {
            XianyuSellerOrder s = (XianyuSellerOrder) source;
            return s.getId() + ":" + s.getLastSyncTime() + ":" + s.getModifyTime();
        }
        XianguanjiaOrder x = (XianguanjiaOrder) source;
        return x.getId() + ":" + x.getLastSyncTime() + ":" + x.getModifyTime();
    }

    private XianyuSellerOrder findSeller(String orderNo) {
        return sellerOrderRepository.selectOne(new LambdaQueryWrapper<XianyuSellerOrder>()
                .eq(XianyuSellerOrder::getOrderId, orderNo).last("limit 1"));
    }
    private XianguanjiaOrder findXianguanjia(String orderNo) { return xianguanjiaOrderRepository.findByOrderNo(orderNo); }
    private XianyuSellerOrder requireSeller(Long id) { XianyuSellerOrder x = sellerOrderRepository.selectById(id); if (x == null) throw new IllegalArgumentException("卖家订单快照不存在"); return x; }
    private XianguanjiaOrder requireXianguanjia(Long id) { XianguanjiaOrder x = xianguanjiaOrderRepository.selectById(id); if (x == null) throw new IllegalArgumentException("闲管家订单快照不存在"); return x; }

    private void audit(SourcePair pair, Long rentalOrderId, SourceOrderImportConfirmItemDTO item, String action) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("orderNo", pair.orderNo); detail.put("sellerSnapshotId", pair.seller == null ? null : pair.seller.getId());
        detail.put("xianguanjiaSnapshotId", pair.xianguanjia == null ? null : pair.xianguanjia.getId());
        detail.put("fieldSelections", item.getFieldSelections()); detail.put("linkXianguanjia", item.getLinkXianguanjia());
        try { auditLogService.record("来源订单", action, "订单 " + pair.orderNo + " → " + rentalOrderId, objectMapper.writeValueAsString(detail)); }
        catch (JsonProcessingException e) { auditLogService.record("来源订单", action, "订单 " + pair.orderNo + " → " + rentalOrderId, String.valueOf(detail)); }
    }

    private Map<String, Object> sellerView(XianyuSellerOrder s) { if (s == null) return null; Map<String,Object> m = new LinkedHashMap<>(); m.put("id",s.getId());m.put("accountName",s.getAccountName());m.put("amount",s.getAmount());m.put("paidAmount",s.getAmount());m.put("rentalAmount",s.getRentalAmount());m.put("shippingFee",s.getShippingFee());m.put("amountBreakdownStatus",s.getAmountBreakdownStatus());m.put("amountBreakdownMessage",s.getAmountBreakdownMessage());m.put("rentalStartDate",s.getRentalStartDate());m.put("rentalEndDate",s.getRentalEndDate());m.put("receiverName",s.getReceiverName());m.put("receiverMobile",s.getReceiverMobile());m.put("receiverAddress",s.getReceiverAddress());m.put("receiverInfoMasked",s.getReceiverInfoMasked());m.put("title",s.getTitle());m.put("buyerNick",s.getBuyerNick());m.put("lastSyncTime",s.getLastSyncTime());m.put("rentalOrderId",s.getRentalOrderId());return m; }
    private Map<String, Object> xianguanjiaView(XianguanjiaOrder x) { if (x == null) return null; Map<String,Object> m = new LinkedHashMap<>(); m.put("id",x.getId());m.put("accountName",x.getAccountName());m.put("amount",amount(x));m.put("rentalStartDate",toDate(x.getLeaseStartTime()));m.put("rentalEndDate",toDate(x.getLeaseEndTime()));m.put("receiverName",x.getReceiverName());m.put("receiverMobile",x.getReceiverMobile());m.put("receiverAddress",x.getReceiverAddress());m.put("title",x.getTitle());m.put("buyerNick",x.getBuyerNick());m.put("lastSyncTime",x.getLastSyncTime());m.put("rentalOrderId",x.getRentalOrderId());return m; }
    private String normalizeType(String type) { String t=normalizeOptionalType(type); if (t==null) throw new IllegalArgumentException("来源类型必须为 SELLER 或 XIANGUANJIA"); return t; }
    private String normalizeOptionalType(String type) { if (!StringUtils.hasText(type)) return null; String t=type.trim().toUpperCase(Locale.ROOT); if (SELLER.equals(t)||XIANGUANJIA.equals(t)) return t; throw new IllegalArgumentException("来源类型必须为 SELLER 或 XIANGUANJIA"); }
    private boolean isNotSyncable(XianyuSellerOrder s) { if (s==null) return false; String status=s.getOrderStatus(); return status!=null && (status.contains("退款")||status.contains("关闭")); }
    private boolean isNotSyncable(XianguanjiaOrder x) { return x!=null && (Objects.equals(x.getOrderStatus(),23)||Objects.equals(x.getOrderStatus(),24)||Objects.equals(x.getRefundStatus(),1)); }
    private BigDecimal amount(XianyuSellerOrder s) { return s==null?null:s.getAmount(); }
    private BigDecimal rentalAmount(XianyuSellerOrder s) { return s==null?null:s.getRentalAmount(); }
    private boolean requiresManualRentalFee(SourcePair pair, Map<String, Object> fields) {
        Map<String, Object> amount = (Map<String, Object>) fields.get("amount");
        return pair.seller != null && pair.xianguanjia == null
                && !present(amount == null ? null : amount.get("seller"));
    }
    private Map<String, Object> sellerAmountView(XianyuSellerOrder s) {
        if (s == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("paidAmount", s.getAmount()); out.put("rentalAmount", s.getRentalAmount());
        out.put("shippingFee", s.getShippingFee()); out.put("status", s.getAmountBreakdownStatus());
        out.put("message", s.getAmountBreakdownMessage());
        return out;
    }
    private BigDecimal amount(XianguanjiaOrder x) { return x==null?null:(x.getPayAmount()!=null?x.getPayAmount():x.getTotalAmount()); }
    private LocalDate toDate(LocalDateTime value) { return value==null?null:value.toLocalDate(); }
    private String period(LocalDate start, LocalDate end) { return start==null||end==null?null:start+" 至 "+end; }
    private String receiver(String name,String mobile,String address) { if (!StringUtils.hasText(name)&&!StringUtils.hasText(mobile)&&!StringUtils.hasText(address)) return null; return firstText(name,"-")+" / "+firstText(mobile,"-")+" / "+firstText(address,"-"); }
    private boolean masked(String value) { return value != null && (value.contains("*") || value.contains("＊")); }
    private boolean present(Object value) { return value!=null && (!(value instanceof String)||StringUtils.hasText((String)value)); }
    private boolean same(Object a,Object b) { if (a instanceof BigDecimal && b instanceof BigDecimal) return ((BigDecimal)a).compareTo((BigDecimal)b)==0; return Objects.equals(a,b); }
    private String text(String value) { return StringUtils.hasText(value)?value.trim():null; }
    private String firstText(String... values) { for(String v:values) if(StringUtils.hasText(v)) return v.trim(); return null; }
    private LocalDate parseDate(String value,String label) { if(!StringUtils.hasText(value)) throw new IllegalArgumentException("请填写"+label); try{return LocalDate.parse(value.trim());}catch(Exception e){throw new IllegalArgumentException(label+"格式应为 YYYY-MM-DD");} }
    private String primaryAccountName(SourcePair pair,String primaryType) { String type=normalizeOptionalType(primaryType); if (XIANGUANJIA.equals(type)&&pair.xianguanjia!=null) return pair.xianguanjia.getAccountName(); if(pair.seller!=null)return pair.seller.getAccountName(); return pair.xianguanjia==null?null:pair.xianguanjia.getAccountName(); }
    private String safeMessage(Exception e) { return StringUtils.hasText(e.getMessage())?e.getMessage():"来源订单转入失败"; }

    private static final class SourcePair {
        private final String orderNo; private XianyuSellerOrder seller; private XianguanjiaOrder xianguanjia;
        private SourcePair(String orderNo){ if(!StringUtils.hasText(orderNo)) throw new IllegalArgumentException("来源订单号为空"); this.orderNo=orderNo.trim(); }
        private boolean hasSeller(){return seller!=null;} private boolean hasXianguanjia(){return xianguanjia!=null;}
        private void merge(SourcePair other){ if(!Objects.equals(orderNo,other.orderNo))throw new IllegalArgumentException("来源订单号不一致"); if(seller==null)seller=other.seller; if(xianguanjia==null)xianguanjia=other.xianguanjia; }
    }
    private static final class ResolvedFields { private BigDecimal amount; private LocalDate start; private LocalDate end; private int days; private String customerName; private String customerMobile; private String customerIdCard; private String customerAddress; private String buyerNick; private String title; private String cover; }
}
