package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** BASE 출석부(ATT-37). {@code rows[].cells}는 {@code weeks}와 같은 순서·길이다. */
public record BaseSheetResponse(
        @Schema(description = "반기") Season season,
        @Schema(description = "부문", example = "ENGINEERING") Track track,
        @Schema(description = "이 화면에서 고를 수 있는 출결 상태(BASE 7종)") List<AttendanceRecord.Status> allowedStatuses,
        @Schema(description = "조회한 주차. week_id를 보내면 1개, 생략하면 반기 전체(week_no 오름차순)") List<Week> weeks,
        @Schema(description = "명단. 병행 아님 → 기수 내림차순 → 이름 → 동명이인 표시 순") List<Row> rows
) {

    public record Season(
            @Schema(description = "반기 id", example = "1") Long seasonId,
            @Schema(description = "반기 상태", example = "ACTIVE") ActivitySeason.Status status
    ) {
    }

    public record Week(
            @Schema(description = "공통 주차 id", example = "101") Long weekId,
            @Schema(description = "반기 공통 주차 번호", example = "1") Integer weekNo,
            @Schema(description = "BASE 실질 주차 번호. BASE 1주차 전·휴강 주차면 null", nullable = true)
            Integer activityWeekNo,
            @Schema(description = "소속 기간", example = "VACATION") SeasonPeriod.Type periodType,
            @Schema(description = "기간 안 주차 번호", example = "1") Integer periodWeekNo,
            @Schema(description = "주차 시작일(월요일)", example = "2026-07-06") LocalDate startDate,
            @Schema(description = "주차 종료일(일요일)", example = "2026-07-12") LocalDate endDate,
            @Schema(description = "공통 무효 주차(휴강)") boolean isVoid,
            @Schema(description = "이번 주인지(Asia/Seoul)") boolean isCurrent,
            @Schema(description = "마감 여부. 지금이 종료일 다음 날 00:00(Asia/Seoul) 이후") boolean isClosed,
            @Schema(description = "그 주차 출석부") Session session,
            @Schema(description = "입력할 수 있는지. 반기 ACTIVE, BASE 1주차 이후, 무효 주차 아님") boolean canEdit,
            @Schema(description = "입력할 수 없는 이유. SEASON_ARCHIVED, SEASON_NOT_ACTIVE, BASE_NOT_STARTED, "
                    + "SEASON_WEEK_VOIDED. 입력할 수 있으면 null", nullable = true) String editBlockedReason,
            @Schema(description = "명단 기준 집계") Summary summary
    ) {
    }

    public record Session(
            @Schema(description = "출석부 id. 아직 없으면 null", nullable = true) Long sessionId,
            @Schema(description = "BASE 활동 날짜. 출석부가 있으면 저장값(출석부를 만든 뒤 휴강이 된 주차 포함), 없으면 "
                    + "부문 활동 요일로 계산하고 BASE 1주차 전·무효 주차면 null", nullable = true) LocalDate heldOn
    ) {
    }

    public record Summary(
            @Schema(description = "명단 인원") int totalCount,
            @Schema(description = "기록이 있는 인원") int recordedCount,
            @Schema(description = "미기록 인원") int unrecordedCount,
            @Schema(description = "상태별 인원. allowed_statuses 순서, 0명인 상태는 뺌") List<StatusCount> statusCounts
    ) {
    }

    public record StatusCount(
            @Schema(description = "출결 상태") AttendanceRecord.Status status,
            @Schema(description = "인원") int count
    ) {
    }

    public record Row(
            @Schema(description = "등록 id", example = "201") Long enrollmentId,
            @Schema(description = "회원 id", example = "1") Long memberId,
            @Schema(description = "이름", example = "김민수") String name,
            @Schema(description = "동명이인 표시값", nullable = true) String nameSuffix,
            @Schema(description = "기수", example = "28") Integer term,
            @Schema(description = "병행으로 이 부문 명단에 들어온 회원인지") boolean isParallel,
            @Schema(description = "휴동 여부") Boolean isOnLeave,
            @Schema(description = "병행 포기일. 병행 행에만 주고, 포기하지 않았으면 null", nullable = true)
            LocalDate parallelQuitOn,
            @Schema(description = "주차별 칸. weeks와 같은 순서·길이") List<Cell> cells
    ) {
    }

    public record Cell(
            @Schema(description = "이 칸의 주차 id", example = "101") Long weekId,
            @Schema(description = "출결 기록. 미기록이면 null", nullable = true) Record record
    ) {
    }

    public record Record(
            @Schema(description = "기록 id", example = "601") Long recordId,
            @Schema(description = "출결 상태", example = "LATE") AttendanceRecord.Status status,
            @Schema(description = "입력 경로", example = "DIRECT") AttendanceRecord.Source source,
            @Schema(description = "동시 수정 값. BASE는 ATT-38, ADV는 팀 입력 주차면 ATT-42, 부문 입력 주차면 ATT-86에 보낸다", example = "1") Long version
    ) {
    }
}
