package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/** HOST 스터디 회차 제출(ATT-71) 응답. */
public record StudyLeaderSubmissionResponse(
        @Schema(description = "제출 id. 재제출이면 같은 id", example = "704") Long submissionId,
        @Schema(description = "제출 상태. 항상 PENDING") AttendanceSubmission.Status status,
        @Schema(description = "새 version. 첫 제출 0, 재제출마다 1 증가", example = "0") Long version,
        @Schema(description = "회차 번호", example = "1") int roundNo,
        @Schema(description = "진행일. 일반은 제출한 값, 멘멘은 서버가 정한 날짜", example = "2026-07-31") LocalDate heldOn,
        @Schema(description = "진행일이 속한 주차") StudyRoundsResponse.RoundWeek week,
        @Schema(description = "제출 일시(+09:00)", example = "2026-07-31T22:00:00+09:00") OffsetDateTime submittedAt,
        @Schema(description = "저장한 항목 수", example = "1") int itemCount,
        @Schema(description = "현재 증빙") AdvLeaderWeekResponse.Evidences evidences
) {
}
