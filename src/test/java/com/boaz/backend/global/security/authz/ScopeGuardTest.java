package com.boaz.backend.global.security.authz;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository.CurrentGroupLeader;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.service.SeasonSchedule;
import com.boaz.backend.domain.member.entity.Member.Status;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.AuthFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.boaz.backend.global.security.authz.Permission.*;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 3층 범위 판정. 2층을 이미 통과한 주체가 <b>대상</b>을 봐야만 갈리는 지점만 본다.
 *
 * <p>검증의 핵심은 <b>순서</b>다 — 넓은 permission을 먼저 보지 않으면 전체 권한자가 "본인 것 아님"으로
 * 거부된다. 각 메서드마다 그 역전이 일어나는 조합(전체 권한 + 남의 대상)을 따로 둔다.
 *
 * <p>권한은 이제 인자로 받는다. 즉 여기 넘기는 집합이 곧 {@code AdminUserDetails}가 들고 다니는 집합이고,
 * {@code EffectivePermissions}를 다시 부르지 않는다.
 */
class ScopeGuardTest {

    private final AdminGroupLeaderRepository leaderRepository = mock(AdminGroupLeaderRepository.class);
    private final ScopeGuard scopeGuard = new ScopeGuard(leaderRepository);

    private static final long SELF = 1L;
    private static final long OTHER = 2L;

    private Admin self() {
        return AuthFixtures.admin(SELF, Admin.Role.TEAM, Admin.TeamName.서비스운영팀);
    }

    private Admin self(Track track) {
        return AuthFixtures.admin(SELF, Admin.Role.TEAM, Admin.TeamName.서비스운영팀, track);
    }

    @Nested
    @DisplayName("축 ① 부문 — checkTrack")
    class CheckTrack {

        @Test
        @DisplayName("TC-001 전 부문 권한자는 남의 부문도 통과한다")
        void allTrackPassesOtherTrack() {
            Admin admin = self(Track.ANALYSIS);

            assertThatCode(() -> scopeGuard.checkTrack(
                    admin, Set.of(EVALUATION_ALL_TRACK_WRITE), Track.ENGINEERING))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-002 전 부문 권한자는 본인 부문도 당연히 통과한다")
        void allTrackPassesOwnTrack() {
            Admin admin = self(Track.ANALYSIS);

            assertThatCode(() -> scopeGuard.checkTrack(
                    admin, Set.of(EVALUATION_ALL_TRACK_WRITE), Track.ANALYSIS))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-003 본인 부문 권한자는 본인 부문만 통과한다")
        void ownTrackPassesOwnTrack() {
            Admin admin = self(Track.ANALYSIS);

            assertThatCode(() -> scopeGuard.checkTrack(
                    admin, Set.of(EVALUATION_OWN_TRACK_WRITE), Track.ANALYSIS))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-004 본인 부문 권한자가 남의 부문을 평가하면 거부된다")
        void ownTrackDeniesOtherTrack() {
            Admin admin = self(Track.ANALYSIS);

            assertThatThrownBy(() -> scopeGuard.checkTrack(
                    admin, Set.of(EVALUATION_OWN_TRACK_WRITE), Track.ENGINEERING))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-005 권한 0이어도 본인 부문이면 3층은 통과한다 — 보유 여부는 2층 몫이다")
        void emptyPermissionsStillPassesOwnTrack() {
            Admin admin = self(Track.ANALYSIS);

            assertThatCode(() -> scopeGuard.checkTrack(admin, Set.of(), Track.ANALYSIS))
                    .doesNotThrowAnyException();
        }
    }

    private Admin target(long id, Admin.Role role) {
        Admin.TeamName team = role == Admin.Role.HOST ? Admin.TeamName.그룹리더 : Admin.TeamName.서비스운영팀;
        return AuthFixtures.admin(id, role, team);
    }

    @Nested
    @DisplayName("축 ③ 본인과 대상 role — checkAccountRead")
    class CheckAccountRead {

        @Test
        @DisplayName("TC-011 ADMIN_ACCOUNT_READ 보유자는 남의 운영진 계정도 통과한다")
        void readPassesOther() {
            assertThatCode(() -> scopeGuard.checkAccountRead(
                    self(), Set.of(ADMIN_ACCOUNT_READ), target(OTHER, Admin.Role.TEAM)))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-012 SELF_READ 만 있으면 본인 계정은 통과한다")
        void selfReadPassesSelf() {
            assertThatCode(() -> scopeGuard.checkAccountRead(
                    self(), Set.of(ADMIN_ACCOUNT_SELF_READ), self()))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-013 SELF_READ 만 있으면 남의 계정은 거부된다")
        void selfReadDeniesOther() {
            assertThatThrownBy(() -> scopeGuard.checkAccountRead(
                    self(), Set.of(ADMIN_ACCOUNT_SELF_READ), target(OTHER, Admin.Role.TEAM)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-014 둘 다 있으면 넓은 쪽이 먼저다 — 남의 계정에서 거부되지 않는다")
        void widerPermissionWinsOverSelfOnly() {
            assertThatCode(() -> scopeGuard.checkAccountRead(
                    self(), Set.of(ADMIN_ACCOUNT_SELF_READ, ADMIN_ACCOUNT_READ), target(OTHER, Admin.Role.SUPER)))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-015 ADMIN_ACCOUNT_WRITE 로는 조회 범위가 열리지 않는다")
        void writePermissionDoesNotOpenRead() {
            assertThatThrownBy(() -> scopeGuard.checkAccountRead(
                    self(), Set.of(ADMIN_ACCOUNT_WRITE), target(OTHER, Admin.Role.TEAM)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-028 HOST_ACCOUNT_READ 보유자는 남의 HOST 계정을 통과한다")
        void hostReadPassesHost() {
            assertThatCode(() -> scopeGuard.checkAccountRead(
                    self(), Set.of(HOST_ACCOUNT_READ), target(OTHER, Admin.Role.HOST)))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-029 HOST_ACCOUNT_READ 만으로는 운영진 계정(그룹 리더 겸임 포함)이 거부된다")
        void hostReadDeniesOperator() {
            assertThatThrownBy(() -> scopeGuard.checkAccountRead(
                    self(), Set.of(HOST_ACCOUNT_READ), target(OTHER, Admin.Role.TEAM)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-030 ADMIN_ACCOUNT_READ 만으로는 HOST 계정이 거부된다")
        void accountReadDeniesHost() {
            assertThatThrownBy(() -> scopeGuard.checkAccountRead(
                    self(), Set.of(ADMIN_ACCOUNT_READ), target(OTHER, Admin.Role.HOST)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-031 HOST 본인도 SELF_READ 가 없으면 거부된다 — 본인 정보는 /accounts/me 로 본다")
        void hostWithoutSelfReadDenied() {
            Admin host = target(SELF, Admin.Role.HOST);
            assertThatThrownBy(() -> scopeGuard.checkAccountRead(
                    host, DefaultPermissions.of(Admin.Role.HOST, Admin.TeamName.그룹리더), host))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }
    }

    @Nested
    @DisplayName("축 ③ 본인과 대상 role — checkPasswordWrite")
    class CheckPasswordWrite {

        @Test
        @DisplayName("TC-032 ADMIN_ACCOUNT_WRITE 보유자는 남의 운영진·HOST 계정 모두 통과한다")
        void accountWritePassesAll() {
            assertThatCode(() -> scopeGuard.checkPasswordWrite(
                    self(), Set.of(ADMIN_ACCOUNT_WRITE), target(OTHER, Admin.Role.SUPER)))
                    .doesNotThrowAnyException();
            assertThatCode(() -> scopeGuard.checkPasswordWrite(
                    self(), Set.of(ADMIN_ACCOUNT_WRITE), target(OTHER, Admin.Role.HOST)))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-033 HOST_ACCOUNT_WRITE 보유자는 남의 HOST 계정을 통과한다")
        void hostWritePassesHost() {
            assertThatCode(() -> scopeGuard.checkPasswordWrite(
                    self(), Set.of(HOST_ACCOUNT_WRITE), target(OTHER, Admin.Role.HOST)))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-034 HOST_ACCOUNT_WRITE 만으로는 운영진 계정(그룹 리더 겸임 포함)이 거부된다")
        void hostWriteDeniesOperator() {
            assertThatThrownBy(() -> scopeGuard.checkPasswordWrite(
                    self(), Set.of(HOST_ACCOUNT_WRITE), target(OTHER, Admin.Role.TEAM)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-035 SELF_WRITE 만 있으면 본인 계정은 통과하고 남의 계정은 거부된다")
        void selfWriteOnlySelf() {
            assertThatCode(() -> scopeGuard.checkPasswordWrite(
                    self(), Set.of(ADMIN_ACCOUNT_SELF_WRITE), self()))
                    .doesNotThrowAnyException();
            assertThatThrownBy(() -> scopeGuard.checkPasswordWrite(
                    self(), Set.of(ADMIN_ACCOUNT_SELF_WRITE), target(OTHER, Admin.Role.HOST)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-036 SELF_WRITE 와 HOST_ACCOUNT_WRITE 를 함께 가져도 남의 운영진 계정은 거부된다")
        void combinedStillDeniesOperator() {
            assertThatThrownBy(() -> scopeGuard.checkPasswordWrite(
                    self(), Set.of(ADMIN_ACCOUNT_SELF_WRITE, HOST_ACCOUNT_WRITE), target(OTHER, Admin.Role.TEAM)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }
    }

    @Nested
    @DisplayName("대상 role — checkOperatorTeamWrite, checkPermissionWrite")
    class CheckTargetRole {

        @Test
        @DisplayName("TC-037 팀 수정: SUPER·TEAM 대상은 통과하고 MASTER·HOST 대상은 거부된다")
        void operatorTeamWrite() {
            assertThatCode(() -> scopeGuard.checkOperatorTeamWrite(Admin.Role.SUPER)).doesNotThrowAnyException();
            assertThatCode(() -> scopeGuard.checkOperatorTeamWrite(Admin.Role.TEAM)).doesNotThrowAnyException();
            assertThatThrownBy(() -> scopeGuard.checkOperatorTeamWrite(Admin.Role.MASTER))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
            assertThatThrownBy(() -> scopeGuard.checkOperatorTeamWrite(Admin.Role.HOST))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-038 커스텀 권한: 남의 SUPER·TEAM 계정만 통과한다")
        void permissionWriteOtherOperator() {
            assertThatCode(() -> scopeGuard.checkPermissionWrite(self(), target(OTHER, Admin.Role.SUPER)))
                    .doesNotThrowAnyException();
            assertThatCode(() -> scopeGuard.checkPermissionWrite(self(), target(OTHER, Admin.Role.TEAM)))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-039 커스텀 권한: 본인 계정과 MASTER·HOST 계정은 거부된다")
        void permissionWriteDenied() {
            assertThatThrownBy(() -> scopeGuard.checkPermissionWrite(self(), self()))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
            assertThatThrownBy(() -> scopeGuard.checkPermissionWrite(self(), target(OTHER, Admin.Role.MASTER)))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
            assertThatThrownBy(() -> scopeGuard.checkPermissionWrite(self(), target(OTHER, Admin.Role.HOST)))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }
    }

    @Nested
    @DisplayName("기본 세트를 그대로 넣었을 때 — 매트릭스 열이 실제로 이렇게 갈린다")
    class WithDefaultSets {

        @Test
        @DisplayName("TC-016 (MASTER, 서비스운영팀)은 ADMIN_ACCOUNT_WRITE 보유자라 남의 계정 비밀번호를 통과한다")
        void masterPassesOtherAccount() {
            Admin master = AuthFixtures.admin(SELF, Admin.Role.MASTER, Admin.TeamName.서비스운영팀);
            Set<Permission> permissions =
                    DefaultPermissions.of(Admin.Role.MASTER, Admin.TeamName.서비스운영팀);

            assertThatCode(() -> scopeGuard.checkPasswordWrite(master, permissions, target(OTHER, Admin.Role.TEAM)))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-017 (TEAM, 운영지원팀)은 ADMIN_ACCOUNT_READ 가 없어 남의 계정 조회가 거부된다")
        void supportTeamDeniedOnOtherAccount() {
            Admin support = AuthFixtures.admin(SELF, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
            Set<Permission> permissions =
                    DefaultPermissions.of(Admin.Role.TEAM, Admin.TeamName.운영지원팀);

            assertThatThrownBy(() -> scopeGuard.checkAccountRead(support, permissions, target(OTHER, Admin.Role.TEAM)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-018 (TEAM, 운영지원팀)도 본인 계정 조회는 통과한다 — SELF_READ 를 갖는다")
        void supportTeamPassesOnSelf() {
            Admin support = AuthFixtures.admin(SELF, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
            Set<Permission> permissions =
                    DefaultPermissions.of(Admin.Role.TEAM, Admin.TeamName.운영지원팀);

            assertThatCode(() -> scopeGuard.checkAccountRead(support, permissions, support))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-019 (SUPER, 차기대표진)은 전 부문 평가 권한이라 남의 부문도 통과한다")
        void nextRepPassesOtherTrack() {
            Admin nextRep = AuthFixtures.admin(
                    SELF, Admin.Role.SUPER, Admin.TeamName.차기대표진, Track.ANALYSIS);
            Set<Permission> permissions =
                    DefaultPermissions.of(Admin.Role.SUPER, Admin.TeamName.차기대표진);

            assertThatCode(() -> scopeGuard.checkTrack(nextRep, permissions, Track.ENGINEERING))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-020 (SUPER, 대표진)은 본인 부문 평가뿐이라 남의 부문이 거부된다")
        void currentRepDeniedOnOtherTrack() {
            Admin rep = AuthFixtures.admin(
                    SELF, Admin.Role.SUPER, Admin.TeamName.대표진, Track.ANALYSIS);
            Set<Permission> permissions =
                    DefaultPermissions.of(Admin.Role.SUPER, Admin.TeamName.대표진);

            assertThatThrownBy(() -> scopeGuard.checkTrack(rep, permissions, Track.ENGINEERING))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }
    }

    @Nested
    @DisplayName("축 ④ 대상 회원 상태 — checkMemberRead")
    class CheckMemberRead {

        @Test
        @DisplayName("TC-021 ACTIVE만 조회하면 활동 기수 조회 권한으로 통과한다")
        void activeOnlyWithActiveRead() {
            assertThatCode(() -> scopeGuard.checkMemberRead(Set.of(MEMBER_ACTIVE_READ), Set.of(Status.ACTIVE)))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-022 ACTIVE가 아닌 상태가 하나라도 있으면 활동 기수 조회 권한만으로는 거부된다")
        void nonActiveWithActiveReadDenied() {
            assertThatThrownBy(() -> scopeGuard.checkMemberRead(
                    Set.of(MEMBER_ACTIVE_READ), Set.of(Status.ACTIVE, Status.COMPLETED)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-023 전체 기수 조회 권한은 ACTIVE만 조회할 때도 통과한다")
        void allReadCoversActive() {
            assertThatCode(() -> scopeGuard.checkMemberRead(Set.of(MEMBER_ALL_READ), Set.of(Status.ACTIVE)))
                    .doesNotThrowAnyException();
            assertThatCode(() -> scopeGuard.checkMemberRead(Set.of(MEMBER_ALL_READ), Set.of(Status.EXPELLED)))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-024 쓰기 권한으로는 조회 범위가 열리지 않는다")
        void writeDoesNotOpenRead() {
            assertThatThrownBy(() -> scopeGuard.checkMemberRead(
                    Set.of(MEMBER_ACTIVE_WRITE, MEMBER_ALL_WRITE), Set.of(Status.ACTIVE)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }
    }

    @Nested
    @DisplayName("축 ④ 대상 회원 상태 — checkMemberWrite")
    class CheckMemberWrite {

        @Test
        @DisplayName("TC-025 관련 상태에 ACTIVE가 있으면 활동 기수 관리 권한이 필요하다")
        void activeNeedsActiveWrite() {
            assertThatCode(() -> scopeGuard.checkMemberWrite(
                    Set.of(MEMBER_ACTIVE_WRITE), Set.of(Status.ACTIVE, Status.WITHDRAWN)))
                    .doesNotThrowAnyException();
            assertThatThrownBy(() -> scopeGuard.checkMemberWrite(
                    Set.of(MEMBER_ALL_WRITE), Set.of(Status.ACTIVE, Status.WITHDRAWN)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-026 관련 상태가 모두 ACTIVE가 아니면 전체 기수 관리 권한이 필요하다")
        void nonActiveNeedsAllWrite() {
            assertThatCode(() -> scopeGuard.checkMemberWrite(
                    Set.of(MEMBER_ALL_WRITE), Set.of(Status.COMPLETED, Status.WITHDRAWN)))
                    .doesNotThrowAnyException();
            assertThatThrownBy(() -> scopeGuard.checkMemberWrite(
                    Set.of(MEMBER_ACTIVE_WRITE), Set.of(Status.COMPLETED)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-027 (SUPER, 대표진)은 전체 기수 관리만 있어 ACTIVE 회원 등록이 거부되고 수료 회원 등록은 통과한다")
        void representativeDefaultSet() {
            Set<Permission> permissions = DefaultPermissions.of(Admin.Role.SUPER, Admin.TeamName.대표진);

            assertThatThrownBy(() -> scopeGuard.checkMemberWrite(permissions, Set.of(Status.ACTIVE)))
                    .isInstanceOf(CustomException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
            assertThatCode(() -> scopeGuard.checkMemberWrite(permissions, Set.of(Status.COMPLETED)))
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("축 ② 담당 그룹 — checkGroupEntry. 주체×동작 격자는 GroupEntryScopeGridTest(실제 DB)가 본다")
    class CheckGroupEntry {

        private static final long MEMBER = 70L;
        private static final long GROUP = 20L;
        private static final long SEASON = 1L;

        private final SeasonSchedule schedule = mock(SeasonSchedule.class);

        private Admin leaderAccount(Long memberId) {
            Admin admin = Admin.builder().username("host").password("ENC").role(Admin.Role.HOST).name("박지훈")
                    .track(Track.ENGINEERING).term(27).teamName(Admin.TeamName.그룹리더).memberId(memberId).build();
            ReflectionTestUtils.setField(admin, "id", 901L);
            return admin;
        }

        private ActivitySeason season(ActivitySeason.Status status, Integer entryFrom) {
            ActivitySeason season = ActivitySeason.builder().name("2026-2").status(status)
                    .advLeaderEntryFromWeekNo(entryFrom).build();
            ReflectionTestUtils.setField(season, "id", SEASON);
            return season;
        }

        private ActivityGroup group(GroupType type) {
            ActivityGroup group = ActivityGroup.builder().activitySeasonId(SEASON).groupType(type).name("그룹").build();
            ReflectionTestUtils.setField(group, "id", GROUP);
            return group;
        }

        private void givenLeader(Long memberId) {
            CurrentGroupLeader leader = mock(CurrentGroupLeader.class);
            when(leader.getMemberId()).thenReturn(memberId);
            when(leaderRepository.findCurrentLeader(GROUP)).thenReturn(Optional.of(leader));
        }

        private static Set<Permission> own(GroupType type) {
            return type == GroupType.ADV_TEAM
                    ? EnumSet.of(ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ, ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE)
                    : EnumSet.of(ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ, ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE);
        }

        @Test
        @DisplayName("TC-040 담당 그룹 permission이 없으면 그룹장 조회 없이 403. 모든 그룹 permission만으로는 통과하지 않는다"
                + "(리더 경로는 HOST 전용, ATT-67~71)")
        void permissionFirst() {
            Set<Permission> allGroups = EnumSet.of(ATTENDANCE_STUDY_ENTRY_READ, ATTENDANCE_STUDY_ENTRY_WRITE,
                    ATTENDANCE_STUDY_READ, ATTENDANCE_STUDY_WRITE);

            for (AccessAction action : AccessAction.values()) {
                assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), allGroups,
                        group(GroupType.STUDY), season(ActivitySeason.Status.ACTIVE, 4), action, null, null))
                        .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
            }
            verify(leaderRepository, never()).findCurrentLeader(anyLong());
        }

        @Test
        @DisplayName("TC-041 그룹 종류와 동작에 맞는 담당 그룹 permission 하나만 본다. 조회 permission으로 쓰기, ADV permission으로 "
                + "스터디는 403")
        void permissionByTypeAndAction() {
            givenLeader(MEMBER);
            ActivitySeason active = season(ActivitySeason.Status.ACTIVE, 4);

            assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER),
                    EnumSet.of(ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ), group(GroupType.STUDY), active,
                    AccessAction.WRITE, null, null))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
            assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.ADV_TEAM),
                    group(GroupType.STUDY), active, AccessAction.READ, null, null))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
            assertThatCode(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER),
                    EnumSet.of(ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE), group(GroupType.STUDY), active,
                    AccessAction.WRITE, null, null)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-042 회원 연결이 없는 계정, 다른 회원이 그룹장인 그룹, 그룹장 행이 없는 그룹은 403")
        void notCurrentLeader() {
            ActivitySeason active = season(ActivitySeason.Status.ACTIVE, 4);
            ActivityGroup study = group(GroupType.STUDY);

            assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(null), own(GroupType.STUDY), study,
                    active, AccessAction.READ, null, null))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
            givenLeader(71L);
            assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.STUDY), study,
                    active, AccessAction.READ, null, null))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
            when(leaderRepository.findCurrentLeader(GROUP)).thenReturn(Optional.empty());
            assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.STUDY), study,
                    active, AccessAction.READ, null, null))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-043 반기가 ACTIVE가 아니거나(DRAFT·ARCHIVED) 그룹이 삭제됐으면 그룹장이어도 403")
        void notActive() {
            givenLeader(MEMBER);
            ActivityGroup deleted = group(GroupType.STUDY);
            deleted.markDeleted(LocalDateTime.now());

            for (ActivitySeason.Status status : List.of(ActivitySeason.Status.DRAFT, ActivitySeason.Status.ARCHIVED)) {
                assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.STUDY),
                        group(GroupType.STUDY), season(status, 4), AccessAction.READ, null, null))
                        .as(status.name()).hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
            }
            assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.STUDY), deleted,
                    season(ActivitySeason.Status.ACTIVE, 4), AccessAction.READ, null, null))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-044 ADV 쓰기는 리더 입력이 열린 주차만 통과하고 아니면 409 LEADER_ENTRY_NOT_OPEN. 조회와 스터디 쓰기는 "
                + "주차를 보지 않는다")
        void advLeaderEntry() {
            givenLeader(MEMBER);
            ActivitySeason active = season(ActivitySeason.Status.ACTIVE, 4);
            when(schedule.isAdvLeaderEntryOpen(8, 4)).thenReturn(true);
            when(schedule.isAdvLeaderEntryOpen(7, 4)).thenReturn(false);

            assertThatCode(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.ADV_TEAM),
                    group(GroupType.ADV_TEAM), active, AccessAction.WRITE, schedule, 8)).doesNotThrowAnyException();
            assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.ADV_TEAM),
                    group(GroupType.ADV_TEAM), active, AccessAction.WRITE, schedule, 7))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.LEADER_ENTRY_NOT_OPEN);
            assertThatCode(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.ADV_TEAM),
                    group(GroupType.ADV_TEAM), active, AccessAction.READ, null, null)).doesNotThrowAnyException();
            assertThatCode(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.STUDY),
                    group(GroupType.STUDY), active, AccessAction.WRITE, null, null)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("TC-045 시작 주차 번호가 없는 반기는 SeasonSchedule 판정대로 ADV 쓰기를 막는다(409 LEADER_ENTRY_NOT_OPEN)")
        void advLeaderEntryNull() {
            givenLeader(MEMBER);
            when(schedule.isAdvLeaderEntryOpen(8, null)).thenReturn(false);

            assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.ADV_TEAM),
                    group(GroupType.ADV_TEAM), season(ActivitySeason.Status.ACTIVE, null), AccessAction.WRITE,
                    schedule, 8))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.LEADER_ENTRY_NOT_OPEN);
        }

        @Test
        @DisplayName("TC-046 [예외] 그룹과 다른 반기를 넘기거나, ADV 쓰기에 주차 계산을 넘기지 않으면 호출 오류다")
        void misuse() {
            givenLeader(MEMBER);
            ActivitySeason other = season(ActivitySeason.Status.ACTIVE, 4);
            ReflectionTestUtils.setField(other, "id", 2L);

            assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.STUDY),
                    group(GroupType.STUDY), other, AccessAction.READ, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> scopeGuard.checkGroupEntry(leaderAccount(MEMBER), own(GroupType.ADV_TEAM),
                    group(GroupType.ADV_TEAM), season(ActivitySeason.Status.ACTIVE, 4), AccessAction.WRITE, null, 8))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    @DisplayName("축 ② 담당 그룹 — checkGroupLeader(주차를 읽기 전 판정)")
    class CheckGroupLeader {

        private ActivitySeason activeSeason() {
            ActivitySeason season = ActivitySeason.builder().name("2026-2").status(ActivitySeason.Status.ACTIVE)
                    .advLeaderEntryFromWeekNo(4).build();
            ReflectionTestUtils.setField(season, "id", 1L);
            return season;
        }

        private ActivityGroup advTeam() {
            ActivityGroup group = ActivityGroup.builder().activitySeasonId(1L).groupType(GroupType.ADV_TEAM)
                    .name("ADV 1팀").build();
            ReflectionTestUtils.setField(group, "id", 20L);
            return group;
        }

        private Admin leader() {
            Admin admin = Admin.builder().username("host").password("ENC").role(Admin.Role.HOST).name("박지훈")
                    .track(Track.ENGINEERING).term(27).teamName(Admin.TeamName.그룹리더).memberId(70L).build();
            ReflectionTestUtils.setField(admin, "id", 901L);
            return admin;
        }

        @Test
        @DisplayName("TC-048 동작에 맞는 담당 그룹 permission·현재 그룹장·반기 ACTIVE만 보고 리더 입력 시작 주차는 보지 않는다. "
                + "쓰기는 쓰기 permission만 있으면 통과하고 조회 permission만으로는 403")
        void leaderOnly() {
            CurrentGroupLeader current = mock(CurrentGroupLeader.class);
            when(current.getMemberId()).thenReturn(70L);
            when(leaderRepository.findCurrentLeader(20L)).thenReturn(Optional.of(current));

            assertThatCode(() -> scopeGuard.checkGroupLeader(leader(),
                    EnumSet.of(ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE), advTeam(), activeSeason(), AccessAction.WRITE))
                    .doesNotThrowAnyException();
            assertThatThrownBy(() -> scopeGuard.checkGroupLeader(leader(),
                    EnumSet.of(ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ), advTeam(), activeSeason(), AccessAction.WRITE))
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
        }
    }

    @Nested
    @DisplayName("축 ② 제출 그룹 종류 — checkSubmissionReview 격자")
    class CheckSubmissionReview {

        private static Set<Permission> without(Set<Permission> base, Permission... removed) {
            Set<Permission> result = EnumSet.copyOf(base);
            List.of(removed).forEach(result::remove);
            return result;
        }

        private static final Set<Permission> OPS =
                DefaultPermissions.of(Admin.Role.TEAM, Admin.TeamName.운영지원팀);

        private record Subject(String label, Set<Permission> permissions) {
        }

        /** 열 순서: ADV 조회, ADV 승인, 스터디 조회, 스터디 승인. O = 통과, X = 403. */
        private static final List<Object[]> GRID = List.of(
                new Object[]{new Subject("운영지원팀", OPS), "O O O O"},
                new Object[]{new Subject("ADV 쓰기 회수 운영지원팀", without(OPS, ATTENDANCE_ADV_WRITE)), "O X O O"},
                new Object[]{new Subject("스터디 쓰기 회수 운영지원팀", without(OPS, ATTENDANCE_STUDY_WRITE)), "O O O X"},
                new Object[]{new Subject("HOST(담당 그룹 권한 포함)", EnumSet.of(ADMIN_ACCOUNT_SELF_WRITE,
                        ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ, ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE,
                        ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ, ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE)), "X X X X"}
        );

        @Test
        @DisplayName("TC-047 제출이 속한 그룹 종류의 READ·WRITE 권한만 본다. 한쪽 쓰기를 회수한 계정은 그 종류 승인만 403, "
                + "HOST는 담당 그룹 권한이 있어도 모두 403")
        void grid() {
            assertThat(OPS).contains(ATTENDANCE_ADV_READ, ATTENDANCE_ADV_WRITE, ATTENDANCE_STUDY_READ,
                    ATTENDANCE_STUDY_WRITE);
            List<GroupType> types = List.of(GroupType.ADV_TEAM, GroupType.ADV_TEAM, GroupType.STUDY, GroupType.STUDY);
            List<AccessAction> actions = List.of(AccessAction.READ, AccessAction.WRITE, AccessAction.READ,
                    AccessAction.WRITE);
            for (Object[] row : GRID) {
                Subject subject = (Subject) row[0];
                String[] cells = ((String) row[1]).split(" ");
                for (int col = 0; col < cells.length; col++) {
                    GroupType type = types.get(col);
                    AccessAction action = actions.get(col);
                    String label = subject.label() + " " + type + " " + action;
                    if (cells[col].equals("O")) {
                        assertThatCode(() -> scopeGuard.checkSubmissionReview(subject.permissions(), type, action))
                                .as(label).doesNotThrowAnyException();
                    } else {
                        assertThatThrownBy(() -> scopeGuard.checkSubmissionReview(subject.permissions(), type, action))
                                .as(label).hasFieldOrPropertyWithValue("errorCode", ErrorCode.ACCESS_DENIED);
                    }
                }
            }
        }
    }
}
