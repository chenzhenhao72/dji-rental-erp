package com.dji.common;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 设备生命周期状态的唯一契约。
 *
 * <p>{@link #DISABLED} 是运营侧暂时退出库存池的状态：设备档案仍保留，
 * 但排机、选机和自动状态/持有人同步均不得把它重新带回可租池。</p>
 */
public final class EquipmentStatusRules {

    public static final String AVAILABLE = "AVAILABLE";
    public static final String RENTED = "RENTED";
    public static final String MAINTENANCE = "MAINTENANCE";
    public static final String BROKEN = "BROKEN";
    public static final String DISABLED = "DISABLED";
    public static final String SOLD = "SOLD";

    private static final Set<String> KNOWN = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            AVAILABLE, RENTED, MAINTENANCE, BROKEN, DISABLED, SOLD
    )));

    private EquipmentStatusRules() {
    }

    public static String requireKnown(String status) {
        String normalized = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        if (!KNOWN.contains(normalized)) {
            throw new IllegalArgumentException("设备状态无效");
        }
        return normalized;
    }

    public static boolean isDisabled(String status) {
        return DISABLED.equals(status);
    }

    /** 运营看板及其汇总/建议不统计退出库存池的设备。 */
    public static boolean isScheduleVisible(String status) {
        return !isDisabled(status) && !isSold(status);
    }

    /** 禁用设备没有任何新订单、换机或自动绑机入口。 */
    public static boolean isAssignable(String status) {
        return !isDisabled(status) && !isSold(status) && !MAINTENANCE.equals(status) && !BROKEN.equals(status);
    }

    /** 定时状态、持有人及订单状态副作用都不可覆盖人工禁用或维修状态。 */
    public static boolean isAutomatedMutationProtected(String status) {
        return DISABLED.equals(status) || MAINTENANCE.equals(status) || BROKEN.equals(status) || SOLD.equals(status);
    }

    public static boolean isSold(String status) {
        return SOLD.equals(status);
    }
}
