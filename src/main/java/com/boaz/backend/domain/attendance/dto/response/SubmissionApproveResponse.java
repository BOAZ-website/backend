package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** 제출 승인(ATT-46) 결과. */
public record SubmissionApproveResponse(
        @Schema(description = "제출 id", example = "701") Long submissionId,
        @Schema(description = "항상 CONFIRMED") AttendanceSubmission.Status status,
        @Schema(description = "새 제출 version", example = "1") Long version,
        @Schema(description = "승인 계정") SubmissionDetailResponse.Account reviewedBy,
        @Schema(description = "승인 일시(+09:00)", example = "2026-08-02T10:00:00+09:00") OffsetDateTime reviewedAt,
        @Schema(description = "만들거나 채운 스터디 회차. ADV면 null", nullable = true) StudyRound studyRound,
        @Schema(description = "반영한 출석부. ADV는 1개, 스터디는 출결 행마다 1개") List<Session> sessions,
        @Schema(description = "승인한 제출의 기록이 된 항목 수. 상태가 같아 그대로 둔 직접 입력 기록은 세지 않음", example = "2")
        int appliedRecordCount,
        @Schema(description = "덮어쓴 직접 입력 기록 수. overwrite=true일 때만 0보다 큼", example = "0")
        int overwrittenRecordCount
) {

    public record StudyRound(
            @Schema(description = "회차 id", example = "552") Long studyRoundId,
            @Schema(description = "회차 번호", example = "2") Integer roundNo,
            @Schema(description = "진행일", example = "2026-07-29") LocalDate heldOn
    ) {
    }

    public record Session(
            @Schema(description = "출석부 id", example = "532") Long sessionId,
            @Schema(description = "스터디 출결 행. ADV면 null", nullable = true) AttendanceSession.StudyRow studyRow
    ) {
    }
}
