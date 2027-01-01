package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "계획 회차 변경 응답 (ATT-32)")
public record PlannedSessionsResponse(
        @Schema(description = "그룹 id", example = "22") Long groupId,
        @Schema(description = "바꾼 계획 회차 수", example = "8") Integer plannedSessions,
        @Schema(description = "스터디 기간 종류", example = "VACATION") SeasonPeriod.Type periodType,
        @Schema(description = "기간 하한(방학 7·학기 10)", example = "7") Integer periodMinSessions,
        @Schema(description = "제출과 회차 행이 쓴 가장 큰 회차 번호. 없으면 0", example = "3") Integer maxUsedRoundNo,
        @Schema(description = "계획 회차의 구조적 하한. 위 두 값 중 큰 값", example = "7") Integer minAllowed,
        @Schema(description = "새 그룹 version", example = "1") Long version
) {
}
