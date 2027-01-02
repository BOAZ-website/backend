package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.AdvWeekState;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** ADV 부문 출석 현황(ATT-85). {@code rows[].cells}는 {@code weeks}와 같은 순서·길이다. */
public record AdvTrackSheetResponse(
        @Schema(description = "반기") BaseSheetResponse.Season season,
        @Schema(description = "부문", example = "ENGINEERING") Track track,
        @Schema(description = "고를 수 있는 출결 상태(ADV 8종)") List<AttendanceRecord.Status> allowedStatuses,
        @Schema(description = "조회한 주차. week_id를 보내면 1개, 생략하면 반기 전체(week_no 오름차순)") List<Week> weeks,
        @Schema(description = "명단. 팀이 없는 회원도 있음. 병행 아님 → 기수 내림차순 → 이름 → 동명이인 표시 순") List<Row> rows
) {

    public record Week(
            @Schema(description = "공통 주차 id", example = "101") Long weekId,
            @Schema(description = "반기 공통 주차 번호", example = "1") Integer weekNo,
            @Schema(description = "ADV 실질 주차 번호. ADV 1주차 전·휴강 주차면 null", nullable = true) Integer activityWeekNo,
            @Schema(description = "소속 기간", example = "VACATION") SeasonPeriod.Type periodType,
            @Schema(description = "기간 안 주차 번호", example = "1") Integer periodWeekNo,
            @Schema(description = "주차 시작일", example = "2026-07-06") LocalDate startDate,
            @Schema(description = "주차 종료일", example = "2026-07-12") LocalDate endDate,
            @Schema(description = "공통 무효 주차(휴강). true여도 부문 입력 주차면 입력할 수 있다") boolean isVoid,
            @Schema(description = "이번 주인지(Asia/Seoul)") boolean isCurrent,
            @Schema(description = "마감 여부. 지금이 종료일 다음 날 00:00(Asia/Seoul) 이후") boolean isClosed,
            @Schema(description = "입력 구간. DIRECT면 이 화면에서, LEADER_SUBMISSION이면 팀 화면에서 입력")
            AdvWeekState.EntryMode entryMode,
            @Schema(description = "이 화면에서 입력할 수 있는지. 반기 ACTIVE, 부문 입력 주차. 계정 권한은 넣지 않음") boolean canEdit,
            @Schema(description = "입력할 수 없는 이유. SEASON_ARCHIVED, SEASON_NOT_ACTIVE, ADV_TEAM_ENTRY_WEEK. "
                    + "입력할 수 있으면 null", nullable = true) String editBlockedReason,
            @Schema(description = "명단 기준 집계") BaseSheetResponse.Summary summary
    ) {
    }

    public record Row(
            @Schema(description = "등록 id", example = "203") Long enrollmentId,
            @Schema(description = "회원 id", example = "3") Long memberId,
            @Schema(description = "이름", example = "이서연") String name,
            @Schema(description = "동명이인 표시값", nullable = true) String nameSuffix,
            @Schema(description = "기수", example = "27") Integer term,
            @Schema(description = "병행으로 이 부문 명단에 들어온 회원인지") boolean isParallel,
            @Schema(description = "휴동 여부") Boolean isOnLeave,
            @Schema(description = "병행 포기일. 병행 행에만 주고, 포기하지 않았으면 null", nullable = true)
            LocalDate parallelQuitOn,
            @Schema(description = "이 부문의 현재 소속 ADV 팀 id. 팀이 없으면 null", nullable = true, example = "20") Long groupId,
            @Schema(description = "현재 소속 팀 이름. 팀이 없으면 null", nullable = true, example = "ADV 1팀") String groupName,
            @Schema(description = "주차별 칸. weeks와 같은 순서·길이") List<Cell> cells
    ) {
    }

    public record Cell(
            @Schema(description = "이 칸의 주차 id", example = "101") Long weekId,
            @Schema(description = "공식 기록. 미기록이면 null. 부문 입력 주차는 부문 기록, 팀 입력 주차는 현재 소속 팀의 기록",
                    nullable = true) BaseSheetResponse.Record record,
            @Schema(description = "표시·집계용 상태. 기록이 있으면 그 상태, 마감 뒤 미제출이면 UNEXCUSED_ABSENCE, 그 밖에는 null",
                    nullable = true) AttendanceRecord.Status effectiveStatus,
            @Schema(description = "마감 뒤 미제출로 결석 계산됐는지. 부문 입력 주차는 항상 false") boolean isMissingSubmission,
            @Schema(description = "소속 팀·주차의 제출 상태. 미제출이거나 팀이 없거나 부문 입력 주차면 null", nullable = true)
            AttendanceSubmission.Status submissionStatus
    ) {
    }
}
