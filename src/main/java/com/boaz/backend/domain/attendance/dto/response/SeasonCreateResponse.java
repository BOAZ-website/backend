package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 반기 확정(ATT-03) 결과 요약. FE가 반기 상세(ATT-02)를 다시 부르지 않아도 결과를 표시할 수 있게 한다. */
public record SeasonCreateResponse(
        @Schema(description = "확정한 반기 id", example = "1") Long id,
        @Schema(description = "반기 이름", example = "26-2") String name,
        @Schema(description = "연도", example = "2026") Integer year,
        @Schema(description = "반기", example = "H2") ActivitySeason.Half half,
        @Schema(description = "항상 DRAFT", example = "DRAFT") ActivitySeason.Status status,
        @Schema(description = "만든 공통 주차 수", example = "22") Integer totalWeekCount,
        @Schema(description = "휴강으로 저장한 주차. week_no 오름차순") List<SeasonDetailResponse.VoidWeek> voidWeeks,
        @Schema(description = "활동별 표시 1주차") SeasonDetailResponse.FirstWeeks firstWeeks,
        @Schema(description = "ADV 리더 입력 시작 주차(ADV 활동 주차 번호). 항상 4, ADV 4주차가 없으면 null",
                example = "4", nullable = true) Integer advLeaderEntryFromWeekNo,
        @Schema(description = "위 번호가 가리키는 공통 주차. 번호가 null이면 null", nullable = true)
        SeasonDetailResponse.EntryWeek advLeaderEntryFromWeek,
        @Schema(description = "만든 명단의 기수·구분별 인원. term 내림차순 → season_role")
        List<RosterCountResponse> rosterSummary
) {
}
