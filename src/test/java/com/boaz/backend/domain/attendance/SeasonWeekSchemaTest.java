package com.boaz.backend.domain.attendance;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.SeasonBaseWeekdayRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import jakarta.persistence.PersistenceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 반기 공통 주차·BASE 요일 테이블(V2.5.9~V2.5.11)이 Flyway로 만들어지고 엔티티 매핑과 DB 제약이 동작하는지 실제 MySQL에서 확인한다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("ATT-03 반기 확정 — 공통 주차·BASE 요일 테이블 마이그레이션과 제약")
class SeasonWeekSchemaTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired SeasonWeekRepository weekRepository;
    @Autowired SeasonBaseWeekdayRepository weekdayRepository;
    @Autowired AttendanceSessionRepository sessionRepository;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private SeasonPeriod semester;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.DRAFT);
        semester = fx.period(season, SeasonPeriod.Type.SEMESTER);
    }

    private void sql(String sql) {
        em.getEntityManager().createNativeQuery(sql).executeUpdate();
    }

    private SeasonBaseWeekday weekday(Track track, DayOfWeek day) {
        return em.persistFlushFind(SeasonBaseWeekday.builder()
                .activitySeasonId(season.getId()).track(track).dayOfWeek(day).build());
    }

    @Test
    @DisplayName("TC-001 주차·요일을 JPA로 저장 → 종료일은 시작일+6, 휴강 기본 false, 반기별 조회는 주차 번호 순")
    void saveAndLoad() {
        SeasonWeek second = fx.week(semester, 2);
        SeasonWeek first = fx.week(semester, 1);
        weekday(Track.ANALYSIS, DayOfWeek.SATURDAY);
        em.clear();

        List<SeasonWeek> weeks = weekRepository.findByActivitySeasonIdOrderByWeekNoAsc(season.getId());
        assertThat(weeks).extracting(SeasonWeek::getId).containsExactly(first.getId(), second.getId());
        assertThat(weeks.get(1).getEndDate()).isEqualTo(weeks.get(1).getStartDate().plusDays(6));
        assertThat(weeks.get(1).getPeriodId()).isEqualTo(semester.getId());
        assertThat(weeks).noneMatch(SeasonWeek::isVoided);
        assertThat(weekRepository.findByActivitySeasonIdInOrderByWeekNoAsc(List.of(season.getId()))).hasSize(2);

        assertThat(weekdayRepository.findByActivitySeasonId(season.getId()))
                .singleElement()
                .extracting(SeasonBaseWeekday::getTrack, SeasonBaseWeekday::getDayOfWeek)
                .containsExactly(Track.ANALYSIS, DayOfWeek.SATURDAY);
    }

    @Test
    @DisplayName("TC-002 휴강 변경·번호 변경을 저장 → 다시 읽어도 그대로")
    void changeVoidAndRenumber() {
        SeasonWeek week = fx.week(semester, 1);
        SeasonWeek managed = em.find(SeasonWeek.class, week.getId());
        managed.changeVoid(true);
        managed.renumber(10_001);
        em.flush();
        em.clear();

        SeasonWeek found = em.find(SeasonWeek.class, week.getId());
        assertThat(found.isVoided()).isTrue();
        assertThat(found.getWeekNo()).isEqualTo(10_001);
    }

    @Test
    @DisplayName("TC-003 [예외] 같은 반기에 같은 주차 번호 → uk_season_week_season_week_no 위반")
    void duplicateWeekNo() {
        fx.week(semester, 1);

        assertThatThrownBy(() -> fx.week(semester, 1))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_season_week_season_week_no");
    }

    @Test
    @DisplayName("TC-004 [예외] 다른 반기의 기간에 주차를 붙임 → fk_season_week_period 위반")
    void weekWithOtherSeasonPeriod() {
        ActivitySeason other = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
        SeasonPeriod otherSemester = fx.period(other, SeasonPeriod.Type.SEMESTER);

        assertThatThrownBy(() -> em.persistAndFlush(SeasonWeek.builder()
                .activitySeasonId(season.getId()).periodId(otherSemester.getId())
                .weekNo(1).startDate(LocalDate.of(2026, 9, 7)).build()))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("fk_season_week_period");
    }

    @Test
    @DisplayName("TC-005 [예외] 7일이 아닌 주차 → ck_season_week_seven_days, 0번 주차 → ck_season_week_week_no 위반")
    void weekChecks() {
        String insert = "INSERT INTO season_week (activity_season_id, period_id, week_no, start_date, end_date)"
                + " VALUES (" + season.getId() + ", " + semester.getId() + ", %d, '2026-09-07', '%s')";

        assertThatThrownBy(() -> sql(insert.formatted(1, "2026-09-14")))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("ck_season_week_seven_days");
        assertThatThrownBy(() -> sql(insert.formatted(0, "2026-09-13")))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("ck_season_week_week_no");
    }

    @Test
    @DisplayName("TC-006 [예외] 같은 반기에 같은 부문 요일 두 번 → uk_season_base_weekday_season_track,"
            + " ALL 부문 → ck_season_base_weekday_track, 없는 요일 → ck_season_base_weekday_day 위반")
    void weekdayChecks() {
        weekday(Track.ANALYSIS, DayOfWeek.SATURDAY);

        assertThatThrownBy(() -> weekday(Track.ANALYSIS, DayOfWeek.SUNDAY))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_season_base_weekday_season_track");
        em.clear();
        assertThatThrownBy(() -> weekday(Track.ALL, DayOfWeek.SUNDAY))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("ck_season_base_weekday_track");
        em.clear();
        assertThatThrownBy(() -> sql("INSERT INTO season_base_weekday (activity_season_id, track, day_of_week)"
                + " VALUES (" + season.getId() + ", 'ENGINEERING', 'HOLIDAY')"))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("ck_season_base_weekday_day");
    }

    @Test
    @DisplayName("TC-007 [예외] 없는 주차로 출석부 → fk_attendance_session_week 위반. 출석부가 참조하는 주차는 지울 수 없다")
    void sessionWeekForeignKey() {
        assertThatThrownBy(() -> sessionRepository.insertIfAbsent(season.getId(), "BASE", 999_999L, null, null, null,
                null, "ANALYSIS", null, LocalDate.of(2026, 9, 12)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause().hasMessageContaining("fk_attendance_session_week");

        SeasonWeek week = fx.week(semester, 1);
        sessionRepository.insertIfAbsent(season.getId(), "BASE", week.getId(), null, null, null,
                null, "ANALYSIS", null, LocalDate.of(2026, 9, 12));
        assertThatThrownBy(() -> sql("DELETE FROM season_week WHERE id = " + week.getId()))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("fk_attendance_session_week");
    }
}
