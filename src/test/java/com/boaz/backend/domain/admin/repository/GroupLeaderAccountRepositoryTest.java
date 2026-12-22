package com.boaz.backend.domain.admin.repository;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.admin.repository.GroupLeaderAccountRepository.LeaderAccountRow;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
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
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 그룹 리더 계정 조회 쿼리를 테스트 데이터({@link AttendanceFixtures})로 실제 MySQL에서 확인한다. 진행 상태 경계일은
 * {@code GroupProgressPolicyTest}가 확인하므로 여기서는 행 조건(그룹 종류, 해임, 취소된 등록, 삭제된 그룹, 계정 유무·삭제,
 * 운영진 겸임, 여러 그룹)과 정렬을 본다.
 *
 * <p>ACTIVE 반기는 2026 H2(방학 기간 07-06~08-24, 학기 스터디 시작 09-06, 학기 기간 09-06~10-25)이고 오늘은
 * 2026-09-10이다. 학기 스터디는 진행 중, 방학 스터디는 종료다. 다른 테스트가 남긴 데이터와 섞이지 않게 결과는 이 테스트가
 * 만든 회원의 행만 본다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("그룹 리더 계정 조회 쿼리")
class GroupLeaderAccountRepositoryTest extends TestcontainersBase {

    private static final LocalDate TODAY = LocalDate.of(2026, 9, 10);

    @Autowired GroupLeaderAccountRepository repository;
    @Autowired TestEntityManager em;

    private AttendanceFixtures fx;
    private ActivitySeason active;
    private SeasonPeriod semester;
    private SeasonPeriod vacation;
    private int seq;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        active = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        semester = fx.period(active, SeasonPeriod.Type.SEMESTER);
        vacation = fx.period(active, SeasonPeriod.Type.VACATION);
    }

    private Member member(String name, int term, Track track) {
        return fx.member(name, null, term, track, Member.Status.ACTIVE);
    }

    /** ACTIVE 반기에 등록한 회원. */
    private MemberEnrollment leaderEnrollment(Member member) {
        return fx.enroll(member, active);
    }

    private Admin operator(Member member, Admin.TeamName team, boolean isLeader) {
        return em.persistFlushFind(Admin.builder()
                .username("op" + member.getId()).password("{noop}pw")
                .role(Admin.Role.ofOperatorTeam(team)).name(member.getName()).track(member.getTrack())
                .term(member.getTerm()).teamName(team).memberId(member.getId()).isLeader(isLeader)
                .build());
    }

    private ActivityGroup menmen(SeasonPeriod period, String name) {
        return em.persistFlushFind(ActivityGroup.builder()
                .activitySeasonId(period.getActivitySeasonId()).seasonPeriodId(period.getId())
                .groupType(GroupType.STUDY).studyKind(ActivityGroup.StudyKind.MENMEN)
                .name(name).track(Track.ANALYSIS).plannedSessions(10)
                .build());
    }

    private ActivityGroup advTeam(ActivitySeason season) {
        return fx.advTeam(season, "ADV 팀 " + (++seq));
    }

    private void softDelete(String table, Long id) {
        em.getEntityManager().createNativeQuery("UPDATE " + table + " SET deleted_at = NOW() WHERE id = ?1")
                .setParameter(1, id).executeUpdate();
    }

    private List<LeaderAccountRow> inProgress(GroupType type, Member... members) {
        em.clear();
        return only(repository.findInProgressLeaders(type, TODAY), members);
    }

    private List<LeaderAccountRow> withAccount(Member... members) {
        em.clear();
        return only(repository.findInProgressLeadersWithAccount(TODAY), members);
    }

    private static List<LeaderAccountRow> only(List<LeaderAccountRow> rows, Member... members) {
        Set<Long> ids = Arrays.stream(members).map(Member::getId).collect(Collectors.toSet());
        return rows.stream().filter(r -> ids.contains(r.getMemberId())).toList();
    }

    @Nested
    @DisplayName("ADMIN-13 그룹 리더 계정 현황 조회")
    class FindInProgressLeaders {

        @Test
        @DisplayName("TC-004 group_type으로 고른 종류의 진행 중 그룹만: 다른 종류, DRAFT·ARCHIVED 반기 그룹, 운영 기간이 끝난 스터디는 빠진다")
        void groupTypeAndProgress() {
            Member adv = member("ADV", 27, Track.ANALYSIS);
            ActivityGroup advGroup = advTeam(active);
            fx.assignLeader(advGroup, leaderEnrollment(adv));
            Member study = member("학기", 27, Track.ANALYSIS);
            ActivityGroup studyGroup = menmen(semester, "학기 멘멘");
            fx.assignLeader(studyGroup, leaderEnrollment(study));
            Member endedStudy = member("방학", 27, Track.ANALYSIS);
            fx.assignLeader(fx.generalStudy(vacation, "끝난 방학 스터디"), leaderEnrollment(endedStudy));
            Member draft = member("다음", 27, Track.ANALYSIS);
            ActivitySeason draftSeason = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            fx.assignLeader(advTeam(draftSeason), fx.enroll(draft, draftSeason));
            Member archived = member("지난", 27, Track.ANALYSIS);
            ActivitySeason archivedSeason = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            fx.assignLeader(advTeam(archivedSeason), fx.enroll(archived, archivedSeason));
            Member[] all = {adv, study, endedStudy, draft, archived};

            assertThat(inProgress(GroupType.ADV_TEAM, all))
                    .extracting(LeaderAccountRow::getGroupId, LeaderAccountRow::getGroupType,
                            LeaderAccountRow::getStudyKind, LeaderAccountRow::getMemberId)
                    .containsExactly(tuple(advGroup.getId(), GroupType.ADV_TEAM, null, adv.getId()));
            assertThat(inProgress(GroupType.STUDY, all))
                    .extracting(LeaderAccountRow::getGroupId, LeaderAccountRow::getGroupName,
                            LeaderAccountRow::getStudyKind, LeaderAccountRow::getMemberId)
                    .containsExactly(tuple(studyGroup.getId(), "학기 멘멘", ActivityGroup.StudyKind.MENMEN,
                            study.getId()));
        }

        @Test
        @DisplayName("TC-005 해임된 그룹장 대신 새 그룹장이 나오고, 취소된 등록의 그룹장과 삭제된 그룹은 빠진다")
        void currentLeaderOnly() {
            Member before = member("이전", 27, Track.ANALYSIS);
            Member after = member("새", 27, Track.ANALYSIS);
            ActivityGroup changed = advTeam(active);
            AdminGroupLeader first = fx.assignLeader(changed, leaderEnrollment(before));
            fx.changeLeader(first, leaderEnrollment(after));
            Member cancelled = member("취소", 27, Track.ANALYSIS);
            MemberEnrollment cancelledEnrollment = leaderEnrollment(cancelled);
            fx.assignLeader(advTeam(active), cancelledEnrollment);
            fx.cancel(cancelledEnrollment);
            Member deletedGroupLeader = member("삭제", 27, Track.ANALYSIS);
            ActivityGroup deleted = advTeam(active);
            fx.assignLeader(deleted, leaderEnrollment(deletedGroupLeader));
            softDelete("activity_group", deleted.getId());

            assertThat(inProgress(GroupType.ADV_TEAM, before, after, cancelled, deletedGroupLeader))
                    .extracting(LeaderAccountRow::getGroupId, LeaderAccountRow::getMemberId)
                    .containsExactly(tuple(changed.getId(), after.getId()));
        }

        @Test
        @DisplayName("TC-006 계정 칸: HOST·운영진 계정은 그 계정을 채우고, 계정이 없거나 삭제된 계정만 있으면 null이다")
        void accountColumns() {
            Member host = member("가", 27, Track.ANALYSIS);
            Admin hostAccount = fx.admin(host);
            Member op = member("나", 27, Track.ANALYSIS);
            Admin opAccount = operator(op, Admin.TeamName.운영지원팀, true);
            Member none = member("다", 27, Track.ANALYSIS);
            Member deletedOnly = member("라", 27, Track.ANALYSIS);
            softDelete("admin", fx.admin(deletedOnly).getId());
            Member reissued = member("마", 27, Track.ANALYSIS);
            softDelete("admin", operator(reissued, Admin.TeamName.기획팀, false).getId());
            Admin reissuedAccount = fx.admin(reissued);
            for (Member m : List.of(host, op, none, deletedOnly, reissued)) {
                fx.assignLeader(advTeam(active), leaderEnrollment(m));
            }

            assertThat(inProgress(GroupType.ADV_TEAM, host, op, none, deletedOnly, reissued))
                    .extracting(LeaderAccountRow::getMemberId, LeaderAccountRow::getAdminId,
                            LeaderAccountRow::getUsername, LeaderAccountRow::getRole)
                    .containsExactly(
                            tuple(host.getId(), hostAccount.getId(), hostAccount.getUsername(), Admin.Role.HOST),
                            tuple(op.getId(), opAccount.getId(), opAccount.getUsername(), Admin.Role.TEAM),
                            tuple(none.getId(), null, null, null),
                            tuple(deletedOnly.getId(), null, null, null),
                            tuple(reissued.getId(), reissuedAccount.getId(), reissuedAccount.getUsername(),
                                    Admin.Role.HOST));
        }

        @Test
        @DisplayName("TC-007 여러 그룹을 맡은 리더는 그룹마다 반복되고, 기수 → 부문(enum 순서) → 이름 → member id → 그룹 이름 → 그룹 id 순이다")
        void repeatAndOrder() {
            Member eng = member("가", 27, Track.ENGINEERING);
            Member vis = member("가", 27, Track.VISUALIZATION);
            Member anaNa = member("나", 27, Track.ANALYSIS);
            Member anaGa2 = member("가", 27, Track.ANALYSIS);
            Member anaGa1 = member("가", 27, Track.ANALYSIS);
            Member older = member("하", 26, Track.ENGINEERING);
            ActivityGroup teamB = fx.advTeam(active, "B팀");
            ActivityGroup teamA = fx.advTeam(active, "A팀");
            MemberEnrollment multi = leaderEnrollment(anaGa2);
            fx.assignLeader(teamB, multi);
            fx.assignLeader(teamA, multi);
            for (Member m : List.of(eng, vis, anaNa, anaGa1, older)) {
                fx.assignLeader(advTeam(active), leaderEnrollment(m));
            }
            Admin multiAccount = fx.admin(anaGa2);

            List<LeaderAccountRow> rows = inProgress(GroupType.ADV_TEAM, eng, vis, anaNa, anaGa2, anaGa1, older);

            assertThat(rows).extracting(LeaderAccountRow::getMemberId).containsExactly(
                    older.getId(), anaGa2.getId(), anaGa2.getId(), anaGa1.getId(), anaNa.getId(),
                    vis.getId(), eng.getId());
            assertThat(rows.subList(1, 3))
                    .extracting(LeaderAccountRow::getGroupName, LeaderAccountRow::getAdminId)
                    .containsExactly(tuple("A팀", multiAccount.getId()), tuple("B팀", multiAccount.getId()));
        }
    }

    @Nested
    @DisplayName("ADMIN-09 계정이 있는 그룹 리더 목록 조회")
    class FindInProgressLeadersWithAccount {

        @Test
        @DisplayName("TC-004 계정이 있는 리더만: 계정이 없거나 삭제된 계정만 있는 리더는 빠지고, role로 거르지 않아 운영진 겸임도 나온다")
        void accountHoldersOnly() {
            Member host = member("가", 27, Track.ANALYSIS);
            fx.admin(host);
            Member op = member("나", 27, Track.ANALYSIS);
            Admin opAccount = operator(op, Admin.TeamName.서비스운영팀, true);
            Member none = member("다", 27, Track.ANALYSIS);
            Member deletedOnly = member("라", 27, Track.ANALYSIS);
            softDelete("admin", fx.admin(deletedOnly).getId());
            for (Member m : List.of(host, op, none, deletedOnly)) {
                fx.assignLeader(advTeam(active), leaderEnrollment(m));
            }

            assertThat(withAccount(host, op, none, deletedOnly))
                    .extracting(LeaderAccountRow::getMemberId, LeaderAccountRow::getRole,
                            LeaderAccountRow::getTeamName, LeaderAccountRow::getIsLeader)
                    .containsExactly(
                            tuple(host.getId(), Admin.Role.HOST, Admin.TeamName.그룹리더, false),
                            tuple(op.getId(), opAccount.getRole(), Admin.TeamName.서비스운영팀, true));
        }

        @Test
        @DisplayName("TC-005 ADV 팀과 스터디를 모두 보고, 진행 중이 아닌 그룹·해임된 그룹장·취소된 등록·삭제된 그룹은 빠진다")
        void bothTypesAndCurrentOnly() {
            Member leader = member("가", 27, Track.ANALYSIS);
            fx.admin(leader);
            MemberEnrollment enrollment = leaderEnrollment(leader);
            ActivityGroup adv = advTeam(active);
            fx.assignLeader(adv, enrollment);
            ActivityGroup study = fx.generalStudy(semester, "학기 스터디");
            fx.assignLeader(study, enrollment);
            fx.assignLeader(fx.generalStudy(vacation, "끝난 방학 스터디"), enrollment);
            ActivityGroup deleted = advTeam(active);
            fx.assignLeader(deleted, enrollment);
            softDelete("activity_group", deleted.getId());
            Member other = member("나", 27, Track.ANALYSIS);
            fx.admin(other);
            fx.changeLeader(fx.assignLeader(advTeam(active), enrollment), leaderEnrollment(other));

            Member cancelled = member("다", 27, Track.ANALYSIS);
            fx.admin(cancelled);
            MemberEnrollment cancelledEnrollment = leaderEnrollment(cancelled);
            fx.assignLeader(advTeam(active), cancelledEnrollment);
            fx.cancel(cancelledEnrollment);
            Member archived = member("라", 27, Track.ANALYSIS);
            fx.admin(archived);
            ActivitySeason archivedSeason = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            fx.assignLeader(advTeam(archivedSeason), fx.enroll(archived, archivedSeason));

            assertThat(withAccount(leader, cancelled, archived))
                    .extracting(LeaderAccountRow::getMemberId, LeaderAccountRow::getGroupId,
                            LeaderAccountRow::getGroupType)
                    .containsExactlyInAnyOrder(
                            tuple(leader.getId(), adv.getId(), GroupType.ADV_TEAM),
                            tuple(leader.getId(), study.getId(), GroupType.STUDY));
        }

        @Test
        @DisplayName("TC-006 기수 → 부문(enum 순서) → 이름 → member id 순이고, 한 사람의 행은 그룹 이름 → 그룹 id 순으로 붙어 나온다")
        void order() {
            Member eng = member("가", 27, Track.ENGINEERING);
            Member vis = member("가", 27, Track.VISUALIZATION);
            Member ana = member("나", 27, Track.ANALYSIS);
            Member older = member("하", 26, Track.ENGINEERING);
            for (Member m : List.of(eng, vis, ana, older)) {
                fx.admin(m);
            }
            MemberEnrollment anaEnrollment = leaderEnrollment(ana);
            fx.assignLeader(fx.generalStudy(semester, "B 스터디"), anaEnrollment);
            fx.assignLeader(fx.advTeam(active, "C팀"), anaEnrollment);
            fx.assignLeader(fx.generalStudy(semester, "A 스터디"), anaEnrollment);
            for (Member m : List.of(eng, vis, older)) {
                fx.assignLeader(advTeam(active), leaderEnrollment(m));
            }

            assertThat(withAccount(eng, vis, ana, older))
                    .extracting(LeaderAccountRow::getMemberId)
                    .containsExactly(older.getId(), ana.getId(), ana.getId(), ana.getId(), vis.getId(), eng.getId());
            assertThat(withAccount(ana)).extracting(LeaderAccountRow::getGroupName)
                    .containsExactly("A 스터디", "B 스터디", "C팀");
        }
    }
}
