package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/**
 * ADV 전체 주차 대시보드(ATT-41, {@code week_id} 생략). 읽기 전용이라 {@code version}과 직접 입력 가능 여부를 주지 않는다.
 * {@code rows[].cells}는 {@code weeks}와 같은 순서·길이다.
 */
public record AdvDashboardResponse(
        @Schema(description = "반기") BaseSheetResponse.Season season,
        @Schema(description = "ADV 출결 상태 8종") List<AttendanceRecord.Status> allowedStatuses,
        @Schema(description = "반기 전체 공통 주차. week_no 오름차순") List<Week> weeks,
        @Schema(description = "ADV 팀원. 두 팀에 속한 병행 회원은 팀마다 한 행") List<Row> rows
) implements AdvSheetResponse {

    public record Week(
            @Schema(description = "공통 주차 id", example = "104") Long weekId,
            @Schema(description = "반기 공통 주차 번호", example = "4") Integer weekNo,
            @Schema(description = "ADV 실질 주차 번호. ADV 1주차 전·휴강 주차면 null", nullable = true) Integer activityWeekNo,
            @Schema(description = "소속 기간", example = "VACATION") SeasonPeriod.Type periodType,
            @Schema(description = "기간 안 주차 번호", example = "4") Integer periodWeekNo,
            @Schema(description = "주차 시작일", example = "2026-07-27") LocalDate startDate,
            @Schema(description = "주차 종료일", example = "2026-08-02") LocalDate endDate,
            @Schema(description = "공통 무효 주차(휴강)") boolean isVoid,
            @Schema(description = "마감 여부. 지금이 종료일 다음 날 00:00(Asia/Seoul) 이후") boolean isClosed,
            @Schema(description = "미래 주차인지. 시작일이 오늘(Asia/Seoul)보다 뒤") boolean isFuture
    ) {
    }

    public record Row(
            @Schema(description = "등록 id", example = "204") Long enrollmentId,
            @Schema(description = "회원 id", example = "4") Long memberId,
            @Schema(description = "이름", example = "박지훈") String name,
            @Schema(description = "동명이인 표시값", nullable = true) String nameSuffix,
            @Schema(description = "기수", example = "27") Integer term,
            @Schema(description = "휴동 여부") Boolean isOnLeave,
            @Schema(description = "병행 포기일. 병행 부문 팀에서만 주고, 포기하지 않았으면 null", nullable = true)
            LocalDate parallelQuitOn,
            @Schema(description = "소속 ADV 팀 id", example = "20") Long groupId,
            @Schema(description = "소속 팀 이름", example = "ADV 1팀") String groupName,
            @Schema(description = "팀 부문", example = "ENGINEERING") Track track,
            @Schema(description = "주차별 칸. weeks와 같은 순서·길이. ADV 1주차 전 주차는 모두 null·false") List<Cell> cells
    ) {
    }

    public record Cell(
            @Schema(description = "이 칸의 주차 id", example = "104") Long weekId,
            @Schema(description = "공식 기록 상태. 미기록이면 null", nullable = true) AttendanceRecord.Status status,
            @Schema(description = "표시·집계용 상태. 기록이 있으면 그 상태, 마감 뒤 미제출이면 UNEXCUSED_ABSENCE, 그 밖에는 null",
                    nullable = true) AttendanceRecord.Status effectiveStatus,
            @Schema(description = "마감 뒤 미제출로 결석 계산됐는지") boolean isMissingSubmission,
            @Schema(description = "그 팀·주차의 제출 상태. 미제출이면 null", nullable = true)
            AttendanceSubmission.Status submissionStatus
    ) {
    }
}
