package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 같은 그룹·날짜로 Java 판정({@link GroupProgressPolicy#progressOf})과 JPQL 조건
 * ({@link GroupProgressPolicy#IN_PROGRESS_JPQL}, {@link GroupProgressPolicy#NOT_ENDED_JPQL})을 실제 MySQL에서 함께 확인한다.
 *
 * <p>{@link AttendanceFixtures#season} 날짜: 2026 H2 반기는 방학 스터디 기간 2026-07-06~08-24,
 * 학기 스터디 1주차 시작일({@code semester_study_start_on}) 2026-09-06, 학기 기간 2026-09-06~10-25다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("그룹 진행 상태 판정")
class GroupProgressPolicyTest extends TestcontainersBase {

    @Autowired TestEntityManager em;

    private final GroupProgressPolicy policy =
            new GroupProgressPolicy(Clock.system(ZoneId.of("Asia/Seoul")));

    private AttendanceFixtures fx;
    private ActivitySeason active;
    private SeasonPeriod vacation;
    private SeasonPeriod semester;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        active = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        vacation = fx.period(active, SeasonPeriod.Type.VACATION);
        semester = fx.period(active, SeasonPeriod.Type.SEMESTER);
    }

    /** Java 판정과 두 JPQL 조건이 모두 {@code expected}와 맞는지 확인한다. */
    private void assertProgress(ActivitySeason season, ActivityGroup group, SeasonPeriod period, LocalDate today,
                                GroupProgress expected) {
        assertThat(policy.progressOf(season, group, period, today)).as("Java %s", today).isEqualTo(expected);
        assertThat(matches(group, today, GroupProgressPolicy.IN_PROGRESS_JPQL)).as("IN_PROGRESS_JPQL %s", today)
                .isEqualTo(expected == GroupProgress.IN_PROGRESS);
        assertThat(matches(group, today, GroupProgressPolicy.NOT_ENDED_JPQL)).as("NOT_ENDED_JPQL %s", today)
                .isEqualTo(expected != GroupProgress.ENDED);
    }

    private boolean matches(ActivityGroup group, LocalDate today, String condition) {
        return !em.getEntityManager().createQuery("SELECT g.id FROM ActivityGroup g"
                        + " JOIN ActivitySeason s ON s.id = g.activitySeasonId"
                        + " LEFT JOIN SeasonPeriod p ON p.id = g.seasonPeriodId"
                        + " WHERE g.id = :groupId AND " + condition, Long.class)
                .setParameter("groupId", group.getId())
                .setParameter("today", today)
                .getResultList().isEmpty();
    }

    @Test
    @DisplayName("TC-001 학기 스터디는 학기 기간 종료일 당일까지 진행 중이고 다음 날 종료")
    void semesterStudyEndsAfterEndDate() {
        ActivityGroup study = fx.generalStudy(semester, "학기 스터디");

        assertProgress(active, study, semester, semester.getEndDate(), GroupProgress.IN_PROGRESS);
        assertProgress(active, study, semester, semester.getEndDate().plusDays(1), GroupProgress.ENDED);
    }

    @Test
    @DisplayName("TC-002 방학 스터디는 방학 기간이 끝나도 학기 스터디 1주차 시작일 전날까지 진행 중이고 그날 종료")
    void vacationStudyEndsOnSemesterStudyStart() {
        ActivityGroup study = fx.generalStudy(vacation, "방학 스터디");
        LocalDate semesterStudyStart = active.getSemesterStudyStartOn();

        assertProgress(active, study, vacation, vacation.getEndDate(), GroupProgress.IN_PROGRESS);
        assertProgress(active, study, vacation, vacation.getEndDate().plusDays(1), GroupProgress.IN_PROGRESS);
        assertProgress(active, study, vacation, semesterStudyStart.minusDays(1), GroupProgress.IN_PROGRESS);
        assertProgress(active, study, vacation, semesterStudyStart, GroupProgress.ENDED);
    }

    @Test
    @DisplayName("TC-003 ACTIVE 반기의 ADV 팀은 날짜와 관계없이 진행 중")
    void advTeamHasNoPeriod() {
        ActivityGroup team = fx.advTeam(active, "ADV 팀");

        assertProgress(active, team, null, active.getAdvStartOn().minusDays(1), GroupProgress.IN_PROGRESS);
        assertProgress(active, team, null, LocalDate.of(2030, 1, 1), GroupProgress.IN_PROGRESS);
    }

    @Test
    @DisplayName("TC-004 ACTIVE 반기의 스터디는 운영 기간 시작 전에도 진행 중")
    void activeStudyBeforeStart() {
        ActivityGroup study = fx.generalStudy(semester, "학기 스터디");

        assertProgress(active, study, semester, semester.getStartDate().minusDays(1), GroupProgress.IN_PROGRESS);
    }

    @Test
    @DisplayName("TC-005 DRAFT 반기의 그룹은 날짜와 관계없이 시작 전")
    void draftSeasonNotStarted() {
        ActivitySeason draft = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
        SeasonPeriod draftSemester = fx.period(draft, SeasonPeriod.Type.SEMESTER);
        ActivityGroup study = fx.generalStudy(draftSemester, "다음 반기 스터디");
        ActivityGroup team = fx.advTeam(draft, "다음 반기 ADV 팀");

        assertProgress(draft, study, draftSemester, draftSemester.getEndDate().plusDays(1), GroupProgress.NOT_STARTED);
        assertProgress(draft, team, null, draftSemester.getEndDate().plusDays(1), GroupProgress.NOT_STARTED);
    }

    @Test
    @DisplayName("TC-006 ARCHIVED 반기의 그룹은 운영 기간 안이어도 종료")
    void archivedSeasonEnded() {
        ActivitySeason archived = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
        SeasonPeriod archivedSemester = fx.period(archived, SeasonPeriod.Type.SEMESTER);
        ActivityGroup study = fx.generalStudy(archivedSemester, "지난 반기 스터디");
        ActivityGroup team = fx.advTeam(archived, "지난 반기 ADV 팀");

        assertProgress(archived, study, archivedSemester, archivedSemester.getStartDate(), GroupProgress.ENDED);
        assertProgress(archived, team, null, archivedSemester.getStartDate(), GroupProgress.ENDED);
    }

    @Test
    @DisplayName("TC-007 [예외] 그룹의 반기나 기간이 아닌 값을 넘기면 IllegalArgumentException")
    void rejectsMismatchedSeasonOrPeriod() {
        ActivityGroup study = fx.generalStudy(semester, "학기 스터디");
        ActivitySeason other = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
        LocalDate today = semester.getStartDate();

        assertThatThrownBy(() -> policy.progressOf(other, study, semester, today))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.progressOf(active, study, vacation, today))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.progressOf(active, study, null, today))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("TC-008 today()와 시계 없는 progressOf는 주입한 시계의 날짜를 쓴다")
    void usesInjectedClock() {
        ActivityGroup study = fx.generalStudy(semester, "학기 스터디");
        LocalDate dayAfterEnd = semester.getEndDate().plusDays(1);
        // 2026-10-25T15:00Z는 서울 기준 2026-10-26 00:00이다.
        Clock seoulMidnight = Clock.fixed(semester.getEndDate().atStartOfDay(ZoneId.of("Asia/Seoul")).plusDays(1)
                .toInstant(), ZoneId.of("Asia/Seoul"));
        GroupProgressPolicy fixed = new GroupProgressPolicy(seoulMidnight);

        assertThat(fixed.today()).isEqualTo(dayAfterEnd);
        assertThat(fixed.progressOf(active, study, semester)).isEqualTo(GroupProgress.ENDED);
    }
}
