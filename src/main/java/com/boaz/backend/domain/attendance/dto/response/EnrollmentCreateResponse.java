package com.boaz.backend.domain.attendance.dto.response;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 반기 명단 추가(ATT-19). */
public record EnrollmentCreateResponse(
        @Schema(description = "만든(또는 재참여한) 명단 행. 요청 순서대로") List<Item> enrollments
) {

    /** ATT-18 명단 행과 같은 필드에 {@code is_rejoined}를 더한다. */
    public record Item(
            @JsonUnwrapped RosterResponse.Enrollment enrollment,
            @Schema(description = "등록 취소한 행을 되살렸는지") boolean isRejoined
    ) {
    }
}
