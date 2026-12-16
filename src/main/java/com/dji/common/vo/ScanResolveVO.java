package com.dji.common.vo;
import com.dji.entity.RentalOrder;
import lombok.*;
import java.util.*;
@Data
public class ScanResolveVO {
    private Device equipment;
    private List<Candidate> candidates = new ArrayList<>();
    private boolean truncated;
    @Data @AllArgsConstructor public static class Device { private Long id; private String sn; private String name; }
    @Data @AllArgsConstructor public static class Candidate {
        private RentalOrder order;
        private List<String> allowedActions;
        private List<String> restrictions;
    }
}
