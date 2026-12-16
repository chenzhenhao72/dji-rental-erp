package com.dji.service;

import com.dji.common.vo.EquipmentRecommendationVO;
import com.dji.common.vo.SchedulePlacementPreviewVO;
import com.dji.entity.RentalOrder;
import lombok.Data;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Turns the existing recommendation result into one conservative, single-order action. */
@Component
public class ScheduleOptimizationPlanner {
    public Decision plan(RentalOrder order, EquipmentRecommendationVO recommendation) {
        return plan(order,recommendation,true);
    }
    public Decision plan(RentalOrder order, EquipmentRecommendationVO recommendation, boolean consolidationEnabled) {
        Decision result=planInternal(order,recommendation,consolidationEnabled);
        if(result!=null){result.setCategoryBasisHash(recommendation.getBasisHash());result.setAlgorithmVersion(recommendation.getAlgorithmVersion());}
        return result;
    }
    private Decision planInternal(RentalOrder order, EquipmentRecommendationVO recommendation, boolean consolidationEnabled) {
        if (order == null || recommendation == null || order.getEquipmentId() == null) return null;
        List<EquipmentRecommendationVO.Candidate> candidates = recommendation.getCandidates() == null
                ? Collections.emptyList() : recommendation.getCandidates();
        EquipmentRecommendationVO.Candidate current = candidates.stream()
                .filter(EquipmentRecommendationVO.Candidate::isEligible)
                .filter(item -> Objects.equals(item.getEquipmentId(), order.getEquipmentId()))
                .findFirst().orElse(null);
        if (current != null) {
            List<EquipmentRecommendationVO.Candidate> improvements = new ArrayList<>();
            for(EquipmentRecommendationVO.Candidate c:candidates){
                if(c.isEligible() && !Objects.equals(c.getEquipmentId(),order.getEquipmentId())
                    && c.getConsolidationBenefit()!=null && c.getConsolidationBenefit().isStrictImprovement()) improvements.add(c);

            }
            if(consolidationEnabled && !improvements.isEmpty())return decision("CONSOLIDATION",order,improvements.get(0),improvements,
                    "集中同机型未来排期，优先腾空整台设备并保留连续空档");
            if (current.isPreviousDirectShipRequired() || current.isNextDirectShipRequired()) {
                return decision("DIRECT_SHIP", order, current,
                        Collections.singletonList(current), "当前设备可通过租客间直发减少回仓周转");
            }
            return null;
        }

        String currentBlockedReason = currentBlockedReason(order.getEquipmentId(), recommendation);
        if (!isRealConflict(currentBlockedReason, recommendation.getMessage())) return null;
        List<EquipmentRecommendationVO.Candidate> alternatives = new ArrayList<>();
        for (EquipmentRecommendationVO.Candidate candidate : candidates) {
            if (candidate == null || !candidate.isEligible()
                    || Objects.equals(candidate.getEquipmentId(), order.getEquipmentId())) continue;
            alternatives.add(candidate);

        }
        EquipmentRecommendationVO.Candidate best = alternatives.isEmpty() ? null : alternatives.get(0);
        return decision("CONFLICT_RESOLUTION", order, best, alternatives,
                best == null ? nonBlank(currentBlockedReason, recommendation.getMessage())
                        : "当前设备存在真实租期冲突，建议更换为可行设备");
    }

    private static Decision decision(String type, RentalOrder order,
                                     EquipmentRecommendationVO.Candidate best,
                                     List<EquipmentRecommendationVO.Candidate> alternatives,
                                     String reason) {
        Decision value = new Decision();
        value.setType(type);
        value.setOrderId(order.getId());
        value.setCurrentEquipmentId(order.getEquipmentId());
        value.setRecommendedEquipmentId(best == null ? null : best.getEquipmentId());
        value.setEquipmentChangeRequired(best != null
                && !Objects.equals(order.getEquipmentId(), best.getEquipmentId()));
        value.setBest(best);
        value.setAlternatives(alternatives == null ? Collections.emptyList() : alternatives);
        value.setReason(reason);
        return value;
    }

    private static String currentBlockedReason(Long currentEquipmentId,
                                               EquipmentRecommendationVO recommendation) {
        if (recommendation.getUnavailable() == null) return null;
        return recommendation.getUnavailable().stream()
                .filter(item -> Objects.equals(item.getEquipmentId(), currentEquipmentId))
                .map(EquipmentRecommendationVO.Candidate::getBlockedReason)
                .filter(ScheduleOptimizationPlanner::hasText).findFirst().orElse(null);
    }

    private static boolean isRealConflict(String blocked, String message) {
        String value = nonBlank(blocked, message);
        return value != null && (value.contains("租期重叠")
                || (value.contains("租期") && value.contains("重叠"))
                || value.contains("档期冲突"));
    }

    private static String nonBlank(String first, String second) {
        if (hasText(first)) return first;
        return hasText(second) ? second : "当前档期无可行设备，请人工查看";
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    @Data
    public static class Decision {
        private String type;
        private String candidateBasisHash;
        private String selectionVersion;
        private int selectionRank;
        private String categoryBasisHash;
        private String algorithmVersion;
        private Long orderId;
        private Long currentEquipmentId;
        private Long recommendedEquipmentId;
        private boolean equipmentChangeRequired;
        private String reason;
        private String planKind;
        private SchedulePlacementPreviewVO.Plan groupPlan;
        private EquipmentRecommendationVO.Candidate best;
        private List<EquipmentRecommendationVO.Candidate> alternatives = new ArrayList<>();
    }
}
