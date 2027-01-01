package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.StudyDisplayStatus;
import com.boaz.backend.domain.attendance.service.StudyResult;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** 스터디 출결표(ATT-48). */
public record StudySheetResponse(
        @Schema(description = "그룹") Group group,
        @Schema(description = "고를 수 있는 출결 상태") List<AttendanceRecord.Status> allowedStatuses,
        @Schema(description = "그룹 회차 집계") Summary summary,
        @Schema(description = "구성원. 기수 내림차순 → 이름 순") List<Member> members,
        @Schema(description = "1회차부터 계획 회차까지 전체") List<Round> rounds,
        @Schema(description = "승인 대기 제출. 제출 시각 오름차순") List<PendingSubmission> pendingSubmissions
) {

    @Schema(name = "StudySheetGroup")
    public record Group(
            @Schema(description = "그룹 id", example = "21") Long groupId,
            @Schema(description = "그룹 이름", example = "멘멘 스터디 A") String name,
            @Schema(description = "스터디 종류", example = "MENMEN") ActivityGroup.StudyKind studyKind,
            @Schema(description = "멘멘 부문. 일반 스터디는 null", nullable = true, example = "ENGINEERING") Track track,
            @Schema(description = "스터디 기간 종류", example = "VACATION") SeasonPeriod.Type periodType,
            @Schema(description = "활동 1주차") GroupResponse.FirstWeek activityFirstWeek,
            @Schema(description = "반기 상태", example = "ACTIVE") ActivitySeason.Status seasonStatus
    ) {
    }

    @Schema(name = "StudySheetSummary")
    public record Summary(
            @Schema(description = "계획 회차 수", example = "7") int plannedSessions,
            @Schema(description = "출석률 기준 회차 수", example = "7") int evaluationCount,
            @Schema(description = "공식 인정 회차 수", example = "1") int confirmedRoundCount
    ) {
    }

    @Schema(name = "StudySheetMember")
    public record Member(
            @Schema(description = "등록 id", example = "201") Long enrollmentId,
            @Schema(description = "회원 id", example = "1") Long memberId,
            @Schema(description = "이름", example = "김민수") String name,
            @Schema(description = "동명이인 표시값", nullable = true) String nameSuffix,
            @Schema(description = "기수", example = "28") Integer term,
            @Schema(description = "반기 구분", example = "BASE") MemberEnrollment.SeasonRole seasonRole,
            @Schema(description = "출결 행. 멘멘은 MENMEN·CHINBA, 일반은 GENERAL") List<AttendanceSession.StudyRow> studyRows,
            @Schema(description = "인정된 출석 회차 수. 멘멘은 MENMEN 행만 센다", example = "1") int presentCount,
            @Schema(description = "결석 회차 수", example = "1") int absentCount,
            @Schema(description = "마감 뒤 미제출로 결석 계산한 회차 수", example = "1") int missingSubmissionCount,
            @Schema(description = "출석률(%)", example = "14.29") Double attendanceRate,
            @Schema(description = "이수 판정. 진행 중인 반기는 예상 판정", example = "FAIL") StudyResult studyResult
    ) {
    }

    @Schema(name = "StudySheetRound")
    public record Round(
            @Schema(description = "회차 번호", example = "1") int roundNo,
            @Schema(description = "회차 행 id. 없으면 null", nullable = true, example = "561") Long studyRoundId,
            @Schema(description = "진행일. 모르면 null", nullable = true, example = "2026-07-22") LocalDate heldOn,
            @Schema(description = "진행일의 주차. 진행일을 모르거나 놓일 주차가 없으면 null", nullable = true)
            StudyRoundsResponse.RoundWeek week,
            @Schema(description = "직접 입력(ATT-50)할 수 있는지. 권한은 보지 않는다") boolean canDirectEdit,
            @Schema(description = "그 주차가 마감됐는지. 주차가 없으면 false") boolean isClosed,
            @Schema(description = "표시 상태", example = "CONFIRMED") StudyDisplayStatus displayStatus,
            @Schema(description = "그 회차 제출. 미제출이면 하위 값이 모두 null")
            StudyRoundsResponse.RoundSubmission submission,
            @Schema(description = "칸. 구성원 → 출결 행 순") List<Cell> cells
    ) {
    }

    @Schema(name = "StudySheetCell")
    public record Cell(
            @Schema(description = "등록 id", example = "201") Long enrollmentId,
            @Schema(description = "출결 행", example = "MENMEN") AttendanceSession.StudyRow studyRow,
            @Schema(description = "출석부 id. 없으면 null", nullable = true, example = "541") Long sessionId,
            @Schema(description = "공식 기록. 미기록이면 null", nullable = true) BaseSheetResponse.Record record,
            @Schema(description = "이 칸의 가장 최근 변경 사유. 기록을 지운 칸도 준다. 없으면 null", nullable = true) String reason,
            @Schema(description = "표시·집계용 상태. 마감 뒤 미제출이면 ABSENT_STUDY", nullable = true, example = "PRESENT")
            AttendanceRecord.Status effectiveStatus,
            @Schema(description = "마감 뒤 미제출로 결석 계산했는지") boolean isMissingSubmission
    ) {
    }

    @Schema(name = "StudySheetPendingSubmission")
    public record PendingSubmission(
            @Schema(description = "제출 id", example = "705") Long submissionId,
            @Schema(description = "회차 번호", example = "3") Integer roundNo,
            @Schema(description = "제출 계정") SubmissionDetailResponse.Account submittedBy,
            @Schema(description = "제출 시각", example = "2026-07-31T21:10:00+09:00") OffsetDateTime submittedAt,
            @Schema(description = "제출 version", example = "1") Long version
    ) {
    }
}
