package com.dji.common.vo.storagecard;

import lombok.Data;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
public class StorageCardOptionsVO {
    private List<Shop> shops = new ArrayList<>();
    private List<Carrier> carriers = new ArrayList<>();
    private List<ProductOption> products = new ArrayList<>();
    private String defaultCarrierId;
    private BigDecimal defaultExpressShippingCost = new BigDecimal("3.000");
    private BigDecimal defaultPickupShippingCost = new BigDecimal("0.000");
    @Data public static class Shop {
        private String id;
        private String platformId;
        private String platformName;
        private String name;
    }
    @Data public static class Carrier {
        private String id;
        private String name;
        private String code;
    }
    @Data public static class ProductOption {
        private String id;
        private String productName;
        private String specification;
        private BigDecimal suggestedPrice;
    }
}
