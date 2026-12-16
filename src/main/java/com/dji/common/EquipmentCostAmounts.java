package com.dji.common;

import java.math.BigDecimal;

/** Shared, read-only asset cost calculation. Sale proceeds are not operating income. */
public final class EquipmentCostAmounts {
    private EquipmentCostAmounts() {}

    /** Missing purchase information remains unknown; do not invent a zero cost for BI. */
    public static BigDecimal netCost(BigDecimal purchasePrice, BigDecimal salePrice) {
        if (purchasePrice == null || salePrice == null) return null;
        return purchasePrice.subtract(salePrice);
    }
}
