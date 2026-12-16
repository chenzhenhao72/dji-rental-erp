package com.dji.service.storagecard;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.dji.common.PageVO;
import com.dji.common.dto.storagecard.StorageCardAfterSaleSaveDTO;
import com.dji.common.dto.storagecard.StorageCardItemInputDTO;
import com.dji.common.dto.storagecard.StorageCardInsuredReturnDTO;
import com.dji.common.dto.storagecard.StorageCardOrderQueryDTO;
import com.dji.common.dto.storagecard.StorageCardOrderSaveDTO;
import com.dji.common.vo.storagecard.*;
import com.dji.entity.*;
import com.dji.repository.*;
import com.dji.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** 手工存储卡销售台账；与租赁订单及租赁利润服务隔离。 */
@Service
@RequiredArgsConstructor
public class StorageCardOrderService {
    private static final BigDecimal EXPRESS_DEFAULT = new BigDecimal("3.000");
    private final StorageCardOrderRepository orderRepository;
    private final StorageCardOrderItemRepository itemRepository;
    private final StorageCardAfterSaleRepository afterSaleRepository;
    private final StorageCardFinanceAuditRepository financeAuditRepository;
    private final PlatformMerchantRepository merchantRepository;
    private final PlatformRepository platformRepository;
    private final LogisticsCompanyRepository logisticsRepository;
    private final StorageCardProductRepository productRepository;
    private final StorageCardAccessPolicy accessPolicy;
    private final StorageCardAmountCalculator calculator;
    private final ObjectMapper objectMapper;

    public StorageCardOptionsVO options() {
        StorageCardOptionsVO result = new StorageCardOptionsVO();
        List<PlatformMerchant> merchants = merchantRepository.selectList(new LambdaQueryWrapper<PlatformMerchant>()
                .eq(PlatformMerchant::getDeleteStatus, false).orderByAsc(PlatformMerchant::getPlatformId).orderByAsc(PlatformMerchant::getName));
        Set<Long> platformIds = merchants.stream().map(PlatformMerchant::getPlatformId).collect(Collectors.toSet());
        Map<Long, Platform> platforms = platformIds.isEmpty() ? Collections.emptyMap() : platformRepository.selectBatchIds(platformIds)
                .stream().collect(Collectors.toMap(Platform::getId, p -> p, (a, b) -> a));
        for (PlatformMerchant merchant : merchants) {
            StorageCardOptionsVO.Shop shop = new StorageCardOptionsVO.Shop();
            shop.setId(String.valueOf(merchant.getId())); shop.setPlatformId(String.valueOf(merchant.getPlatformId())); shop.setName(merchant.getName());
            Platform platform = platforms.get(merchant.getPlatformId());
            shop.setPlatformName(platform == null ? "平台名称未记录" : platform.getName());
            result.getShops().add(shop);
        }
        List<LogisticsCompany> companies = logisticsRepository.selectList(new LambdaQueryWrapper<LogisticsCompany>()
                .eq(LogisticsCompany::getDeleteStatus, false).eq(LogisticsCompany::getStatus, true)
                .orderByAsc(LogisticsCompany::getSort).orderByAsc(LogisticsCompany::getId));
        for (LogisticsCompany company : companies) {
            StorageCardOptionsVO.Carrier carrier = new StorageCardOptionsVO.Carrier();
            carrier.setId(String.valueOf(company.getId())); carrier.setName(company.getName()); carrier.setCode(company.getCode());
            result.getCarriers().add(carrier);
            if (result.getDefaultCarrierId() == null && isYunda(company)) result.setDefaultCarrierId(String.valueOf(company.getId()));
        }
                List<StorageCardProduct> products = productRepository.selectList(new LambdaQueryWrapper<StorageCardProduct>()
                .eq(StorageCardProduct::getDeleteStatus, false).eq(StorageCardProduct::getStatus, true)
                .orderByAsc(StorageCardProduct::getSort).orderByAsc(StorageCardProduct::getId));
        for (StorageCardProduct p : products) {
            StorageCardOptionsVO.ProductOption opt = new StorageCardOptionsVO.ProductOption();
            opt.setId(String.valueOf(p.getId()));
            opt.setProductName(p.getProductName());
            opt.setSpecification(p.getSpecification());
            opt.setSuggestedPrice(p.getSuggestedPrice() == null ? BigDecimal.ZERO : p.getSuggestedPrice());
            result.getProducts().add(opt);
        }
        return result;
    }

    public PageVO<StorageCardOrderVO> page(StorageCardOrderQueryDTO query) {
        long current = positive(query.getCurrent(), 1L);
        long size = Math.min(100L, positive(query.getSize(), 20L));
        boolean admin = SecurityUtils.isAdmin();
        Long userId = SecurityUtils.getCurrentUserId();
        if (!admin && userId == null) throw new IllegalArgumentException("登录已过期，请重新登录");
        LambdaQueryWrapper<StorageCardOrder> wrapper = new LambdaQueryWrapper<StorageCardOrder>()
                .orderByDesc(StorageCardOrder::getBusinessDate).orderByDesc(StorageCardOrder::getId);
        if (!admin || !Boolean.TRUE.equals(query.getIncludeDeleted())) wrapper.eq(StorageCardOrder::getDeleteStatus, false);
        if (query.getCreatorUserId() != null) wrapper.eq(StorageCardOrder::getCreateUser, query.getCreatorUserId());
        if (query.getPlatformMerchantId() != null) wrapper.eq(StorageCardOrder::getPlatformMerchantId, query.getPlatformMerchantId());
        if (query.getStartDate() != null) wrapper.ge(StorageCardOrder::getBusinessDate, query.getStartDate());
        if (query.getEndDate() != null) wrapper.le(StorageCardOrder::getBusinessDate, query.getEndDate());
        if (StringUtils.hasText(query.getFulfillmentMethod())) wrapper.eq(StorageCardOrder::getFulfillmentMethod, query.getFulfillmentMethod().trim());
        if (query.getHasTrackingNo() != null) {
            if (query.getHasTrackingNo()) wrapper.isNotNull(StorageCardOrder::getTrackingNo).ne(StorageCardOrder::getTrackingNo, "");
            else wrapper.and(w -> w.isNull(StorageCardOrder::getTrackingNo).or().eq(StorageCardOrder::getTrackingNo, ""));
        }
        if (admin && StringUtils.hasText(query.getAccountingStatus())) wrapper.eq(StorageCardOrder::getAccountingStatus, query.getAccountingStatus().trim());
        if (StringUtils.hasText(query.getKeyword())) {
            String keyword = query.getKeyword().trim();
            wrapper.and(w -> w.like(StorageCardOrder::getOrderNo, keyword).or().like(StorageCardOrder::getExternalOrderNo, keyword)
                    .or().like(StorageCardOrder::getCustomerName, keyword).or().like(StorageCardOrder::getCustomerMobile, keyword)
                    .or().like(StorageCardOrder::getPlatformMerchantName, keyword));
        }
        Page<StorageCardOrder> page = orderRepository.selectPage(new Page<>(current, size), wrapper);
        if (page.getRecords().isEmpty()) return PageVO.of(Collections.emptyList(), page.getTotal(), current, size);
        List<Long> ids = page.getRecords().stream().map(StorageCardOrder::getId).collect(Collectors.toList());
        Map<Long, List<StorageCardOrderItem>> items = itemRepository.selectList(new LambdaQueryWrapper<StorageCardOrderItem>()
                .in(StorageCardOrderItem::getOrderId, ids).eq(StorageCardOrderItem::getDeleteStatus, false).orderByAsc(StorageCardOrderItem::getLineNo))
                .stream().collect(Collectors.groupingBy(StorageCardOrderItem::getOrderId));
        Map<Long, List<StorageCardAfterSale>> afterSales = afterSaleRepository.selectList(new LambdaQueryWrapper<StorageCardAfterSale>()
                .in(StorageCardAfterSale::getOrderId, ids).eq(StorageCardAfterSale::getDeleteStatus, false).orderByAsc(StorageCardAfterSale::getId))
                .stream().collect(Collectors.groupingBy(StorageCardAfterSale::getOrderId));
        for (StorageCardOrder o : page.getRecords()) {
            if ("PENDING".equals(o.getAccountingStatus()) && o.getGoodsCostAmount() == null && !Boolean.TRUE.equals(o.getDeleteStatus())) {
                List<StorageCardOrderItem> oItems = items.get(o.getId());
                if (oItems != null) {
                    boolean anySnapshot = false;
                    for (StorageCardOrderItem item : oItems) {
                        if (item.getUnitCost() == null && StringUtils.hasText(item.getProductName())) {
                            LambdaQueryWrapper<StorageCardProduct> qw = new LambdaQueryWrapper<StorageCardProduct>()
                                    .eq(StorageCardProduct::getDeleteStatus, false)
                                    .eq(StorageCardProduct::getStatus, true)
                                    .eq(StorageCardProduct::getProductName, item.getProductName().trim());
                            if (StringUtils.hasText(item.getSpecification())) {
                                qw.eq(StorageCardProduct::getSpecification, item.getSpecification().trim());
                            }
                            List<StorageCardProduct> list = productRepository.selectList(qw);
                            if (!list.isEmpty() && list.get(0).getDefaultCost() != null) {
                                item.setUnitCost(list.get(0).getDefaultCost().setScale(3, RoundingMode.HALF_UP));
                                item.setCostAmount(item.getUnitCost().multiply(BigDecimal.valueOf(item.getQuantity())).setScale(3, RoundingMode.HALF_UP));
                                item.setCostNote("商品库成本快照");
                                itemRepository.updateById(item);
                                anySnapshot = true;
                            }
                        }
                    }
                    if (anySnapshot) {
                        autoRecalculateAndConfirm(o, oItems, afterSales.get(o.getId()));
                        orderRepository.updateById(o);
                    }
                }
            }
        }
        List<StorageCardOrderVO> records = page.getRecords().stream()
                .map(o -> toOrderVO(o, items.getOrDefault(o.getId(), Collections.emptyList()), afterSales.getOrDefault(o.getId(), Collections.emptyList())))
                .collect(Collectors.toList());
        return PageVO.of(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    public StorageCardOrderVO detail(Long id) {
        StorageCardOrder order = SecurityUtils.isAdmin()
                ? orderRepository.findIncludingDeletedById(id) : orderRepository.selectById(id);
        accessPolicy.assertAccess(order);
        return toOrderVO(order, itemRepository.findActiveByOrderId(id), afterSaleRepository.findActiveByOrderId(id));
    }

    @Transactional
    public StorageCardOrderVO create(StorageCardOrderSaveDTO dto) {
        validate(dto, true);
        Long userId = SecurityUtils.getCurrentUserId();
        if (userId == null) throw new IllegalArgumentException("登录已过期，请重新登录");
        if (orderRepository.lockCreateActor(userId) == null) throw new IllegalArgumentException("当前员工账号不可用，请重新登录");
        if (!StringUtils.hasText(dto.getRequestKey())) throw new IllegalArgumentException("缺少本次表单提交标识，请重新打开新增表单");
        BigDecimal sales = sumSales(dto.getItems());
        if (sales.compareTo(BigDecimal.ZERO) <= 0) throw new IllegalArgumentException("商品销售金额合计必须大于0");
        String payloadHash = payloadHash(dto);
        StorageCardOrder existing = orderRepository.findByRequestKey(userId, dto.getRequestKey().trim());
        if (existing != null) {
            if (!payloadHash.equals(existing.getRequestPayloadHash())) throw new IllegalArgumentException("本次提交标识已使用，请刷新表单后重试");
            if (Boolean.TRUE.equals(existing.getDeleteStatus())) throw new IllegalArgumentException("该表单对应的订单已删除，请重新新增");
            accessPolicy.assertAccess(existing);
            return toOrderVO(existing, itemRepository.findActiveByOrderId(existing.getId()), afterSaleRepository.findActiveByOrderId(existing.getId()));
        }
        PlatformMerchant merchant = activeMerchantForUpdate(dto.getPlatformMerchantId());
        if (StringUtils.hasText(dto.getExternalOrderNo())) {
            StorageCardOrder duplicate = orderRepository.findByExternalOrderNo(merchant.getId(), dto.getExternalOrderNo().trim());
            if (duplicate != null) throw new IllegalArgumentException("该店铺下已登记此订单号，请联系管理员核对");
        }
        Platform platform = platformRepository.selectById(merchant.getPlatformId());
        if (platform == null || Boolean.TRUE.equals(platform.getDeleteStatus())) throw new IllegalArgumentException("所属运营平台不存在，请联系管理员核对");
        LogisticsCompany carrier = resolveCarrier(dto.getFulfillmentMethod(), dto.getLogisticsCompanyId());
        StorageCardOrder order = new StorageCardOrder();
        long id = IdWorker.getId(); order.setId(id); order.setOrderNo("SC" + id);
        order.setExternalOrderNo(trimToNull(dto.getExternalOrderNo())); order.setBusinessDate(dto.getBusinessDate());
        order.setPlatformId(platform.getId()); order.setPlatformName(platform.getName());
        order.setPlatformMerchantId(merchant.getId()); order.setPlatformMerchantName(merchant.getName());
        order.setPlatformFeeRate(merchant.getFeeRate()); order.setCreatorNameSnapshot(StorageCardAccessPolicy.currentOperatorName());
        order.setCustomerName(trimToNull(dto.getCustomerName())); order.setCustomerMobile(trimToNull(dto.getCustomerMobile()));
        order.setCustomerAddress(trimToNull(dto.getCustomerAddress())); order.setRemark(trimToNull(dto.getRemark()));
        order.setFulfillmentMethod(dto.getFulfillmentMethod()); order.setLogisticsCompanyId(carrier == null ? null : carrier.getId());
        order.setLogisticsCompanyName(carrier == null ? null : carrier.getName()); order.setLogisticsCompanyCode(carrier == null ? null : carrier.getCode());
        order.setTrackingNo("EXPRESS".equals(dto.getFulfillmentMethod()) ? trimToNull(dto.getTrackingNo()) : null);
        order.setShippingCost(shippingCost(dto)); order.setSalesAmount(sales);
        order.setAccountingStatus("PENDING"); order.setFinancialBasisVersion(1L); order.setVersion(1L);
        order.setRequestKey(dto.getRequestKey().trim()); order.setRequestPayloadHash(payloadHash); order.setCreateUser(userId);
        order.setDeleteStatus(false); order.setRefundAmount(zero()); order.setPlatformFeeRefundAmount(zero());
        order.setReturnedGoodsCostAmount(zero()); order.setAfterSaleCostAmount(zero());
        if (orderRepository.insert(order) != 1) throw new IllegalStateException("存储卡订单保存失败，请重试");
        saveNewItems(order, dto.getItems());
        List<StorageCardOrderItem> savedItems = itemRepository.findActiveByOrderId(id);
        autoRecalculateAndConfirm(order, savedItems, Collections.emptyList());
        orderRepository.updateById(order);
        return toOrderVO(order, savedItems, Collections.emptyList());
    }

    @Transactional
    public StorageCardOrderVO update(Long id, StorageCardOrderSaveDTO dto) {
        validate(dto, false);
        if (dto.getVersion() == null) throw new IllegalArgumentException("订单版本缺失，请刷新后重试");
        StorageCardOrder order = orderRepository.findActiveByIdForUpdate(id);
        accessPolicy.assertAccess(order);
        if (!dto.getVersion().equals(order.getVersion())) throw new IllegalArgumentException("订单已被更新，请刷新后重试");
        List<StorageCardOrderItem> currentItems = itemRepository.findActiveByOrderIdForUpdate(id);
        List<StorageCardAfterSale> afterSales = afterSaleRepository.findActiveByOrderIdForUpdate(id);
        if (hasActiveInsuredReturn(afterSales)) throw new IllegalArgumentException("已登记整单退货，请先由管理员撤销退货登记再编辑订单");
        BigDecimal sales = sumSales(dto.getItems());
        if (sales.compareTo(BigDecimal.ZERO) <= 0) throw new IllegalArgumentException("商品销售金额合计必须大于0");
        PlatformMerchant merchant = activeMerchantForUpdate(dto.getPlatformMerchantId());
        if (StringUtils.hasText(dto.getExternalOrderNo())) {
            StorageCardOrder duplicate = orderRepository.findByExternalOrderNo(merchant.getId(), dto.getExternalOrderNo().trim());
            if (duplicate != null && !duplicate.getId().equals(id)) throw new IllegalArgumentException("该店铺下已登记此订单号，请联系管理员核对");
        }
        Platform platform = platformRepository.selectById(merchant.getPlatformId());
        if (platform == null || Boolean.TRUE.equals(platform.getDeleteStatus())) throw new IllegalArgumentException("所属运营平台不存在，请联系管理员核对");
        LogisticsCompany carrier = resolveCarrier(dto.getFulfillmentMethod(), dto.getLogisticsCompanyId());
        boolean itemChanged = itemsChanged(currentItems, dto.getItems());
        if (itemChanged && afterSales.stream().anyMatch(a -> "CONFIRMED".equals(a.getVerificationStatus())))
            throw new IllegalArgumentException("订单已有确认售后，商品明细需由管理员先核对");
        boolean merchantChanged = !Objects.equals(order.getPlatformMerchantId(), merchant.getId());
        boolean financialChanged = itemChanged || !eq(order.getSalesAmount(), sales)
                || !eq(order.getShippingCost(), shippingCost(dto))
                || merchantChanged
                || !Objects.equals(order.getBusinessDate(), dto.getBusinessDate());
        saveItems(order, currentItems, dto.getItems());
        order.setExternalOrderNo(trimToNull(dto.getExternalOrderNo())); order.setBusinessDate(dto.getBusinessDate());
        if (merchantChanged) {
            order.setPlatformId(platform.getId()); order.setPlatformName(platform.getName());
            order.setPlatformMerchantId(merchant.getId()); order.setPlatformMerchantName(merchant.getName());
            order.setPlatformFeeRate(merchant.getFeeRate());
        }
        order.setCustomerName(trimToNull(dto.getCustomerName())); order.setCustomerMobile(trimToNull(dto.getCustomerMobile()));
        order.setCustomerAddress(trimToNull(dto.getCustomerAddress())); order.setRemark(trimToNull(dto.getRemark()));
        boolean carrierChanged = !Objects.equals(order.getLogisticsCompanyId(), carrier == null ? null : carrier.getId());
        order.setFulfillmentMethod(dto.getFulfillmentMethod()); order.setLogisticsCompanyId(carrier == null ? null : carrier.getId());
        if (carrierChanged) {
            order.setLogisticsCompanyName(carrier == null ? null : carrier.getName());
            order.setLogisticsCompanyCode(carrier == null ? null : carrier.getCode());
        }
        order.setTrackingNo("EXPRESS".equals(dto.getFulfillmentMethod()) ? trimToNull(dto.getTrackingNo()) : null);
        order.setShippingCost(shippingCost(dto)); order.setSalesAmount(sales); order.setVersion(order.getVersion() + 1);
        if (financialChanged) markBasisChanged(order);
        List<StorageCardOrderItem> updatedItems = itemRepository.findActiveByOrderId(id);
        autoRecalculateAndConfirm(order, updatedItems, afterSales);
        if (orderRepository.updateById(order) != 1) throw new IllegalArgumentException("订单已被更新，请刷新后重试");
        return toOrderVO(order, updatedItems, afterSaleRepository.findActiveByOrderId(id));
    }

    @Transactional
    public StorageCardAfterSaleVO createAfterSale(Long orderId, StorageCardAfterSaleSaveDTO dto) {
        StorageCardOrder order = orderRepository.findActiveByIdForUpdate(orderId);
        accessPolicy.assertAccess(order);
        List<StorageCardOrderItem> items = itemRepository.findActiveByOrderIdForUpdate(orderId);
        List<StorageCardAfterSale> existingCases = afterSaleRepository.findActiveByOrderIdForUpdate(orderId);
        if (hasActiveInsuredReturn(existingCases)) throw new IllegalArgumentException("整单退货已登记，其他售后事项请先由管理员撤销退货登记");
        if (dto.getItemId() != null && items.stream().noneMatch(i -> dto.getItemId().equals(i.getId())))
            throw new IllegalArgumentException("商品明细不属于当前订单");
        validateIssueType(dto.getIssueType());
        StorageCardAfterSale sale = new StorageCardAfterSale(); sale.setOrderId(orderId); sale.setItemId(dto.getItemId());
        sale.setIssueType(dto.getIssueType()); sale.setIssueDescription(trimToNull(dto.getIssueDescription()));
        sale.setReturnTrackingNo(trimToNull(dto.getReturnTrackingNo())); sale.setVerificationStatus("PENDING"); sale.setVersion(1L); sale.setDeleteStatus(false);
        afterSaleRepository.insert(sale);
        order.setVersion(order.getVersion() + 1); markBasisChanged(order); orderRepository.updateById(order);
        return toAfterSaleVO(sale);
    }

    @Transactional
    public StorageCardAfterSaleVO updateAfterSale(Long orderId, Long caseId, StorageCardAfterSaleSaveDTO dto) {
        StorageCardOrder order = orderRepository.findActiveByIdForUpdate(orderId); accessPolicy.assertAccess(order);
        itemRepository.findActiveByOrderIdForUpdate(orderId);
        List<StorageCardAfterSale> cases = afterSaleRepository.findActiveByOrderIdForUpdate(orderId);
        if (hasActiveInsuredReturn(cases)) throw new IllegalArgumentException("整单退货已登记，其他售后事项请先由管理员撤销退货登记");
        StorageCardAfterSale sale = cases.stream().filter(a -> caseId.equals(a.getId())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("售后记录不存在或无权查看"));
        if (!"PENDING".equals(sale.getVerificationStatus())) throw new IllegalArgumentException("已核验售后不能由运营修改");
        if (dto.getVersion() == null || !dto.getVersion().equals(sale.getVersion())) throw new IllegalArgumentException("售后记录已更新，请刷新后重试");
        validateIssueType(dto.getIssueType());
        if (dto.getItemId() != null && itemRepository.findActiveByOrderId(orderId).stream().noneMatch(i -> dto.getItemId().equals(i.getId())))
            throw new IllegalArgumentException("商品明细不属于当前订单");
        sale.setItemId(dto.getItemId()); sale.setIssueType(dto.getIssueType()); sale.setIssueDescription(trimToNull(dto.getIssueDescription()));
        sale.setReturnTrackingNo(trimToNull(dto.getReturnTrackingNo())); sale.setVersion(sale.getVersion() + 1);
        afterSaleRepository.updateById(sale); order.setVersion(order.getVersion() + 1); markBasisChanged(order); orderRepository.updateById(order);
        return toAfterSaleVO(sale);
    }

    @Transactional
    public StorageCardAfterSaleVO registerInsuredReturn(Long orderId, StorageCardInsuredReturnDTO dto) {
        StorageCardOrder order = orderRepository.findActiveByIdForUpdate(orderId);
        accessPolicy.assertAccess(order);
        List<StorageCardOrderItem> items = itemRepository.findActiveByOrderIdForUpdate(orderId);
        List<StorageCardAfterSale> cases = afterSaleRepository.findActiveByOrderIdForUpdate(orderId);
        String trackingNo = trimToNull(dto.getReturnTrackingNo());
        if (!StringUtils.hasText(trackingNo)) throw new IllegalArgumentException("请填写退货运单号");

        StorageCardAfterSale insuredReturn = cases.stream()
                .filter(item -> "INSURED_RETURN".equals(item.getIssueType())
                        && !"VOIDED".equals(item.getVerificationStatus()))
                .findFirst().orElse(null);
        // Retries of the exact same request are idempotent, even if the first response was lost.
        if (insuredReturn != null && trackingNo.equals(insuredReturn.getReturnTrackingNo())) return toAfterSaleVO(insuredReturn);
        if (dto.getOrderVersion() == null || !dto.getOrderVersion().equals(order.getVersion()))
            throw new IllegalArgumentException("订单已被更新，请刷新后重试");

        if (insuredReturn != null) {
            insuredReturn.setReturnTrackingNo(trackingNo);
            insuredReturn.setVersion(insuredReturn.getVersion() + 1);
            if (afterSaleRepository.updateById(insuredReturn) != 1) throw new IllegalArgumentException("退货单号已被更新，请刷新后重试");
            order.setVersion(order.getVersion() + 1);
            if (orderRepository.updateById(order) != 1) throw new IllegalArgumentException("订单已被更新，请刷新后重试");
            return toAfterSaleVO(insuredReturn);
        }

        String before = returnFinanceSnapshot(order, items, cases);
        StorageCardAfterSale sale = new StorageCardAfterSale();
        sale.setOrderId(orderId);
        sale.setIssueType("INSURED_RETURN");
        sale.setIssueDescription("退货险包邮整单退货；仅计原寄出运费，退回运费由保险承担");
        sale.setReturnTrackingNo(trackingNo);
        sale.setRefundAmount(order.getSalesAmount());
        sale.setPlatformFeeRefundAmount(order.getPlatformFeeAmount() == null ? zero() : order.getPlatformFeeAmount());
        BigDecimal returnedCost = items.stream().filter(item -> item.getUnitCost() != null && item.getQuantity() != null)
                .map(item -> item.getUnitCost().multiply(BigDecimal.valueOf(item.getQuantity())).setScale(3, RoundingMode.HALF_UP))
                .reduce(zero(), BigDecimal::add);
        sale.setReturnedGoodsCostAmount(returnedCost);
        sale.setExtraCostAmount(zero());
        sale.setVerificationStatus("CONFIRMED");
        sale.setVerificationNote("整单退货：商品销售、商品成本与平台手续费抵消，退回运费由退货险承担");
        sale.setVerifiedBy(SecurityUtils.getCurrentUserId());
        sale.setVerifiedAt(LocalDateTime.now());
        sale.setVersion(1L);
        sale.setDeleteStatus(false);
        if (afterSaleRepository.insert(sale) != 1) throw new IllegalStateException("退货登记保存失败");

        order.setVersion(order.getVersion() + 1);
        markBasisChanged(order);
        List<StorageCardAfterSale> refreshedCases = afterSaleRepository.findActiveByOrderIdForUpdate(orderId);
        autoRecalculateAndConfirm(order, items, refreshedCases);
        if (orderRepository.updateById(order) != 1) throw new IllegalArgumentException("订单已被更新，请刷新后重试");
        writeInsuredReturnAudit(order, before, returnFinanceSnapshot(order, items, refreshedCases));
        return toAfterSaleVO(sale);
    }

    @Transactional
    public void delete(Long id) {
        StorageCardOrder order = orderRepository.findActiveByIdForUpdate(id);
        if (order == null) throw new IllegalArgumentException("订单不存在或无权查看");
        if (!SecurityUtils.isAdmin()) throw new IllegalArgumentException("仅管理员可删除存储卡订单");
        if (orderRepository.logicDeleteById(id, SecurityUtils.getCurrentUserId()) != 1) {
            throw new IllegalArgumentException("订单状态已变化，请刷新后重试");
        }
    }

    @Transactional
    public void restore(Long id) {
        if (!SecurityUtils.isAdmin()) throw new IllegalArgumentException("仅管理员可恢复存储卡订单");
        StorageCardOrder order = orderRepository.findIncludingDeletedByIdForUpdate(id);
        if (order == null || !Boolean.TRUE.equals(order.getDeleteStatus())) throw new IllegalArgumentException("已删除订单不存在");
        if (StringUtils.hasText(order.getExternalOrderNo())) {
            StorageCardOrder duplicate = orderRepository.findByExternalOrderNo(order.getPlatformMerchantId(), order.getExternalOrderNo());
            if (duplicate != null && !duplicate.getId().equals(id) && !Boolean.TRUE.equals(duplicate.getDeleteStatus()))
                throw new IllegalArgumentException("同店铺下已有相同外部订单号，无法恢复");
        }
        if (orderRepository.restoreById(id, SecurityUtils.getCurrentUserId()) != 1)
            throw new IllegalArgumentException("订单状态已变化，请刷新后重试");
    }

    private void validate(StorageCardOrderSaveDTO dto, boolean create) {
        if (dto == null) throw new IllegalArgumentException("订单内容不能为空");
        if (!dto.getUnsupportedFields().isEmpty()) throw new IllegalArgumentException("请求包含不支持的字段，请刷新页面后重试");
        if (!StringUtils.hasText(dto.getFulfillmentMethod()) || !Arrays.asList("EXPRESS", "SELF_PICKUP").contains(dto.getFulfillmentMethod()))
            throw new IllegalArgumentException("履约方式仅支持邮寄或自提");
        if (dto.getItems() == null || dto.getItems().isEmpty() || dto.getItems().size() > 50) throw new IllegalArgumentException("商品明细需为1至50行");
        Set<Long> itemIds = new HashSet<>();
        for (StorageCardItemInputDTO item : dto.getItems()) {
            if (!item.getUnsupportedFields().isEmpty()) throw new IllegalArgumentException("商品明细包含不支持的字段");
            if (create && item.getId() != null) throw new IllegalArgumentException("新增订单不能指定已有商品明细编号");
            if (!create && item.getId() != null && !itemIds.add(item.getId())) throw new IllegalArgumentException("商品明细编号重复");
            if (!StringUtils.hasText(item.getProductName())) throw new IllegalArgumentException("商品名称不能为空");
            if (item.getQuantity() == null || item.getQuantity() < 1) throw new IllegalArgumentException("商品数量必须大于0");
            if (item.getSalesAmount() == null || item.getSalesAmount().compareTo(BigDecimal.ZERO) < 0) throw new IllegalArgumentException("商品销售金额不能为负数");
        }
        if (dto.getBusinessDate() == null) throw new IllegalArgumentException("销售日期不能为空");
        if (dto.getShippingCost() != null && dto.getShippingCost().compareTo(BigDecimal.ZERO) < 0) throw new IllegalArgumentException("运费不能为负数");
        if (create && dto.getVersion() != null) throw new IllegalArgumentException("新增订单版本字段无效");
    }

    private PlatformMerchant activeMerchantForUpdate(Long id) {
        PlatformMerchant merchant = id == null ? null : orderRepository.findActiveMerchantForUpdate(id);
        if (merchant == null || Boolean.TRUE.equals(merchant.getDeleteStatus())) throw new IllegalArgumentException("请选择有效的运营店铺");
        return merchant;
    }

    private LogisticsCompany resolveCarrier(String method, Long id) {
        if (!"EXPRESS".equals(method)) return null;
        if (id == null) {
            StorageCardOptionsVO options = options();
            String defaultCarrierId = options.getDefaultCarrierId();
            if (!StringUtils.hasText(defaultCarrierId)) throw new IllegalArgumentException("未找到有效的韵达物流档案，请联系管理员配置");
            try { id = Long.valueOf(defaultCarrierId); }
            catch (NumberFormatException e) { throw new IllegalStateException("默认韵达物流档案编号无效，请联系管理员配置"); }
        }
        LogisticsCompany company = logisticsRepository.selectById(id);
        if (company == null || !Boolean.TRUE.equals(company.getStatus()) || Boolean.TRUE.equals(company.getDeleteStatus()))
            throw new IllegalArgumentException("所选物流公司未启用，请重新选择");
        return company;
    }

    private BigDecimal shippingCost(StorageCardOrderSaveDTO dto) {
        if ("SELF_PICKUP".equals(dto.getFulfillmentMethod())) return zero();
        return scale(dto.getShippingCost() == null ? EXPRESS_DEFAULT : dto.getShippingCost());
    }

    private void snapshotProductCost(StorageCardOrderItem item, StorageCardItemInputDTO input) {
        if (item.getUnitCost() != null) {
            item.setCostAmount(item.getUnitCost().multiply(BigDecimal.valueOf(item.getQuantity())).setScale(3, RoundingMode.HALF_UP));
            return;
        }
        StorageCardProduct product = null;
        if (input != null && input.getProductId() != null) {
            product = productRepository.selectById(input.getProductId());
        }
        if (product == null && StringUtils.hasText(item.getProductName())) {
            LambdaQueryWrapper<StorageCardProduct> qw = new LambdaQueryWrapper<StorageCardProduct>()
                    .eq(StorageCardProduct::getDeleteStatus, false)
                    .eq(StorageCardProduct::getStatus, true)
                    .eq(StorageCardProduct::getProductName, item.getProductName().trim());
            if (StringUtils.hasText(item.getSpecification())) {
                qw.eq(StorageCardProduct::getSpecification, item.getSpecification().trim());
            }
            List<StorageCardProduct> list = productRepository.selectList(qw);
            if (!list.isEmpty()) product = list.get(0);
        }
        if (product != null && product.getDefaultCost() != null) {
            item.setUnitCost(product.getDefaultCost().setScale(3, RoundingMode.HALF_UP));
            item.setCostAmount(item.getUnitCost().multiply(BigDecimal.valueOf(item.getQuantity())).setScale(3, RoundingMode.HALF_UP));
            item.setCostNote("商品库成本快照");
        }
    }

    private void autoRecalculateAndConfirm(StorageCardOrder order, List<StorageCardOrderItem> items, List<StorageCardAfterSale> afterSales) {
        StorageCardAmounts amounts = calculator.calculate(order, items, afterSales == null ? Collections.emptyList() : afterSales);
        order.setGoodsCostAmount(amounts.getGoodsCostAmount());
        order.setPlatformFeeAmount(amounts.getPlatformFeeAmount());
        order.setRefundAmount(amounts.getRefundAmount());
        order.setPlatformFeeRefundAmount(amounts.getPlatformFeeRefundAmount());
        order.setReturnedGoodsCostAmount(amounts.getReturnedGoodsCostAmount());
        order.setAfterSaleCostAmount(amounts.getAfterSaleCostAmount());
        if (amounts.isComplete()) {
            order.setProfitAmount(amounts.getProfitAmount());
            order.setAccountingStatus("CONFIRMED");
            order.setConfirmedBasisVersion(order.getFinancialBasisVersion());
            order.setAccountedAt(java.time.LocalDateTime.now());
            order.setAccountedBy(SecurityUtils.getCurrentUserId());
        }
    }

    private void saveNewItems(StorageCardOrder order, List<StorageCardItemInputDTO> inputs) {
        int line = 1;
        for (StorageCardItemInputDTO input : inputs) {
            StorageCardOrderItem item = new StorageCardOrderItem();
            item.setOrderId(order.getId());
            item.setLineNo(line++);
            applyItem(item, input);
            snapshotProductCost(item, input);
            item.setDeleteStatus(false);
            itemRepository.insert(item);
        }
    }

    private void saveItems(StorageCardOrder order, List<StorageCardOrderItem> current, List<StorageCardItemInputDTO> inputs) {
        Map<Long, StorageCardOrderItem> byId = current.stream().collect(Collectors.toMap(StorageCardOrderItem::getId, i -> i));
        Set<Long> kept = new HashSet<>(); int line = 1;
        for (StorageCardItemInputDTO input : inputs) {
            StorageCardOrderItem item;
            if (input.getId() == null) { item = new StorageCardOrderItem(); item.setOrderId(order.getId()); }
            else {
                item = byId.get(input.getId()); if (item == null) throw new IllegalArgumentException("商品明细不属于当前订单");
                kept.add(item.getId());
            }
            boolean productChanged = !Objects.equals(item.getProductName(), input.getProductName()) || !Objects.equals(item.getSpecification(), input.getSpecification());
            item.setLineNo(line++); applyItem(item, input);
            if (productChanged) { item.setUnitCost(null); item.setCostAmount(null); item.setCostNote(null); }
            snapshotProductCost(item, input);
            item.setDeleteStatus(false);
            if (item.getId() == null) itemRepository.insert(item); else itemRepository.updateById(item);
        }
        for (StorageCardOrderItem old : current) if (!kept.contains(old.getId())) { old.setDeleteStatus(true); itemRepository.updateById(old); }
    }

    private void applyItem(StorageCardOrderItem item, StorageCardItemInputDTO input) {
        item.setProductName(input.getProductName().trim()); item.setSpecification(trimToNull(input.getSpecification()));
        item.setQuantity(input.getQuantity()); item.setSalesAmount(scale(input.getSalesAmount()));
    }

    private boolean itemsChanged(List<StorageCardOrderItem> current, List<StorageCardItemInputDTO> inputs) {
        if (current.size() != inputs.size()) return true;
        Map<Long, StorageCardOrderItem> map = current.stream().collect(Collectors.toMap(StorageCardOrderItem::getId, i -> i));
        for (StorageCardItemInputDTO input : inputs) {
            if (input.getId() == null) return true;
            StorageCardOrderItem old = map.get(input.getId());
            if (old == null || !Objects.equals(old.getProductName(), trimToNull(input.getProductName()))
                    || !Objects.equals(old.getSpecification(), trimToNull(input.getSpecification()))
                    || !Objects.equals(old.getQuantity(), input.getQuantity()) || !eq(old.getSalesAmount(), input.getSalesAmount())) return true;
        }
        return false;
    }

    private BigDecimal sumSales(List<StorageCardItemInputDTO> items) {
        return items.stream().map(i -> scale(i.getSalesAmount())).reduce(zero(), BigDecimal::add).setScale(3, RoundingMode.HALF_UP);
    }

    private String payloadHash(StorageCardOrderSaveDTO dto) {
        try {
            String payload = objectMapper.writeValueAsString(dto);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(); for (byte b : digest) hex.append(String.format("%02x", b)); return hex.toString();
        } catch (Exception e) { throw new IllegalArgumentException("订单内容无法校验，请刷新后重试"); }
    }

    private void markBasisChanged(StorageCardOrder order) {
        order.setFinancialBasisVersion((order.getFinancialBasisVersion() == null ? 0L : order.getFinancialBasisVersion()) + 1);
        if ("CONFIRMED".equals(order.getAccountingStatus()) || "REVIEW_REQUIRED".equals(order.getAccountingStatus())) order.setAccountingStatus("REVIEW_REQUIRED");
    }

    private StorageCardOrderVO toOrderVO(StorageCardOrder order, List<StorageCardOrderItem> items, List<StorageCardAfterSale> cases) {
        StorageCardOrderVO vo = new StorageCardOrderVO();
        vo.setId(String.valueOf(order.getId())); vo.setOrderNo(order.getOrderNo()); vo.setExternalOrderNo(order.getExternalOrderNo()); vo.setBusinessDate(order.getBusinessDate());
        vo.setPlatformId(String.valueOf(order.getPlatformId())); vo.setPlatformName(order.getPlatformName()); vo.setPlatformMerchantId(String.valueOf(order.getPlatformMerchantId())); vo.setPlatformMerchantName(order.getPlatformMerchantName());
        vo.setCreatorUserId(order.getCreateUser() == null ? null : String.valueOf(order.getCreateUser())); vo.setCreatorName(order.getCreatorNameSnapshot()); vo.setCustomerName(order.getCustomerName());
        vo.setCustomerMobile(order.getCustomerMobile()); vo.setCustomerAddress(order.getCustomerAddress()); vo.setRemark(order.getRemark());
        vo.setSalesAmount(order.getSalesAmount()); vo.setFulfillmentMethod(order.getFulfillmentMethod()); vo.setLogisticsCompanyId(order.getLogisticsCompanyId() == null ? null : String.valueOf(order.getLogisticsCompanyId()));
        vo.setLogisticsCompanyName(order.getLogisticsCompanyName()); vo.setLogisticsCompanyCode(order.getLogisticsCompanyCode()); vo.setTrackingNo(order.getTrackingNo());
        vo.setShippingCost(order.getShippingCost()); vo.setAccountingStatus(order.getAccountingStatus()); vo.setVersion(order.getVersion()); vo.setDeleteStatus(order.getDeleteStatus());
        vo.setItems(items.stream().map(this::toItemVO).collect(Collectors.toList()));
        vo.setAfterSales(cases.stream().map(this::toAfterSaleVO).collect(Collectors.toList()));
        return vo;
    }

    private StorageCardItemVO toItemVO(StorageCardOrderItem item) {
        StorageCardItemVO vo = new StorageCardItemVO(); vo.setId(item.getId() == null ? null : String.valueOf(item.getId())); vo.setLineNo(item.getLineNo());
        vo.setProductName(item.getProductName()); vo.setSpecification(item.getSpecification()); vo.setQuantity(item.getQuantity()); vo.setSalesAmount(item.getSalesAmount()); return vo;
    }

    private StorageCardAfterSaleVO toAfterSaleVO(StorageCardAfterSale item) {
        StorageCardAfterSaleVO vo = new StorageCardAfterSaleVO(); vo.setId(item.getId() == null ? null : String.valueOf(item.getId())); vo.setItemId(item.getItemId() == null ? null : String.valueOf(item.getItemId()));
        vo.setIssueType(item.getIssueType()); vo.setIssueDescription(item.getIssueDescription()); vo.setReturnTrackingNo(item.getReturnTrackingNo());
        vo.setVerificationStatus(item.getVerificationStatus()); vo.setVersion(item.getVersion()); vo.setCreateTime(item.getCreateTime()); return vo;
    }

    private boolean hasActiveInsuredReturn(List<StorageCardAfterSale> cases) {
        return cases.stream().anyMatch(item -> "INSURED_RETURN".equals(item.getIssueType())
                && !"VOIDED".equals(item.getVerificationStatus()));
    }

    private String returnFinanceSnapshot(StorageCardOrder order, List<StorageCardOrderItem> items,
                                         List<StorageCardAfterSale> cases) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("accountingStatus", order.getAccountingStatus());
        snapshot.put("financialBasisVersion", order.getFinancialBasisVersion());
        snapshot.put("salesAmount", order.getSalesAmount());
        snapshot.put("shippingCost", order.getShippingCost());
        snapshot.put("goodsCostAmount", order.getGoodsCostAmount());
        snapshot.put("platformFeeRate", order.getPlatformFeeRate());
        snapshot.put("platformFeeAmount", order.getPlatformFeeAmount());
        snapshot.put("refundAmount", order.getRefundAmount());
        snapshot.put("returnedGoodsCostAmount", order.getReturnedGoodsCostAmount());
        snapshot.put("platformFeeRefundAmount", order.getPlatformFeeRefundAmount());
        snapshot.put("afterSaleCostAmount", order.getAfterSaleCostAmount());
        snapshot.put("profitAmount", order.getProfitAmount());
        snapshot.put("items", items.stream().map(item -> {
            Map<String, Object> cost = new LinkedHashMap<>();
            cost.put("itemId", item.getId()); cost.put("quantity", item.getQuantity());
            cost.put("unitCost", item.getUnitCost()); cost.put("costAmount", item.getCostAmount());
            return cost;
        }).collect(Collectors.toList()));
        snapshot.put("afterSales", cases.stream().map(item -> {
            Map<String, Object> sale = new LinkedHashMap<>();
            sale.put("id", item.getId()); sale.put("issueType", item.getIssueType());
            sale.put("verificationStatus", item.getVerificationStatus()); sale.put("refundAmount", item.getRefundAmount());
            sale.put("platformFeeRefundAmount", item.getPlatformFeeRefundAmount());
            sale.put("returnedGoodsCostAmount", item.getReturnedGoodsCostAmount());
            sale.put("extraCostAmount", item.getExtraCostAmount()); return sale;
        }).collect(Collectors.toList()));
        try { return objectMapper.writeValueAsString(snapshot); }
        catch (Exception e) { throw new IllegalStateException("退货核算快照保存失败"); }
    }

    private void writeInsuredReturnAudit(StorageCardOrder order, String before, String after) {
        StorageCardFinanceAudit audit = new StorageCardFinanceAudit();
        audit.setId(IdWorker.getId()); audit.setOrderId(order.getId()); audit.setAction("登记退货险整单退货");
        audit.setBeforeSnapshot(before); audit.setAfterSnapshot(after);
        audit.setReason("整单退货；退回运费由保险承担，仅计原寄出运费");
        audit.setOperatorId(SecurityUtils.getCurrentUserId());
        audit.setOperatorNameSnapshot(StorageCardAccessPolicy.currentOperatorName());
        audit.setCreatedAt(LocalDateTime.now());
        if (financeAuditRepository.insert(audit) != 1) throw new IllegalStateException("退货核算留痕保存失败");
    }

    private boolean isYunda(LogisticsCompany c) {
        String code = c.getCode() == null ? "" : c.getCode().toUpperCase(Locale.ROOT);
        String name = c.getName() == null ? "" : c.getName();
        return "YUNDA".equals(code) || "YD".equals(code) || name.contains("韵达");
    }
    private void validateIssueType(String value) { if (!Arrays.asList("RETURN", "REFUND", "RECALL", "OTHER").contains(value)) throw new IllegalArgumentException("售后类型无效"); }
    private static long positive(Long value, long fallback) { return value == null || value < 1 ? fallback : value; }
    private static BigDecimal scale(BigDecimal v) { return v == null ? zero() : v.setScale(3, RoundingMode.HALF_UP); }
    private static BigDecimal zero() { return BigDecimal.ZERO.setScale(3, RoundingMode.HALF_UP); }
    private static String trimToNull(String value) { return StringUtils.hasText(value) ? value.trim() : null; }
    private static boolean eq(BigDecimal a, BigDecimal b) { return a == null ? b == null : b != null && a.compareTo(b) == 0; }

    @Transactional
    public StorageCardOrder createMappedSale(PlatformMerchant merchant, String externalOrderNo,
            String customerName, String customerMobile, String customerAddress, BigDecimal salesAmount,
            StorageCardProduct product, int quantity, LocalDate businessDate, long actor, String actorName) {
        if (quantity < 1 || salesAmount == null || salesAmount.signum() <= 0 || businessDate == null
                || product == null || product.getDefaultCost() == null || product.getDefaultCost().signum() < 0)
            throw new IllegalArgumentException("自动入账依据不完整");
        if (merchant == null) throw new IllegalArgumentException("运营商户不能为空");
        if (!StringUtils.hasText(externalOrderNo)) throw new IllegalArgumentException("闲鱼外部单号不能为空");
        String trimmedOrderNo = externalOrderNo.trim();
        StorageCardOrder duplicate = orderRepository.findByExternalOrderNo(merchant.getId(), trimmedOrderNo);
        if (duplicate != null) {
            return duplicate;
        }
        Platform platform = platformRepository.selectById(merchant.getPlatformId());
        if (platform == null || Boolean.TRUE.equals(platform.getDeleteStatus())) {
            throw new IllegalArgumentException("所属运营平台不存在");
        }
        long id = IdWorker.getId();
        StorageCardOrder order = new StorageCardOrder();
        order.setId(id);
        order.setOrderNo("SC" + id);
        order.setExternalOrderNo(trimmedOrderNo);
        order.setBusinessDate(businessDate != null ? businessDate : LocalDate.now());
        order.setPlatformId(platform.getId());
        order.setPlatformName(platform.getName());
        order.setPlatformMerchantId(merchant.getId());
        order.setPlatformMerchantName(merchant.getName());
        order.setPlatformFeeRate(merchant.getFeeRate());
        order.setCreatorNameSnapshot(actorName);
        order.setCustomerName(trimToNull(customerName));
        order.setCustomerMobile(trimToNull(customerMobile));
        order.setCustomerAddress(trimToNull(customerAddress));
        order.setRemark("闲鱼自动同步");
        order.setFulfillmentMethod("EXPRESS");
        order.setShippingCost(EXPRESS_DEFAULT);
        order.setSalesAmount(salesAmount != null ? salesAmount.setScale(3, RoundingMode.HALF_UP) : zero());
        order.setAccountingStatus("PENDING");
        order.setFinancialBasisVersion(1L);
        order.setVersion(1L);
        order.setRequestKey("XY_" + merchant.getId() + "_" + trimmedOrderNo);
        order.setRequestPayloadHash("XY_AUTO_" + trimmedOrderNo);
        order.setCreateUser(actor);
        order.setDeleteStatus(false);
        order.setRefundAmount(zero());
        order.setPlatformFeeRefundAmount(zero());
        order.setReturnedGoodsCostAmount(zero());
        order.setAfterSaleCostAmount(zero());
        if (orderRepository.insert(order) != 1) {
            throw new IllegalStateException("存储卡订单保存失败");
        }

        StorageCardOrderItem item = new StorageCardOrderItem();
        item.setId(IdWorker.getId());
        item.setOrderId(order.getId());
        item.setLineNo(1);
        item.setProductName(product.getProductName());
        item.setSpecification(product.getSpecification());
        item.setQuantity(quantity);
        item.setSalesAmount(order.getSalesAmount());
        item.setUnitCost(product.getDefaultCost());
        item.setCostAmount(product.getDefaultCost().multiply(BigDecimal.valueOf(quantity)));
        item.setDeleteStatus(false);
        if (itemRepository.insert(item) != 1) {
            throw new IllegalStateException("存储卡明细行保存失败");
        }

        List<StorageCardOrderItem> savedItems = Collections.singletonList(item);
        autoRecalculateAndConfirm(order, savedItems, Collections.emptyList());
        orderRepository.updateById(order);
        return order;
    }

}
