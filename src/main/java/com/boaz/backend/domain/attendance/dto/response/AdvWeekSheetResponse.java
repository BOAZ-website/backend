package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.AdvWeekState;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** ADV 출석부 주차 조회(ATT-41, {@code week_id} 있음). 삭제한 팀은 뺀다. */
public record AdvWeekSheetResponse(
        @Schema(description = "반기") BaseSheetResponse.Season season,
        @Schema(description = "공통 주차") Week week,
        @Schema(description = "ADV 리더 입력 시작 주차. 휴강을 건너뛴 ADV 활동 주차 번호", nullable = true, example = "4")
        Integer advLeaderEntryFromWeekNo,
        @Schema(description = "위 번호가 지금 가리키는 공통 주차. 번호가 없거나 그 번호의 주차가 없으면 null", nullable = true)
        EntryWeek advLeaderEntryFromWeek,
        @Schema(description = "입력 구간. 휴강 주차는 바로 앞 ADV 활동 주차 번호로 정한다", example = "LEADER_SUBMISSION")
        AdvWeekState.EntryMode entryMode,
        @Schema(description = "이 화면에서 고를 수 있는 출결 상태(ADV 8종)") List<AttendanceRecord.Status> allowedStatuses,
        @Schema(description = "ADV 팀. 부문 → 이름 순") List<Team> teams
) implements AdvSheetResponse {

    public record Week(
            @Schema(description = "공통 주차 id", example = "104") Long weekId,
            @Schema(description = "반기 공통 주차 번호", example = "4") Integer weekNo,
            @Schema(description = "소속 기간", example = "VACATION") SeasonPeriod.Type periodType,
            @Schema(description = "기간 안 주차 번호", example = "4") Integer periodWeekNo,
            @Schema(description = "주차 시작일", example = "2026-07-27") LocalDate startDate,
            @Schema(description = "주차 종료일", example = "2026-08-02") LocalDate endDate,
            @Schema(description = "공통 무효 주차(휴강). true여도 실제로 활동한 팀은 직접 입력할 수 있다") boolean isVoid,
            @Schema(description = "이번 주인지(Asia/Seoul)") boolean isCurrent,
            @Schema(description = "마감 여부. 지금이 종료일 다음 날 00:00(Asia/Seoul) 이후") boolean isClosed
    ) {
    }

    public record EntryWeek(
            @Schema(description = "공통 주차 id", example = "104") Long weekId,
            @Schema(description = "반기 공통 주차 번호", example = "4") Integer weekNo
    ) {
    }

    public record Team(
            @Schema(description = "팀 id", example = "20") Long groupId,
            @Schema(description = "팀 이름", example = "ADV 1팀") String name,
            @Schema(description = "팀 부문", example = "ENGINEERING") Track track,
            @Schema(description = "ADV 실질 주차 번호. ADV 1주차 전·휴강 주차면 null", nullable = true) Integer activityWeekNo,
            @Schema(description = "팀·주차 출석부. 부문 입력 주차의 기록은 부문 출석부에 있다") Session session,
            @Schema(description = "팀장 제출. 미제출이면 하위 필드가 모두 null") Submission submission,
            @Schema(description = "운영지원팀이 팀 화면에서 직접 입력할 수 있는지. 반기 ACTIVE, 팀 입력 주차, 승인 대기 제출 없음. "
                    + "미래·휴강 주차도 같다")
            boolean canDirectEdit,
            @Schema(description = "직접 입력할 수 없는 이유. SEASON_ARCHIVED, SEASON_NOT_ACTIVE, ADV_TRACK_ENTRY_WEEK, "
                    + "SUBMISSION_PENDING. "
                    + "입력할 수 있으면 null", nullable = true) String directEditBlockedReason,
            @Schema(description = "이 주차가 팀 비대면인지(REMOTE 기록이 한 명 이상)") boolean isTeamRemote,
            @Schema(description = "반기 처음부터 이 주차까지 팀 비대면 횟수") int teamRemoteCount,
            @Schema(description = "팀원 기준 집계") Summary summary,
            @Schema(description = "팀원. 기수 내림차순 → 이름 → 동명이인 표시 순") List<Member> members
    ) {
    }

    public record Session(
            @Schema(description = "팀 출석부 id. 아직 없거나 부문 입력 주차면 null", nullable = true) Long sessionId,
            @Schema(description = "진행일. ADV는 주차 단위라 항상 null", nullable = true) LocalDate heldOn
    ) {
    }

    public record Submission(
            @Schema(description = "제출 id", nullable = true, example = "701") Long submissionId,
            @Schema(description = "제출 상태. 미제출이면 null", nullable = true) AttendanceSubmission.Status status,
            @Schema(description = "제출 version", nullable = true) Long version,
            @Schema(description = "제출 일시(+09:00)", nullable = true, example = "2026-08-01T21:10:00+09:00")
            OffsetDateTime submittedAt
    ) {
    }

    public record Summary(
            @Schema(description = "팀원 수") int totalCount,
            @Schema(description = "공식 기록이 있는 인원") int recordedCount,
            @Schema(description = "공식 기록이 없는 인원") int unrecordedCount,
            @Schema(description = "마감 뒤 미제출로 결석 계산된 인원") int missingSubmissionCount,
            @Schema(description = "공식 기록의 상태별 인원. allowed_statuses 순서, 0명인 상태는 뺌")
            List<BaseSheetResponse.StatusCount> statusCounts
    ) {
    }

    public record Member(
            @Schema(description = "등록 id", example = "203") Long enrollmentId,
            @Schema(description = "회원 id", example = "3") Long memberId,
            @Schema(description = "이름", example = "이서연") String name,
            @Schema(description = "동명이인 표시값", nullable = true) String nameSuffix,
            @Schema(description = "기수", example = "27") Integer term,
            @Schema(description = "휴동 여부") Boolean isOnLeave,
            @Schema(description = "병행 포기일. 병행 부문 팀에서만 주고, 포기하지 않았으면 null", nullable = true)
            LocalDate parallelQuitOn,
            @Schema(description = "공식 기록. 미기록이면 null", nullable = true) BaseSheetResponse.Record record,
            @Schema(description = "표시·집계용 상태. 기록이 있으면 그 상태, 마감 뒤 미제출이면 UNEXCUSED_ABSENCE, 그 밖에는 null",
                    nullable = true) AttendanceRecord.Status effectiveStatus,
            @Schema(description = "마감 뒤 미제출로 결석 계산됐는지") boolean isMissingSubmission
    ) {
    }
}
