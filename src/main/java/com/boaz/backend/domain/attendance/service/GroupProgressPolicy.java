package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;

/**
 * 그룹 진행 상태(시작 전·진행 중·종료) 판정. 그룹 하나를 Java로 판정하는 {@link #progressOf}와 목록 쿼리에 넣는 JPQL 조건
 * {@link #IN_PROGRESS_JPQL}·{@link #NOT_ENDED_JPQL}이 같은 기준을 쓴다. 기준을 바꾸면 둘을 함께 바꾸고
 * {@code GroupProgressPolicyTest}의 경계일 케이스로 둘 다 확인한다.
 *
 * <ul>
 *   <li>시작 전: 반기가 DRAFT</li>
 *   <li>진행 중: 반기가 ACTIVE이고, ADV 팀이거나 스터디의 운영 기간 마지막 날이 오늘 이후(당일 포함)</li>
 *   <li>종료: 반기가 ARCHIVED이거나, 반기가 ACTIVE인 스터디의 운영 기간 마지막 날이 지남</li>
 * </ul>
 *
 * <p>스터디 운영 기간의 마지막 날은 학기 스터디면 {@code season_period.end_date}, 방학 스터디면
 * {@code activity_season.semester_study_start_on} 전날이다. 방학 스터디 마지막 주가 학기 첫 주에 걸쳐도 그 주를 운영하기
 * 때문이다(출결 담당 결정 2026-11-16, backend-docs {@code erd/attendance.md} activity_group). 운영 기간 시작 전이어도
 * 반기가 ACTIVE면 진행 중이다. 삭제된 그룹은 판정 대상이 아니므로 호출하는 쪽에서 거른다.
 *
 * <p>오늘 날짜는 {@code ClockConfig}의 Asia/Seoul {@link Clock}으로 구한다. 한 요청 안에서 Java 판정과 쿼리가 같은 날짜를
 * 쓰도록 {@link #today()}를 한 번 구해 둘 다에 넘긴다.
 */
@Component
@RequiredArgsConstructor
public class GroupProgressPolicy {

    private static final String SEASON_STATUS = "com.boaz.backend.domain.attendance.entity.ActivitySeason.Status.";
    private static final String PERIOD_TYPE = "com.boaz.backend.domain.attendance.entity.SeasonPeriod.Type.";
    private static final String GROUP_TYPE = "com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType.";

    private static final String STUDY_NOT_ENDED_JPQL = "((p.periodType = " + PERIOD_TYPE + "SEMESTER AND p.endDate >= :today)"
            + " OR (p.periodType = " + PERIOD_TYPE + "VACATION AND s.semesterStudyStartOn > :today))";

    /**
     * 진행 중 그룹 조건. 별칭은 {@code g}(ActivityGroup), {@code s}(그룹의 ActivitySeason),
     * {@code p}(그룹의 SeasonPeriod, ADV 팀은 없으므로 LEFT JOIN)이고 파라미터 {@code :today}에 {@link #today()}를 넘긴다.
     */
    public static final String IN_PROGRESS_JPQL = "(s.status = " + SEASON_STATUS + "ACTIVE"
            + " AND (g.groupType = " + GROUP_TYPE + "ADV_TEAM OR " + STUDY_NOT_ENDED_JPQL + "))";

    /** 시작 전이거나 진행 중인 그룹 조건. 별칭과 파라미터는 {@link #IN_PROGRESS_JPQL}과 같다. */
    public static final String NOT_ENDED_JPQL = "(s.status = " + SEASON_STATUS + "DRAFT OR " + IN_PROGRESS_JPQL + ")";

    private final Clock clock;

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    public GroupProgress progressOf(ActivitySeason season, ActivityGroup group, SeasonPeriod period) {
        return progressOf(season, group, period, today());
    }

    /**
     * @param period 그룹의 기간. ADV 팀은 {@code null}이고 스터디는 {@code group.seasonPeriodId}의 기간이다.
     */
    public GroupProgress progressOf(ActivitySeason season, ActivityGroup group, SeasonPeriod period, LocalDate today) {
        checkSameGroup(season, group, period);
        return switch (season.getStatus()) {
            case DRAFT -> GroupProgress.NOT_STARTED;
            case ARCHIVED -> GroupProgress.ENDED;
            case ACTIVE -> group.getGroupType() == ActivityGroup.GroupType.ADV_TEAM
                    || !today.isAfter(lastOperatingDay(season, period))
                    ? GroupProgress.IN_PROGRESS : GroupProgress.ENDED;
        };
    }

    private static LocalDate lastOperatingDay(ActivitySeason season, SeasonPeriod period) {
        return switch (period.getPeriodType()) {
            case SEMESTER -> period.getEndDate();
            case VACATION -> season.getSemesterStudyStartOn().minusDays(1);
        };
    }

    private static void checkSameGroup(ActivitySeason season, ActivityGroup group, SeasonPeriod period) {
        if (!Objects.equals(group.getActivitySeasonId(), season.getId())) {
            throw new IllegalArgumentException("그룹의 반기가 아님: group=" + group.getId() + ", season=" + season.getId());
        }
        Long periodId = period == null ? null : period.getId();
        if (!Objects.equals(group.getSeasonPeriodId(), periodId)) {
            throw new IllegalArgumentException("그룹의 기간이 아님: group=" + group.getId() + ", period=" + periodId);
        }
    }
}
