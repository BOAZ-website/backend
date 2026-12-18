package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.request.BaseWeekdayItem;
import com.boaz.backend.domain.attendance.dto.request.SeasonPeriodItem;
import com.boaz.backend.domain.attendance.dto.request.SeasonSettingRequest;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Period;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.StartDates;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;

import java.time.DayOfWeek;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 반기 설정 입력 검사(ATT-82·03·04 공통). DB를 읽지 않는다. 미리보기와 확정이 같은 계산·검사를 하도록 한곳에 둔다.
 */
final class SeasonSettings {

    private static final Pattern NAME = Pattern.compile(SeasonSettingRequest.NAME_PATTERN);

    /** 요일을 두는 BASE 부문. 전부문({@code ALL})은 부문이 아니라 두지 않는다. */
    static final Set<Track> BASE_TRACKS =
            Collections.unmodifiableSet(EnumSet.of(Track.ANALYSIS, Track.VISUALIZATION, Track.ENGINEERING));

    /** 확정 입력을 계산한 결과. {@code periods}는 요청 순서 그대로다. */
    record Plan(int year, List<Period> periods, Map<Track, DayOfWeek> weekdays, SeasonSchedule schedule) {
    }

    private SeasonSettings() {
    }

    /**
     * 이름·기수·요일 → 기간 → 휴강 → 시작일 순서로 검사하고 주차를 계산한다. 미리보기(ATT-82)와 확정(ATT-03)이 같이 쓴다.
     * 확정은 미리보기 결과를 믿지 않고 이 계산을 다시 한다.
     */
    static Plan plan(SeasonSettingRequest request) {
        checkNameAndHalf(request.getName(), request.getHalf());
        if (request.getBaseTerm().equals(request.getAdvTerm())) {
            throw invalid();
        }
        Map<Track, DayOfWeek> weekdays = baseWeekdays(request.getBaseWeekdays());
        List<Period> periods = periods(request.getPeriods());
        List<Week> weeks = SeasonSchedule.markVoid(SeasonSchedule.generateWeeks(periods), request.getVoidWeekNos());
        SeasonSchedule schedule = SeasonSchedule.of(weeks, new StartDates(request.getBaseStartOn(),
                request.getAdvStartOn(), request.getVacationStudyStartOn(), request.getSemesterStudyStartOn()));
        schedule.validateStartDates();
        return new Plan(yearOf(request.getName()), periods, weekdays, schedule);
    }

    /** {@code YY-N}의 {@code YY}를 2000년대 연도로 바꾼다({@code 26} → 2026). 형식은 먼저 검사한다. */
    static int yearOf(String name) {
        return 2000 + Integer.parseInt(name.substring(0, 2));
    }

    /**
     * 이름이 {@code YY-N}(N은 1·2)이고 N이 {@code half}와 맞는지 본다(1=H1, 2=H2). 형식은 DTO도 보지만, 수정(ATT-04)은
     * 저장된 값과 합친 결과를 봐야 해서 여기서 다시 본다.
     */
    static void checkNameAndHalf(String name, ActivitySeason.Half half) {
        if (name == null || half == null || !NAME.matcher(name).matches()) {
            throw invalid();
        }
        ActivitySeason.Half fromName = name.charAt(name.length() - 1) == '1'
                ? ActivitySeason.Half.H1 : ActivitySeason.Half.H2;
        if (fromName != half) {
            throw invalid();
        }
    }

    /** BASE 세 부문이 한 번씩 있어야 한다. 빠지거나 겹치거나 전부문이면 400이다. */
    static Map<Track, DayOfWeek> baseWeekdays(List<BaseWeekdayItem> items) {
        if (items == null || items.size() != BASE_TRACKS.size()) {
            throw invalid();
        }
        Map<Track, DayOfWeek> result = new EnumMap<>(Track.class);
        for (BaseWeekdayItem item : items) {
            if (item == null || item.getTrack() == null || item.getDayOfWeek() == null
                    || !BASE_TRACKS.contains(item.getTrack())
                    || result.put(item.getTrack(), item.getDayOfWeek()) != null) {
                throw invalid();
            }
        }
        return result;
    }

    /** 요청 기간을 계산기 입력으로 바꾼다. 빠진 값·종류 중복·요일·겹침은 {@link SeasonSchedule#generateWeeks}가 본다. */
    static List<Period> periods(List<SeasonPeriodItem> items) {
        if (items == null) {
            throw invalid();
        }
        return items.stream()
                .map(item -> item == null ? null
                        : new Period(item.getPeriodType(), item.getStartDate(), item.getEndDate()))
                .toList();
    }

    static CustomException invalid() {
        return new CustomException(ErrorCode.INVALID_INPUT_VALUE);
    }
}
