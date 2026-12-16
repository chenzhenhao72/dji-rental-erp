package com.dji.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.entity.CashFlow;
import com.dji.entity.RentalOrder;

/**
 * 订单/资金相关数据范围。
 * <p>
 * 全量可见：管理员，或拥有 {@link #VIEW_ALL_ORDERS} 权限。
 * 否则仅本人创建的订单；订单列表额外允许「待确认且创建人为空」的公开单。
 * </p>
 */
public final class DataScope {

    /** 查看全部订单（及工作台全量财务） */
    public static final String VIEW_ALL_ORDERS = "rental-order:view-all";

    private DataScope() {}

    public static boolean canViewAllOrders() {
        return SecurityUtils.isAdmin() || SecurityUtils.hasPermission(VIEW_ALL_ORDERS);
    }

    /**
     * 订单列表 / 工作台 / 运营计划统一的本人范围。
     * 条件：create_user = 当前用户，或（status=PENDING 且 create_user IS NULL）。
     */
    public static void applyOrderOwnerScope(LambdaQueryWrapper<RentalOrder> wrapper) {
        if (canViewAllOrders()) {
            return;
        }
        Long userId = SecurityUtils.getCurrentUserId();
        if (userId == null) {
            wrapper.eq(RentalOrder::getId, -1L);
            return;
        }
        wrapper.and(w -> w.eq(RentalOrder::getCreateUser, userId)
                .or(q -> q.isNull(RentalOrder::getCreateUser).eq(RentalOrder::getStatus, "PENDING")));
    }

    /** 资金流水：非全量用户只看自己登记的流水 */
    public static void applyCashFlowOwnerScope(LambdaQueryWrapper<CashFlow> wrapper) {
        if (canViewAllOrders()) {
            return;
        }
        Long userId = SecurityUtils.getCurrentUserId();
        if (userId == null) {
            wrapper.eq(CashFlow::getId, -1L);
            return;
        }
        wrapper.eq(CashFlow::getCreateUser, userId);
    }

    /** 判断某订单是否在当前用户可见范围内（已加载实体时用） */
    public static boolean canViewOrder(RentalOrder order) {
        if (order == null) {
            return false;
        }
        if (canViewAllOrders()) {
            return true;
        }
        Long userId = SecurityUtils.getCurrentUserId();
        if (userId == null) {
            return false;
        }
        if (userId.equals(order.getCreateUser())) {
            return true;
        }
        return order.getCreateUser() == null && "PENDING".equals(order.getStatus());
    }
}
