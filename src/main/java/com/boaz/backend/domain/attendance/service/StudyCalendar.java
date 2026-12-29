package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Activity;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 스터디 그룹 하나의 날짜 계산: 운영 기간, 멘멘 회차가 놓이는 주차와 진행일, 실질 주차 번호, 마감. 회차를 다루는 조회·입력·제출·승인이
 * 같은 계산을 쓰도록 한곳에 둔다. DB를 읽지 않는다.
 *
 * <ul>
 *     <li>운영 기간: 학기 스터디는 학기 기간, 방학 스터디는 방학 기간 시작일부터 학기 스터디 시작일 전날까지다</li>
 *     <li>멘멘 n회차의 주차: 방학 스터디 활동 주차 번호가 n인 공통 주차. 휴강이 끼면 뒤로 밀리고, 밀려서 놓일 주차가 없을 수 있다</li>
 *     <li>멘멘 진행일: 그 주차에서 그룹 부문의 BASE 활동 요일</li>
 * </ul>
 */
final class StudyCalendar {

    private final StoredSeasonSchedule stored;
    private final ActivityGroup group;
    private final SeasonPeriod period;
    private final DayOfWeek menmenDay;
    private final LocalDate today;

    private StudyCalendar(StoredSeasonSchedule stored, ActivityGroup group, DayOfWeek menmenDay, LocalDate today) {
        this.stored = stored;
        this.group = group;
        this.period = stored.periodById().get(group.getSeasonPeriodId());
        this.menmenDay = menmenDay;
        this.today = today;
    }

    /** @param weekdays 반기의 부문별 BASE 활동 요일. 멘멘만 쓴다 */
    static StudyCalendar of(StoredSeasonSchedule stored, ActivityGroup group, Collection<SeasonBaseWeekday> weekdays,
                            LocalDate today) {
        DayOfWeek day = weekdays.stream().filter(w -> w.getTrack() == group.getTrack())
                .map(SeasonBaseWeekday::getDayOfWeek).findFirst().orElse(null);
        return new StudyCalendar(stored, group, day, today);
    }

    boolean isMenmen() {
        return group.getStudyKind() == ActivityGroup.StudyKind.MENMEN;
    }

    LocalDate today() {
        return today;
    }

    SeasonPeriod.Type periodType() {
        return period.getPeriodType();
    }

    LocalDate operationStart() {
        return period.getStartDate();
    }

    LocalDate operationEnd() {
        return operationEnd(period.getPeriodType(), period.getEndDate(), stored.season().getSemesterStudyStartOn());
    }

    /** 반기 수정(ATT-04)도 바꿀 기간으로 같은 계산을 한다. */
    static LocalDate operationEnd(SeasonPeriod.Type type, LocalDate periodEnd, LocalDate semesterStudyStartOn) {
        return type == SeasonPeriod.Type.VACATION ? semesterStudyStartOn.minusDays(1) : periodEnd;
    }

    boolean isOperationEnded() {
        return today.isAfter(operationEnd());
    }

    /** 활동 1주차. */
    Optional<Week> firstWeek() {
        return stored.schedule().firstWeek(periodType() == SeasonPeriod.Type.VACATION
                ? Activity.VACATION_STUDY : Activity.SEMESTER_STUDY);
    }

    /** 운영 기간 안의 날짜가 속한 공통 주차. 운영 기간 밖이거나 기간 사이 빈 주면 빈 값이다. */
    Optional<Week> operatingWeekOf(LocalDate date) {
        return date.isBefore(operationStart()) || date.isAfter(operationEnd()) ? Optional.empty() : weekOf(date);
    }

    Optional<Week> weekOf(LocalDate date) {
        return stored.weekContaining(date);
    }

    Week weekById(Long weekId) {
        SeasonWeek row = stored.weeks().stream().filter(w -> w.getId().equals(weekId)).findFirst().orElseThrow();
        return stored.schedule().weeks().stream().filter(w -> w.weekNo() == row.getWeekNo()).findFirst().orElseThrow();
    }

    Long weekId(Week week) {
        return stored.stored(week.weekNo()).getId();
    }

    /** 멘멘 회차가 놓이는 주차. 휴강으로 밀려 방학 안에 놓일 주차가 없으면 빈 값이다. */
    Optional<Week> menmenWeek(int roundNo) {
        return stored.schedule().weeks().stream()
                .filter(w -> Integer.valueOf(roundNo)
                        .equals(stored.schedule().activityWeekNos(w.weekNo()).vacationStudy()))
                .findFirst();
    }

    /**
     * 계획 회차 가운데 휴강이 없었다면 놓일 주차가 있었는데 휴강으로 밀려 없어진 멘멘 회차 수. 멘멘이 아니면 0이다. 휴강이 없어도 방학이
     * 짧아 놓일 주차가 없는 회차는 세지 않는다.
     */
    int menmenRoundsLostToVoidWeeks(int plannedSessions) {
        Week first = firstWeek().orElse(null);
        if (!isMenmen() || first == null) {
            return 0;
        }
        List<Week> weeks = stored.schedule().weeks().stream()
                .filter(w -> w.weekNo() >= first.weekNo() && w.periodType() == SeasonPeriod.Type.VACATION).toList();
        int playable = (int) weeks.stream().filter(w -> !w.isVoid()).count();
        return Math.min(plannedSessions, weeks.size()) - Math.min(plannedSessions, playable);
    }

    /** 그 주차의 멘멘 진행일. */
    LocalDate menmenDate(Week week) {
        if (menmenDay == null) {
            throw new IllegalStateException("반기의 BASE 활동 요일이 없다: " + stored.season().getId() + ", " + group.getTrack());
        }
        return week.dateOf(menmenDay).orElseThrow();
    }

    /**
     * 그룹 실질 주차 번호: 활동 1주차부터 그 주차까지 휴강이 아닌 공통 주차 수. 휴강 주차와 활동 1주차 전은 null이다. 방학 스터디가
     * 학기 첫 주에 걸치면 이어서 센다.
     */
    Integer activityWeekNo(Week week) {
        Integer first = firstWeek().map(Week::weekNo).orElse(null);
        if (first == null || week.isVoid() || week.weekNo() < first) {
            return null;
        }
        return (int) stored.schedule().weeks().stream()
                .filter(w -> w.weekNo() >= first && w.weekNo() <= week.weekNo() && !w.isVoid()).count();
    }

    boolean isClosed(Week week) {
        return today.isAfter(week.endDate());
    }

    boolean isNotStarted(Week week) {
        return week.startDate().isAfter(today);
    }
}
