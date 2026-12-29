package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/** HOST ADV 주차 제출(ATT-69)의 결과. */
public record AdvLeaderSubmissionResponse(
        @Schema(description = "제출 id. 재제출이면 같은 id", example = "701") Long submissionId,
        @Schema(description = "제출 상태. 항상 PENDING") AttendanceSubmission.Status status,
        @Schema(description = "새 version. 첫 제출 0, 재제출마다 1 증가", example = "0") Long version,
        @Schema(description = "제출 일시(+09:00)", example = "2026-07-31T21:10:00+09:00") OffsetDateTime submittedAt,
        @Schema(description = "진행일. ADV는 주차 단위라 항상 null", nullable = true) LocalDate heldOn,
        @Schema(description = "저장한 항목 수", example = "2") int itemCount,
        @Schema(description = "현재 증빙") AdvLeaderWeekResponse.Evidences evidences
) {
}
