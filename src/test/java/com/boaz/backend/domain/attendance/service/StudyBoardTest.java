package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.attendance.service.StudyBoard.DisplayStatus;
import com.boaz.backend.domain.attendance.service.StudyBoard.Round;
import com.boaz.backend.domain.attendance.service.StudyBoard.StudyResult;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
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

import static com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status.ABSENT_STUDY;
import static com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status.PRESENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 스터디 회차 현황 계산({@link StudyBoard}·{@link StudyCalendar}). 실제 MySQL에 회차·제출·기록을 저장해 {@link StudyBoardLoader}로 읽는다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), 방학 스터디 시작 07-20(3주차), 학기 스터디 시작
 * 09-07(9주차), 휴강 5주차(08-03~08-09). 멘멘은 엔지니어링이라 수요일이다. 기본 오늘은 2026-08-01(4주차)다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, StudyBoardLoader.class, AdvRosterPolicy.class, SeasonQueryService.class,
        MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("스터디 회차 현황 계산")
class StudyBoardTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired StudyBoardLoader loader;
    @Autowired SeasonQueryService seasonQueryService;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private ActivityGroup general;
    private ActivityGroup menmen;
    private MemberEnrollment jihun;
    private MemberEnrollment seoyeon;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        clock.setToday(LocalDate.of(2026, 8, 1));
        season = fx.season(ActivitySeason.builder()
                .name("26-2").baseTerm(28).advTerm(27)
                .baseStartOn(LocalDate.of(2026, 7, 6)).advStartOn(LocalDate.of(2026, 7, 13))
                .vacationStudyStartOn(LocalDate.of(2026, 7, 20)).semesterStudyStartOn(LocalDate.of(2026, 9, 7))
                .year(2026).half(ActivitySeason.Half.H2).status(ActivitySeason.Status.ACTIVE)
                .scoreRuleSetId(fx.ruleSetId())
                .build());
        s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 5);
        fx.baseWeekdays(season);
        general = fx.generalStudy(s.period(SeasonPeriod.Type.VACATION), "SQL 스터디");
        menmen = fx.menmen(s.period(SeasonPeriod.Type.VACATION), "멘멘 1조", Track.ENGINEERING);
        jihun = fx.enroll(fx.member("박지훈"), season);
        seoyeon = fx.enroll(fx.member("이서연"), season);
        for (ActivityGroup study : new ActivityGroup[]{general, menmen}) {
            fx.addMember(study, jihun);
            fx.addMember(study, seoyeon);
        }
    }

    private StudyBoard board(ActivityGroup study) {
        em.flush();
        em.clear();
        return loader.load(seasonQueryService.load(seasonQueryService.findSeason(season.getId())), study);
    }

    /** 두 구성원의 GENERAL 기록이 모두 있는 직접 입력 회차. */
    private void direct(int roundNo, LocalDate heldOn, AttendanceRecord.Status jihunStatus) {
        StudyRound round = fx.studyRound(general, roundNo, heldOn);
        fx.studyRecord(general, round, StudyRow.GENERAL, jihun, jihunStatus);
        fx.studyRecord(general, round, StudyRow.GENERAL, seoyeon, PRESENT);
    }

    private void updateSubmission(AttendanceSubmission submission, String set) {
        em.getEntityManager().createQuery("UPDATE AttendanceSubmission s SET " + set + " WHERE s.id = :id")
                .setParameter("id", submission.getId()).executeUpdate();
    }

    @Test
    @DisplayName("TC-001 운영 기간: 방학 스터디는 방학 시작일부터 학기 스터디 시작 전날까지, 학기 스터디는 학기 기간이다. "
            + "기간 사이 빈 주는 주차가 없다")
    void operationPeriod() {
        StudyCalendar vacation = board(general).calendar();
        assertThat(vacation.operatingWeekOf(LocalDate.of(2026, 7, 5))).isEmpty();
        assertThat(vacation.operatingWeekOf(LocalDate.of(2026, 7, 6))).isPresent();
        assertThat(vacation.operatingWeekOf(LocalDate.of(2026, 8, 25))).isEmpty();
        assertThat(vacation.operatingWeekOf(LocalDate.of(2026, 9, 6))).isPresent();
        assertThat(vacation.operatingWeekOf(LocalDate.of(2026, 9, 7))).isEmpty();

        StudyCalendar semester = board(fx.generalStudy(s.period(SeasonPeriod.Type.SEMESTER), "통계 스터디")).calendar();
        assertThat(semester.operatingWeekOf(LocalDate.of(2026, 8, 30))).isEmpty();
        assertThat(semester.operatingWeekOf(LocalDate.of(2026, 8, 31))).isPresent();
        assertThat(semester.operatingWeekOf(LocalDate.of(2026, 12, 13))).isPresent();
        assertThat(semester.operatingWeekOf(LocalDate.of(2026, 12, 14))).isEmpty();
    }

    @Test
    @DisplayName("TC-002 멘멘 회차는 휴강을 건너뛴 활동 주차에 놓이고 진행일은 부문 활동 요일이다. 방학 안에 놓일 주차가 없으면 진행일과 "
            + "주차가 없다. 실질 주차 번호는 휴강이면 null이고 학기 첫 주까지 이어서 센다")
    void menmenRounds() {
        StudyBoard board = board(menmen);

        assertThat(board.rounds()).extracting(Round::heldOn).containsExactly(LocalDate.of(2026, 7, 22),
                LocalDate.of(2026, 7, 29), LocalDate.of(2026, 8, 12), LocalDate.of(2026, 8, 19), null, null, null);
        assertThat(board.round(3).week().weekNo()).isEqualTo(6);
        assertThat(board.round(5).week()).isNull();
        assertThat(board.submitBlockedReason(board.round(5))).isEqualTo("ROUND_WEEK_NOT_ASSIGNED");
        assertThat(board.submitBlockedReason(board.round(3))).isEqualTo("WEEK_NOT_STARTED");
        assertThat(board.submitBlockedReason(board.round(2))).isNull();

        StudyCalendar calendar = board.calendar();
        assertThat(calendar.activityWeekNo(calendar.weekById(s.week(2).getId()))).isNull();
        assertThat(calendar.activityWeekNo(calendar.weekById(s.week(5).getId()))).isNull();
        assertThat(calendar.activityWeekNo(calendar.weekById(s.week(6).getId()))).isEqualTo(3);
        assertThat(calendar.activityWeekNo(calendar.weekById(s.week(8).getId()))).isEqualTo(5);
    }

    @Test
    @DisplayName("TC-003 일반 스터디의 표시 상태: 승인, 승인 대기(진행일은 제출 값), 직접 입력 완료·일부, 진행일을 모르면 예정이다")
    void displayStatus() {
        fx.studyRound(general, 1, LocalDate.of(2026, 7, 21));
        fx.studySubmission(general, s.week(3), 1, LocalDate.of(2026, 7, 21), AttendanceSubmission.Status.CONFIRMED, jihun);
        fx.studySubmission(general, s.week(4), 2, LocalDate.of(2026, 7, 28), AttendanceSubmission.Status.PENDING, jihun);
        direct(3, LocalDate.of(2026, 7, 29), PRESENT);
        fx.studyRecord(general, fx.studyRound(general, 4, LocalDate.of(2026, 7, 30)), StudyRow.GENERAL, jihun, PRESENT);

        StudyBoard board = board(general);

        assertThat(board.rounds()).extracting(Round::displayStatus).startsWith(DisplayStatus.CONFIRMED,
                DisplayStatus.PENDING, DisplayStatus.DIRECT_COMPLETED, DisplayStatus.DIRECT_PARTIAL, DisplayStatus.PLANNED);
        assertThat(board.round(2).heldOn()).isEqualTo(LocalDate.of(2026, 7, 28));
        assertThat(board.confirmedRoundCount()).isEqualTo(2);
        assertThat(board.suggestedRoundNo()).isEqualTo(5);
    }

    @Test
    @DisplayName("TC-004 멘멘 완료는 MENMEN 행으로만 판정한다. 친바 행만 있으면 일부 입력이고, 마감 뒤 제출이 없으면 NOT_SUBMITTED다")
    void menmenCompletion() {
        StudyRound first = fx.studyRound(menmen, 1, LocalDate.of(2026, 7, 22));
        fx.studyRecord(menmen, first, StudyRow.CHINBA, jihun, PRESENT);
        fx.studyRecord(menmen, first, StudyRow.CHINBA, seoyeon, PRESENT);
        assertThat(board(menmen).round(1).displayStatus()).isEqualTo(DisplayStatus.DIRECT_PARTIAL);

        fx.studyRecord(menmen, first, StudyRow.MENMEN, jihun, PRESENT);
        fx.studyRecord(menmen, first, StudyRow.MENMEN, seoyeon, ABSENT_STUDY);
        assertThat(board(menmen).round(1).displayStatus()).isEqualTo(DisplayStatus.DIRECT_COMPLETED);

        clock.setToday(LocalDate.of(2026, 8, 3));
        StudyBoard board = board(menmen);
        assertThat(board.round(2).displayStatus()).isEqualTo(DisplayStatus.NOT_SUBMITTED);
        assertThat(board.isMissingSubmission(board.round(2), StudyRow.MENMEN, jihun.getId())).isTrue();
        assertThat(board.missingSubmissionCount(jihun.getId())).isEqualTo(1);
        assertThat(board.absentCount(jihun.getId())).isEqualTo(1);
        assertThat(board.absentCount(seoyeon.getId())).isEqualTo(2);
        assertThat(board.presentCount(jihun.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-005 승인된 회차를 정정 제출하면 표시는 PENDING이지만 공식 회차로 남아 출석 횟수가 그대로다. 처음 낸 제출은 세지 않는다")
    void correctionKeepsOfficial() {
        StudyRound first = fx.studyRound(general, 1, LocalDate.of(2026, 7, 21));
        fx.studyRecord(general, first, StudyRow.GENERAL, jihun, PRESENT);
        AttendanceSubmission corrected = fx.studySubmission(general, s.week(3), 1, LocalDate.of(2026, 7, 21),
                AttendanceSubmission.Status.PENDING, jihun);
        assertThat(board(general).presentCount(jihun.getId())).isZero();

        updateSubmission(corrected, "s.reviewedAt = CURRENT_TIMESTAMP");
        StudyBoard board = board(general);
        assertThat(board.round(1).displayStatus()).isEqualTo(DisplayStatus.PENDING);
        assertThat(board.presentCount(jihun.getId())).isEqualTo(1);
        assertThat(board.confirmedRoundCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-006 이수 판정: 판정할 회차가 없으면 NOT_EVALUATED, 10회 중 7회 이상 COMPLETE, 6회 FAIL, 10회 PERFECT. "
            + "운영 기간이 끝나면 회차가 없어도 판정하고 결석은 계획 회차에서 출석을 뺀 수다")
    void studyResult() {
        assertThat(board(general).studyResult(jihun.getId())).isEqualTo(StudyResult.NOT_EVALUATED);

        for (int no = 1; no <= 6; no++) {
            direct(no, LocalDate.of(2026, 7, 19).plusDays(no), PRESENT);
        }
        assertThat(board(general).studyResult(jihun.getId())).isEqualTo(StudyResult.FAIL);
        direct(7, LocalDate.of(2026, 7, 26), PRESENT);
        StudyBoard seven = board(general);
        assertThat(seven.studyResult(jihun.getId())).isEqualTo(StudyResult.COMPLETE);
        assertThat(seven.attendanceRate(jihun.getId())).isEqualTo(70.0);
        assertThat(seven.absentCount(jihun.getId())).isZero();

        clock.setToday(LocalDate.of(2026, 9, 7));
        assertThat(board(general).absentCount(jihun.getId())).isEqualTo(3);
        assertThat(board(menmen).studyResult(jihun.getId())).isEqualTo(StudyResult.FAIL);

        for (int no = 8; no <= 10; no++) {
            direct(no, LocalDate.of(2026, 7, 19).plusDays(no), PRESENT);
        }
        assertThat(board(general).studyResult(jihun.getId())).isEqualTo(StudyResult.PERFECT);
        assertThat(board(general).suggestedRoundNo()).isNull();
    }

    @Test
    @DisplayName("TC-007 같은 날 두 번은 운영 기간에 한 번만 된다. 같은 날 세 번째와 다른 날의 두 번째 '같은 날 두 번'은 409이고, "
            + "자기 회차는 세지 않는다")
    void sameDay() {
        LocalDate monday = LocalDate.of(2026, 7, 20);
        direct(1, monday, PRESENT);
        fx.studySubmission(general, s.week(3), 2, monday, AttendanceSubmission.Status.PENDING, jihun);
        direct(3, LocalDate.of(2026, 7, 30), PRESENT);
        StudyBoard board = board(general);

        assertThatThrownBy(() -> board.checkSameDay(4, monday)).isInstanceOf(CustomException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED);
        assertThatThrownBy(() -> board.checkSameDay(4, LocalDate.of(2026, 7, 30))).isInstanceOf(CustomException.class);
        assertThatCode(() -> board.checkSameDay(4, LocalDate.of(2026, 7, 31))).doesNotThrowAnyException();
        assertThatCode(() -> board.checkSameDay(2, monday)).doesNotThrowAnyException();
        assertThatCode(() -> board.checkSameDay(2, LocalDate.of(2026, 7, 30))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("TC-008 멘멘 주 1회: 같은 주차의 다른 회차 제출은 제출 검사에서만, 공식 회차는 승인 검사에서도 걸린다")
    void menmenWeekly() {
        fx.studySubmission(menmen, s.week(4), 1, null, AttendanceSubmission.Status.PENDING, jihun);
        StudyBoard board = board(menmen);
        SeasonSchedule.Week week4 = board.calendar().weekById(s.week(4).getId());
        assertThat(board.hasOtherRoundInWeek(2, week4, true)).isTrue();
        assertThat(board.hasOtherRoundInWeek(2, week4, false)).isFalse();
        assertThat(board.hasOtherRoundInWeek(1, week4, true)).isFalse();

        StudyRound third = fx.studyRound(menmen, 3, LocalDate.of(2026, 7, 29));
        fx.studyRecord(menmen, third, StudyRow.MENMEN, jihun, PRESENT);
        fx.studyRecord(menmen, third, StudyRow.MENMEN, seoyeon, PRESENT);
        assertThat(board(menmen).hasOtherRoundInWeek(2, week4, false)).isTrue();
    }

    @Test
    @DisplayName("TC-009 [예외] ADV 팀이거나 회차 번호가 계획 회차 밖이면 400 INVALID_INPUT_VALUE")
    void invalid() {
        ActivityGroup team = fx.advTeam(season, "ADV 1팀");
        assertThatThrownBy(() -> board(team)).extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThatThrownBy(() -> board(general).round(0)).extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThatThrownBy(() -> board(general).round(11)).extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
    }
}
