package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** HOST의 ADV 주차 입력 화면(ATT-68). */
public record AdvLeaderWeekResponse(
        @Schema(description = "ADV 팀") Group group,
        @Schema(description = "공통 주차") Week week,
        @Schema(description = "지금 제출(재제출)할 수 있는지. 마감 뒤에도 막지 않는다(지각 제출)") boolean canSubmit,
        @Schema(description = "제출할 수 없는 이유. LEADER_ENTRY_NOT_OPEN, WEEK_NOT_STARTED, "
                + "SUBMISSION_ALREADY_CONFIRMED. 제출할 수 있으면 null", nullable = true) String blockedReason,
        @Schema(description = "고를 수 있는 출결 상태(ADV 8종에서 인정결석을 뺀 7종)")
        List<AttendanceRecord.Status> allowedStatuses,
        @Schema(description = "이 팀·주차 제출. 미제출이면 하위 필드가 모두 null") Submission submission,
        @Schema(description = "현재 팀 구성원. 기수 내림차순 → 이름 → 동명이인 표시 순") List<Member> members,
        @Schema(description = "이 제출의 현재 증빙") Evidences evidences
) {

    public record Group(
            @Schema(description = "팀 id", example = "20") Long groupId,
            @Schema(description = "팀 이름", example = "ADV 1팀") String name,
            @Schema(description = "팀 부문", example = "ENGINEERING") Track track
    ) {
    }

    public record Week(
            @Schema(description = "공통 주차 id", example = "104") Long weekId,
            @Schema(description = "반기 공통 주차 번호", example = "4") Integer weekNo,
            @Schema(description = "ADV 실질 주차 번호. ADV 1주차 전·휴강 주차면 null", nullable = true, example = "4")
            Integer activityWeekNo,
            @Schema(description = "소속 기간", example = "VACATION") SeasonPeriod.Type periodType,
            @Schema(description = "기간 안 주차 번호", example = "4") Integer periodWeekNo,
            @Schema(description = "주차 시작일", example = "2026-07-27") LocalDate startDate,
            @Schema(description = "주차 종료일", example = "2026-08-02") LocalDate endDate,
            @Schema(description = "공통 무효 주차(휴강). true여도 실제로 활동했다면 제출할 수 있다") boolean isVoid,
            @Schema(description = "이번 주인지(Asia/Seoul)") boolean isCurrent,
            @Schema(description = "마감 여부. 지금이 종료일 다음 날 00:00(Asia/Seoul) 이후") boolean isClosed
    ) {
    }

    public record Submission(
            @Schema(description = "제출 id", nullable = true, example = "701") Long submissionId,
            @Schema(description = "제출 상태. 미제출이면 null", nullable = true) AttendanceSubmission.Status status,
            @Schema(description = "제출 version. 첫 제출 때는 null로 보낸다", nullable = true) Long version,
            @Schema(description = "제출 일시(+09:00)", nullable = true, example = "2026-08-01T21:10:00+09:00")
            OffsetDateTime submittedAt,
            @Schema(description = "마감 뒤 제출(지각 제출)인지. 미제출이면 null", nullable = true) Boolean isLate
    ) {
    }

    public record Member(
            @Schema(description = "등록 id", example = "203") Long enrollmentId,
            @Schema(description = "회원 id", example = "3") Long memberId,
            @Schema(description = "이름", example = "이서연") String name,
            @Schema(description = "동명이인 표시", nullable = true) String nameSuffix,
            @Schema(description = "기수", example = "27") Integer term,
            @Schema(description = "팀 배정일. 값이 없는 기존 회원은 null", example = "2026-07-27", nullable = true)
            LocalDate assignedOn,
            @Schema(description = "휴동 여부") Boolean isOnLeave,
            @Schema(description = "병행 포기일. 병행 부문 팀에서만 주고, 포기하지 않았으면 null", nullable = true)
            LocalDate parallelQuitOn,
            @Schema(description = "기존 제출 항목. 없으면 null", nullable = true) Item item
    ) {
    }

    public record Item(
            @Schema(description = "제출한 상태") AttendanceRecord.Status status
    ) {
    }

    public record Evidences(
            @Schema(description = "사진. 없으면 null", nullable = true) Evidence photo,
            @Schema(description = "PDF. 없으면 null", nullable = true) Evidence pdf
    ) {
    }

    public record Evidence(
            @Schema(description = "증빙 id", example = "901") Long evidenceId,
            @Schema(description = "MIME 형식", example = "image/png") String contentType,
            @Schema(description = "바이트", example = "2097152") Long fileSize,
            @Schema(description = "5분 동안 유효한 조회 URL. 브라우저에서 바로 열린다") String url,
            @Schema(description = "URL 만료 일시(+09:00)", example = "2026-08-02T09:05:00+09:00") OffsetDateTime urlExpiresAt
    ) {
    }
}
