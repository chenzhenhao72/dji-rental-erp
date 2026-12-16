package com.dji.service.storagecard;

import com.dji.entity.StorageCardOrder;
import com.dji.security.LoginUser;
import com.dji.security.SecurityUtils;
import org.springframework.stereotype.Component;

/** 存储卡的独立数据范围与财务管理员边界。 */
@Component
public class StorageCardAccessPolicy {
    public static boolean canAccess(Long creatorId, Long userId, boolean admin) {
        return admin || userId != null;
    }

    public static boolean canAccessFinance(boolean admin, boolean hasPermission) {
        return admin && hasPermission;
    }

    public boolean canAccess(StorageCardOrder order) {
        return order != null && canAccess(order.getCreateUser(), SecurityUtils.getCurrentUserId(), SecurityUtils.isAdmin());
    }

    public void assertAccess(StorageCardOrder order) {
        if (!canAccess(order)) throw new IllegalArgumentException("订单不存在或无权查看");
    }

    public boolean canManageFinance(String permission) {
        return canAccessFinance(SecurityUtils.isAdmin(), SecurityUtils.hasPermission(permission));
    }

    public static String currentOperatorName() {
        LoginUser user = SecurityUtils.getCurrentUser();
        if (user == null) return "";
        return user.getName() == null || user.getName().trim().isEmpty() ? user.getUsername() : user.getName();
    }
}
