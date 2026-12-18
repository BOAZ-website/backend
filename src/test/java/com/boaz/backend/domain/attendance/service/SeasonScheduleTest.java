package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Activity;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.ActivityWeekNos;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Period;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.StartDates;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 반기 공통 주차·활동 주차 계산. DB 없이 계산만 검사한다.
 *
 * <p>기본 일정: 방학 2026-06-22(월)~08-23(일) 9주(1~9주차), 08-24 주는 빈 주, 학기 08-31(월)~12-20(일) 16주(10~25주차).
 */
@DisplayName("반기 주차 계산(SeasonSchedule)")
class SeasonScheduleTest {

    private static final LocalDate VACATION_START = LocalDate.of(2026, 6, 22);
    private static final LocalDate VACATION_END = LocalDate.of(2026, 8, 23);
    private static final LocalDate GAP_WEEK = LocalDate.of(2026, 8, 24);
    private static final LocalDate SEMESTER_START = LocalDate.of(2026, 8, 31);
    private static final LocalDate SEMESTER_END = LocalDate.of(2026, 12, 20);

    /** BASE 1주차, 방학 스터디 2주차, ADV 4주차, 학기 스터디 11주차. */
    private static final StartDates STARTS = new StartDates(
            LocalDate.of(2026, 6, 22), LocalDate.of(2026, 7, 13), LocalDate.of(2026, 6, 29), LocalDate.of(2026, 9, 7));

    private static Period vacation(LocalDate start, LocalDate end) {
        return new Period(SeasonPeriod.Type.VACATION, start, end);
    }

    private static Period semester(LocalDate start, LocalDate end) {
        return new Period(SeasonPeriod.Type.SEMESTER, start, end);
    }

    private static List<Period> periods() {
        return List.of(vacation(VACATION_START, VACATION_END), semester(SEMESTER_START, SEMESTER_END));
    }

    private static SeasonSchedule schedule(StartDates starts, Integer... voidWeekNos) {
        List<Week> weeks = SeasonSchedule.markVoid(SeasonSchedule.generateWeeks(periods()), Arrays.asList(voidWeekNos));
        return SeasonSchedule.of(weeks, starts);
    }

    private static void assertError(Executable call, ErrorCode code) {
        assertThatThrownBy(call::execute).extracting("errorCode").isEqualTo(code);
    }

    private static void assertInvalidPeriods(Collection<Period> periods) {
        assertError(() -> SeasonSchedule.generateWeeks(periods), ErrorCode.INVALID_INPUT_VALUE);
    }

    @Nested
    @DisplayName("ATT-82 반기 미리보기 — 공통 주차 계산(확정 ATT-03과 같은 계산)")
    class Generate {

        @Test
        @DisplayName("TC-001 방학 9주 + 빈 주 + 학기 16주 → 25주차. 번호는 빈 주를 건너 이어지고 기간 안 번호는 기간마다 1부터")
        void numbersAcrossPeriods() {
            List<Week> weeks = SeasonSchedule.generateWeeks(periods());

            assertThat(weeks).hasSize(25);
            assertThat(weeks).extracting(Week::weekNo).containsExactlyElementsOf(
                    java.util.stream.IntStream.rangeClosed(1, 25).boxed().toList());
            assertThat(weeks.get(0)).isEqualTo(new Week(1, SeasonPeriod.Type.VACATION, 1,
                    VACATION_START, VACATION_START.plusDays(6), false));
            assertThat(weeks.get(8)).isEqualTo(new Week(9, SeasonPeriod.Type.VACATION, 9,
                    LocalDate.of(2026, 8, 17), VACATION_END, false));
            assertThat(weeks.get(9)).isEqualTo(new Week(10, SeasonPeriod.Type.SEMESTER, 1,
                    SEMESTER_START, SEMESTER_START.plusDays(6), false));
            assertThat(weeks.get(24).endDate()).isEqualTo(SEMESTER_END);
            assertThat(weeks).noneMatch(w -> w.contains(GAP_WEEK));
        }

        @Test
        @DisplayName("TC-002 기간을 학기·방학 순서로 보내도 시작일 순으로 번호를 매긴다")
        void periodOrderIgnored() {
            List<Week> reversed = SeasonSchedule.generateWeeks(
                    List.of(semester(SEMESTER_START, SEMESTER_END), vacation(VACATION_START, VACATION_END)));

            assertThat(reversed).isEqualTo(SeasonSchedule.generateWeeks(periods()));
        }

        @Test
        @DisplayName("TC-003 학기가 방학보다 먼저인 반기(상반기)도 시작일 순으로 번호를 매긴다")
        void semesterFirst() {
            List<Week> weeks = SeasonSchedule.generateWeeks(List.of(
                    semester(LocalDate.of(2026, 3, 2), LocalDate.of(2026, 6, 14)),
                    vacation(LocalDate.of(2026, 6, 22), LocalDate.of(2026, 8, 23))));

            assertThat(weeks).hasSize(15 + 9);
            assertThat(weeks.get(0).periodType()).isEqualTo(SeasonPeriod.Type.SEMESTER);
            assertThat(weeks.get(15)).extracting(Week::weekNo, Week::periodType, Week::periodWeekNo)
                    .containsExactly(16, SeasonPeriod.Type.VACATION, 1);
        }

        @Test
        @DisplayName("TC-004 [예외] 시작일이 월요일이 아님·종료일이 일요일이 아님·시작일 > 종료일 → INVALID_INPUT_VALUE")
        void invalidDates() {
            Period semester = semester(SEMESTER_START, SEMESTER_END);
            assertInvalidPeriods(List.of(vacation(VACATION_START.plusDays(1), VACATION_END), semester));
            assertInvalidPeriods(List.of(vacation(VACATION_START, VACATION_END.minusDays(1)), semester));
            assertInvalidPeriods(List.of(vacation(VACATION_START.plusWeeks(1), VACATION_START.minusDays(1)), semester));
        }

        @Test
        @DisplayName("TC-005 [예외] 기간이 1개·3개, 같은 종류 2개, 종류·날짜 null, 목록 null → INVALID_INPUT_VALUE")
        void invalidPeriodSet() {
            Period vacation = vacation(VACATION_START, VACATION_END);
            Period semester = semester(SEMESTER_START, SEMESTER_END);
            assertInvalidPeriods(List.of(vacation));
            assertInvalidPeriods(List.of(vacation, semester, semester(LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 10))));
            assertInvalidPeriods(List.of(vacation, vacation(SEMESTER_START, SEMESTER_END)));
            assertInvalidPeriods(List.of(new Period(null, VACATION_START, VACATION_END), semester));
            assertInvalidPeriods(List.of(vacation(null, VACATION_END), semester));
            assertInvalidPeriods(List.of(vacation, semester(SEMESTER_START, null)));
            assertInvalidPeriods(Arrays.asList(vacation, null));
            assertInvalidPeriods(null);
        }

        @Test
        @DisplayName("TC-006 [예외] 두 기간이 한 주라도 겹침 → SEASON_PERIOD_OVERLAP")
        void overlap() {
            assertError(() -> SeasonSchedule.generateWeeks(List.of(
                            vacation(VACATION_START, SEMESTER_START.plusDays(6)), semester(SEMESTER_START, SEMESTER_END))),
                    ErrorCode.SEASON_PERIOD_OVERLAP);
        }

        @Test
        @DisplayName("TC-007 휴강 지정 → 그 주차만 is_void. null·빈 목록이면 휴강 없음")
        void markVoid() {
            List<Week> weeks = SeasonSchedule.generateWeeks(periods());

            assertThat(SeasonSchedule.markVoid(weeks, List.of(5, 12)))
                    .filteredOn(Week::isVoid).extracting(Week::weekNo).containsExactly(5, 12);
            assertThat(SeasonSchedule.markVoid(weeks, null)).noneMatch(Week::isVoid);
            assertThat(SeasonSchedule.markVoid(weeks, List.of())).noneMatch(Week::isVoid);
        }

        @Test
        @DisplayName("TC-008 [예외] 휴강 3개 → SEASON_VOID_WEEK_LIMIT_EXCEEDED. 중복·null·없는 주차 번호 → INVALID_INPUT_VALUE")
        void invalidVoid() {
            List<Week> weeks = SeasonSchedule.generateWeeks(periods());

            assertError(() -> SeasonSchedule.markVoid(weeks, List.of(1, 2, 3)), ErrorCode.SEASON_VOID_WEEK_LIMIT_EXCEEDED);
            assertError(() -> SeasonSchedule.markVoid(weeks, List.of(3, 3)), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> SeasonSchedule.markVoid(weeks, Arrays.asList(3, null)), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> SeasonSchedule.markVoid(weeks, List.of(26)), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> SeasonSchedule.markVoid(weeks, List.of(0)), ErrorCode.INVALID_INPUT_VALUE);
        }

        @Test
        @DisplayName("TC-009 [예외] 시작일이 빈 주·반기 밖·null이거나, 방학 스터디가 학기에·학기 스터디가 방학에 있음 → INVALID_INPUT_VALUE")
        void invalidStartDates() {
            LocalDate base = STARTS.base();
            LocalDate adv = STARTS.adv();
            LocalDate vac = STARTS.vacationStudy();
            LocalDate sem = STARTS.semesterStudy();
            List<StartDates> invalid = List.of(
                    new StartDates(GAP_WEEK, adv, vac, sem),
                    new StartDates(base, GAP_WEEK.plusDays(3), vac, sem),
                    new StartDates(VACATION_START.minusDays(1), adv, vac, sem),
                    new StartDates(base, SEMESTER_END.plusDays(1), vac, sem),
                    new StartDates(null, adv, vac, sem),
                    new StartDates(base, adv, SEMESTER_START, sem),
                    new StartDates(base, adv, vac, VACATION_START),
                    new StartDates(base, adv, vac, null));
            for (StartDates starts : invalid) {
                assertError(() -> schedule(starts).validateStartDates(), ErrorCode.INVALID_INPUT_VALUE);
            }
            schedule(STARTS).validateStartDates();
        }
    }

    @Nested
    @DisplayName("ATT-08 반기 주차 조회 — 활동 주차 번호와 ADV 리더 입력 열림")
    class ActivityNumbers {

        @Test
        @DisplayName("TC-001 활동 주차 번호는 활동 1주차부터 휴강을 건너뛰고 센다. 1주차 전·휴강 주차는 null")
        void skipVoid() {
            SeasonSchedule s = schedule(STARTS, 5, 12);

            assertThat(s.activityWeekNos(1)).isEqualTo(new ActivityWeekNos(1, null, null, null));
            assertThat(s.activityWeekNos(4)).isEqualTo(new ActivityWeekNos(4, 1, 3, null));
            assertThat(s.activityWeekNos(5)).isEqualTo(new ActivityWeekNos(null, null, null, null));
            assertThat(s.activityWeekNos(6)).isEqualTo(new ActivityWeekNos(5, 2, 4, null));
            assertThat(s.activityWeekNos(13)).isEqualTo(new ActivityWeekNos(11, 8, null, 2));
            assertThat(s.activityWeekNos(25)).isEqualTo(new ActivityWeekNos(23, 20, null, 14));
            assertThat(s.voidWeeks()).extracting(Week::weekNo).containsExactly(5, 12);
            assertThat(s.firstWeek(Activity.ADV)).map(Week::weekNo).contains(4);
        }

        @Test
        @DisplayName("TC-002 방학 스터디는 방학 주차까지만, 학기 스터디는 학기 주차부터 번호를 받는다")
        void studyScope() {
            SeasonSchedule s = schedule(STARTS);

            assertThat(s.activityWeekNos(9).vacationStudy()).isEqualTo(8);
            assertThat(s.activityWeekNos(10).vacationStudy()).isNull();
            assertThat(s.activityWeekNos(10).semesterStudy()).isNull();
            assertThat(s.activityWeekNos(11).semesterStudy()).isEqualTo(1);
        }

        @Test
        @DisplayName("TC-003 ADV 1주차가 휴강이면 1주차 표시는 그 주차지만 번호 1은 다음 주차가 받는다")
        void firstWeekVoid() {
            SeasonSchedule s = schedule(STARTS, 4);

            assertThat(s.firstWeek(Activity.ADV)).map(Week::weekNo).contains(4);
            assertThat(s.activityWeekNos(4).adv()).isNull();
            assertThat(s.activityWeekNos(5).adv()).isEqualTo(1);
            assertThat(s.isAdvLeaderEntryOpen(4, 1)).isFalse();
            assertThat(s.isAdvLeaderEntryOpen(5, 1)).isTrue();
        }

        @Test
        @DisplayName("TC-004 ADV 활동 주차 수는 휴강을 뺀 수. ADV 4주차가 있으면 리더 입력 기본값 4, 없으면 null")
        void defaultEntry() {
            SeasonSchedule s = schedule(STARTS, 5, 12);
            assertThat(s.advActivityWeekCount()).isEqualTo(20);
            assertThat(s.defaultAdvLeaderEntryWeekNo()).isEqualTo(SeasonSchedule.DEFAULT_ADV_LEADER_ENTRY_WEEK_NO);
            assertThat(s.weekOfAdvActivityNo(4)).map(Week::weekNo).contains(8);
            assertThat(s.weekOfAdvActivityNo(null)).isEmpty();
            assertThat(s.weekOfAdvActivityNo(21)).isEmpty();

            StartDates lateAdv = new StartDates(STARTS.base(), LocalDate.of(2026, 12, 7), STARTS.vacationStudy(),
                    STARTS.semesterStudy());
            SeasonSchedule late = schedule(lateAdv);
            assertThat(late.advActivityWeekCount()).isEqualTo(2);
            assertThat(late.defaultAdvLeaderEntryWeekNo()).isNull();
        }

        @Test
        @DisplayName("TC-005 리더 입력은 시작 번호 이상 주차부터 열린다. 휴강 주차는 바로 앞 ADV 번호로 판정하고 시작 표시는 받지 않는다")
        void entryOpen() {
            SeasonSchedule s = schedule(STARTS, 5, 12);

            assertThat(s.isAdvLeaderEntryOpen(7, 4)).isFalse();
            assertThat(s.isAdvLeaderEntryOpen(8, 4)).isTrue();
            assertThat(s.isAdvLeaderEntryStart(8, 4)).isTrue();
            assertThat(s.isAdvLeaderEntryOpen(12, 4)).isTrue();
            assertThat(s.isAdvLeaderEntryStart(12, 7)).isFalse();
            // 5주차(휴강)의 앞 ADV 번호는 1이라 시작 번호 2에서는 닫힌다.
            assertThat(s.isAdvLeaderEntryOpen(5, 2)).isFalse();
            assertThat(s.isAdvLeaderEntryOpen(5, 1)).isTrue();
            assertThat(s.isAdvLeaderEntryOpen(3, 1)).isFalse();
            assertThat(s.isAdvLeaderEntryOpen(8, null)).isFalse();
            assertThat(s.isAdvLeaderEntryStart(8, null)).isFalse();
        }

        @Test
        @DisplayName("TC-006 ADV 1주차 전 휴강 주차는 리더 입력이 열리지 않는다")
        void voidBeforeAdv() {
            SeasonSchedule s = schedule(STARTS, 3);

            assertThat(s.isAdvLeaderEntryOpen(3, 1)).isFalse();
            assertThat(s.activityWeekNos(4).adv()).isEqualTo(1);
            assertThat(s.activityWeekNos(4).base()).isEqualTo(3);
        }
    }
}
