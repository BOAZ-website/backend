package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.response.WeekVoidResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.TestcontainersBase;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 주차 휴강 설정·해제(ATT-09). 동시 요청은 {@code SeasonConcurrencyTest}가 본다. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, SeasonWeekCommandService.class, SeasonWriteGuard.class})
@ActiveProfiles("test")
@DisplayName("주차 휴강 쓰기")
class SeasonWeekCommandServiceTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired SeasonWeekCommandService service;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule schedule;

    /** 방학 7주(1~7) + 학기 15주(8~22), 12주차(학기 5주차) 휴강. */
    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        schedule = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 12);
        em.clear();
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private boolean isVoid(int weekNo) {
        em.flush();
        em.clear();
        return em.find(SeasonWeek.class, schedule.week(weekNo).getId()).isVoided();
    }

    private void setStatus(ActivitySeason.Status status) {
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.status = :st WHERE s.id = :id")
                .setParameter("st", status).setParameter("id", season.getId()).executeUpdate();
        em.clear();
    }

    @Nested
    @DisplayName("ATT-09 주차 휴강 설정·해제")
    class ChangeVoid {

        @Test
        @DisplayName("TC-001 휴강으로 바꾸면 저장하고 changed=true. 주차 정보와 그 주차 출석부·출결 기록 수를 돌려준다")
        void setsVoid() {
            SeasonWeek week = schedule.week(3);
            MemberEnrollment one = fx.enroll(fx.member("김민수"), season);
            MemberEnrollment two = fx.enroll(fx.member("이서연"), season);
            AttendanceSession base = em.persistFlushFind(
                    AttendanceSession.base(season.getId(), week.getId(), Track.ANALYSIS, week.getStartDate()));
            em.persistFlushFind(AttendanceSession.base(season.getId(), week.getId(), Track.ENGINEERING,
                    week.getStartDate().plusDays(2)));
            for (MemberEnrollment enrollment : new MemberEnrollment[]{one, two}) {
                em.persistAndFlush(AttendanceRecord.builder().sessionId(base.getId())
                        .enrollmentId(enrollment.getId()).status(AttendanceRecord.Status.PRESENT)
                        .source(AttendanceRecord.Source.DIRECT).build());
            }
            em.clear();

            WeekVoidResponse result = service.changeVoid(week.getId(), true, false);

            assertThat(result).isEqualTo(new WeekVoidResponse(week.getId(), 3, SeasonPeriod.Type.VACATION, 3,
                    LocalDate.of(2026, 7, 20), LocalDate.of(2026, 7, 26), true, true, false,
                    new WeekVoidResponse.Impact(2, 2, 0, 0, 0)));
            assertThat(isVoid(3)).isTrue();
        }

        @Test
        @DisplayName("TC-002 이미 같은 상태면 바꾸지 않고 changed=false. 해제하면 changed=true이고 기간 안 번호는 학기 기준")
        void sameStateAndUnset() {
            WeekVoidResponse same = service.changeVoid(schedule.week(12).getId(), true, false);
            assertThat(same.changed()).isFalse();
            assertThat(same.isVoid()).isTrue();

            WeekVoidResponse unset = service.changeVoid(schedule.week(12).getId(), false, false);
            assertThat(unset.changed()).isTrue();
            assertThat(unset.isVoid()).isFalse();
            assertThat(unset.periodType()).isEqualTo(SeasonPeriod.Type.SEMESTER);
            assertThat(unset.periodWeekNo()).isEqualTo(5);
            assertThat(isVoid(12)).isFalse();
        }

        @Test
        @DisplayName("TC-003 dry_run=true → 저장하지 않고 바뀔 예정 상태와 영향 건수만 돌려준다")
        void dryRun() {
            WeekVoidResponse result = service.changeVoid(schedule.week(5).getId(), true, true);

            assertThat(result.dryRun()).isTrue();
            assertThat(result.changed()).isTrue();
            assertThat(result.isVoid()).isTrue();
            assertThat(result.impact()).isEqualTo(new WeekVoidResponse.Impact(0, 0, 0, 0, 0));
            assertThat(isVoid(5)).isFalse();
        }

        @Test
        @DisplayName("TC-004 [예외] 휴강이 이미 2개인데 다른 주차를 휴강으로 → SEASON_VOID_WEEK_LIMIT_EXCEEDED(dry_run도). "
                + "이미 휴강인 주차를 다시 휴강, 해제는 한도와 관계없다")
        void limit() {
            service.changeVoid(schedule.week(3).getId(), true, false);

            assertError(() -> service.changeVoid(schedule.week(4).getId(), true, false),
                    ErrorCode.SEASON_VOID_WEEK_LIMIT_EXCEEDED);
            assertError(() -> service.changeVoid(schedule.week(4).getId(), true, true),
                    ErrorCode.SEASON_VOID_WEEK_LIMIT_EXCEEDED);
            assertThat(service.changeVoid(schedule.week(3).getId(), true, false).changed()).isFalse();
            assertThat(service.changeVoid(schedule.week(3).getId(), false, false).changed()).isTrue();
            assertThat(service.changeVoid(schedule.week(4).getId(), true, false).changed()).isTrue();
            assertThat(isVoid(4)).isTrue();
            assertThat(isVoid(3)).isFalse();
        }

        @Test
        @DisplayName("TC-005 [예외] 없는 주차 → WEEK_NOT_FOUND, ARCHIVED 반기 → SEASON_ARCHIVED. DRAFT 반기는 바꿀 수 있다")
        void notFoundOrArchived() {
            assertError(() -> service.changeVoid(schedule.week(22).getId() + 1000, true, false),
                    ErrorCode.WEEK_NOT_FOUND);

            setStatus(ActivitySeason.Status.ARCHIVED);
            assertError(() -> service.changeVoid(schedule.week(3).getId(), true, false), ErrorCode.SEASON_ARCHIVED);

            setStatus(ActivitySeason.Status.DRAFT);
            assertThat(service.changeVoid(schedule.week(3).getId(), true, false).changed()).isTrue();
        }

        @Test
        @DisplayName("TC-015 영향 건수는 그 주차의 제출을 상태별로 센다. 다른 주차 제출은 세지 않고, 휴강으로 바꿔도 제출은 그대로다")
        void countsSubmissions() {
            ActivityGroup one = fx.advTeam(season, "ADV 1팀");
            ActivityGroup two = fx.advTeam(season, "ADV 2팀");
            ActivityGroup three = fx.advTeam(season, "ADV 3팀");
            fx.advSubmission(one, schedule.week(3), AttendanceSubmission.Status.PENDING);
            fx.advSubmission(two, schedule.week(3), AttendanceSubmission.Status.PENDING);
            fx.advSubmission(three, schedule.week(3), AttendanceSubmission.Status.CONFIRMED);
            fx.advSubmission(one, schedule.week(4), AttendanceSubmission.Status.CONFIRMED);
            em.clear();

            WeekVoidResponse result = service.changeVoid(schedule.week(3).getId(), true, false);

            assertThat(result.impact()).isEqualTo(new WeekVoidResponse.Impact(0, 0, 2, 1, 0));
            assertThat(isVoid(3)).isTrue();
            assertThat(em.getEntityManager().createQuery("SELECT s.status FROM AttendanceSubmission s ORDER BY s.id",
                    AttendanceSubmission.Status.class).getResultList()).containsExactly(
                    AttendanceSubmission.Status.PENDING, AttendanceSubmission.Status.PENDING,
                    AttendanceSubmission.Status.CONFIRMED, AttendanceSubmission.Status.CONFIRMED);
        }

        @Test
        @DisplayName("TC-016 [예외] 방학 스터디 기간의 휴강을 바꿀 때 그 주차부터 멘멘 제출(상태 무관)이 있으면 SEASON_WEEK_IN_USE. "
                + "dry_run과 해제도 같고, 그 뒤 주차·같은 상태·학기 주차는 바꿀 수 있다")
        void menmenSubmissionInUse() {
            service.changeVoid(schedule.week(2).getId(), true, false);
            ActivityGroup menmen = fx.menmen(schedule.period(SeasonPeriod.Type.VACATION), "멘멘 1조", Track.ANALYSIS);
            MemberEnrollment member = fx.enroll(fx.member("김민수"), season);
            fx.studySubmission(menmen, schedule.week(4), 1, null, AttendanceSubmission.Status.PENDING, member);
            em.clear();
            LocalDate start = em.find(ActivitySeason.class, season.getId()).getVacationStudyStartOn();
            em.clear();
            assertThat(start).isBeforeOrEqualTo(schedule.week(2).getStartDate());
            service.changeVoid(schedule.week(12).getId(), false, false);

            for (boolean dryRun : new boolean[]{true, false}) {
                assertThatThrownBy(() -> service.changeVoid(schedule.week(4).getId(), true, dryRun))
                        .isInstanceOf(CustomException.class)
                        .hasMessage("이미 진행된 멘멘 회차가 있어 휴강을 바꿀 수 없습니다.")
                        .extracting("errorCode").isEqualTo(ErrorCode.SEASON_WEEK_IN_USE);
            }
            assertError(() -> service.changeVoid(schedule.week(2).getId(), false, false), ErrorCode.SEASON_WEEK_IN_USE);
            assertThat(service.changeVoid(schedule.week(2).getId(), true, false).changed()).isFalse();
            assertThat(service.changeVoid(schedule.week(5).getId(), true, false).changed()).isTrue();
        }

        @Test
        @DisplayName("TC-017 [예외] 직접 입력한 멘멘 기록만 있어도 SEASON_WEEK_IN_USE. 일반 스터디 회차는 막지 않고 진행일이 그 주차인 "
                + "회차 수를 준다")
        void menmenRecordInUse() {
            MemberEnrollment member = fx.enroll(fx.member("김민수"), season);
            ActivityGroup study = fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "SQL 스터디");
            LocalDate monday = schedule.week(4).getStartDate();
            fx.studyRecord(study, fx.studyRound(study, 1, monday), StudyRow.GENERAL, member,
                    AttendanceRecord.Status.PRESENT);
            fx.studyRound(study, 2, monday.plusDays(6));
            fx.studyRound(study, 3, monday.plusDays(7));
            em.clear();
            assertThat(service.changeVoid(schedule.week(4).getId(), true, true).impact().studyRoundCount()).isEqualTo(2);

            ActivityGroup menmen = fx.menmen(schedule.period(SeasonPeriod.Type.VACATION), "멘멘 1조", Track.ANALYSIS);
            fx.studyRecord(menmen, fx.studyRound(menmen, 1, monday.plusDays(3)), StudyRow.MENMEN, member,
                    AttendanceRecord.Status.PRESENT);
            em.clear();
            assertError(() -> service.changeVoid(schedule.week(4).getId(), true, false), ErrorCode.SEASON_WEEK_IN_USE);
            assertThat(service.changeVoid(schedule.week(5).getId(), true, false).changed()).isTrue();
        }
    }
}
