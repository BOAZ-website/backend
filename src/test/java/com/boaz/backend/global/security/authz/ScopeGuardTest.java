package com.boaz.backend.global.security.authz;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.member.entity.Member.Status;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.AuthFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static com.boaz.backend.global.security.authz.Permission.*;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    private final ScopeGuard scopeGuard = new ScopeGuard();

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
}
