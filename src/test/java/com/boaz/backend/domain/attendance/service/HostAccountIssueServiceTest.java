package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.admin.service.AdminService;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.HostAccountFixtures;
import com.boaz.backend.domain.attendance.dto.request.HostAccountIssueRequest;
import com.boaz.backend.domain.attendance.dto.response.HostAccountIssueResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.EffectivePermissions;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import com.boaz.backend.support.TestcontainersBase;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** HOST 계정 발급(ATT-81). 실제 MySQL에서 {@code uk_admin_live_member}·{@code uk_admin_live_username}과 함께 확인한다. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, HostAccountIssueService.class, SeasonWriteGuard.class, AdminService.class, ScopeGuard.class,
        EffectivePermissions.class, HostAccountIssueServiceTest.Config.class})
@ActiveProfiles("test")
@DisplayName("ATT-81 HOST 계정 발급")
class HostAccountIssueServiceTest extends TestcontainersBase {

    @TestConfiguration
    static class Config {
        @Bean
        PasswordEncoder passwordEncoder() {
            return new BCryptPasswordEncoder();
        }
    }

    private static final String PASSWORD = "Boaz!2026host";

    @Autowired TestEntityManager em;
    @Autowired HostAccountIssueService service;
    @Autowired EffectivePermissions effectivePermissions;
    @Autowired PasswordEncoder passwordEncoder;

    private AttendanceFixtures fx;
    private HostAccountFixtures accounts;
    private ActivitySeason season;
    private ActivityGroup group;
    private Member minsu;
    private MemberEnrollment leader;
    private Admin requester;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        accounts = new HostAccountFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        minsu = fx.member("김민수", "B", 26, Track.ANALYSIS, Member.Status.ACTIVE);
        leader = fx.enroll(minsu, season, SeasonRole.ADV, null);
        group = fx.advTeam(season, "ADV 1팀");
        fx.assignLeader(group, leader);
        requester = accounts.operator(fx.member("윤영지"), Admin.TeamName.운영지원팀);
    }

    private static HostAccountIssueRequest request(Long enrollmentId, String username) {
        HostAccountIssueRequest request = new HostAccountIssueRequest();
        ReflectionTestUtils.setField(request, "enrollmentId", enrollmentId);
        ReflectionTestUtils.setField(request, "username", username);
        ReflectionTestUtils.setField(request, "password", PASSWORD);
        return request;
    }

    private HostAccountIssueResponse issue(ActivityGroup target, Long enrollmentId, String username) {
        return service.issue(target.getId(), request(enrollmentId, username), requester);
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOf(CustomException.class)
                .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(code);
    }

    private long liveAccountsOf(Member member) {
        em.clear();
        return em.getEntityManager().createQuery("SELECT COUNT(a) FROM Admin a"
                        + " WHERE a.memberId = :memberId AND a.deletedAt IS NULL", Long.class)
                .setParameter("memberId", member.getId()).getSingleResult();
    }

    private void setMemberStatus(Member member, Member.Status status) {
        em.getEntityManager().createNativeQuery("UPDATE member SET status = :status WHERE id = :id")
                .setParameter("status", status.name()).setParameter("id", member.getId()).executeUpdate();
        em.clear();
    }

    @Test
    @DisplayName("TC-001 현재 그룹장에게 HOST 계정을 만든다. 역할·팀은 서버가 정하고 이름(suffix 없이)·기수·부문은 회원에서 "
            + "복사한다. 비밀번호는 암호화해 저장하고, 응답은 계정 요약과 HAS_ACCOUNT 그룹장 정보다. 그룹장 행은 그대로다")
    void issue() {
        HostAccountIssueResponse response = issue(group, leader.getId(), "minsu_kim");

        em.clear();
        Admin saved = em.find(Admin.class, response.adminId());
        assertThat(saved.getRole()).isEqualTo(Admin.Role.HOST);
        assertThat(saved.getTeamName()).isEqualTo(Admin.TeamName.그룹리더);
        assertThat(saved.isLeader()).isFalse();
        assertThat(saved.getMemberId()).isEqualTo(minsu.getId());
        assertThat(saved.getName()).isEqualTo("김민수");
        assertThat(saved.getTerm()).isEqualTo(26);
        assertThat(saved.getTrack()).isEqualTo(Track.ANALYSIS);
        assertThat(saved.getUsername()).isEqualTo("minsu_kim");
        assertThat(saved.getCreatedBy()).isEqualTo(requester.getId());
        assertThat(passwordEncoder.matches(PASSWORD, saved.getPassword())).isTrue();

        assertThat(response).usingRecursiveComparison().isEqualTo(new HostAccountIssueResponse(saved.getId(),
                "minsu_kim", Admin.Role.HOST, Admin.TeamName.그룹리더, minsu.getId(), group.getId(),
                new HostAccountIssueResponse.Leader(leader.getId(), minsu.getId(), "김민수", "B",
                        HostAccountIssueResponse.HostAccountStatus.HAS_ACCOUNT, "minsu_kim")));
        List<AdminGroupLeader> rows = em.getEntityManager().createQuery(
                "SELECT l FROM AdminGroupLeader l WHERE l.groupId = :id", AdminGroupLeader.class)
                .setParameter("id", group.getId()).getResultList();
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.getEnrollmentId()).isEqualTo(leader.getId());
            assertThat(row.getRevokedAt()).isNull();
        });
    }

    @Test
    @DisplayName("TC-002 발급한 계정은 다음 요청부터 그 그룹 종류의 담당 그룹 권한을 갖는다(admin.member_id로 파생)")
    void derivesOwnGroupPermissions() {
        HostAccountIssueResponse response = issue(group, leader.getId(), "minsu_kim");
        em.clear();

        assertThat(effectivePermissions.of(em.find(Admin.class, response.adminId()))).containsExactlyInAnyOrder(
                Permission.ADMIN_ACCOUNT_SELF_WRITE, Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ,
                Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE);
    }

    @Test
    @DisplayName("TC-003 수료·미수료 회원도 스터디장을 맡을 수 있어 발급한다")
    void completedMembers() {
        for (Member.Status status : List.of(Member.Status.COMPLETED, Member.Status.NOT_COMPLETED)) {
            Member member = fx.member("수료" + status.ordinal(), null, 24, Track.ENGINEERING, status);
            MemberEnrollment enrollment = fx.enroll(member, season, SeasonRole.ADV, null);
            ActivityGroup team = fx.advTeam(season, "ADV " + status.name());
            fx.assignLeader(team, enrollment);

            assertThat(issue(team, enrollment.getId(), "host_" + status.ordinal()).role())
                    .as(status.name()).isEqualTo(Admin.Role.HOST);
        }
    }

    @Test
    @DisplayName("TC-004 이전에 지운 계정이 있어도 새 계정을 만든다. 지운 계정의 username도 다시 쓸 수 있다")
    void reissueAfterDeletion() {
        Admin old = fx.admin(minsu);
        em.find(Admin.class, old.getId()).softDelete();
        em.flush();

        HostAccountIssueResponse response = issue(group, leader.getId(), old.getUsername());

        assertThat(response.adminId()).isNotEqualTo(old.getId());
        assertThat(liveAccountsOf(minsu)).isOne();
    }

    @Test
    @DisplayName("TC-005 [예외] 그룹이 없거나 삭제됐으면 404 GROUP_NOT_FOUND")
    void groupNotFound() {
        group.markDeleted(LocalDateTime.now());
        em.merge(group);
        em.flush();

        assertError(() -> service.issue(999_999L, request(leader.getId(), "minsu_kim"), requester),
                ErrorCode.GROUP_NOT_FOUND);
        assertError(() -> issue(group, leader.getId(), "minsu_kim"), ErrorCode.GROUP_NOT_FOUND);
        assertThat(liveAccountsOf(minsu)).isZero();
    }

    @Test
    @DisplayName("TC-006 [예외] 반기가 DRAFT면 409 SEASON_NOT_ACTIVE(발급 메시지), ARCHIVED면 409 SEASON_ARCHIVED")
    void seasonNotActive() {
        for (ActivitySeason.Status status : List.of(ActivitySeason.Status.DRAFT, ActivitySeason.Status.ARCHIVED)) {
            ActivitySeason other = fx.season(status == ActivitySeason.Status.DRAFT ? 2027 : 2025,
                    ActivitySeason.Half.H1, status);
            Member member = fx.member("다른반기" + status.ordinal());
            MemberEnrollment enrollment = fx.enroll(member, other, SeasonRole.ADV, null);
            ActivityGroup team = fx.advTeam(other, "ADV 1팀");
            fx.assignLeader(team, enrollment);

            if (status == ActivitySeason.Status.DRAFT) {
                assertThatThrownBy(() -> issue(team, enrollment.getId(), "draft_host"))
                        .isInstanceOf(CustomException.class)
                        .hasMessage("진행 중인 반기에서만 계정을 발급할 수 있습니다.")
                        .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.SEASON_NOT_ACTIVE);
            } else {
                assertError(() -> issue(team, enrollment.getId(), "archived_host"), ErrorCode.SEASON_ARCHIVED);
            }
            assertThat(liveAccountsOf(member)).isZero();
        }
    }

    @Test
    @DisplayName("TC-007 [예외] 요청 enrollment_id가 현재 그룹장 등록과 다르면(그룹장이 바뀐 뒤 이전 그룹장 등록, 구성원 등록) "
            + "409 LEADER_CHANGED이고 계정을 만들지 않는다")
    void leaderChanged() {
        Member next = fx.member("박지훈");
        MemberEnrollment nextEnrollment = fx.enroll(next, season, SeasonRole.ADV, null);
        AdminGroupLeader current = em.getEntityManager().createQuery(
                "SELECT l FROM AdminGroupLeader l WHERE l.groupId = :id", AdminGroupLeader.class)
                .setParameter("id", group.getId()).getSingleResult();
        fx.changeLeader(current, nextEnrollment);

        assertError(() -> issue(group, leader.getId(), "minsu_kim"), ErrorCode.LEADER_CHANGED);
        assertError(() -> issue(group, 999_999L, "minsu_kim"), ErrorCode.LEADER_CHANGED);
        assertThat(liveAccountsOf(minsu)).isZero();
        assertThat(liveAccountsOf(next)).isZero();
    }

    @Test
    @DisplayName("TC-008 [예외] 그룹장 회원이 탈퇴면 409 MEMBER_WITHDRAWN, 제명이면 409 MEMBER_EXPELLED, 삭제됐으면 404 "
            + "MEMBER_NOT_FOUND")
    void ineligibleMember() {
        setMemberStatus(minsu, Member.Status.WITHDRAWN);
        assertError(() -> issue(group, leader.getId(), "minsu_kim"), ErrorCode.MEMBER_WITHDRAWN);

        setMemberStatus(minsu, Member.Status.EXPELLED);
        assertError(() -> issue(group, leader.getId(), "minsu_kim"), ErrorCode.MEMBER_EXPELLED);

        setMemberStatus(minsu, Member.Status.ACTIVE);
        em.getEntityManager().createNativeQuery("UPDATE member SET deleted_at = NOW(6) WHERE id = :id")
                .setParameter("id", minsu.getId()).executeUpdate();
        em.clear();
        assertError(() -> issue(group, leader.getId(), "minsu_kim"), ErrorCode.MEMBER_NOT_FOUND);
        assertThat(liveAccountsOf(minsu)).isZero();
    }

    @Test
    @DisplayName("TC-009 [예외] 같은 회원의 활성 계정이 있으면 HOST든 운영진이든 409 DUPLICATE_MEMBER_ACCOUNT")
    void duplicateMemberAccount() {
        Admin host = fx.admin(minsu);
        assertError(() -> issue(group, leader.getId(), "minsu_kim"), ErrorCode.DUPLICATE_MEMBER_ACCOUNT);

        em.find(Admin.class, host.getId()).softDelete();
        em.flush();
        accounts.operator(em.find(Member.class, minsu.getId()), Admin.TeamName.기획팀);
        assertError(() -> issue(group, leader.getId(), "minsu_kim"), ErrorCode.DUPLICATE_MEMBER_ACCOUNT);
        assertThat(liveAccountsOf(minsu)).isOne();
    }

    @Test
    @DisplayName("TC-010 [예외] 삭제되지 않은 다른 계정과 username이 같으면 409 DUPLICATE_USERNAME")
    void duplicateUsername() {
        assertError(() -> issue(group, leader.getId(), requester.getUsername()), ErrorCode.DUPLICATE_USERNAME);
        assertThat(liveAccountsOf(minsu)).isZero();
    }

    @Test
    @DisplayName("TC-011 [예외] 판정 순서: SEASON_NOT_ACTIVE → LEADER_CHANGED → MEMBER_WITHDRAWN → DUPLICATE_MEMBER_ACCOUNT → "
            + "DUPLICATE_USERNAME")
    void order() {
        setMemberStatus(minsu, Member.Status.WITHDRAWN);
        fx.admin(em.find(Member.class, minsu.getId()));
        String takenUsername = requester.getUsername();

        assertError(() -> issue(group, 999_999L, takenUsername), ErrorCode.LEADER_CHANGED);
        assertError(() -> issue(group, leader.getId(), takenUsername), ErrorCode.MEMBER_WITHDRAWN);
        setMemberStatus(minsu, Member.Status.ACTIVE);
        assertError(() -> issue(group, leader.getId(), takenUsername), ErrorCode.DUPLICATE_MEMBER_ACCOUNT);

        ActivitySeason draft = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
        ActivityGroup draftTeam = fx.advTeam(draft, "ADV 1팀");
        fx.assignLeader(draftTeam, fx.enroll(em.find(Member.class, minsu.getId()), draft, SeasonRole.ADV, null));
        assertError(() -> issue(draftTeam, 999_999L, takenUsername), ErrorCode.SEASON_NOT_ACTIVE);
    }
}
