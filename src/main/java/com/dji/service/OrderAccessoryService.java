package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.dto.OrderAccessoryDTO;
import com.dji.entity.Accessory;
import com.dji.entity.RentalOrderAccessory;
import com.dji.repository.AccessoryRepository;
import com.dji.repository.RentalOrderAccessoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 订单随机配件的写入与校验。
 *
 * <p>调用方必须在同一个事务里先 {@link #validateAndBuild} 再 {@link #replaceLines}：
 * 校验时加的行锁要一直持有到事务提交，中间才不会被别的订单插队。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderAccessoryService {

    private final AccessoryRepository accessoryRepository;
    private final RentalOrderAccessoryRepository orderAccessoryRepository;
    private final AccessoryStockResolver stockResolver;

    /**
     * 校验库存并生成待写入的明细行。
     *
     * <p>做了三件事，顺序不能变：</p>
     * <ol>
     *   <li>按 id 升序对涉及的配件行加锁。不加锁的话两张单会各自读到「还剩 1 件」
     *       然后都写入明细，直接超卖；升序是为了避免两个事务反向加锁死锁。</li>
     *   <li>单价从档案里读，忽略请求体里的任何价格。</li>
     *   <li>可用量按「除本单外的占用」算，否则改单时把数量从 2 调到 3 会误判为超量。</li>
     * </ol>
     *
     * @param excludeOrderId 改单时传订单 ID；新建订单传 null
     * @return 待写入的明细行，调用方拿去算合计并落库
     */
    public List<RentalOrderAccessory> validateAndBuild(List<OrderAccessoryDTO> requested, Long excludeOrderId) {
        List<OrderAccessoryDTO> merged = mergeAndClean(requested);
        if (merged.isEmpty()) {
            return Collections.emptyList();
        }

        List<Long> ids = merged.stream().map(OrderAccessoryDTO::getAccessoryId).collect(Collectors.toList());
        accessoryRepository.lockByIds(ids);

        Map<Long, Accessory> archive = accessoryRepository.selectList(new LambdaQueryWrapper<Accessory>()
                        .eq(Accessory::getDeleteStatus, false)
                        .in(Accessory::getId, ids))
                .stream().collect(Collectors.toMap(Accessory::getId, a -> a, (a, b) -> a));
        Map<Long, Integer> occupied = stockResolver.occupiedQty(ids, excludeOrderId);

        List<RentalOrderAccessory> lines = new ArrayList<>();
        for (OrderAccessoryDTO item : merged) {
            Accessory accessory = archive.get(item.getAccessoryId());
            if (accessory == null) {
                throw new IllegalArgumentException("配件不存在或已删除");
            }
            if (!Boolean.TRUE.equals(accessory.getStatus())) {
                throw new IllegalArgumentException("配件「" + accessory.getName() + "」已停用，不能选用");
            }
            int total = accessory.getTotalQty() == null ? 0 : accessory.getTotalQty();
            int used = occupied.getOrDefault(accessory.getId(), 0);
            int available = Math.max(total - used, 0);
            if (item.getQty() > available) {
                throw new IllegalArgumentException(
                        "配件「" + accessory.getName() + "」可用 " + available + " 件，不足 " + item.getQty() + " 件");
            }

            BigDecimal unitPrice = accessory.getUnitPrice() == null ? BigDecimal.ZERO : accessory.getUnitPrice();
            RentalOrderAccessory line = new RentalOrderAccessory();
            line.setAccessoryId(accessory.getId());
            // 名称与单价存快照：档案改名调价后，历史订单要还原成当时的样子
            line.setAccessoryName(accessory.getName());
            line.setUnitPrice(unitPrice);
            line.setQty(item.getQty());
            line.setAmount(unitPrice.multiply(BigDecimal.valueOf(item.getQty())));
            lines.add(line);
        }
        return lines;
    }

    /** 明细合计，作为订单的 accessoryFee */
    public BigDecimal totalFee(List<RentalOrderAccessory> lines) {
        if (lines == null || lines.isEmpty()) {
            return BigDecimal.ZERO;
        }
        return lines.stream()
                .map(RentalOrderAccessory::getAmount)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * 用新的明细整体替换旧的。
     * <p>整体重建而不是 diff：明细行没有独立身份，逐行比对只会引入错配的机会。</p>
     */
    public void replaceLines(Long orderId, List<RentalOrderAccessory> lines) {
        if (orderId == null) {
            return;
        }
        orderAccessoryRepository.delete(new LambdaQueryWrapper<RentalOrderAccessory>()
                .eq(RentalOrderAccessory::getRentalOrderId, orderId));
        if (lines == null || lines.isEmpty()) {
            return;
        }
        for (RentalOrderAccessory line : lines) {
            line.setId(null);
            line.setRentalOrderId(orderId);
            orderAccessoryRepository.insert(line);
        }
    }

    public List<RentalOrderAccessory> findByOrder(Long orderId) {
        return orderId == null ? Collections.emptyList() : orderAccessoryRepository.findByOrderId(orderId);
    }

    /** 批量取多张订单的配件，用于列表页一次性挂载 */
    public Map<Long, List<RentalOrderAccessory>> findByOrders(List<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return orderAccessoryRepository.findByOrderIds(orderIds).stream()
                .collect(Collectors.groupingBy(RentalOrderAccessory::getRentalOrderId));
    }

    /**
     * 同一个配件被选了多行时合并成一行。
     * <p>前端理论上不会这么提交，但一旦发生，分开校验会让每行都「看起来够用」，
     * 合起来却超了库存。</p>
     */
    private List<OrderAccessoryDTO> mergeAndClean(List<OrderAccessoryDTO> requested) {
        if (requested == null || requested.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, OrderAccessoryDTO> byId = new LinkedHashMap<>();
        for (OrderAccessoryDTO item : requested) {
            if (item == null || item.getAccessoryId() == null) continue;
            int qty = item.getQty() == null ? 0 : item.getQty();
            if (qty <= 0) continue;
            OrderAccessoryDTO exist = byId.get(item.getAccessoryId());
            if (exist == null) {
                OrderAccessoryDTO copy = new OrderAccessoryDTO();
                copy.setAccessoryId(item.getAccessoryId());
                copy.setQty(qty);
                byId.put(copy.getAccessoryId(), copy);
            } else {
                exist.setQty(exist.getQty() + qty);
            }
        }
        return new ArrayList<>(byId.values());
    }
}
