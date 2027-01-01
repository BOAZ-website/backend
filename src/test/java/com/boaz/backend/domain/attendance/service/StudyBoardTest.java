package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.attendance.service.StudyBoard.Round;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;

import static com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status.ABSENT_STUDY;
import static com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status.PRESENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 스터디 회차 현황 계산({@link StudyBoard}·{@link StudyCalendar}). 회차·제출·기록을 저장해 {@link StudyBoardLoader}로 읽는다. */
@DisplayName("스터디 회차 현황 계산")
class StudyBoardTest extends StudyServiceTestBase {

    @Autowired StudyBoardLoader loader;

    private StudyBoard board(ActivityGroup study) {
        flushAndClear();
        return loader.load(seasonQueryService.load(seasonQueryService.findSeason(season.getId())), study);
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

        assertThat(board.rounds()).extracting(Round::displayStatus).startsWith(StudyDisplayStatus.CONFIRMED,
                StudyDisplayStatus.PENDING, StudyDisplayStatus.DIRECT_COMPLETED, StudyDisplayStatus.DIRECT_PARTIAL,
                StudyDisplayStatus.PLANNED);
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
        assertThat(board(menmen).round(1).displayStatus()).isEqualTo(StudyDisplayStatus.DIRECT_PARTIAL);

        fx.studyRecord(menmen, first, StudyRow.MENMEN, jihun, PRESENT);
        fx.studyRecord(menmen, first, StudyRow.MENMEN, seoyeon, ABSENT_STUDY);
        assertThat(board(menmen).round(1).displayStatus()).isEqualTo(StudyDisplayStatus.DIRECT_COMPLETED);

        clock.setToday(LocalDate.of(2026, 8, 3));
        StudyBoard board = board(menmen);
        assertThat(board.round(2).displayStatus()).isEqualTo(StudyDisplayStatus.NOT_SUBMITTED);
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
        assertThat(board.round(1).displayStatus()).isEqualTo(StudyDisplayStatus.PENDING);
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

    @Test
    @DisplayName("TC-010 최소 횟수: 운영 기간이 끝났는데 공식 회차가 방학 7회보다 적으면 모두 출석해도 FAIL이다. 운영 기간 중에는 출석률만 "
            + "본다. 종료된 반기는 운영 기간과 관계없이 적용한다")
    void minimumRounds() {
        em.getEntityManager().createQuery("UPDATE ActivityGroup g SET g.plannedSessions = 7 WHERE g.id = :id")
                .setParameter("id", general.getId()).executeUpdate();
        for (int no = 1; no <= 6; no++) {
            direct(no, LocalDate.of(2026, 7, 19).plusDays(no), PRESENT);
        }
        ActivityGroup seven = reload(general);
        assertThat(board(seven).studyResult(jihun.getId())).isEqualTo(StudyResult.COMPLETE);

        clock.setToday(LocalDate.of(2026, 9, 6));
        assertThat(board(seven).studyResult(jihun.getId())).isEqualTo(StudyResult.COMPLETE);
        clock.setToday(LocalDate.of(2026, 9, 7));
        assertThat(board(seven).studyResult(jihun.getId())).isEqualTo(StudyResult.FAIL);

        clock.setToday(LocalDate.of(2026, 8, 1));
        setSeasonStatus(ActivitySeason.Status.ARCHIVED);
        assertThat(board(seven).studyResult(jihun.getId())).isEqualTo(StudyResult.FAIL);
        setSeasonStatus(ActivitySeason.Status.ACTIVE);
        clock.setToday(LocalDate.of(2026, 9, 7));
        direct(7, LocalDate.of(2026, 7, 27), ABSENT_STUDY);
        StudyBoard enough = board(seven);
        assertThat(enough.studyResult(jihun.getId())).isEqualTo(StudyResult.COMPLETE);
        assertThat(enough.studyResult(seoyeon.getId())).isEqualTo(StudyResult.PERFECT);
    }

    @Test
    @DisplayName("TC-011 멘멘의 최소 횟수는 휴강으로 놓일 주차가 없어진 회차만큼 준다. 7회 계획에서 1회가 없어지면 6회 진행·5회 출석은 "
            + "COMPLETE, 5회 진행은 모두 출석해도 FAIL이다. 휴강이 없어도 주차가 모자란 회차는 빼지 않는다")
    void menmenMinimumRounds() {
        // 방학 스터디를 1주차부터 시작하면 1~7주차 가운데 5주차가 휴강이라 7회차만 놓일 주차가 없다.
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.vacationStudyStartOn = :date WHERE s.id = :id")
                .setParameter("date", LocalDate.of(2026, 7, 6)).setParameter("id", season.getId()).executeUpdate();
        clock.setToday(LocalDate.of(2026, 9, 7));
        for (int no = 1; no <= 5; no++) {
            menmenRound(no, PRESENT);
        }
        StudyBoard five = board(menmen);
        assertThat(five.calendar().menmenRoundsLostToVoidWeeks(7)).isEqualTo(1);
        assertThat(five.calendar().menmenRoundsLostToVoidWeeks(6)).isZero();
        assertThat(five.studyResult(jihun.getId())).isEqualTo(StudyResult.FAIL);

        menmenRound(6, ABSENT_STUDY);
        StudyBoard six = board(menmen);
        assertThat(six.studyResult(jihun.getId())).isEqualTo(StudyResult.COMPLETE);
        assertThat(six.studyResult(seoyeon.getId())).isEqualTo(StudyResult.COMPLETE);
        assertThat(six.attendanceRate(jihun.getId())).isEqualTo(71.43);

        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.vacationStudyStartOn = :date WHERE s.id = :id")
                .setParameter("date", LocalDate.of(2026, 7, 20)).setParameter("id", season.getId()).executeUpdate();
        assertThat(board(menmen).calendar().menmenRoundsLostToVoidWeeks(7)).isEqualTo(1);
        assertThat(board(general).calendar().menmenRoundsLostToVoidWeeks(10)).isZero();
    }

    @Test
    @DisplayName("TC-012 운영 기간 마지막 날까지 휴동한 구성원은 모두 출석했거나 최소 횟수가 모자라도 NOT_EVALUATED다. 끝난 뒤 휴동하면 판정이 "
            + "그대로다. 다른 구성원의 판정과 출석 횟수는 바뀌지 않는다")
    void leave() {
        for (int no = 1; no <= 10; no++) {
            direct(no, LocalDate.of(2026, 7, 19).plusDays(no), PRESENT);
        }
        leaveOn(jihun, LocalDate.of(2026, 9, 6));
        assertThat(board(general).studyResult(jihun.getId())).isEqualTo(StudyResult.NOT_EVALUATED);

        clock.setToday(LocalDate.of(2026, 9, 7));
        StudyBoard ended = board(general);
        assertThat(ended.studyResult(jihun.getId())).isEqualTo(StudyResult.NOT_EVALUATED);
        assertThat(ended.presentCount(jihun.getId())).isEqualTo(10);
        assertThat(ended.studyResult(seoyeon.getId())).isEqualTo(StudyResult.PERFECT);
        assertThat(board(menmen).studyResult(jihun.getId())).isEqualTo(StudyResult.NOT_EVALUATED);
        assertThat(board(menmen).studyResult(seoyeon.getId())).isEqualTo(StudyResult.FAIL);

        leaveOn(jihun, LocalDate.of(2026, 9, 7));
        assertThat(board(general).studyResult(jihun.getId())).isEqualTo(StudyResult.PERFECT);
    }

    private void leaveOn(MemberEnrollment enrollment, LocalDate date) {
        em.flush();
        em.getEntityManager().createQuery("UPDATE MemberEnrollment e SET e.leaveOn = :date WHERE e.id = :id")
                .setParameter("date", date).setParameter("id", enrollment.getId()).executeUpdate();
    }

    /** 이서연은 출석인 멘멘 직접 입력 회차. 진행일은 지금 순번 주차의 활동 날짜다. */
    private void menmenRound(int roundNo, AttendanceRecord.Status jihunStatus) {
        StudyRound round = fx.studyRound(menmen, roundNo, board(menmen).round(roundNo).heldOn());
        fx.studyRecord(menmen, round, StudyRow.MENMEN, jihun, jihunStatus);
        fx.studyRecord(menmen, round, StudyRow.MENMEN, seoyeon, PRESENT);
    }

    private ActivityGroup reload(ActivityGroup study) {
        flushAndClear();
        return em.find(ActivityGroup.class, study.getId());
    }

    @Test
    @DisplayName("TC-013 기록을 모두 지운 멘멘 회차에 처음 낸 제출은 회차 행의 옛 진행일이 아니라 제출한 주차로 본다. 승인한 적이 있으면 회차 "
            + "행의 진행일이다")
    void menmenFirstSubmissionAfterDelete() {
        // 회차 행을 만들 때는 휴강이 아니던 5주차(8월 5일)의 진행일이 남은 상태다.
        fx.studyRound(menmen, 3, LocalDate.of(2026, 8, 5));
        AttendanceSubmission submission =
                fx.studySubmission(menmen, s.week(6), 3, null, AttendanceSubmission.Status.PENDING, jihun);

        StudyBoard board = board(menmen);
        assertThat(board.round(3).heldOn()).isEqualTo(LocalDate.of(2026, 8, 12));
        assertThat(board.round(3).week().weekNo()).isEqualTo(6);
        assertThat(board.isVoided(board.round(3))).isFalse();
        assertThat(board.fixedHeldOn(board.round(3))).isNull();

        updateSubmission(submission, "s.reviewedAt = CURRENT_TIMESTAMP");
        assertThat(board(menmen).round(3).heldOn()).isEqualTo(LocalDate.of(2026, 8, 5));
    }
}
