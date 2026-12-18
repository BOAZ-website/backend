package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

/** 반기 상세(ATT-02). 반기 수정(ATT-04) 응답도 같은 형태다. */
public record SeasonDetailResponse(
        @Schema(description = "반기 id", example = "1") Long id,
        @Schema(description = "반기 이름. YY-N 형식", example = "26-2") String name,
        @Schema(description = "연도", example = "2026") Integer year,
        @Schema(description = "반기", example = "H2") ActivitySeason.Half half,
        @Schema(description = "상태", example = "ACTIVE") ActivitySeason.Status status,
        @Schema(description = "반기 설정 수정·삭제 가능 여부. DRAFT일 때만 true") boolean isEditable,
        @Schema(description = "BASE 기수", example = "28") Integer baseTerm,
        @Schema(description = "ADV 기수", example = "27") Integer advTerm,
        @Schema(description = "BASE 1주차 시작일", example = "2026-07-09") LocalDate baseStartOn,
        @Schema(description = "ADV 1주차 시작일", example = "2026-07-09") LocalDate advStartOn,
        @Schema(description = "방학 스터디 1주차 시작일", example = "2026-07-20") LocalDate vacationStudyStartOn,
        @Schema(description = "학기 스터디 1주차 시작일", example = "2026-09-07") LocalDate semesterStudyStartOn,
        @Schema(description = "BASE 부문별 활동 요일. 요일 순") List<BaseWeekday> baseWeekdays,
        @Schema(description = "활동별 1주차(시작일이 속한 공통 주차)") FirstWeeks firstWeeks,
        @Schema(description = "ADV 리더(HOST) 입력 시작 주차. ADV 활동 주차 번호. null이면 HOST 제출을 열지 않음",
                example = "4", nullable = true)
        Integer advLeaderEntryFromWeekNo,
        @Schema(description = "adv_leader_entry_from_week_no가 지금 가리키는 공통 주차. 없으면 null", nullable = true)
        EntryWeek advLeaderEntryFromWeek,
        @Schema(description = "적용 점수 규칙 버전") ScoreRuleSet scoreRuleSet,
        @Schema(description = "방학·학기 기간. 시작일 오름차순") List<Period> periods,
        @Schema(description = "반기 전체 주차 수", example = "22") Integer totalWeekCount,
        @Schema(description = "휴강 주차. week_no 오름차순, 최대 2개") List<VoidWeek> voidWeeks,
        @Schema(description = "기수·구분별 명단 인원. term 내림차순 → season_role 순") List<RosterCountResponse> rosterSummary
) {

    public record BaseWeekday(
            @Schema(description = "BASE 부문", example = "ANALYSIS") Track track,
            @Schema(description = "요일", example = "THURSDAY") DayOfWeek dayOfWeek
    ) {
    }

    /** 시작일이 공통 주차 밖이면(저장 데이터가 깨진 경우) 그 활동 값은 null이다. */
    public record FirstWeeks(WeekRef base, WeekRef adv, WeekRef vacationStudy, WeekRef semesterStudy) {
    }

    public record WeekRef(
            @Schema(description = "공통 주차 id", example = "101") Long weekId,
            @Schema(description = "공통 주차 번호", example = "1") Integer weekNo
    ) {
    }

    public record EntryWeek(
            @Schema(description = "공통 주차 id", example = "104") Long weekId,
            @Schema(description = "공통 주차 번호", example = "4") Integer weekNo,
            @Schema(description = "주차 시작일", example = "2026-07-27") LocalDate startDate,
            @Schema(description = "주차 종료일", example = "2026-08-02") LocalDate endDate
    ) {
    }

    public record ScoreRuleSet(
            @Schema(description = "점수 규칙 버전 id", example = "801") Long id,
            @Schema(description = "버전 이름", example = "Version 3") String name
    ) {
    }

    public record Period(
            @Schema(description = "기간 id", example = "11") Long id,
            @Schema(description = "기간 종류", example = "VACATION") SeasonPeriod.Type periodType,
            @Schema(description = "기간 시작일(월요일)", example = "2026-07-06") LocalDate startDate,
            @Schema(description = "기간 종료일(일요일)", example = "2026-08-23") LocalDate endDate,
            @Schema(description = "기간 안 공통 주차 수", example = "7") Integer weekCount
    ) {
    }

    public record VoidWeek(
            @Schema(description = "공통 주차 id", example = "112") Long weekId,
            @Schema(description = "공통 주차 번호", example = "12") Integer weekNo,
            @Schema(description = "소속 기간", example = "SEMESTER") SeasonPeriod.Type periodType,
            @Schema(description = "기간 안 주차 번호", example = "5") Integer periodWeekNo,
            @Schema(description = "주차 시작일", example = "2026-09-28") LocalDate startDate,
            @Schema(description = "주차 종료일", example = "2026-10-04") LocalDate endDate
    ) {
    }
}
