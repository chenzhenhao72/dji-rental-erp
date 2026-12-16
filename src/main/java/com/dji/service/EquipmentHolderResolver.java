package com.dji.service;

import com.dji.common.OrderStatusRules;
import com.dji.entity.RentalOrder;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 判定「这台设备此刻在谁手上」。
 *
 * <p>背景：设备档案的持有人原本只在两个时点被写入——发货时记成客户，完成订单时记成操作的员工。
 * 但机器常常是从上一位客户直接寄给下一位客户的，运营补点「完成订单」时机器早就不在仓库了，
 * 那一下却会把持有人强行改成某个系统用户，设备档案从此显示错误的名字。</p>
 *
 * <p>解法是不再依赖「点了什么按钮」，而是按排期反推：一张订单从寄出到收回的整个过程，
 * 机器都算在这位客户名下，这段时间就是{@link #isHolding 持有窗口}。</p>
 *
 * <p>口径与 {@code EquipmentStatusSyncTask} 的在租判定保持一致，
 * 避免出现「状态显示在租、持有人却是仓库同事」这种自相矛盾的数据。</p>
 */
@Component
public class EquipmentHolderResolver {

    /**
     * 只有真正发出去的单才算在客户手上。
     *
     * <p>刻意不含 CONFIRMED：确认了但没点发货，说明机器还在我们这儿。
     * 若按排期把它也算成客户持有，一旦发货延迟或订单临时取消，
     * 持有人就会先于事实变成客户——持有人这个字段应当反映已经发生的事实，
     * 而不是计划。代价是漏点发货时持有人仍停在上一个人，这由运营在发货环节自行纠正。</p>
     */
    public static final Set<String> HOLDING_STATUSES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    OrderStatusRules.SHIPPED,
                    OrderStatusRules.DELIVERED,
                    OrderStatusRules.RETURNING)));

    /**
     * 从一批订单里挑出今天该记名的那一位客户对应的订单，没有就返回 null。
     *
     * <p>窗口重叠是常态：上一单还在退货途中，下一单已经寄出去了，两张单的窗口会叠在一起。
     * 这时取<b>租期开始更晚</b>的那一单，也就是下一位客户——机器实际是直接寄到他那里的，
     * 记上一位客户的名字会让运营以为货还没走。</p>
     */
    public RentalOrder resolveHolderOrder(List<RentalOrder> orders, LocalDate today) {
        if (orders == null || orders.isEmpty() || today == null) {
            return null;
        }
        return orders.stream()
                .filter(o -> o != null && isHolding(o, today))
                .max(Comparator.comparing(RentalOrder::getStartDate,
                                Comparator.nullsFirst(Comparator.<LocalDate>naturalOrder()))
                        // 同一天开始的两单，光比开始日期分不出先后，
                        // 取谁就取决于数据库返回顺序了；用 id 兜一个稳定次序
                        .thenComparing(RentalOrder::getId,
                                Comparator.nullsFirst(Comparator.<Long>naturalOrder())))
                .orElse(null);
    }

    /**
     * 这张订单在 today 这天是否把设备握在客户手里。
     *
     * <p>持有窗口 = 寄货时效 + 租期 + 退货时效：租期两端各外扩一段快递在途时间，
     * 机器寄出那天起就不在我们手上了，退货签收之前也还没回来。</p>
     */
    public boolean isHolding(RentalOrder order, LocalDate today) {
        if (order == null || today == null || !HOLDING_STATUSES.contains(order.getStatus())) {
            return false;
        }
        LocalDate start = holdingStart(order);
        LocalDate end = holdingEnd(order);
        if (start == null || end == null) {
            return false;
        }
        return !start.isAfter(today) && !end.isBefore(today);
    }

    private LocalDate holdingStart(RentalOrder order) {
        LocalDate start = order.getStartDate();
        if (start == null) {
            return null;
        }
        Integer sendDays = order.getSendEstimateDays();
        return sendDays != null && sendDays > 0 ? start.minusDays(sendDays) : start;
    }

    private LocalDate holdingEnd(RentalOrder order) {
        LocalDate end = order.getEndDate();
        if (end == null) {
            return null;
        }
        Integer returnDays = order.getReturnEstimateDays();
        return returnDays != null && returnDays > 0 ? end.plusDays(returnDays) : end;
    }
}
