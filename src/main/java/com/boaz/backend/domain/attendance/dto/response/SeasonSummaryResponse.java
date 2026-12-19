package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/** 반기 목록(ATT-01)의 한 행. */
public record SeasonSummaryResponse(
        @Schema(description = "반기 id", example = "1") Long id,
        @Schema(description = "반기 이름. YY-N 형식", example = "26-2") String name,
        @Schema(description = "연도", example = "2026") Integer year,
        @Schema(description = "반기", example = "H2") ActivitySeason.Half half,
        @Schema(description = "상태", example = "ACTIVE") ActivitySeason.Status status,
        @Schema(description = "BASE 기수", example = "28") Integer baseTerm,
        @Schema(description = "ADV 기수", example = "27") Integer advTerm,
        @Schema(description = "반기 전체 시작일. 방학·학기 기간의 가장 이른 시작일", example = "2026-07-06")
        LocalDate startDate,
        @Schema(description = "반기 전체 종료일. 방학·학기 기간의 가장 늦은 종료일", example = "2026-12-13")
        LocalDate endDate,
        @Schema(description = "반기 설정 수정·삭제 가능 여부. DRAFT일 때만 true") boolean isEditable
) {
}
