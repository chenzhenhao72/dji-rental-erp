package com.dji.common.vo;

import lombok.Data;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Data
public class EquipmentRecommendationVO {
    private List<java.util.Map<String, Object>> displacementPlans = new ArrayList<>();
    private String algorithmVersion;
    private LocalDate evaluationStart;
    private LocalDate evaluationEnd;
    private String basisHash;
    private Long bestEquipmentId;
    private String message;
    private List<Candidate> candidates = new ArrayList<>();
    private List<Candidate> unavailable = new ArrayList<>();

    @Data
    public static class Candidate {
        private ConsolidationBenefit consolidationBenefit;
        private Long equipmentId;
        private String equipmentName;
        private String equipmentSn;
        private String equipmentStatus;
        private int rank;
        private boolean algorithmBest;
        private boolean eligible;
        private String blockedReason;
        private String blockedReasonCode;
        private Neighbor blockingOrder;
        private Neighbor previous;
        private Neighbor next;
        private boolean previousTemporary;
        private boolean nextTemporary;
        private String previousTemporaryKey;
        private String nextTemporaryKey;
        private LocalDate previousTemporaryStartDate;
        private LocalDate previousTemporaryEndDate;
        private LocalDate nextTemporaryStartDate;
        private LocalDate nextTemporaryEndDate;
        private boolean previousDirectShipRequired;
        private boolean nextDirectShipRequired;
        private int previousTransportDays;
        private int nextTransportDays;
        private int previousRemainingDays;
        private int nextRemainingDays;
        private int totalRemainingDays;
        private int expectedShipmentCount;
        private boolean noNextOrder;
        private String reasonText;
    }

    @Data
    public static class ConsolidationMetrics {
        private int occupiedDeviceCount;
        private int internalGapCount;
        private long idleLengthSquared;
        private int shipmentCount;
        private long longestIdleDays;
    }

    @Data
    public static class ConsolidationBenefit {
        private ConsolidationMetrics before;
        private ConsolidationMetrics after;
        private boolean strictImprovement;
        private boolean entireDeviceFreed;
        private long longestIdleBefore;
        private long longestIdleAfter;
    }

    @Data
    public static class Neighbor {
        private Long orderId;
        private String orderNo;
        private LocalDate startDate;
        private LocalDate endDate;
        private String status;
        private boolean detailsVisible;
    }
}
