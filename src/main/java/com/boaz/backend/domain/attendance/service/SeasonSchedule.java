package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 반기 공통 주차와 활동별 주차 번호 계산기. DB를 모르는 값 계산이라 미리보기(ATT-82)·확정(ATT-03)·수정(ATT-04)과
 * 조회(ATT-02·06·08)가 같이 쓴다. 미리보기와 확정이 같은 계산을 하도록 한곳에 둔다.
 *
 * <ul>
 *   <li>공통 주차는 방학·학기 기간을 월~일로 나눈다. 기간 사이 빈 주에는 주차가 없고, {@code week_no}는 반기 전체에 이어서 센다.</li>
 *   <li>활동 주차 번호는 활동 1주차(시작일이 속한 공통 주차)부터 그 주차까지 휴강이 아닌 공통 주차 수다. 휴강 주차와
 *       1주차 전 주차는 null이다. 방학 스터디는 방학 기간, 학기 스터디는 학기 기간 주차만 번호를 받는다.</li>
 *   <li>ADV 리더 입력 시작 주차는 ADV 활동 주차 번호로 저장한다. 휴강 주차는 바로 앞 ADV 활동 주차 번호로 열림을 판정한다.</li>
 * </ul>
 */
public final class SeasonSchedule {

    /** 반기 확정 때 넣는 ADV 리더 입력 시작 주차(ADV 활동 주차 번호). BE 6차 회의 3-2. */
    public static final int DEFAULT_ADV_LEADER_ENTRY_WEEK_NO = 4;

    /** 반기 전체 휴강 한도. BE 6차 회의 3-4 안 B. */
    public static final int VOID_WEEK_LIMIT = 2;

    public enum Activity { BASE, ADV, VACATION_STUDY, SEMESTER_STUDY }

    public record Period(SeasonPeriod.Type type, LocalDate startDate, LocalDate endDate) {
    }

    public record StartDates(LocalDate base, LocalDate adv, LocalDate vacationStudy, LocalDate semesterStudy) {

        LocalDate of(Activity activity) {
            return switch (activity) {
                case BASE -> base;
                case ADV -> adv;
                case VACATION_STUDY -> vacationStudy;
                case SEMESTER_STUDY -> semesterStudy;
            };
        }
    }

    /** 공통 주차 하나. {@code periodWeekNo}는 기간 첫 주차를 1로 센 순번이다. */
    public record Week(int weekNo, SeasonPeriod.Type periodType, int periodWeekNo,
                       LocalDate startDate, LocalDate endDate, boolean isVoid) {

        public boolean contains(LocalDate date) {
            return !date.isBefore(startDate) && !date.isAfter(endDate);
        }

        /** 이 주차 안에서 그 요일의 날짜(BASE 활동 날짜). 주차가 그 요일을 포함하지 않으면 빈 값이다. */
        public Optional<LocalDate> dateOf(DayOfWeek dayOfWeek) {
            LocalDate date = startDate.with(TemporalAdjusters.nextOrSame(dayOfWeek));
            return contains(date) ? Optional.of(date) : Optional.empty();
        }

        Week withVoid(boolean isVoid) {
            return new Week(weekNo, periodType, periodWeekNo, startDate, endDate, isVoid);
        }
    }

    public record ActivityWeekNos(Integer base, Integer adv, Integer vacationStudy, Integer semesterStudy) {
    }

    private final List<Week> weeks;
    private final Map<Activity, Week> firstWeeks = new EnumMap<>(Activity.class);
    private final Map<Integer, ActivityWeekNos> activityWeekNos = new HashMap<>();
    /** ADV 리더 입력 열림 판정용 번호. 휴강 주차는 바로 앞 ADV 활동 주차 번호다. */
    private final Map<Integer, Integer> advEntryJudgeNos = new HashMap<>();
    private final int advActivityWeekCount;

    private SeasonSchedule(List<Week> weeks, StartDates starts) {
        this.weeks = weeks.stream().sorted(Comparator.comparingInt(Week::weekNo)).toList();
        for (Activity activity : Activity.values()) {
            LocalDate start = starts.of(activity);
            this.weeks.stream().filter(w -> start != null && w.contains(start)).findFirst()
                    .ifPresent(w -> firstWeeks.put(activity, w));
        }
        Map<Activity, Map<Integer, Integer>> numbers = new EnumMap<>(Activity.class);
        numbers.put(Activity.BASE, number(Activity.BASE, w -> true));
        numbers.put(Activity.ADV, number(Activity.ADV, w -> true));
        numbers.put(Activity.VACATION_STUDY,
                number(Activity.VACATION_STUDY, w -> w.periodType() == SeasonPeriod.Type.VACATION));
        numbers.put(Activity.SEMESTER_STUDY,
                number(Activity.SEMESTER_STUDY, w -> w.periodType() == SeasonPeriod.Type.SEMESTER));
        for (Week week : this.weeks) {
            activityWeekNos.put(week.weekNo(), new ActivityWeekNos(
                    numbers.get(Activity.BASE).get(week.weekNo()),
                    numbers.get(Activity.ADV).get(week.weekNo()),
                    numbers.get(Activity.VACATION_STUDY).get(week.weekNo()),
                    numbers.get(Activity.SEMESTER_STUDY).get(week.weekNo())));
        }
        Week advFirst = firstWeeks.get(Activity.ADV);
        Integer last = null;
        for (Week week : this.weeks) {
            Integer adv = numbers.get(Activity.ADV).get(week.weekNo());
            if (adv != null) {
                last = adv;
                advEntryJudgeNos.put(week.weekNo(), adv);
            } else if (week.isVoid() && advFirst != null && week.weekNo() >= advFirst.weekNo() && last != null) {
                advEntryJudgeNos.put(week.weekNo(), last);
            }
        }
        this.advActivityWeekCount = last == null ? 0 : last;
    }

    /** 활동 1주차부터 휴강이 아닌 대상 주차에 1부터 번호를 매긴다. 번호가 없는 주차는 맵에 없다. */
    private Map<Integer, Integer> number(Activity activity, Predicate<Week> inScope) {
        Map<Integer, Integer> result = new HashMap<>();
        Week first = firstWeeks.get(activity);
        if (first == null) {
            return result;
        }
        int count = 0;
        for (Week week : weeks) {
            if (week.weekNo() < first.weekNo() || !inScope.test(week) || week.isVoid()) {
                continue;
            }
            result.put(week.weekNo(), ++count);
        }
        return result;
    }

    // ── 만들기 ──────────────────────────────────────────────────────

    /** 이미 만든 주차(저장된 주차 등)로 계산한다. 시작일 범위는 검사하지 않는다. 쓰기 전에는 {@link #validateStartDates}를 부른다. */
    public static SeasonSchedule of(List<Week> weeks, StartDates starts) {
        return new SeasonSchedule(weeks, starts);
    }

    /**
     * 방학·학기 기간으로 휴강 없는 공통 주차를 만든다. 기간은 종류별 하나씩, 월요일 시작·일요일 종료, 시작일 ≤ 종료일이어야 하고
     * 아니면 400 {@code INVALID_INPUT_VALUE}다. 두 기간이 하루라도 겹치면 400 {@code SEASON_PERIOD_OVERLAP}이다.
     */
    public static List<Week> generateWeeks(Collection<Period> periods) {
        validatePeriods(periods);
        List<Week> result = new ArrayList<>();
        int weekNo = 0;
        for (Period period : periods.stream().sorted(Comparator.comparing(Period::startDate)).toList()) {
            int periodWeekNo = 0;
            for (LocalDate start = period.startDate(); start.isBefore(period.endDate()); start = start.plusWeeks(1)) {
                result.add(new Week(++weekNo, period.type(), ++periodWeekNo, start, start.plusDays(6), false));
            }
        }
        return result;
    }

    private static void validatePeriods(Collection<Period> periods) {
        if (periods == null || periods.size() != SeasonPeriod.Type.values().length) {
            throw invalid();
        }
        Set<SeasonPeriod.Type> types = new HashSet<>();
        for (Period period : periods) {
            if (period == null || period.type() == null || period.startDate() == null || period.endDate() == null
                    || !types.add(period.type())
                    || period.startDate().getDayOfWeek() != DayOfWeek.MONDAY
                    || period.endDate().getDayOfWeek() != DayOfWeek.SUNDAY
                    || period.startDate().isAfter(period.endDate())) {
                throw invalid();
            }
        }
        List<Period> sorted = periods.stream().sorted(Comparator.comparing(Period::startDate)).toList();
        for (int i = 1; i < sorted.size(); i++) {
            if (!sorted.get(i).startDate().isAfter(sorted.get(i - 1).endDate())) {
                throw new CustomException(ErrorCode.SEASON_PERIOD_OVERLAP);
            }
        }
    }

    /**
     * 요청한 {@code week_no}를 휴강으로 표시한다. null·빈 목록이면 휴강이 없다. 2개를 넘으면 400
     * {@code SEASON_VOID_WEEK_LIMIT_EXCEEDED}, 중복·null·계산한 주차에 없는 번호는 400 {@code INVALID_INPUT_VALUE}다.
     */
    public static List<Week> markVoid(List<Week> weeks, Collection<Integer> voidWeekNos) {
        if (voidWeekNos == null || voidWeekNos.isEmpty()) {
            return weeks;
        }
        // List.of 같은 불변 목록은 contains(null)에서 NPE를 내므로 스트림으로 null을 찾는다.
        if (voidWeekNos.stream().anyMatch(Objects::isNull)) {
            throw invalid();
        }
        Set<Integer> requested = new HashSet<>(voidWeekNos);
        if (requested.size() != voidWeekNos.size()) {
            throw invalid();
        }
        if (requested.size() > VOID_WEEK_LIMIT) {
            throw new CustomException(ErrorCode.SEASON_VOID_WEEK_LIMIT_EXCEEDED);
        }
        Set<Integer> existing = new HashSet<>(weeks.stream().map(Week::weekNo).toList());
        if (!existing.containsAll(requested)) {
            throw invalid();
        }
        return weeks.stream().map(w -> w.withVoid(requested.contains(w.weekNo()))).toList();
    }

    /**
     * 시작일 4개의 범위를 검사한다. BASE·ADV는 공통 주차 안(반기 기간 중 빈 주 제외), 방학 스터디는 방학 기간 주차,
     * 학기 스터디는 학기 기간 주차 안이어야 한다. 아니면 400 {@code INVALID_INPUT_VALUE}다.
     */
    public void validateStartDates() {
        for (Activity activity : Activity.values()) {
            Week first = firstWeeks.get(activity);
            if (first == null) {
                throw invalid();
            }
            if (activity == Activity.VACATION_STUDY && first.periodType() != SeasonPeriod.Type.VACATION
                    || activity == Activity.SEMESTER_STUDY && first.periodType() != SeasonPeriod.Type.SEMESTER) {
                throw invalid();
            }
        }
    }

    // ── 조회 ──────────────────────────────────────────────────────

    /** {@code week_no} 오름차순. */
    public List<Week> weeks() {
        return weeks;
    }

    public List<Week> voidWeeks() {
        return weeks.stream().filter(Week::isVoid).toList();
    }

    public Optional<Week> firstWeek(Activity activity) {
        return Optional.ofNullable(firstWeeks.get(activity));
    }

    public ActivityWeekNos activityWeekNos(int weekNo) {
        return activityWeekNos.getOrDefault(weekNo, new ActivityWeekNos(null, null, null, null));
    }

    /** 휴강을 건너뛴 ADV 활동 주차 수(마지막 ADV 활동 주차 번호). */
    public int advActivityWeekCount() {
        return advActivityWeekCount;
    }

    /** 반기 확정 때 넣을 ADV 리더 입력 시작 주차. ADV 4주차가 없으면 null이다. */
    public Integer defaultAdvLeaderEntryWeekNo() {
        return advActivityWeekCount >= DEFAULT_ADV_LEADER_ENTRY_WEEK_NO ? DEFAULT_ADV_LEADER_ENTRY_WEEK_NO : null;
    }

    /** ADV 활동 주차 번호가 {@code advWeekNo}인 공통 주차. */
    public Optional<Week> weekOfAdvActivityNo(Integer advWeekNo) {
        if (advWeekNo == null) {
            return Optional.empty();
        }
        return weeks.stream().filter(w -> advWeekNo.equals(activityWeekNos(w.weekNo()).adv())).findFirst();
    }

    /** 그 주차의 ADV 활동 주차 번호가 시작 번호와 같다. 휴강 주차는 항상 false다. */
    public boolean isAdvLeaderEntryStart(int weekNo, Integer entryFromWeekNo) {
        return entryFromWeekNo != null && entryFromWeekNo.equals(activityWeekNos(weekNo).adv());
    }

    /**
     * 그 주에 ADV HOST 입력이 열리는지. 시작 번호가 있고 판정용 번호(ADV 활동 주차 번호, 휴강 주차는 바로 앞 ADV 활동 주차
     * 번호)가 시작 번호 이상이면 true다. ADV 1주차 전 주차는 false다.
     */
    public boolean isAdvLeaderEntryOpen(int weekNo, Integer entryFromWeekNo) {
        Integer judge = advEntryJudgeNos.get(weekNo);
        return entryFromWeekNo != null && judge != null && judge >= entryFromWeekNo;
    }

    private static CustomException invalid() {
        return new CustomException(ErrorCode.INVALID_INPUT_VALUE);
    }
}
