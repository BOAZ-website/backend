package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/** 주차 목록(ATT-08)의 한 행. */
public record SeasonWeekResponse(
        @Schema(description = "공통 주차 id", example = "104") Long weekId,
        @Schema(description = "반기 공통 주차 번호", example = "4") Integer weekNo,
        @Schema(description = "소속 기간 id", example = "11") Long periodId,
        @Schema(description = "소속 기간", example = "VACATION") SeasonPeriod.Type periodType,
        @Schema(description = "기간 안 주차 번호", example = "4") Integer periodWeekNo,
        @Schema(description = "주차 시작일(월요일)", example = "2026-07-27") LocalDate startDate,
        @Schema(description = "주차 종료일(일요일)", example = "2026-08-02") LocalDate endDate,
        @Schema(description = "공통 무효 주차(휴강)") boolean isVoid,
        @Schema(description = "이번 주인지(Asia/Seoul)") boolean isCurrent,
        @Schema(description = "마감 여부. 지금이 종료일 다음 날 00:00(Asia/Seoul) 이후") boolean isClosed,
        @Schema(description = "반기 시작일 기준 활동별 실질 주차") ActivityWeekNosResponse activityWeekNos,
        @Schema(description = "group_id 그룹 기준 실질 주차. group_id가 없으면 null", nullable = true)
        Integer activityWeekNo,
        @Schema(description = "ADV 리더 입력 시작 주차인지") boolean isAdvLeaderEntryStart,
        @Schema(description = "그 주에 ADV HOST 입력이 열리는지") boolean isAdvLeaderEntryOpen
) {
}
