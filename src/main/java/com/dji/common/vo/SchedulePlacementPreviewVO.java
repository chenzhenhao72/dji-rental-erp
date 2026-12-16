package com.dji.common.vo;

import com.dji.common.dto.EquipmentRecommendationSelectionDTO;
import lombok.Data;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Data
public class SchedulePlacementPreviewVO {
    private boolean enabled;
    private boolean applyEnabled;
    private String searchStatus;
    private int evaluatedStates;
    private Plan plan;
    private String message;

    @Data
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public static class Plan {
        /** Optional discriminator used by schedule optimization; absent for legacy placement plans. */
        private String planKind;
        /** Stable sorted order pair, for example 101:102. */
        private String pairKey;
        private String version;
        private String algorithmVersion;
        private Long equipmentId;
        private String equipmentName;
        private String equipmentSn;
        private List<Move> moves = new ArrayList<>();
        private EquipmentRecommendationVO.ConsolidationMetrics before;
        private EquipmentRecommendationVO.ConsolidationMetrics after;
        private List<Long> freedEquipmentIds = new ArrayList<>();
        private LocalDate evaluationStart;
        private LocalDate evaluationEnd;
        private EquipmentRecommendationSelectionDTO draftSelection;
        private boolean directShipmentRequired;
    }
    @Data
    public static class Move {
        private Long orderId;
        private String orderNo;
        private Long fromEquipmentId;
        private String fromEquipmentName;
        private Long toEquipmentId;
        private String toEquipmentName;
        private String toEquipmentSn;
        private LocalDate startDate;
        private LocalDate endDate;
        private EquipmentRecommendationSelectionDTO selection;
    }
}
