package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.service.SeasonSchedule;
import io.swagger.v3.oas.annotations.media.Schema;

/** 반기 시작일 기준 활동별 실질 주차 번호. 휴강 주차, 활동 1주차 전, 활동 기간 밖이면 null이다. */
public record ActivityWeekNosResponse(
        @Schema(description = "BASE 주차 번호", example = "4", nullable = true) Integer base,
        @Schema(description = "ADV 주차 번호", example = "4", nullable = true) Integer adv,
        @Schema(description = "방학 스터디 주차 번호", example = "2", nullable = true) Integer vacationStudy,
        @Schema(description = "학기 스터디 주차 번호", nullable = true) Integer semesterStudy
) {

    public static ActivityWeekNosResponse from(SeasonSchedule.ActivityWeekNos nos) {
        return new ActivityWeekNosResponse(nos.base(), nos.adv(), nos.vacationStudy(), nos.semesterStudy());
    }
}
