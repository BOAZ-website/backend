package com.boaz.backend.global.security.authz;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminPermissionOverride;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.admin.repository.AdminPermissionOverrideRepository;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.support.AuthFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.boaz.backend.global.security.authz.Permission.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 기본 세트 − REVOKE + GRANT + 리더십 파생. 리더십 파생의 그룹 조회 조건(반기 ACTIVE·삭제 안 됨·현재 그룹장)은
 * {@code AdminGroupLeaderRepositoryTest}, 실제 DB에서 담당 그룹 판정까지 이어 본 격자는 {@code GroupEntryScopeGridTest}가 본다.
 */
@ExtendWith(MockitoExtension.class)
class EffectivePermissionsTest {

    @InjectMocks EffectivePermissions effectivePermissions;

    @Mock AdminPermissionOverrideRepository overrideRepository;
    @Mock AdminGroupLeaderRepository leaderRepository;

    private AdminPermissionOverride override(Permission permission, AdminPermissionOverride.Effect effect) {
        return AdminPermissionOverride.builder()
                .adminId(1L).permission(permission).effect(effect).grantedBy(99L)
                .build();
    }

    private void givenOverrides(Long adminId, AdminPermissionOverride... overrides) {
        when(overrideRepository.findByAdminId(adminId)).thenReturn(List.of(overrides));
    }

    @Test
    @DisplayName("TC-001 REVOKE 는 기본 세트에서 실제로 빠진다")
    void revokeRemovesFromBase() {
        Admin admin = AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.서비스운영팀);
        givenOverrides(1L, override(CONTENT_WRITE, AdminPermissionOverride.Effect.REVOKE));

        Set<Permission> actual = effectivePermissions.of(admin);

        assertThat(DefaultPermissions.of(Admin.Role.TEAM, Admin.TeamName.서비스운영팀))
                .contains(CONTENT_WRITE);  // 애초에 갖고 있던 권한이어야 REVOKE 검증이 성립한다
        assertThat(actual).doesNotContain(CONTENT_WRITE);
        assertThat(actual).contains(AUDIT_LOG_READ);
    }

    @Test
    @DisplayName("TC-002 GRANT 는 기본 세트에 없던 권한을 더한다")
    void grantAddsToBase() {
        Admin admin = AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.기획팀);
        givenOverrides(1L, override(APPLICANT_CSV_READ, AdminPermissionOverride.Effect.GRANT));

        assertThat(effectivePermissions.of(admin)).containsExactlyInAnyOrder(
                ADMIN_ACCOUNT_SELF_READ, ADMIN_ACCOUNT_SELF_WRITE,
                EVALUATION_OWN_TRACK_WRITE, FINAL_DECISION_READ, MEMBER_ACTIVE_READ,
                APPLICANT_CSV_READ);
    }

    @Test
    @DisplayName("TC-003 GRANT 와 REVOKE 가 섞여도 각각 적용된다")
    void grantAndRevokeTogether() {
        Admin admin = AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.서비스운영팀);
        givenOverrides(1L,
                override(AUDIT_LOG_READ, AdminPermissionOverride.Effect.REVOKE),
                override(ATTENDANCE_BASE_READ, AdminPermissionOverride.Effect.GRANT));

        Set<Permission> actual = effectivePermissions.of(admin);

        assertThat(actual).doesNotContain(AUDIT_LOG_READ);
        assertThat(actual).contains(ATTENDANCE_BASE_READ);
    }

    @Test
    @DisplayName("TC-004 기본 세트에 없는 권한을 REVOKE 해도 아무 일도 없다")
    void revokeOfUnheldPermission() {
        Admin admin = AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.기획팀);
        givenOverrides(1L, override(ATTENDANCE_BASE_WRITE, AdminPermissionOverride.Effect.REVOKE));

        assertThat(effectivePermissions.of(admin))
                .isEqualTo(DefaultPermissions.of(Admin.Role.TEAM, Admin.TeamName.기획팀));
    }

    @Test
    @DisplayName("TC-005 권한 0인 조합에도 GRANT 를 얹을 수 있다 — 빈 기본 세트에서 터지지 않는다")
    void grantOnEmptyBase() {
        Admin admin = AuthFixtures.admin(1L, Admin.Role.SUPER, Admin.TeamName.그룹리더);
        givenOverrides(1L, override(ADMIN_ACCOUNT_SELF_WRITE, AdminPermissionOverride.Effect.GRANT));

        assertThat(DefaultPermissions.of(Admin.Role.SUPER, Admin.TeamName.그룹리더)).isEmpty();
        assertThat(effectivePermissions.of(admin)).containsExactly(ADMIN_ACCOUNT_SELF_WRITE);
    }

    @Nested
    @DisplayName("여러 계정 한 번에 — 락아웃 검사처럼 전수 계산이 필요한 경로가 쓴다")
    class Bulk {

        private Admin admin(long id, Admin.Role role, Admin.TeamName teamName) {
            return AuthFixtures.admin(id, role, teamName);
        }

        @Test
        @DisplayName("TC-006 계정이 몇이든 오버라이드 조회는 1회다 — 계정마다 치면 N+1 이 된다")
        void singleOverrideQueryRegardlessOfCount() {
            List<Admin> admins = List.of(
                    admin(1L, Admin.Role.MASTER, Admin.TeamName.서비스운영팀),
                    admin(2L, Admin.Role.TEAM, Admin.TeamName.기획팀),
                    admin(3L, Admin.Role.TEAM, Admin.TeamName.운영지원팀),
                    admin(4L, Admin.Role.SUPER, Admin.TeamName.대표진));
            // MASTER(1)는 커스텀 대상이 아니라 조회 대상에서 빠진다.
            when(overrideRepository.findByAdminIdIn(List.of(2L, 3L, 4L))).thenReturn(List.of());

            effectivePermissions.of(admins);

            verify(overrideRepository, times(1)).findByAdminIdIn(any());
            verify(overrideRepository, never()).findByAdminId(anyLong());
        }

        @Test
        @DisplayName("TC-007 계정별 기본 세트가 그대로 나온다 — 단건 계산과 같은 값")
        void matchesSingleComputation() {
            Admin master = admin(1L, Admin.Role.MASTER, Admin.TeamName.서비스운영팀);
            Admin planner = admin(2L, Admin.Role.TEAM, Admin.TeamName.기획팀);
            when(overrideRepository.findByAdminIdIn(List.of(2L))).thenReturn(List.of());

            Map<Long, Set<Permission>> actual = effectivePermissions.of(List.of(master, planner));

            assertThat(actual).containsOnlyKeys(1L, 2L);
            assertThat(actual.get(1L))
                    .isEqualTo(DefaultPermissions.of(Admin.Role.MASTER, Admin.TeamName.서비스운영팀));
            assertThat(actual.get(2L))
                    .isEqualTo(DefaultPermissions.of(Admin.Role.TEAM, Admin.TeamName.기획팀));
        }

        @Test
        @DisplayName("TC-008 오버라이드가 주인 계정에만 적용된다 — 한 번에 읽어도 섞이지 않는다")
        void overrideAppliesToItsOwnerOnly() {
            Admin granted = admin(1L, Admin.Role.TEAM, Admin.TeamName.기획팀);
            Admin untouched = admin(2L, Admin.Role.TEAM, Admin.TeamName.기획팀);
            AdminPermissionOverride o = AdminPermissionOverride.builder()
                    .adminId(1L).permission(ADMIN_ACCOUNT_CREATE_DELETE)
                    .effect(AdminPermissionOverride.Effect.GRANT).grantedBy(99L)
                    .build();
            when(overrideRepository.findByAdminIdIn(List.of(1L, 2L))).thenReturn(List.of(o));

            Map<Long, Set<Permission>> actual = effectivePermissions.of(List.of(granted, untouched));

            assertThat(actual.get(1L)).contains(ADMIN_ACCOUNT_CREATE_DELETE);
            assertThat(actual.get(2L)).doesNotContain(ADMIN_ACCOUNT_CREATE_DELETE);
        }

        @Test
        @DisplayName("TC-009 빈 목록이면 조회하지 않는다")
        void emptyInputSkipsQuery() {
            assertThat(effectivePermissions.of(List.of())).isEmpty();

            verify(overrideRepository, never()).findByAdminIdIn(any());
        }
    }

    @Nested
    @DisplayName("커스텀 대상이 아닌 MASTER·HOST")
    class NotCustomizable {

        @Test
        @DisplayName("TC-010 단건: MASTER·HOST는 override를 읽지 않고 기본 권한만 돌려준다")
        void singleIgnoresOverrides() {
            Admin master = AuthFixtures.admin(1L, Admin.Role.MASTER, Admin.TeamName.서비스운영팀);
            Admin host = AuthFixtures.admin(2L, Admin.Role.HOST, Admin.TeamName.그룹리더);

            assertThat(effectivePermissions.of(master))
                    .isEqualTo(DefaultPermissions.of(Admin.Role.MASTER, Admin.TeamName.서비스운영팀));
            assertThat(effectivePermissions.of(host)).containsExactly(ADMIN_ACCOUNT_SELF_WRITE);
            verify(overrideRepository, never()).findByAdminId(anyLong());
        }

        @Test
        @DisplayName("TC-011 다건: SUPER·TEAM 계정의 override만 조회하고, MASTER·HOST는 기본 권한 그대로다")
        void bulkIgnoresOverrides() {
            Admin master = AuthFixtures.admin(1L, Admin.Role.MASTER, Admin.TeamName.서비스운영팀);
            Admin host = AuthFixtures.admin(2L, Admin.Role.HOST, Admin.TeamName.그룹리더);
            Admin team = AuthFixtures.admin(3L, Admin.Role.TEAM, Admin.TeamName.기획팀);
            AdminPermissionOverride teamGrant = AdminPermissionOverride.builder()
                    .adminId(3L).permission(CONTENT_WRITE)
                    .effect(AdminPermissionOverride.Effect.GRANT).grantedBy(99L).build();
            when(overrideRepository.findByAdminIdIn(List.of(3L))).thenReturn(List.of(teamGrant));

            Map<Long, Set<Permission>> actual = effectivePermissions.of(List.of(master, host, team));

            assertThat(actual.get(1L)).isEqualTo(DefaultPermissions.of(Admin.Role.MASTER, Admin.TeamName.서비스운영팀));
            assertThat(actual.get(2L)).containsExactly(ADMIN_ACCOUNT_SELF_WRITE);
            assertThat(actual.get(3L)).contains(CONTENT_WRITE);
        }
    }

    @Nested
    @DisplayName("리더십 파생 — 현재 그룹장인 ACTIVE 반기 그룹의 종류별 담당 그룹 권한")
    class Leadership {

        private Admin withMember(Admin admin, Long memberId) {
            ReflectionTestUtils.setField(admin, "memberId", memberId);
            return admin;
        }

        private ActivityGroup group(GroupType type) {
            return ActivityGroup.builder().activitySeasonId(1L).groupType(type).name("그룹").build();
        }

        @Test
        @DisplayName("TC-012 HOST가 ADV 팀 그룹장이면 기본 권한에 ADV 담당 그룹 조회·입력만 더한다")
        void hostAdvLeader() {
            Admin host = withMember(AuthFixtures.admin(2L, Admin.Role.HOST, Admin.TeamName.그룹리더), 70L);
            when(leaderRepository.findCurrentGroupsByAdminId(2L)).thenReturn(List.of(group(GroupType.ADV_TEAM)));

            assertThat(effectivePermissions.of(host)).containsExactlyInAnyOrder(ADMIN_ACCOUNT_SELF_WRITE,
                    ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ, ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE);
            verify(overrideRepository, never()).findByAdminId(anyLong());
        }

        @Test
        @DisplayName("TC-013 운영진이 스터디와 ADV 팀 그룹장을 겸하면 override를 적용한 권한에 두 종류의 담당 그룹 권한을 모두 더한다")
        void operatorLeadsBoth() {
            Admin team = withMember(AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.기획팀), 71L);
            givenOverrides(1L, override(MEMBER_ACTIVE_READ, AdminPermissionOverride.Effect.REVOKE));
            when(leaderRepository.findCurrentGroupsByAdminId(1L))
                    .thenReturn(List.of(group(GroupType.STUDY), group(GroupType.STUDY), group(GroupType.ADV_TEAM)));

            Set<Permission> actual = effectivePermissions.of(team);

            assertThat(actual).doesNotContain(MEMBER_ACTIVE_READ).contains(EVALUATION_OWN_TRACK_WRITE,
                    ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ, ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE,
                    ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ, ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE);
        }

        @Test
        @DisplayName("TC-014 맡은 그룹이 없으면 담당 그룹 권한이 없고, 회원 연결이 없는 계정은 그룹장 조회를 보내지 않는다")
        void noLeadership() {
            Admin host = withMember(AuthFixtures.admin(2L, Admin.Role.HOST, Admin.TeamName.그룹리더), 70L);
            Admin unlinked = AuthFixtures.admin(3L, Admin.Role.MASTER, Admin.TeamName.서비스운영팀);

            assertThat(effectivePermissions.of(host)).containsExactly(ADMIN_ACCOUNT_SELF_WRITE);
            assertThat(effectivePermissions.of(unlinked))
                    .isEqualTo(DefaultPermissions.of(Admin.Role.MASTER, Admin.TeamName.서비스운영팀));
            verify(leaderRepository).findCurrentGroupsByAdminId(2L);
            verify(leaderRepository, never()).findCurrentGroupsByAdminId(3L);
        }

        @Test
        @DisplayName("TC-015 여러 계정 일괄 계산은 리더십 파생을 넣지 않고 그룹장 조회도 보내지 않는다")
        void bulkSkipsLeadership() {
            Admin host = withMember(AuthFixtures.admin(2L, Admin.Role.HOST, Admin.TeamName.그룹리더), 70L);

            assertThat(effectivePermissions.of(List.of(host)).get(2L)).containsExactly(ADMIN_ACCOUNT_SELF_WRITE);
            verify(leaderRepository, never()).findCurrentGroupsByAdminId(anyLong());
        }
    }
}
