package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** 반기 설정 미리보기(ATT-82). 저장하지 않은 계산 결과라 주차 id가 없다. */
public record SeasonPreviewResponse(
        @Schema(description = "name에서 파싱한 연도", example = "2026") Integer year,
        @Schema(description = "요청의 반기", example = "H2") ActivitySeason.Half half,
        @Schema(description = "기존 반기와 겹치는 항목. 확정하면 409가 나는 상황") Conflicts conflicts,
        @Schema(description = "공통 주차 수", example = "22") Integer totalWeekCount,
        @Schema(description = "공통 주차. week_no 오름차순") List<Week> weeks,
        @Schema(description = "활동별 표시 1주차") FirstWeeks firstWeeks,
        @Schema(description = "확정 때 넣을 ADV 리더 입력 시작 주차(ADV 활동 주차 번호). ADV 4주차가 없으면 null",
                example = "4", nullable = true) Integer advLeaderEntryFromWeekNo,
        @Schema(description = "기수·구분별 인원. term 내림차순 → season_role") List<RosterCountResponse> rosterSummary,
        @Schema(description = "자동 명단 대상. season_role → term 내림차순 → 이름") List<RosterMember> rosterMembers
) {

    public record Conflicts(
            @Schema(description = "같은 year·half 반기가 있는지. 확정 시 409 DUPLICATE_ACTIVITY_SEASON")
            boolean duplicateYearHalf,
            @Schema(description = "같은 base_term 반기가 있는지. 확정 시 409 DUPLICATE_BASE_TERM")
            boolean duplicateBaseTerm
    ) {
    }

    public record Week(
            @Schema(description = "반기 전체 주차 번호", example = "12") Integer weekNo,
            @Schema(description = "소속 기간", example = "SEMESTER") SeasonPeriod.Type periodType,
            @Schema(description = "기간 안 주차 번호", example = "5") Integer periodWeekNo,
            @Schema(description = "주차 시작일(월요일)", example = "2026-09-28") LocalDate startDate,
            @Schema(description = "주차 종료일(일요일)", example = "2026-10-04") LocalDate endDate,
            @Schema(description = "휴강 여부") boolean isVoid,
            @Schema(description = "활동별 실질 주차 번호") ActivityWeekNosResponse activityWeekNos
    ) {
    }

    public record FirstWeeks(WeekNoRef base, WeekNoRef adv, WeekNoRef vacationStudy, WeekNoRef semesterStudy) {
    }

    public record WeekNoRef(@Schema(description = "공통 주차 번호", example = "1") Integer weekNo) {
    }

    public record RosterMember(
            @Schema(description = "회원 id", example = "1") Long memberId,
            @Schema(description = "이름", example = "김민수") String name,
            @Schema(description = "동명이인 표시값", nullable = true) String nameSuffix,
            @Schema(description = "기수", example = "28") Integer term,
            @Schema(description = "부문", example = "ENGINEERING") Track track,
            @Schema(description = "자동 배정 구분", example = "BASE") MemberEnrollment.SeasonRole seasonRole
    ) {
    }
}
