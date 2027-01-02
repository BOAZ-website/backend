package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.ParallelQuitType;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.service.ParallelAbsenceCalculator.ParallelAbsence;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.MutableClock;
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

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 병행 결석 계산(ATT-72). 5주차(2026-08-03)가 휴강이고, 오늘은 2026-10-01이라 11주차까지 마감됐다. 회원의 본래 부문은
 * 엔지니어링, 병행 부문은 분석이다. BASE 진행일은 주차의 수요일로 넣는다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, ParallelAbsenceCalculator.class, SeasonQueryService.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("병행 결석 계산")
class ParallelAbsenceCalculatorTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired ParallelAbsenceCalculator calculator;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private ActivityGroup own;
    private ActivityGroup analysis;
    private MemberEnrollment base;
    private MemberEnrollment adv;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        clock.setToday(LocalDate.of(2026, 10, 1));
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 5);
        own = fx.advTeam(season, "ADV 1팀", Track.ENGINEERING);
        analysis = fx.advTeam(season, "ADV 1팀", Track.ANALYSIS);
        base = enroll("베이스", SeasonRole.BASE);
        adv = enroll("에이디비", SeasonRole.ADV);
        fx.addMember(own, adv);
        fx.addMember(analysis, adv);
    }

    private MemberEnrollment enroll(String name, SeasonRole role) {
        return fx.enroll(fx.member(name, null, 28, Track.ENGINEERING, Member.Status.ACTIVE), season, role,
                Track.ANALYSIS);
    }

    private void baseRecords(Track track, Status status, int... weekNos) {
        for (int weekNo : weekNos) {
            SeasonWeek week = s.week(weekNo);
            fx.baseRecord(track, week, week.getStartDate().plusDays(2), base, status);
        }
    }

    private void advRecords(ActivityGroup team, Status status, int... weekNos) {
        for (int weekNo : weekNos) {
            fx.advRecord(team, s.week(weekNo), adv, status);
        }
    }

    /** 부문 입력 주차의 기록. {@link #leaderEntryFrom}을 부르지 않으면 모든 주차가 부문 입력 주차다. */
    private void trackRecords(Track track, Status status, int... weekNos) {
        for (int weekNo : weekNos) {
            fx.advTrackRecord(track, s.week(weekNo), adv, status);
        }
    }

    private ParallelAbsence absenceOf(MemberEnrollment enrollment) {
        em.flush();
        em.clear();
        return calculator.calculate(em.find(ActivitySeason.class, season.getId()),
                List.of(em.find(MemberEnrollment.class, enrollment.getId()))).get(enrollment.getId());
    }

    private void leaderEntryFrom(int advWeekNo) {
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.advLeaderEntryFromWeekNo = :n WHERE s.id = :id")
                .setParameter("n", advWeekNo).setParameter("id", season.getId()).executeUpdate();
    }

    @Test
    @DisplayName("TC-001 ATT-72 예시: 3·4주차 결석, 5주차 휴강, 6·7주차 결석이면 연속 4주다(BASE 병행과 ADV 병행 모두)")
    void specExample() {
        baseRecords(Track.ANALYSIS, Status.UNEXCUSED_ABSENCE, 3, 4, 6, 7);
        trackRecords(Track.ANALYSIS, Status.EXCUSED_ABSENCE, 3, 4, 6, 7);

        for (MemberEnrollment enrollment : List.of(base, adv)) {
            assertThat(absenceOf(enrollment)).isEqualTo(new ParallelAbsence(4, 4));
            assertThat(absenceOf(enrollment).isExceeded()).isTrue();
        }
    }

    @Test
    @DisplayName("TC-002 기준: 연속 3주·총 5회는 해당하지 않고, 이어지지 않아도 총 6회면 해당한다")
    void limits() {
        baseRecords(Track.ANALYSIS, Status.EXCUSED_ABSENCE, 1, 2, 3, 6, 7);
        baseRecords(Track.ANALYSIS, Status.PRESENT, 4, 8);
        assertThat(absenceOf(base)).isEqualTo(new ParallelAbsence(5, 3));
        assertThat(absenceOf(base).isExceeded()).isFalse();

        baseRecords(Track.ANALYSIS, Status.UNEXCUSED_ABSENCE, 9);
        assertThat(absenceOf(base)).isEqualTo(new ParallelAbsence(6, 3));
        assertThat(absenceOf(base).isExceeded()).isTrue();
    }

    @Test
    @DisplayName("TC-003 인정결석, 무단지각(3회여도 환산하지 않음), 지각, 조퇴, 비대면은 결석이 아니고 연속을 끊는다")
    void notAbsences() {
        trackRecords(Track.ANALYSIS, Status.UNEXCUSED_ABSENCE, 1, 3, 6, 8);
        trackRecords(Track.ANALYSIS, Status.APPROVED_ABSENCE, 2);
        trackRecords(Track.ANALYSIS, Status.UNEXCUSED_LATE, 4, 7, 9);
        trackRecords(Track.ANALYSIS, Status.LATE, 10);
        trackRecords(Track.ANALYSIS, Status.REMOTE, 11);

        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(4, 1));
    }

    @Test
    @DisplayName("TC-004 본래 부문의 결석과 다른 회원의 결석은 세지 않는다. 여러 등록을 한 번에 계산한다")
    void onlyParallelTrack() {
        baseRecords(Track.ENGINEERING, Status.UNEXCUSED_ABSENCE, 1, 2, 3, 4);
        trackRecords(Track.ENGINEERING, Status.UNEXCUSED_ABSENCE, 1, 2, 3, 4);
        baseRecords(Track.ANALYSIS, Status.UNEXCUSED_ABSENCE, 6);
        em.flush();
        em.clear();

        assertThat(calculator.calculate(em.find(ActivitySeason.class, season.getId()),
                List.of(em.find(MemberEnrollment.class, base.getId()), em.find(MemberEnrollment.class, adv.getId()))))
                .isEqualTo(Map.of(base.getId(), new ParallelAbsence(1, 1), adv.getId(), new ParallelAbsence(0, 0)));
    }

    @Test
    @DisplayName("TC-005 ADV 마감 뒤 미제출은 결석으로 센다. 부문 입력 주차의 미기록, 승인 대기 제출, 휴강, 마감 전 주차는 세지 않는다")
    void missingSubmission() {
        leaderEntryFrom(6);
        // 휴강을 건너뛴 ADV 6주차는 공통 7주차다. 7~11주차가 리더 입력 구간이고 마감됐다.
        fx.advSubmission(analysis, s.week(9), AttendanceSubmission.Status.PENDING, adv);
        fx.advSubmission(own, s.week(8), AttendanceSubmission.Status.PENDING, adv);
        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(4, 2));

        advRecords(analysis, Status.UNEXCUSED_ABSENCE, 9);
        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(5, 5));
    }

    @Test
    @DisplayName("TC-006 휴강 주차: ADV는 공식 기록이 있으면 대상이라 결석을 세고 출석이면 연속을 끊는다. BASE는 기록이 있어도 뺀다")
    void voidWeek() {
        trackRecords(Track.ANALYSIS, Status.UNEXCUSED_ABSENCE, 3, 4, 5, 6);
        baseRecords(Track.ANALYSIS, Status.UNEXCUSED_ABSENCE, 3, 4, 5, 6);
        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(4, 4));
        assertThat(absenceOf(base)).isEqualTo(new ParallelAbsence(3, 3));

        MemberEnrollment attended = enroll("휴강출석", SeasonRole.ADV);
        fx.addMember(analysis, attended);
        for (int weekNo : new int[]{3, 4, 6, 7}) {
            fx.advTrackRecord(Track.ANALYSIS, s.week(weekNo), attended, Status.UNEXCUSED_ABSENCE);
        }
        fx.advTrackRecord(Track.ANALYSIS, s.week(5), attended, Status.PRESENT);
        assertThat(absenceOf(attended)).isEqualTo(new ParallelAbsence(4, 2));
    }

    @Test
    @DisplayName("TC-007 마감됐지만 기록이 없는 BASE 주차는 결석이 아니고 연속을 끊는다. 마감 전 미기록 주차는 건너뛴다")
    void unrecordedWeek() {
        baseRecords(Track.ANALYSIS, Status.UNEXCUSED_ABSENCE, 1, 2, 4, 6);
        assertThat(absenceOf(base)).isEqualTo(new ParallelAbsence(4, 2));

        // 오늘을 3주차로 옮기면 3주차는 아직 대상이 아니다. 미리 입력한 4·6주차 기록은 그대로 센다.
        clock.setToday(LocalDate.of(2026, 7, 22));
        assertThat(absenceOf(base)).isEqualTo(new ParallelAbsence(4, 4));
    }

    @Test
    @DisplayName("TC-008 휴동하면 이미 기록한 결석과 마감 뒤 미제출을 모두 세지 않고, 휴동을 풀면 다시 센다")
    void leave() {
        leaderEntryFrom(5);
        baseRecords(Track.ANALYSIS, Status.UNEXCUSED_ABSENCE, 1, 2, 3, 4);
        trackRecords(Track.ANALYSIS, Status.UNEXCUSED_ABSENCE, 1, 2, 3, 4);

        fx.setOnLeave(base, true);
        fx.setOnLeave(adv, true);
        assertThat(absenceOf(base)).isEqualTo(new ParallelAbsence(0, 0));
        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(0, 0));

        fx.setOnLeave(base, false);
        fx.setOnLeave(adv, false);
        assertThat(absenceOf(base)).isEqualTo(new ParallelAbsence(4, 4));
        // ADV는 마감된 10·11주차의 미제출까지 센다.
        assertThat(absenceOf(adv).totalCount()).isGreaterThan(4);
    }

    @Test
    @DisplayName("TC-009 병행을 포기하면 포기일 전까지만 세고, 소속을 해제한 병행 부문 팀도 공식 기록이 있는 주차만 센다. 포기하지 않은 "
            + "회원은 해제한 팀을 세지 않는다")
    void quit() {
        leaderEntryFrom(1);
        advRecords(analysis, Status.UNEXCUSED_ABSENCE, 1, 2, 4);
        em.getEntityManager().createQuery("DELETE FROM GroupMembership gm WHERE gm.groupId = :id")
                .setParameter("id", analysis.getId()).executeUpdate();
        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(0, 0));

        fx.quitParallel(adv, LocalDate.of(2026, 8, 10), ParallelQuitType.GIVE_UP);
        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(3, 3));

        fx.quitParallel(adv, LocalDate.of(2026, 7, 15), ParallelQuitType.GIVE_UP);
        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(1, 1));
    }

    @Test
    @DisplayName("TC-010 활동 1주차 전 주차는 대상이 아니다. 그 주차에 결석 기록이 남아 있어도 세지 않는다")
    void beforeStart() {
        leaderEntryFrom(1);
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.advStartOn = :d WHERE s.id = :id")
                .setParameter("d", LocalDate.of(2026, 9, 7)).setParameter("id", season.getId()).executeUpdate();

        advRecords(analysis, Status.UNEXCUSED_ABSENCE, 7, 8);

        // 9주차(2026-09-07)부터 마감된 11주차까지 미제출 3회다.
        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(3, 3));
    }

    @Test
    @DisplayName("TC-011 배정일이 든 주차(9주차)부터 미제출 결석으로 센다. 그 앞 주차는 기록이 없으면 대상이 아니고, 공식 기록이 있으면 "
            + "센다. 배정일이 없는 기존 회원은 모든 주차를 센다")
    void assignedLate() {
        leaderEntryFrom(1);
        MemberEnrollment late = enroll("늦은배정", SeasonRole.ADV);
        fx.addMember(analysis, late, LocalDate.of(2026, 9, 9));

        // 마감된 11주차까지 휴강 5주차를 뺀 10주가 미제출이다. 늦게 배정된 회원은 9~11주차만 센다.
        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(10, 10));
        assertThat(absenceOf(late)).isEqualTo(new ParallelAbsence(3, 3));
        assertThat(absenceOf(late).isExceeded()).isFalse();

        fx.advRecord(analysis, s.week(3), late, Status.EXCUSED_ABSENCE);
        fx.advRecord(analysis, s.week(4), late, Status.PRESENT);
        assertThat(absenceOf(late)).isEqualTo(new ParallelAbsence(4, 3));
    }

    @Test
    @DisplayName("TC-012 배정 전 주차는 연속을 끊지 않고 건너뛴다. 본래 부문 팀의 배정일은 보지 않는다")
    void skipBeforeAssignment() {
        leaderEntryFrom(1);
        MemberEnrollment late = enroll("늦은배정", SeasonRole.ADV);
        fx.addMember(own, late, LocalDate.of(2026, 9, 30));
        fx.addMember(analysis, late, LocalDate.of(2026, 9, 9));
        fx.advRecord(analysis, s.week(3), late, Status.UNEXCUSED_ABSENCE);

        // 3주차 기록과 9~11주차 미제출. 그 사이 배정 전 주차는 대상이 아니다.
        assertThat(absenceOf(late)).isEqualTo(new ParallelAbsence(4, 4));
    }

    @Test
    @DisplayName("TC-013 ADV 부문 입력 주차의 기록은 팀이 없어도, 늦게 배정되거나 팀을 옮겨도 센다. 팀이 없는 회원의 미기록 주차는 대상이 "
            + "아니라 연속을 끊지 않는다")
    void trackRecordsWithoutTeam() {
        leaderEntryFrom(6);
        MemberEnrollment noTeam = enroll("팀없음", SeasonRole.ADV);
        for (int weekNo : new int[]{1, 2, 4, 6}) {
            fx.advTrackRecord(Track.ANALYSIS, s.week(weekNo), noTeam, Status.UNEXCUSED_ABSENCE);
        }
        assertThat(absenceOf(noTeam)).isEqualTo(new ParallelAbsence(4, 4));

        // 10주차에 배정되면 마감된 10·11주차 미제출이 이어진다. 배정 전 7~9주차는 대상이 아니다.
        fx.addMember(analysis, noTeam, s.week(10).getStartDate());
        assertThat(absenceOf(noTeam)).isEqualTo(new ParallelAbsence(6, 6));
    }

    @Test
    @DisplayName("TC-014 부문 입력 주차의 결석과 팀 입력 주차의 결석을 이어서 센다. 병행을 포기해 "
            + "팀에서 빠진 회원도 포기일 전 부문 기록을 센다")
    void trackAndTeamWeeks() {
        leaderEntryFrom(4);
        trackRecords(Track.ANALYSIS, Status.UNEXCUSED_ABSENCE, 2, 3);
        advRecords(analysis, Status.EXCUSED_ABSENCE, 4, 6);
        advRecords(analysis, Status.PRESENT, 7, 8, 9, 10, 11);
        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(4, 4));

        em.getEntityManager().createQuery("DELETE FROM GroupMembership gm WHERE gm.groupId = :id")
                .setParameter("id", analysis.getId()).executeUpdate();
        fx.quitParallel(adv, s.week(4).getStartDate(), ParallelQuitType.GIVE_UP);
        assertThat(absenceOf(adv)).isEqualTo(new ParallelAbsence(2, 2));
    }
}
