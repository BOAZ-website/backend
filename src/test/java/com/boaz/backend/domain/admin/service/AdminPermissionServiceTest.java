package com.boaz.backend.domain.admin.service;

import com.boaz.backend.domain.admin.dto.request.AdminPermissionUpdateRequest;
import com.boaz.backend.domain.admin.dto.response.AdminPermissionDefaultsResponse;
import com.boaz.backend.domain.admin.dto.response.AdminPermissionResponse;
import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminPermissionOverride;
import com.boaz.backend.domain.admin.repository.AdminPermissionOverrideRepository;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.EffectivePermissions;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import com.boaz.backend.support.AuthFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.boaz.backend.domain.admin.entity.AdminPermissionOverride.Effect.GRANT;
import static com.boaz.backend.domain.admin.entity.AdminPermissionOverride.Effect.REVOKE;
import static com.boaz.backend.global.security.authz.Permission.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminPermissionServiceTest {

    @InjectMocks AdminPermissionService service;

    @Mock AdminRepository adminRepository;
    @Mock MemberRepository memberRepository;
    @Mock AdminPermissionOverrideRepository overrideRepository;
    @Mock EffectivePermissions effectivePermissions;
    @Mock ScopeGuard scopeGuard;

    private Admin admin(Long id, Admin.Role role, Admin.TeamName team) {
        Admin admin = AuthFixtures.admin(id, role, team);
        ReflectionTestUtils.setField(admin, "name", "김민수");
        ReflectionTestUtils.setField(admin, "memberId", 100L);
        return admin;
    }

    private Member member() {
        Member m = Member.builder()
                .term(27).track(Track.ANALYSIS).name("김민수").nameSuffix("98").status(Member.Status.ACTIVE)
                .build();
        ReflectionTestUtils.setField(m, "id", 100L);
        return m;
    }

    private AdminPermissionOverride override(Long adminId, Permission permission, AdminPermissionOverride.Effect effect) {
        return AdminPermissionOverride.builder()
                .adminId(adminId).permission(permission).effect(effect).grantedBy(1L)
                .build();
    }

    private AdminPermissionUpdateRequest request(Object... pairs) {
        List<AdminPermissionUpdateRequest.Item> items = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            AdminPermissionUpdateRequest.Item item = new AdminPermissionUpdateRequest.Item();
            ReflectionTestUtils.setField(item, "permission", pairs[i]);
            ReflectionTestUtils.setField(item, "effect", pairs[i + 1]);
            items.add(item);
        }
        AdminPermissionUpdateRequest req = new AdminPermissionUpdateRequest();
        ReflectionTestUtils.setField(req, "overrides", items);
        return req;
    }

    // ──────────────────────────────────────────────
    // ADMIN-10: getDefaults (기본 권한 매트릭스 조회)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-10 getDefaults")
    class GetDefaults {

        @Test
        @DisplayName("TC-001 유효한 역할·팀 조합만 role → team_name 선언 순서로 반환한다")
        void combinations() {
            AdminPermissionDefaultsResponse res = service.getDefaults();

            // 명세서의 현재 유효 조합을 옮겼다. DefaultPermissions.isValidCombination으로 계산하지 않는다.
            assertThat(res.getCombinations())
                    .extracting(AdminPermissionDefaultsResponse.Combination::getRole,
                            AdminPermissionDefaultsResponse.Combination::getTeamName)
                    .containsExactly(
                            tuple("MASTER", "서비스운영팀"),
                            tuple("SUPER", "대표진"),
                            tuple("SUPER", "차기대표진"),
                            tuple("TEAM", "디자인팀"),
                            tuple("TEAM", "자료연구팀"),
                            tuple("TEAM", "운영지원팀"),
                            tuple("TEAM", "기획팀"),
                            tuple("TEAM", "대외협력팀"),
                            tuple("TEAM", "서비스운영팀"),
                            tuple("HOST", "그룹리더"));
            assertThat(res.getCombinations().get(9).getPermissions()).containsExactly("ADMIN_ACCOUNT_SELF_WRITE");
            verifyNoInteractions(adminRepository, overrideRepository);
        }

        @Test
        @DisplayName("TC-002 catalog는 모든 권한을 선언 순서로 담고, _OWN_GROUP_ 권한만 customizable=false다")
        void catalog() {
            AdminPermissionDefaultsResponse res = service.getDefaults();

            assertThat(res.getCatalog()).extracting(AdminPermissionDefaultsResponse.CatalogItem::getPermission)
                    .containsExactly(Arrays.stream(Permission.values()).map(Enum::name).toArray(String[]::new));
            assertThat(res.getCatalog())
                    .filteredOn(item -> !item.isCustomizable())
                    .extracting(AdminPermissionDefaultsResponse.CatalogItem::getPermission)
                    .containsExactly("ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ", "ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE",
                            "ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ", "ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE");
            assertThat(res.getCatalog()).allSatisfy(item -> assertThat(item.getDisplayName()).isNotBlank());
        }

        @Test
        @DisplayName("TC-003 회원 권한 4개와 _OWN_GROUP_ 권한은 명세서 표대로 배정된다")
        void memberPermissions() {
            AdminPermissionDefaultsResponse res = service.getDefaults();

            assertThat(holders(res, "MEMBER_ACTIVE_READ")).containsExactly(
                    "MASTER·서비스운영팀", "SUPER·대표진", "SUPER·차기대표진", "TEAM·디자인팀", "TEAM·자료연구팀",
                    "TEAM·운영지원팀", "TEAM·기획팀", "TEAM·대외협력팀", "TEAM·서비스운영팀");
            assertThat(holders(res, "MEMBER_ACTIVE_WRITE")).containsExactly(
                    "MASTER·서비스운영팀", "TEAM·운영지원팀", "TEAM·서비스운영팀");
            List<String> allHolders = List.of("MASTER·서비스운영팀", "SUPER·대표진", "SUPER·차기대표진",
                    "TEAM·운영지원팀", "TEAM·서비스운영팀");
            assertThat(holders(res, "MEMBER_ALL_READ")).containsExactlyElementsOf(allHolders);
            assertThat(holders(res, "MEMBER_ALL_WRITE")).containsExactlyElementsOf(allHolders);
            // 담당 그룹 권한은 어느 조합의 기본 권한에도 없다.
            assertThat(holders(res, "ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE")).isEmpty();
        }

        private List<String> holders(AdminPermissionDefaultsResponse res, String permission) {
            return res.getCombinations().stream()
                    .filter(c -> c.getPermissions().contains(permission))
                    .map(c -> c.getRole() + "·" + c.getTeamName())
                    .toList();
        }
    }

    // ──────────────────────────────────────────────
    // ADMIN-11: getPermissions (계정별 권한 조회)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-11 getPermissions")
    class GetPermissions {

        @Test
        @DisplayName("TC-001 TEAM 계정 → 팀·팀장 여부·기본 권한·커스텀·최종 권한을 선언 순서로 반환한다")
        void team() {
            Admin target = admin(42L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
            ReflectionTestUtils.setField(target, "isLeader", true);
            when(adminRepository.findByIdAndDeletedAtIsNull(42L)).thenReturn(Optional.of(target));
            when(overrideRepository.findByAdminId(42L)).thenReturn(List.of(
                    override(42L, MEMBER_ALL_WRITE, REVOKE), override(42L, CONTENT_WRITE, GRANT)));
            when(effectivePermissions.of(target)).thenReturn(Set.of(MEMBER_ACTIVE_READ, CONTENT_WRITE, HOST_ACCOUNT_READ));
            when(memberRepository.findById(100L)).thenReturn(Optional.of(member()));

            AdminPermissionResponse res = service.getPermissions(42L);

            assertThat(res.getAdminId()).isEqualTo(42L);
            assertThat(res.getName()).isEqualTo("김민수");
            assertThat(res.getDisplayName()).isEqualTo("김민수98");
            assertThat(res.getRole()).isEqualTo("TEAM");
            assertThat(res.getTeamName()).isEqualTo("운영지원팀");
            assertThat(res.getIsLeader()).isTrue();
            assertThat(res.getBasePermissions()).first().isEqualTo("ADMIN_ACCOUNT_SELF_READ");
            assertThat(res.getBasePermissions()).contains("HOST_ACCOUNT_READ", "MEMBER_ALL_WRITE");
            assertThat(res.getOverrides())
                    .extracting(AdminPermissionResponse.OverrideItem::getPermission,
                            AdminPermissionResponse.OverrideItem::getEffect)
                    .containsExactly(tuple("CONTENT_WRITE", "GRANT"), tuple("MEMBER_ALL_WRITE", "REVOKE"));
            assertThat(res.getEffectivePermissions())
                    .containsExactly("CONTENT_WRITE", "HOST_ACCOUNT_READ", "MEMBER_ACTIVE_READ");
        }

        @Test
        @DisplayName("TC-002 MASTER·HOST 계정 → overrides는 빈 배열이고 남아 있는 행을 읽지 않는다. HOST의 팀장 여부는 false")
        void masterAndHost() {
            Admin host = admin(9L, Admin.Role.HOST, Admin.TeamName.그룹리더);
            when(adminRepository.findByIdAndDeletedAtIsNull(9L)).thenReturn(Optional.of(host));
            when(effectivePermissions.of(host)).thenReturn(Set.of(ADMIN_ACCOUNT_SELF_WRITE));
            when(memberRepository.findById(100L)).thenReturn(Optional.of(member()));

            AdminPermissionResponse res = service.getPermissions(9L);

            assertThat(res.getTeamName()).isEqualTo("그룹리더");
            assertThat(res.getIsLeader()).isFalse();
            assertThat(res.getOverrides()).isEmpty();
            assertThat(res.getBasePermissions()).containsExactly("ADMIN_ACCOUNT_SELF_WRITE");
            verify(overrideRepository, never()).findByAdminId(anyLong());

            Admin master = admin(7L, Admin.Role.MASTER, Admin.TeamName.서비스운영팀);
            when(adminRepository.findByIdAndDeletedAtIsNull(7L)).thenReturn(Optional.of(master));
            when(effectivePermissions.of(master)).thenReturn(Set.of(ADMIN_ACCOUNT_CREATE_DELETE));

            assertThat(service.getPermissions(7L).getOverrides()).isEmpty();
            verify(overrideRepository, never()).findByAdminId(anyLong());
        }

        @Test
        @DisplayName("TC-003 없거나 삭제된 계정 → ADMIN_NOT_FOUND")
        void notFound() {
            when(adminRepository.findByIdAndDeletedAtIsNull(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.getPermissions(999L))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.ADMIN_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-004 최종 권한이 없으면 빈 배열이다")
        void emptyEffective() {
            Admin target = admin(42L, Admin.Role.TEAM, Admin.TeamName.기획팀);
            when(adminRepository.findByIdAndDeletedAtIsNull(42L)).thenReturn(Optional.of(target));
            when(overrideRepository.findByAdminId(42L)).thenReturn(List.of());
            when(effectivePermissions.of(target)).thenReturn(Set.of());
            when(memberRepository.findById(100L)).thenReturn(Optional.of(member()));

            assertThat(service.getPermissions(42L).getEffectivePermissions()).isEmpty();
        }
    }

    // ──────────────────────────────────────────────
    // ADMIN-12: updatePermissions (계정별 커스텀 권한 저장)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-12 updatePermissions")
    class UpdatePermissions {

        private final Admin currentAdmin = admin(1L, Admin.Role.MASTER, Admin.TeamName.서비스운영팀);

        /** (TEAM, 서비스운영팀): APPLICANT_CSV_READ는 기본 권한에 있고 ATTENDANCE_BASE_READ는 없다. */
        private Admin stubTarget() {
            Admin target = admin(42L, Admin.Role.TEAM, Admin.TeamName.서비스운영팀);
            when(adminRepository.findLiveByIdForUpdate(42L)).thenReturn(Optional.of(target));
            return target;
        }

        private void stubResponse(Admin target) {
            when(overrideRepository.findByAdminId(42L)).thenReturn(List.of());
            when(effectivePermissions.of(target)).thenReturn(Set.of());
            when(memberRepository.findById(100L)).thenReturn(Optional.of(member()));
        }

        @Test
        @DisplayName("TC-001 기존 설정을 지운 뒤 요청 목록을 저장하고(granted_by는 작업자), 갱신된 권한 조회 결과를 반환한다")
        @SuppressWarnings("unchecked")
        void replaces() {
            Admin target = stubTarget();
            stubResponse(target);

            AdminPermissionResponse res = service.updatePermissions(42L,
                    request(ATTENDANCE_BASE_READ, GRANT, APPLICANT_CSV_READ, REVOKE), currentAdmin);

            assertThat(res.getAdminId()).isEqualTo(42L);
            InOrder order = inOrder(adminRepository, scopeGuard, overrideRepository);
            order.verify(adminRepository).findLiveByIdForUpdate(42L);
            order.verify(scopeGuard).checkPermissionWrite(currentAdmin, target);
            order.verify(overrideRepository).deleteByAdminId(42L);
            order.verify(overrideRepository).flush();
            ArgumentCaptor<List<AdminPermissionOverride>> captor = ArgumentCaptor.forClass(List.class);
            order.verify(overrideRepository).saveAll(captor.capture());
            assertThat(captor.getValue())
                    .extracting(AdminPermissionOverride::getAdminId, AdminPermissionOverride::getPermission,
                            AdminPermissionOverride::getEffect, AdminPermissionOverride::getGrantedBy)
                    .containsExactly(tuple(42L, ATTENDANCE_BASE_READ, GRANT, 1L),
                            tuple(42L, APPLICANT_CSV_READ, REVOKE, 1L));
            assertThat(captor.getValue()).allSatisfy(o -> assertThat(o.getCreatedAt()).isNotNull());
        }

        @Test
        @DisplayName("TC-002 빈 배열 → 커스텀 설정만 모두 지운다")
        void emptyClears() {
            Admin target = stubTarget();
            stubResponse(target);

            service.updatePermissions(42L, request(), currentAdmin);

            verify(overrideRepository).deleteByAdminId(42L);
            verify(overrideRepository).saveAll(List.of());
        }

        @Test
        @DisplayName("TC-003 같은 permission을 두 번 보냄 → INVALID_INPUT_VALUE, 대상을 읽지 않음")
        void duplicate() {
            assertThatThrownBy(() -> service.updatePermissions(42L,
                    request(CONTENT_WRITE, GRANT, CONTENT_WRITE, REVOKE), currentAdmin))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            verifyNoInteractions(adminRepository, overrideRepository);
        }

        @Test
        @DisplayName("TC-004 _OWN_GROUP_ 권한 → INVALID_INPUT_VALUE")
        void ownGroup() {
            assertThatThrownBy(() -> service.updatePermissions(42L,
                    request(ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE, GRANT), currentAdmin))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            verifyNoInteractions(adminRepository, overrideRepository);
        }

        @Test
        @DisplayName("TC-005 효과가 없는 설정(기본 권한에 있는 GRANT, 없는 REVOKE) → INVALID_INPUT_VALUE, 저장 안 함")
        void noEffect() {
            stubTarget();

            assertThatThrownBy(() -> service.updatePermissions(42L, request(APPLICANT_CSV_READ, GRANT), currentAdmin))
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            assertThatThrownBy(() -> service.updatePermissions(42L, request(ATTENDANCE_BASE_READ, REVOKE), currentAdmin))
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            verifyNoInteractions(overrideRepository);
        }

        @Test
        @DisplayName("TC-006 없거나 삭제된 계정 → ADMIN_NOT_FOUND")
        void notFound() {
            when(adminRepository.findLiveByIdForUpdate(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.updatePermissions(999L, request(), currentAdmin))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.ADMIN_NOT_FOUND);
            verifyNoInteractions(overrideRepository);
        }

        @Test
        @DisplayName("TC-007 ScopeGuard 거부(본인·MASTER·HOST) → ACCESS_DENIED, 빈 배열 초기화도 하지 않음")
        void scopeDenied() {
            Admin target = stubTarget();
            doThrow(new CustomException(ErrorCode.ACCESS_DENIED)).when(scopeGuard).checkPermissionWrite(currentAdmin, target);

            assertThatThrownBy(() -> service.updatePermissions(42L, request(), currentAdmin))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            verifyNoInteractions(overrideRepository);
            verify(overrideRepository, never()).saveAll(any());
        }
    }
}
