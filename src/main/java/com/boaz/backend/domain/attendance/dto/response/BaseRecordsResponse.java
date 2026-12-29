package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.service.AttendanceRecordService;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** BASE 출결 입력 결과(ATT-38). 셀 충돌·검증 실패가 있어도 HTTP 200이고, 셀마다 {@code results}로 알린다. */
public record BaseRecordsResponse(
        @Schema(description = "출석부(없었으면 이번에 만듦)") Session session,
        @Schema(description = "저장 뒤 명단 기준 집계") BaseSheetResponse.Summary summary,
        @Schema(description = "셀별 결과. 요청 cells 순서") List<Result> results
) {

    public record Session(
            @Schema(description = "출석부 id", example = "501") Long sessionId,
            @Schema(description = "진행일(BASE 활동 날짜). 출석부가 있었으면 저장값", example = "2026-07-08") LocalDate heldOn
    ) {
    }

    public record Result(
            @Schema(description = "등록 id", example = "201") Long enrollmentId,
            @Schema(description = "CREATED, UPDATED, DELETED, UNCHANGED, CONFLICT, INVALID", example = "UPDATED")
            AttendanceRecordService.Result result,
            @Schema(description = "INVALID면 INVALID_INPUT_VALUE(스터디 결석을 출석으로 바꾸면 "
                    + "SUBMISSION_EVIDENCE_REQUIRED), CONFLICT면 OPTIMISTIC_LOCK_CONFLICT. 성공이면 null",
                    nullable = true) String errorCode,
            @Schema(description = "저장 결과, 또는 충돌이면 최신 기록. 미기록이면 null", nullable = true)
            BaseSheetResponse.Record record
    ) {
    }
}
