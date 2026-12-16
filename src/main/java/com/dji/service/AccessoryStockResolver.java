package com.dji.service;

import com.dji.entity.Accessory;
import com.dji.repository.RentalOrderAccessoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 配件可用量计算的单一出处。
 *
 * <pre>
 *   可用量 = 库存总数 − Σ(占用中订单的数量)
 *   占用中 = 订单未完结且未取消
 * </pre>
 *
 * <p><b>为什么不在 eq_accessory 上存一个 available_qty 做加减：</b>
 * 加减式库存并发下会算错；任何一次异常中断都会让数字永久漂移，
 * 而且漂了之后没有任何办法自查——你不知道当前值是对是错。
 * 算出来的值天然自洽，配件只有几十种，聚合开销可以忽略。</p>
 *
 * <p>这也让「建单即占用」这条规则不需要任何扣减/回补动作：
 * 取消订单、完结订单都会自动释放，因为占用与否只取决于订单状态。</p>
 */
@Component
@RequiredArgsConstructor
public class AccessoryStockResolver {

    private final RentalOrderAccessoryRepository orderAccessoryRepository;

    /**
     * 批量查占用量。
     *
     * @param accessoryIds  要查的配件；传 null 或空表示全部
     * @param excludeOrderId 改单时排除自己已占的量，见
     *        {@link RentalOrderAccessoryRepository#sumOccupied}
     * @return 配件 ID → 占用数量，没有占用的配件不会出现在结果里
     */
    public Map<Long, Integer> occupiedQty(List<Long> accessoryIds, Long excludeOrderId) {
        List<Map<String, Object>> rows = orderAccessoryRepository.sumOccupied(
                accessoryIds == null || accessoryIds.isEmpty() ? null : accessoryIds, excludeOrderId);
        Map<Long, Integer> result = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Object id = row.get("accessoryId");
            Object qty = row.get("qty");
            if (id instanceof Number && qty instanceof Number) {
                result.put(((Number) id).longValue(), ((Number) qty).intValue());
            }
        }
        return result;
    }

    /** 给一批配件填上 occupiedQty / availableQty 两个展示字段 */
    public void fillStock(List<Accessory> accessories, Long excludeOrderId) {
        if (accessories == null || accessories.isEmpty()) {
            return;
        }
        List<Long> ids = accessories.stream()
                .map(Accessory::getId)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toList());
        Map<Long, Integer> occupied = occupiedQty(ids, excludeOrderId);
        for (Accessory item : accessories) {
            int used = occupied.getOrDefault(item.getId(), 0);
            int total = item.getTotalQty() == null ? 0 : item.getTotalQty();
            item.setOccupiedQty(used);
            // 总数被调小时可能出现负数，对外统一收敛到 0：
            // 展示成 -2 只会让人以为系统算错了，真正的异常由「已占用 > 总数」自己说明
            item.setAvailableQty(Math.max(total - used, 0));
        }
    }

    /** 单个配件的可用量 */
    public int availableQty(Accessory accessory, Long excludeOrderId) {
        if (accessory == null || accessory.getId() == null) {
            return 0;
        }
        List<Accessory> one = Collections.singletonList(accessory);
        fillStock(one, excludeOrderId);
        return accessory.getAvailableQty() == null ? 0 : accessory.getAvailableQty();
    }
}
