package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.StudyDisplayStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** 스터디 회차 목록(ATT-49). {@link RoundWeek}·{@link RoundSubmission}은 스터디 출결표(ATT-48)도 쓴다. */
public record StudyRoundsResponse(
        @Schema(description = "그룹 id", example = "22") Long groupId,
        @Schema(description = "스터디 종류", example = "GENERAL") ActivityGroup.StudyKind studyKind,
        @Schema(description = "스터디 기간 종류", example = "VACATION") SeasonPeriod.Type periodType,
        @Schema(description = "그룹 회차 집계") Summary summary,
        @Schema(description = "1회차부터 계획 회차까지 전체") List<Round> rounds
) {

    @Schema(name = "StudyRoundsSummary")
    public record Summary(
            @Schema(description = "계획 회차 수", example = "9") int plannedSessions,
            @Schema(description = "공식 인정 회차 수. 승인했거나 직접 입력으로 전원 완료한 회차", example = "2")
            int confirmedRoundCount
    ) {
    }

    @Schema(name = "StudyRoundsRound")
    public record Round(
            @Schema(description = "회차 번호", example = "1") int roundNo,
            @Schema(description = "회차 행 id. 없으면 null", nullable = true, example = "551") Long studyRoundId,
            @Schema(description = "진행일. 모르면 null", nullable = true, example = "2026-07-22") LocalDate heldOn,
            @Schema(description = "진행일의 주차. 진행일을 모르거나 놓일 주차가 없으면 null", nullable = true) RoundWeek week,
            @Schema(description = "그 주차가 마감됐는지. 주차가 없으면 false") boolean isClosed,
            @Schema(description = "표시 상태", example = "CONFIRMED") StudyDisplayStatus displayStatus,
            @Schema(description = "그 회차 제출. 미제출이면 하위 값이 모두 null") RoundSubmission submission
    ) {
    }

    @Schema(name = "StudyRoundWeek")
    public record RoundWeek(
            @Schema(description = "공통 주차 id", example = "103") Long weekId,
            @Schema(description = "공통 주차 번호", example = "3") Integer weekNo,
            @Schema(description = "그룹 실질 주차 번호. 휴강 주차와 활동 1주차 전은 null", nullable = true, example = "1")
            Integer activityWeekNo
    ) {
    }

    @Schema(name = "StudyRoundSubmission")
    public record RoundSubmission(
            @Schema(description = "제출 id", nullable = true, example = "704") Long submissionId,
            @Schema(description = "제출 상태", nullable = true, example = "CONFIRMED") AttendanceSubmission.Status status,
            @Schema(description = "제출 version", nullable = true, example = "1") Long version
    ) {
    }
}
