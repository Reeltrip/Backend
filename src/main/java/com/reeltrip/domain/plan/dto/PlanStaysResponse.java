package com.reeltrip.domain.plan.dto;

import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.List;

import com.reeltrip.domain.plan.entity.PlanStay;

/** PUT /plans/{planId}/stays 응답. GET /plans/{planId}의 stays와 같은 모양 */
public record PlanStaysResponse(
        List<Stay> stays
) {

    /** now: 30일 지난 Google 좌표를 null로 내리는 기준 시각 (12-24 STO-05) */
    public static PlanStaysResponse from(List<PlanStay> stays, LocalDateTime now) {
        return new PlanStaysResponse(stays.stream().map(stay -> Stay.from(stay, now)).toList());
    }

    public record Stay(
            Long planStayId,
            Long placeId,
            String name,
            Double latitude,
            Double longitude
    ) {

        public static Stay from(PlanStay stay, LocalDateTime now) {
            return new Stay(
                    stay.getPlanStayId(),
                    stay.getPlace().getPlaceId(),
                    stay.getPlace().getName(),
                    toDouble(stay.getPlace().freshLatitude(now)),
                    toDouble(stay.getPlace().freshLongitude(now)));
        }

        private static Double toDouble(BigDecimal value) {
            return value == null ? null : value.doubleValue();
        }
    }
}
