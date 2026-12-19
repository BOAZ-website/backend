package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.global.exception.ErrorCode;

/**
 * 주차 하나에 BASE 출결을 입력할 수 있는지와 막는 이유. 출석부 조회(ATT-37)의 {@code can_edit}·{@code edit_blocked_reason}과
 * BASE 저장(ATT-38)의 409가 같은 판정을 쓰도록 한곳에 둔다.
 *
 * <p>판정 순서는 ATT-38 에러 표 순서다: 종료 반기 → 진행 중이 아닌 반기 → BASE 1주차 전 주차 → 공통 무효 주차.
 * 휴강이면서 BASE 1주차 전인 주차는 {@code BASE_NOT_STARTED}다. 마감과 미래 주차는 막지 않는다.
 *
 * @param seasonStatus  반기 상태
 * @param beforeBaseStart BASE 1주차({@code base_start_on}이 속한 공통 주차)보다 앞선 주차인지. BASE 1주차가 없으면 true
 * @param voided        공통 무효 주차인지
 */
public record BaseWeekState(ActivitySeason.Status seasonStatus, boolean beforeBaseStart, boolean voided) {

    /** 반기 상태와 주차 계산기로 주차 하나의 상태를 만든다. */
    public static BaseWeekState of(ActivitySeason.Status seasonStatus, SeasonSchedule schedule,
                                   SeasonSchedule.Week week) {
        boolean beforeBaseStart = schedule.firstWeek(SeasonSchedule.Activity.BASE)
                .map(first -> week.weekNo() < first.weekNo()).orElse(true);
        return new BaseWeekState(seasonStatus, beforeBaseStart, week.isVoid());
    }

    /** 막는 이유. 입력할 수 있으면 null이다. */
    public ErrorCode blockedReason() {
        if (seasonStatus == ActivitySeason.Status.ARCHIVED) {
            return ErrorCode.SEASON_ARCHIVED;
        }
        if (seasonStatus != ActivitySeason.Status.ACTIVE) {
            return ErrorCode.SEASON_NOT_ACTIVE;
        }
        if (beforeBaseStart) {
            return ErrorCode.BASE_NOT_STARTED;
        }
        if (voided) {
            return ErrorCode.SEASON_WEEK_VOIDED;
        }
        return null;
    }
}
