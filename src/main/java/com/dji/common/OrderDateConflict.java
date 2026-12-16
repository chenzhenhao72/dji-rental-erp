package com.dji.common;

import java.time.LocalDate;

/**
 * 租赁日期冲突判定与文案（纯逻辑，无 I/O）。
 * <p>区间按闭区间 [start, end] 判定重叠。</p>
 */
public final class OrderDateConflict {

    private OrderDateConflict() {
    }

    /** 两段闭区间是否重叠 */
    public static boolean overlapsInclusive(LocalDate aStart, LocalDate aEnd,
                                            LocalDate bStart, LocalDate bEnd) {
        if (aStart == null || aEnd == null || bStart == null || bEnd == null) {
            return false;
        }
        return !aEnd.isBefore(bStart) && !bEnd.isBefore(aStart);
    }

    /**
     * 根据请求区间与已有订单区间生成冲突提示。
     */
    public static String buildConflictMessage(LocalDate requestStart, LocalDate requestEnd,
                                              LocalDate existStart, LocalDate existEnd) {
        String es = existStart.toString();
        String ee = existEnd.toString();
        if (requestEnd.isAfter(existEnd) && requestStart.isBefore(existStart)) {
            return "整体时间重复：该设备已有订单（" + es + " 至 " + ee + "）";
        }
        if (requestStart.isBefore(existStart)) {
            return "截止时间重复：该设备已有订单（" + es + " 至 " + ee + "）";
        }
        if (requestEnd.isAfter(existEnd)) {
            return "开始时间重复：该设备已有订单（" + es + " 至 " + ee + "）";
        }
        return "时间重复：该设备已有订单（" + es + " 至 " + ee + "）";
    }
}
