package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import io.swagger.v3.oas.annotations.media.Schema;

/** 반기 활성화(ATT-05). */
public record SeasonActivateResponse(
        @Schema(description = "활성화한 반기 id", example = "1") Long id,
        @Schema(description = "반기 이름", example = "26-2") String name,
        @Schema(description = "연도", example = "2026") Integer year,
        @Schema(description = "반기", example = "H2") ActivitySeason.Half half,
        @Schema(description = "항상 ACTIVE", example = "ACTIVE") ActivitySeason.Status status,
        @Schema(description = "반기 설정 수정·삭제 가능 여부. 항상 false") boolean isEditable
) {
}
