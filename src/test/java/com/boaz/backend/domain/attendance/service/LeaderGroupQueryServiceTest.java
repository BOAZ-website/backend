package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.response.LeaderGroupResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.security.authz.ScopeGuard;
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
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HOST 담당 그룹 목록(ATT-67). 실제 MySQL에 반기·주차·그룹·그룹장·제출을 저장해 확인한다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), ADV 시작 07-13(2주차), 휴강 5주차, 리더 입력 시작은
 * ADV 3주차(공통 4주차). 기본 오늘은 2026-08-12(6주차, ADV 4주차)다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, LeaderGroupQueryService.class, LeaderGroupAccess.class, SeasonQueryService.class,
        StudyBoardLoader.class, AdvRosterPolicy.class, ScopeGuard.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("HOST 담당 그룹 목록")
class LeaderGroupQueryServiceTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired LeaderGroupQueryService service;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private ActivityGroup team;
    private Member jihunMember;
    private MemberEnrollment jihun;
    private Admin jihunAdmin;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        clock.setToday(LocalDate.of(2026, 8, 12));
        season = fx.season(ActivitySeason.builder()
                .name("26-2").baseTerm(28).advTerm(27)
                .baseStartOn(LocalDate.of(2026, 7, 6)).advStartOn(LocalDate.of(2026, 7, 13))
                .vacationStudyStartOn(LocalDate.of(2026, 7, 20)).semesterStudyStartOn(LocalDate.of(2026, 9, 7))
                .year(2026).half(ActivitySeason.Half.H2).status(ActivitySeason.Status.ACTIVE)
                .advLeaderEntryFromWeekNo(3).scoreRuleSetId(fx.ruleSetId())
                .build());
        s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 5);
        team = fx.advTeam(season, "ADV 1팀");
        jihunMember = fx.member("박지훈");
        jihun = fx.enroll(jihunMember, season);
        jihunAdmin = fx.admin(jihunMember);
        fx.addMember(team, jihun);
        fx.addMember(team, fx.enroll(fx.member("이서연"), season));
        fx.assignLeader(team, jihun);
    }

    private List<LeaderGroupResponse> groups() {
        return groups(jihunAdmin);
    }

    private List<LeaderGroupResponse> groups(Admin admin) {
        em.flush();
        em.clear();
        return service.getGroups(admin.getId());
    }

    private LeaderGroupResponse.CurrentTarget targetOn(LocalDate today) {
        clock.setToday(today);
        return groups().get(0).currentTarget();
    }

    private void updateSeason(String field, Object value) {
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s." + field + " = :v WHERE s.id = :id")
                .setParameter("v", value).setParameter("id", season.getId()).executeUpdate();
        em.clear();
    }

    @Test
    @DisplayName("TC-001 ADV 팀의 기본 정보, 구성원 수, 이번 주 입력 대상(공통·ADV 주차 번호, 미제출, 제출 가능)을 준다. 스터디 필드는 null이다")
    void advTeam() {
        List<LeaderGroupResponse> response = groups();

        assertThat(response).containsExactly(new LeaderGroupResponse(team.getId(), "ADV 1팀",
                ActivityGroup.GroupType.ADV_TEAM, null, null, Track.ENGINEERING,
                new LeaderGroupResponse.Season(season.getId(), "26-2"), null, 2,
                new LeaderGroupResponse.CurrentTarget(s.week(6).getId(), 6, 4, null, false, null, true, null),
                null));
    }

    @Test
    @DisplayName("TC-002 이번 주 제출 상태를 준다. 승인 대기면 제출할 수 있고, 승인됐으면 SUBMISSION_ALREADY_CONFIRMED로 막는다. "
            + "다른 주차 제출은 보지 않는다")
    void submissionStatus() {
        fx.advSubmission(team, s.week(4), AttendanceSubmission.Status.CONFIRMED, jihun);
        assertThat(groups().get(0).currentTarget().submissionStatus()).isNull();

        AttendanceSubmission submission = fx.advSubmission(team, s.week(6), AttendanceSubmission.Status.PENDING, jihun);
        assertThat(groups().get(0).currentTarget())
                .extracting(LeaderGroupResponse.CurrentTarget::submissionStatus,
                        LeaderGroupResponse.CurrentTarget::canSubmit, LeaderGroupResponse.CurrentTarget::blockedReason)
                .containsExactly(AttendanceSubmission.Status.PENDING, true, null);

        em.getEntityManager().createQuery("UPDATE AttendanceSubmission s SET s.status = :status WHERE s.id = :id")
                .setParameter("status", AttendanceSubmission.Status.CONFIRMED).setParameter("id", submission.getId())
                .executeUpdate();
        assertThat(groups().get(0).currentTarget())
                .extracting(LeaderGroupResponse.CurrentTarget::submissionStatus,
                        LeaderGroupResponse.CurrentTarget::canSubmit, LeaderGroupResponse.CurrentTarget::blockedReason)
                .containsExactly(AttendanceSubmission.Status.CONFIRMED, false, "SUBMISSION_ALREADY_CONFIRMED");
    }

    @Test
    @DisplayName("TC-003 리더 입력 시작 전(ADV 1주차 전, 시작 번호보다 작은 ADV 주차, 시작 번호 없음)은 LEADER_ENTRY_NOT_OPEN이다. "
            + "ADV 1주차 전이면 ADV 주차 번호가 null이다")
    void leaderEntryNotOpen() {
        assertThat(targetOn(LocalDate.of(2026, 7, 8)))
                .isEqualTo(new LeaderGroupResponse.CurrentTarget(s.week(1).getId(), 1, null, null, false, null, false,
                        "LEADER_ENTRY_NOT_OPEN"));
        assertThat(targetOn(LocalDate.of(2026, 7, 22)))
                .isEqualTo(new LeaderGroupResponse.CurrentTarget(s.week(3).getId(), 3, 2, null, false, null, false,
                        "LEADER_ENTRY_NOT_OPEN"));
        assertThat(targetOn(LocalDate.of(2026, 7, 29)).canSubmit()).isTrue();

        updateSeason("advLeaderEntryFromWeekNo", null);
        assertThat(targetOn(LocalDate.of(2026, 8, 12)))
                .extracting(LeaderGroupResponse.CurrentTarget::canSubmit,
                        LeaderGroupResponse.CurrentTarget::blockedReason)
                .containsExactly(false, "LEADER_ENTRY_NOT_OPEN");
    }

    @Test
    @DisplayName("TC-004 휴강 주차는 ADV 주차 번호가 null이고, 바로 앞 ADV 주차 번호로 판단해 시작 번호 이상이면 제출할 수 있다")
    void voidWeek() {
        assertThat(targetOn(LocalDate.of(2026, 8, 5)))
                .isEqualTo(new LeaderGroupResponse.CurrentTarget(s.week(5).getId(), 5, null, null, false, null, true,
                        null));

        updateSeason("advLeaderEntryFromWeekNo", 4);
        assertThat(targetOn(LocalDate.of(2026, 8, 5)))
                .extracting(LeaderGroupResponse.CurrentTarget::canSubmit,
                        LeaderGroupResponse.CurrentTarget::blockedReason)
                .containsExactly(false, "LEADER_ENTRY_NOT_OPEN");
    }

    @Test
    @DisplayName("TC-005 이번 주가 기간 사이 빈 주(방학 끝 ~ 학기 시작 전)면 current_target은 null이다")
    void gapWeek() {
        assertThat(targetOn(LocalDate.of(2026, 8, 26))).isNull();
    }

    @Test
    @DisplayName("TC-006 겸임하면 그룹이 각각 나온다. 종류(ADV 팀 → 스터디) → 이름 순이고, 스터디는 추천 회차와 그 입력 대상을 준다")
    void concurrentGroups() {
        ActivityGroup team2 = fx.advTeam(season, "ADV 0팀", Track.ANALYSIS);
        fx.addMember(team2, fx.enroll(fx.member("최민준"), season));
        fx.assignLeader(team2, fx.enroll(fx.member("한지수"), season));
        ActivityGroup study = fx.generalStudy(s.periods().get(SeasonPeriod.Type.VACATION), "SQL 스터디");
        fx.addMember(study, jihun);
        fx.assignLeader(study, jihun);
        ActivityGroup otherTeam = fx.advTeam(season, "ADV 2팀");
        fx.assignLeader(otherTeam, jihun);

        List<LeaderGroupResponse> response = groups();

        assertThat(response).extracting(LeaderGroupResponse::groupId)
                .containsExactly(team.getId(), otherTeam.getId(), study.getId());
        assertThat(response.get(1).memberCount()).isZero();
        assertThat(response.get(2)).isEqualTo(new LeaderGroupResponse(study.getId(), "SQL 스터디",
                ActivityGroup.GroupType.STUDY, ActivityGroup.StudyKind.GENERAL, 10, null,
                new LeaderGroupResponse.Season(season.getId(), "26-2"), SeasonPeriod.Type.VACATION, 1,
                new LeaderGroupResponse.CurrentTarget(s.week(6).getId(), 6, 3, 1, false, null, true, null), 1));
    }

    @Test
    @DisplayName("TC-007 해임된 그룹장, 삭제된 그룹, ACTIVE가 아닌 반기의 그룹, 남의 그룹은 넣지 않는다. 담당 그룹이 없으면 빈 목록이다")
    void excluded() {
        Admin seoyeonAdmin = fx.admin(fx.member("정하늘"));
        assertThat(groups(seoyeonAdmin)).isEmpty();

        ActivityGroup deleted = fx.advTeam(season, "ADV 9팀");
        fx.assignLeader(deleted, jihun);
        em.find(ActivityGroup.class, deleted.getId()).markDeleted(LocalDateTime.now());

        ActivitySeason draft = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
        ActivityGroup draftTeam = fx.advTeam(draft, "ADV 1팀");
        fx.assignLeader(draftTeam, fx.enroll(jihunMember, draft));

        assertThat(groups()).extracting(LeaderGroupResponse::groupId).containsExactly(team.getId());

        AdminGroupLeader current = em.getEntityManager()
                .createQuery("SELECT l FROM AdminGroupLeader l WHERE l.groupId = :groupId AND l.revokedAt IS NULL",
                        AdminGroupLeader.class)
                .setParameter("groupId", team.getId()).getSingleResult();
        fx.changeLeader(current, fx.enroll(fx.member("오세훈"), season));

        assertThat(groups()).isEmpty();
    }

    @Test
    @DisplayName("TC-010 스터디의 추천 회차는 안 쓴 가장 작은 번호다. 멘멘은 미래 회차면 WEEK_NOT_STARTED로 막고, 계획 회차를 모두 썼으면 "
            + "current_target과 추천 회차가 null이다. 빈 주의 일반 스터디는 주차만 null이다")
    void study() {
        SeasonPeriod vacation = s.periods().get(SeasonPeriod.Type.VACATION);
        ActivityGroup general = fx.generalStudy(vacation, "SQL 스터디");
        ActivityGroup menmen = fx.menmen(vacation, "멘멘 1조", Track.ENGINEERING);
        fx.baseWeekdays(season);
        for (ActivityGroup study : List.of(general, menmen)) {
            fx.addMember(study, jihun);
            fx.assignLeader(study, jihun);
        }
        fx.studyRound(general, 1, LocalDate.of(2026, 7, 22));
        fx.studyRound(menmen, 1, LocalDate.of(2026, 7, 22));
        fx.studyRound(menmen, 2, LocalDate.of(2026, 7, 29));
        clock.setToday(LocalDate.of(2026, 7, 30));

        assertThat(study(general)).extracting(LeaderGroupResponse::suggestedRoundNo, LeaderGroupResponse::currentTarget)
                .containsExactly(2, new LeaderGroupResponse.CurrentTarget(s.week(4).getId(), 4, 2, 2, false, null, true,
                        null));
        assertThat(study(menmen)).extracting(LeaderGroupResponse::suggestedRoundNo, LeaderGroupResponse::currentTarget)
                .containsExactly(3, new LeaderGroupResponse.CurrentTarget(s.week(6).getId(), 6, 3, 3, false, null, false,
                        "WEEK_NOT_STARTED"));

        clock.setToday(LocalDate.of(2026, 8, 26));
        assertThat(study(general).currentTarget())
                .isEqualTo(new LeaderGroupResponse.CurrentTarget(null, null, null, 2, false, null, true, null));

        for (int roundNo = 2; roundNo <= general.getPlannedSessions(); roundNo++) {
            fx.studyRound(general, roundNo, LocalDate.of(2026, 7, 21).plusDays(roundNo));
        }
        assertThat(study(general)).extracting(LeaderGroupResponse::suggestedRoundNo, LeaderGroupResponse::currentTarget)
                .containsExactly(null, null);
    }

    private LeaderGroupResponse study(ActivityGroup study) {
        return groups().stream().filter(group -> group.groupId().equals(study.getId())).findFirst().orElseThrow();
    }
}
