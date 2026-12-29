package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** 제출 상세(ATT-44). */
public record SubmissionDetailResponse(
        @Schema(description = "제출 id", example = "701") Long submissionId,
        @Schema(description = "제출 상태") AttendanceSubmission.Status status,
        @Schema(description = "승인할 수 있는 상태인지(PENDING). 권한과 무관") boolean isReviewable,
        @Schema(description = "제출 version. 승인(ATT-46)에 보낸다", example = "0") Long version,
        @Schema(description = "그룹") Group group,
        @Schema(description = "제출 주차") Week week,
        @Schema(description = "스터디 회차. ADV면 null", nullable = true) Integer roundNo,
        @Schema(description = "진행일. ADV는 주차 단위라 null", nullable = true) LocalDate heldOn,
        @Schema(description = "제출 계정") Account submittedBy,
        @Schema(description = "제출 일시(+09:00)", example = "2026-08-01T21:10:00+09:00") OffsetDateTime submittedAt,
        @Schema(description = "마감 뒤 제출(지각 제출)인지") boolean isLate,
        @Schema(description = "승인 계정. 승인 전이면 null", nullable = true) Account reviewedBy,
        @Schema(description = "승인 일시(+09:00). 승인 전이면 null", nullable = true) OffsetDateTime reviewedAt,
        @Schema(description = "직접 입력 기록과 충돌하는 항목 수. 0보다 크면 승인에 overwrite=true가 필요", example = "1")
        int directConflictCount,
        @Schema(description = "제출 항목. 스터디는 출결 행 → 이름, ADV는 이름 순") List<Item> items,
        @Schema(description = "현재 증빙") Evidences evidences
) {

    public record Group(
            @Schema(description = "그룹 id", example = "20") Long groupId,
            @Schema(description = "그룹 이름", example = "ADV 1팀") String name,
            @Schema(description = "그룹 종류") ActivityGroup.GroupType groupType,
            @Schema(description = "스터디 종류. ADV면 null", nullable = true) ActivityGroup.StudyKind studyKind
    ) {
    }

    public record Week(
            @Schema(description = "공통 주차 id", example = "104") Long weekId,
            @Schema(description = "공통 주차 번호", example = "4") Integer weekNo,
            @Schema(description = "그룹 실질 주차 번호. 활동 1주차 전·휴강 주차면 null", nullable = true, example = "4")
            Integer activityWeekNo,
            @Schema(description = "주차 시작일", example = "2026-07-27") LocalDate startDate,
            @Schema(description = "주차 종료일", example = "2026-08-02") LocalDate endDate
    ) {
    }

    public record Account(
            @Schema(description = "계정 id", example = "901") Long adminId,
            @Schema(description = "계정 이름", example = "박지훈") String name
    ) {
    }

    public record Item(
            @Schema(description = "항목 id", example = "801") Long itemId,
            @Schema(description = "ADV는 ADV, 스터디는 R{round_no}:{study_row}", example = "ADV") String slotKey,
            @Schema(description = "스터디 출결 행. ADV면 null", nullable = true) AttendanceSession.StudyRow studyRow,
            @Schema(description = "등록 id", example = "203") Long enrollmentId,
            @Schema(description = "회원 id", example = "3") Long memberId,
            @Schema(description = "이름", example = "이서연") String name,
            @Schema(description = "동명이인 표시", nullable = true) String nameSuffix,
            @Schema(description = "제출한 출결 상태") AttendanceRecord.Status status,
            @Schema(description = "같은 위치의 현재 공식 기록. 없으면 null", nullable = true) ExistingRecord existingRecord,
            @Schema(description = "직접 입력 기록과 충돌하는지. 기존 기록이 DIRECT이고 상태가 다름") boolean hasDirectConflict
    ) {
    }

    public record ExistingRecord(
            @Schema(description = "기록 id", example = "622") Long recordId,
            @Schema(description = "현재 상태") AttendanceRecord.Status status,
            @Schema(description = "기록 출처") AttendanceRecord.Source source,
            @Schema(description = "기록 version", example = "0") Long version
    ) {
    }

    public record Evidences(
            @Schema(description = "현재 사진. 없으면 null", nullable = true) Evidence photo,
            @Schema(description = "현재 PDF. 없으면 null", nullable = true) Evidence pdf
    ) {
    }

    public record Evidence(
            @Schema(description = "증빙 id", example = "901") Long evidenceId,
            @Schema(description = "MIME 형식", example = "image/png") String contentType,
            @Schema(description = "바이트", example = "2097152") Long fileSize,
            @Schema(description = "올린 일시(+09:00)", example = "2026-08-01T21:10:00+09:00") OffsetDateTime uploadedAt,
            @Schema(description = "5분 동안 유효한 조회 URL. 보관 기간이 지나 파일이 없으면 null", nullable = true) String url,
            @Schema(description = "URL 만료 일시(+09:00). url이 null이면 null", nullable = true) OffsetDateTime urlExpiresAt,
            @Schema(description = "보관 기간이 지나 파일이 없는지") boolean isExpired
    ) {
    }
}
