package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/** 현재 반기·주차(ATT-06). */
public record CurrentSeasonResponse(
        @Schema(description = "ACTIVE 반기. 없으면 null", nullable = true) Season season,
        @Schema(description = "오늘(Asia/Seoul)의 위치", example = "IN_WEEK") State state,
        @Schema(description = "오늘이 속한 기간. IN_WEEK가 아니면 null", nullable = true) SeasonPeriod.Type periodType,
        @Schema(description = "오늘이 속한 주차. IN_WEEK가 아니면 null", nullable = true) Week currentWeek,
        @Schema(description = "다음에 시작할 주차. BEFORE_SEASON·BETWEEN_PERIODS일 때만 채움", nullable = true)
        Week nextWeek
) {

    public enum State {
        @Schema(description = "ACTIVE 반기 없음") NO_ACTIVE_SEASON,
        @Schema(description = "첫 기간 시작 전") BEFORE_SEASON,
        @Schema(description = "기간 안 주차") IN_WEEK,
        @Schema(description = "방학·학기 사이 빈 주") BETWEEN_PERIODS,
        @Schema(description = "마지막 기간 종료 후") AFTER_SEASON
    }

    public record Season(
            @Schema(description = "반기 id", example = "1") Long seasonId,
            @Schema(description = "반기 이름", example = "26-2") String name,
            @Schema(description = "항상 ACTIVE", example = "ACTIVE") ActivitySeason.Status status
    ) {
    }

    public record Week(
            @Schema(description = "공통 주차 id", example = "104") Long weekId,
            @Schema(description = "공통 주차 번호", example = "4") Integer weekNo,
            @Schema(description = "소속 기간", example = "VACATION") SeasonPeriod.Type periodType,
            @Schema(description = "기간 안 주차 번호", example = "4") Integer periodWeekNo,
            @Schema(description = "주차 시작일(월요일)", example = "2026-07-27") LocalDate startDate,
            @Schema(description = "주차 종료일(일요일)", example = "2026-08-02") LocalDate endDate,
            @Schema(description = "공통 무효 주차 여부") boolean isVoid,
            @Schema(description = "이번 주인지. current_week는 true, next_week는 false") boolean isCurrent,
            @Schema(description = "마감 여부. 항상 false") boolean isClosed,
            @Schema(description = "활동별 실질 주차 번호") ActivityWeekNosResponse activityWeekNos,
            @Schema(description = "그 주에 ADV HOST 입력이 열리는지") boolean isAdvLeaderEntryOpen
    ) {
    }

    public static CurrentSeasonResponse noActiveSeason() {
        return new CurrentSeasonResponse(null, State.NO_ACTIVE_SEASON, null, null, null);
    }
}
