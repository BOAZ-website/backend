package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.StartDates;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 저장된 반기·기간·주차를 {@link SeasonSchedule}로 바꾼 것. 조회 API(ATT-02·06·08)가 쓴다.
 *
 * <p>{@link SeasonSchedule}은 DB id를 모르므로 응답의 {@code week_id}·{@code period_id}는 {@link #stored(int)}로 찾는다.
 * 기간 안 번호({@code period_week_no})는 저장하지 않아 기간마다 주차 번호 순으로 1부터 센다.
 *
 * @param periods 시작일 오름차순
 * @param weeks   {@code week_no} 오름차순
 */
public record StoredSeasonSchedule(ActivitySeason season, List<SeasonPeriod> periods, List<SeasonWeek> weeks,
                                   SeasonSchedule schedule, Map<Integer, SeasonWeek> weekByNo,
                                   Map<Long, SeasonPeriod> periodById) {

    public static StoredSeasonSchedule of(ActivitySeason season, List<SeasonPeriod> periods, List<SeasonWeek> weeks) {
        List<SeasonPeriod> sortedPeriods = periods.stream()
                .sorted(Comparator.comparing(SeasonPeriod::getStartDate)).toList();
        List<SeasonWeek> sortedWeeks = weeks.stream().sorted(Comparator.comparing(SeasonWeek::getWeekNo)).toList();
        Map<Long, SeasonPeriod> periodById = sortedPeriods.stream()
                .collect(Collectors.toMap(SeasonPeriod::getId, Function.identity()));

        Map<Long, Integer> countByPeriod = new HashMap<>();
        List<Week> calc = new ArrayList<>();
        for (SeasonWeek week : sortedWeeks) {
            int periodWeekNo = countByPeriod.merge(week.getPeriodId(), 1, Integer::sum);
            calc.add(new Week(week.getWeekNo(), periodById.get(week.getPeriodId()).getPeriodType(), periodWeekNo,
                    week.getStartDate(), week.getEndDate(), week.isVoided()));
        }
        StartDates starts = new StartDates(season.getBaseStartOn(), season.getAdvStartOn(),
                season.getVacationStudyStartOn(), season.getSemesterStudyStartOn());
        Map<Integer, SeasonWeek> weekByNo = sortedWeeks.stream()
                .collect(Collectors.toMap(SeasonWeek::getWeekNo, Function.identity()));
        return new StoredSeasonSchedule(season, sortedPeriods, sortedWeeks, SeasonSchedule.of(calc, starts),
                weekByNo, periodById);
    }

    /** 공통 주차 번호의 저장 행. */
    public SeasonWeek stored(int weekNo) {
        return weekByNo.get(weekNo);
    }

    /** 그 날짜가 속한 공통 주차. */
    public Optional<Week> weekContaining(LocalDate date) {
        return schedule.weeks().stream().filter(w -> w.contains(date)).findFirst();
    }
}
