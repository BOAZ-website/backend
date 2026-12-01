package com.boaz.backend.domain.admin.integration;

import com.boaz.backend.domain.admin.dto.request.AdminCreateRequest;
import com.boaz.backend.domain.admin.dto.request.AdminPasswordResetRequest;
import com.boaz.backend.domain.admin.dto.request.AdminPermissionUpdateRequest;
import com.boaz.backend.domain.admin.dto.request.AdminUpdateRequest;
import com.boaz.backend.domain.admin.dto.response.AdminAccountResponse;
import com.boaz.backend.domain.admin.dto.response.AdminPermissionResponse;
import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminPermissionOverride;
import com.boaz.backend.domain.admin.repository.AdminPermissionOverrideRepository;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.admin.service.AdminPermissionService;
import com.boaz.backend.domain.admin.service.AdminService;
import com.boaz.backend.domain.auth.entity.RefreshToken;
import com.boaz.backend.domain.auth.repository.RefreshTokenRepository;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.AccountType;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.EffectivePermissions;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.TestcontainersBase;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.boaz.backend.domain.admin.entity.AdminPermissionOverride.Effect.GRANT;
import static com.boaz.backend.domain.admin.entity.AdminPermissionOverride.Effect.REVOKE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

@SpringBootTest
@Transactional
@ActiveProfiles("test")
class AdminIntegrationTest extends TestcontainersBase {

    @Autowired AdminService adminService;
    @Autowired AdminPermissionService adminPermissionService;
    @Autowired AdminRepository adminRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired RefreshTokenRepository refreshTokenRepository;
    @Autowired AdminPermissionOverrideRepository overrideRepository;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired EffectivePermissions effectivePermissions;

    @PersistenceContext EntityManager em;

    private int seq = 0;

    /**
     * 운영과 같은 경로로 유효 권한을 계산한다. 컨트롤러가 {@code AdminUserDetails} 에서 꺼내
     * 서비스로 넘기는 값과 같아야 3층 판정이 실제와 같은 입력을 받는다.
     */
    private Set<Permission> permissionsOf(Admin admin) {
        return effectivePermissions.of(admin);
    }

    private Member saveMember(Member.Status status) {
        seq++;
        return memberRepository.save(Member.builder()
                .term(27).track(Track.ENGINEERING).name("회원" + seq).status(status)
                .build());
    }

    private Admin saveAdmin(Admin.Role role, Admin.TeamName teamName, String rawPassword) {
        Member member = saveMember(Member.Status.ACTIVE);
        Admin a = Admin.builder()
                .username("user" + (++seq)).password(passwordEncoder.encode(rawPassword)).role(role)
                .name(member.getName()).track(member.getTrack()).term(member.getTerm()).teamName(teamName)
                .createdBy(null).memberId(member.getId())
                .build();
        return adminRepository.save(a);
    }

    private Admin saveMaster(String rawPassword) {
        return saveAdmin(Admin.Role.MASTER, Admin.TeamName.서비스운영팀, rawPassword);
    }

    private void saveRefreshToken(Long adminId) {
        refreshTokenRepository.save(RefreshToken.builder()
                .accountId(adminId).accountType(AccountType.ADMIN)
                .token("token-" + adminId).expiresAt(LocalDateTime.now().plusDays(1))
                .build());
    }

    private void saveOverride(Long adminId, Permission permission, AdminPermissionOverride.Effect effect) {
        overrideRepository.save(AdminPermissionOverride.builder()
                .adminId(adminId).permission(permission).effect(effect).grantedBy(1L)
                .build());
    }

    private AdminCreateRequest createReq(Long memberId, String username, Admin.TeamName team, boolean isLeader) {
        AdminCreateRequest req = new AdminCreateRequest();
        ReflectionTestUtils.setField(req, "memberId", memberId);
        ReflectionTestUtils.setField(req, "username", username);
        ReflectionTestUtils.setField(req, "password", username == null ? null : "Boaz1234!");
        ReflectionTestUtils.setField(req, "teamName", team);
        ReflectionTestUtils.setField(req, "isLeader", isLeader);
        return req;
    }

    private AdminUpdateRequest updateReq(JsonNullable<Admin.TeamName> team, JsonNullable<Boolean> isLeader) {
        AdminUpdateRequest req = new AdminUpdateRequest();
        ReflectionTestUtils.setField(req, "teamName", team);
        ReflectionTestUtils.setField(req, "isLeader", isLeader);
        return req;
    }

    private AdminPasswordResetRequest pwReq(String current, String newPassword) {
        AdminPasswordResetRequest req = new AdminPasswordResetRequest();
        ReflectionTestUtils.setField(req, "currentPassword", current);
        ReflectionTestUtils.setField(req, "newPassword", newPassword);
        return req;
    }

    private AdminPermissionUpdateRequest permissionReq(Object... pairs) {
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

    private void flushAndClear() {
        em.flush();
        em.clear();
    }

    @Nested
    @DisplayName("ADMIN-02 계정 생성 end-to-end")
    class CreateAccount {

        @Test
        @DisplayName("TC-010 생성 → DB 영속, password BCrypt 해시, createdBy = 생성자 id, 회원 정보 복사")
        void persistsWithHashedPassword() {
            Admin master = saveMaster("Master1234!");
            Member member = saveMember(Member.Status.ACTIVE);
            flushAndClear();

            var res = adminService.createAccount(createReq(member.getId(), "new_team", Admin.TeamName.기획팀, true), master);
            flushAndClear();

            Admin saved = adminRepository.findById(res.getAdminId()).orElseThrow();
            assertThat(saved.getPassword()).isNotEqualTo("Boaz1234!");
            assertThat(passwordEncoder.matches("Boaz1234!", saved.getPassword())).isTrue();
            assertThat(saved.getCreatedBy()).isEqualTo(master.getId());
            assertThat(saved.getMemberId()).isEqualTo(member.getId());
            assertThat(saved.getName()).isEqualTo(member.getName());
            assertThat(saved.getTrack()).isEqualTo(Track.ENGINEERING);
            assertThat(saved.getTerm()).isEqualTo(27);
            assertThat(saved.getRole()).isEqualTo(Admin.Role.TEAM);
            assertThat(saved.isLeader()).isTrue();
        }

        @Test
        @DisplayName("TC-011 동일 username 재생성 → DUPLICATE_USERNAME")
        void duplicateUsername() {
            Admin master = saveMaster("Master1234!");
            Member first = saveMember(Member.Status.ACTIVE);
            Member second = saveMember(Member.Status.ACTIVE);
            adminService.createAccount(createReq(first.getId(), "dup_team", Admin.TeamName.기획팀, false), master);
            flushAndClear();

            assertThatThrownBy(() -> adminService.createAccount(
                    createReq(second.getId(), "dup_team", Admin.TeamName.기획팀, false), master))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.DUPLICATE_USERNAME);
        }

        @Test
        @DisplayName("TC-026 삭제된 계정의 username으로 새 계정을 만들 수 있다")
        void reuseDeletedUsername() {
            Admin master = saveMaster("Master1234!");
            Member first = saveMember(Member.Status.ACTIVE);
            Member second = saveMember(Member.Status.ACTIVE);
            var old = adminService.createAccount(createReq(first.getId(), "reuse_me", Admin.TeamName.기획팀, false), master);
            flushAndClear();
            adminService.deleteAccount(old.getAdminId());
            flushAndClear();

            var created = adminService.createAccount(
                    createReq(second.getId(), "reuse_me", Admin.TeamName.기획팀, false), master);
            flushAndClear();

            assertThat(adminRepository.findByUsernameAndDeletedAtIsNull("reuse_me").orElseThrow().getId())
                    .isEqualTo(created.getAdminId());
        }

        @Test
        @DisplayName("TC-027 HOST 계정이 있는 회원 → 같은 계정을 운영진으로 바꾸고 커스텀 권한·토큰을 지운다")
        void convertsHost() {
            Admin master = saveMaster("Master1234!");
            Admin host = saveAdmin(Admin.Role.HOST, Admin.TeamName.그룹리더, "Host1234!");
            saveRefreshToken(host.getId());
            saveOverride(host.getId(), Permission.CONTENT_WRITE, GRANT);
            flushAndClear();

            var res = adminService.createAccount(createReq(host.getMemberId(), null, Admin.TeamName.운영지원팀, true), master);
            flushAndClear();

            assertThat(res.getAdminId()).isEqualTo(host.getId());
            Admin converted = adminRepository.findById(host.getId()).orElseThrow();
            assertThat(converted.getRole()).isEqualTo(Admin.Role.TEAM);
            assertThat(converted.getTeamName()).isEqualTo(Admin.TeamName.운영지원팀);
            assertThat(converted.isLeader()).isTrue();
            assertThat(converted.getUsername()).isEqualTo(host.getUsername());
            assertThat(passwordEncoder.matches("Host1234!", converted.getPassword())).isTrue();
            assertThat(overrideRepository.findByAdminId(host.getId())).isEmpty();
            assertThat(refreshTokenRepository.findByAccountTypeAndAccountId(AccountType.ADMIN, host.getId())).isEmpty();
            assertThat(adminRepository.findAllByMemberIdInAndDeletedAtIsNull(List.of(host.getMemberId()))).hasSize(1);
        }

        @Test
        @DisplayName("TC-028 같은 팀에 팀장을 여러 명 둘 수 있고, 새 팀장을 만들어도 기존 팀장은 그대로다")
        void multipleLeaders() {
            Admin master = saveMaster("Master1234!");
            Member first = saveMember(Member.Status.ACTIVE);
            Member second = saveMember(Member.Status.ACTIVE);
            var a = adminService.createAccount(createReq(first.getId(), "leader_one", Admin.TeamName.기획팀, true), master);
            var b = adminService.createAccount(createReq(second.getId(), "leader_two", Admin.TeamName.기획팀, true), master);
            flushAndClear();

            assertThat(adminRepository.findById(a.getAdminId()).orElseThrow().isLeader()).isTrue();
            assertThat(adminRepository.findById(b.getAdminId()).orElseThrow().isLeader()).isTrue();
        }

        @Test
        @DisplayName("TC-029 이미 운영진 계정이 있는 회원 → DUPLICATE_MEMBER_ACCOUNT, ACTIVE가 아닌 회원 → MEMBER_NOT_ACTIVE")
        void memberChecks() {
            Admin master = saveMaster("Master1234!");
            Member completed = saveMember(Member.Status.COMPLETED);
            flushAndClear();

            assertThatThrownBy(() -> adminService.createAccount(
                    createReq(master.getMemberId(), "another_one", Admin.TeamName.기획팀, false), master))
                    .extracting("errorCode").isEqualTo(ErrorCode.DUPLICATE_MEMBER_ACCOUNT);
            assertThatThrownBy(() -> adminService.createAccount(
                    createReq(completed.getId(), "another_two", Admin.TeamName.기획팀, false), master))
                    .extracting("errorCode").isEqualTo(ErrorCode.MEMBER_NOT_ACTIVE);
        }
    }

    @Nested
    @DisplayName("ADMIN-04 계정 수정 end-to-end")
    class UpdateAccount {

        @Test
        @DisplayName("TC-022 팀 변경 → 역할을 팀으로 다시 정해 영속 반영 + 대상 RefreshToken 삭제")
        void teamChangeDeletesToken() {
            Admin master = saveMaster("Master1234!");
            Admin target = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            saveRefreshToken(target.getId());
            flushAndClear();

            adminService.updateAccount(target.getId(),
                    updateReq(JsonNullable.of(Admin.TeamName.대표진), JsonNullable.of(false)), master);
            flushAndClear();

            Admin reloaded = adminRepository.findById(target.getId()).orElseThrow();
            assertThat(reloaded.getRole()).isEqualTo(Admin.Role.SUPER);
            assertThat(reloaded.getTeamName()).isEqualTo(Admin.TeamName.대표진);
            assertThat(refreshTokenRepository.findByAccountTypeAndAccountId(AccountType.ADMIN, target.getId()))
                    .isEmpty();
        }

        @Test
        @DisplayName("TC-023 팀 변경 → 그 계정의 커스텀 권한 행 전삭제 (기본 권한이 바뀌면 차이도 무의미해진다)")
        void teamChangeClearsOverrides() {
            Admin master = saveMaster("Master1234!");
            Admin target = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            saveOverride(target.getId(), Permission.CONTENT_WRITE, GRANT);
            flushAndClear();

            adminService.updateAccount(target.getId(),
                    updateReq(JsonNullable.of(Admin.TeamName.운영지원팀), JsonNullable.of(true)), master);
            flushAndClear();

            assertThat(overrideRepository.findByAdminId(target.getId())).isEmpty();
        }

        @Test
        @DisplayName("TC-024 팀장 여부만 수정 → 영속 반영, 대상 RefreshToken·커스텀 권한 유지")
        void leaderOnlyKeepsToken() {
            Admin master = saveMaster("Master1234!");
            Admin target = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            saveRefreshToken(target.getId());
            saveOverride(target.getId(), Permission.CONTENT_WRITE, GRANT);
            flushAndClear();

            adminService.updateAccount(target.getId(), updateReq(JsonNullable.undefined(), JsonNullable.of(true)), master);
            flushAndClear();

            assertThat(adminRepository.findById(target.getId()).orElseThrow().isLeader()).isTrue();
            assertThat(refreshTokenRepository.findByAccountTypeAndAccountId(AccountType.ADMIN, target.getId()))
                    .isPresent();
            assertThat(overrideRepository.findByAdminId(target.getId())).hasSize(1);
        }

        @Test
        @DisplayName("TC-040 MASTER·HOST 계정 → ACCESS_DENIED, 변경 안 됨")
        void masterAndHostDenied() {
            Admin master = saveMaster("Master1234!");
            Admin otherMaster = saveMaster("Master1234!");
            Admin host = saveAdmin(Admin.Role.HOST, Admin.TeamName.그룹리더, "Host1234!");
            flushAndClear();

            assertThatThrownBy(() -> adminService.updateAccount(otherMaster.getId(),
                    updateReq(JsonNullable.undefined(), JsonNullable.of(false)), master))
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            assertThatThrownBy(() -> adminService.updateAccount(host.getId(),
                    updateReq(JsonNullable.of(Admin.TeamName.기획팀), JsonNullable.of(false)), master))
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            assertThat(adminRepository.findById(host.getId()).orElseThrow().getRole()).isEqualTo(Admin.Role.HOST);
        }

        @Test
        @DisplayName("TC-041 연결된 회원이 ACTIVE가 아님 → MEMBER_NOT_ACTIVE")
        void memberNotActive() {
            Admin master = saveMaster("Master1234!");
            Admin target = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            memberRepository.findById(target.getMemberId()).orElseThrow().changeStatus(Member.Status.COMPLETED);
            flushAndClear();

            assertThatThrownBy(() -> adminService.updateAccount(target.getId(),
                    updateReq(JsonNullable.undefined(), JsonNullable.of(true)), master))
                    .extracting("errorCode").isEqualTo(ErrorCode.MEMBER_NOT_ACTIVE);
        }
    }

    @Nested
    @DisplayName("ADMIN-05 계정 삭제 end-to-end")
    class DeleteAccount {

        @Test
        @DisplayName("TC-009 soft delete → deletedAt 세팅, 목록 제외, RefreshToken·커스텀 권한 삭제, member_id 보존")
        void softDeleteExcludesAndDeletesToken() {
            saveMaster("Master1234!");
            Admin target = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            saveRefreshToken(target.getId());
            saveOverride(target.getId(), Permission.CONTENT_WRITE, GRANT);
            flushAndClear();

            adminService.deleteAccount(target.getId());
            flushAndClear();

            Admin reloaded = adminRepository.findById(target.getId()).orElseThrow();
            assertThat(reloaded.isDeleted()).isTrue();
            assertThat(reloaded.getMemberId()).isEqualTo(target.getMemberId());
            assertThat(adminRepository.findByIdAndDeletedAtIsNull(target.getId())).isEmpty();
            assertThat(adminRepository.findAllByDeletedAtIsNullOrderByCreatedAtAsc())
                    .extracting(Admin::getId).doesNotContain(target.getId());
            assertThat(refreshTokenRepository.findByAccountTypeAndAccountId(AccountType.ADMIN, target.getId()))
                    .isEmpty();
            assertThat(overrideRepository.findByAdminId(target.getId())).isEmpty();
        }

        @Test
        @DisplayName("TC-010 마지막 활성 MASTER 삭제 → LAST_MASTER (삭제 안 됨)")
        void lastMasterBlocked() {
            Admin master = saveMaster("Master1234!");
            saveAdmin(Admin.Role.SUPER, Admin.TeamName.대표진, "Super1234!");
            flushAndClear();

            assertThatThrownBy(() -> adminService.deleteAccount(master.getId()))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.LAST_MASTER);
            assertThat(adminRepository.findByIdAndDeletedAtIsNull(master.getId())).isPresent();
        }

        @Test
        @DisplayName("TC-013 다른 계정이 커스텀으로 계정 생성·삭제 권한을 가져도 마지막 MASTER는 삭제할 수 없다")
        void customGrantDoesNotCount() {
            Admin master = saveMaster("Master1234!");
            Admin granted = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            saveOverride(granted.getId(), Permission.ADMIN_ACCOUNT_CREATE_DELETE, GRANT);
            flushAndClear();

            assertThatThrownBy(() -> adminService.deleteAccount(master.getId()))
                    .extracting("errorCode").isEqualTo(ErrorCode.LAST_MASTER);
        }

        @Test
        @DisplayName("TC-014 MASTER가 둘이면 하나를 삭제할 수 있다")
        void anotherMasterRemains() {
            Admin master = saveMaster("Master1234!");
            saveMaster("Master1234!");
            flushAndClear();

            adminService.deleteAccount(master.getId());
            flushAndClear();

            assertThat(adminRepository.findByIdAndDeletedAtIsNull(master.getId())).isEmpty();
        }
    }

    @Nested
    @DisplayName("ADMIN-06 비밀번호 변경 end-to-end")
    class ResetPassword {

        @Test
        @DisplayName("TC-011 계정 관리자의 타인 초기화 → 해시 변경(matches new) + RefreshToken 삭제")
        void masterResetsOther() {
            Admin master = saveMaster("Master1234!");
            Admin target = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            saveRefreshToken(target.getId());
            flushAndClear();

            adminService.resetPassword(target.getId(), pwReq(null, "NewBoaz1234!"), master, permissionsOf(master));
            flushAndClear();

            Admin reloaded = adminRepository.findById(target.getId()).orElseThrow();
            assertThat(passwordEncoder.matches("NewBoaz1234!", reloaded.getPassword())).isTrue();
            assertThat(refreshTokenRepository.findByAccountTypeAndAccountId(AccountType.ADMIN, target.getId()))
                    .isEmpty();
        }

        @Test
        @DisplayName("TC-012 본인 변경 (currentPassword 일치) → 해시 변경")
        void selfChange() {
            Admin self = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            saveRefreshToken(self.getId());
            flushAndClear();

            Admin currentAdmin = adminRepository.findById(self.getId()).orElseThrow();
            adminService.resetPassword(self.getId(), pwReq("Team1234!", "NewBoaz1234!"), currentAdmin,
                    permissionsOf(currentAdmin));
            flushAndClear();

            assertThat(passwordEncoder.matches("NewBoaz1234!",
                    adminRepository.findById(self.getId()).orElseThrow().getPassword())).isTrue();
        }

        @Test
        @DisplayName("TC-014 운영지원팀(HOST_ACCOUNT_WRITE)은 HOST 계정 비밀번호를 현재 비밀번호 없이 초기화한다")
        void supportResetsHost() {
            Admin support = saveAdmin(Admin.Role.TEAM, Admin.TeamName.운영지원팀, "Team1234!");
            Admin host = saveAdmin(Admin.Role.HOST, Admin.TeamName.그룹리더, "Host1234!");
            saveRefreshToken(host.getId());
            flushAndClear();

            adminService.resetPassword(host.getId(), pwReq(null, "NewHost1234!"), support, permissionsOf(support));
            flushAndClear();

            assertThat(passwordEncoder.matches("NewHost1234!",
                    adminRepository.findById(host.getId()).orElseThrow().getPassword())).isTrue();
            assertThat(refreshTokenRepository.findByAccountTypeAndAccountId(AccountType.ADMIN, host.getId())).isEmpty();
        }

        @Test
        @DisplayName("TC-015 운영지원팀은 운영진 계정 비밀번호를 초기화할 수 없다 → ACCESS_DENIED")
        void supportCannotResetOperator() {
            Admin support = saveAdmin(Admin.Role.TEAM, Admin.TeamName.운영지원팀, "Team1234!");
            Admin operator = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            flushAndClear();

            assertThatThrownBy(() -> adminService.resetPassword(operator.getId(), pwReq(null, "NewBoaz1234!"),
                    support, permissionsOf(support)))
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            assertThat(passwordEncoder.matches("Team1234!",
                    adminRepository.findById(operator.getId()).orElseThrow().getPassword())).isTrue();
        }
    }

    @Nested
    @DisplayName("ADMIN-01 모든 계정 조회 end-to-end")
    class GetAccounts {

        @Test
        @DisplayName("TC-007 soft delete 제외하고 활성 계정만 반환")
        void excludesDeleted() {
            Admin master = saveMaster("Master1234!");
            Admin active = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            Admin deleted = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            deleted.softDelete();
            flushAndClear();

            var result = adminService.getAccounts();

            assertThat(result).extracting(AdminAccountResponse::getAdminId)
                    .contains(master.getId(), active.getId())
                    .doesNotContain(deleted.getId());
        }
    }

    @Nested
    @DisplayName("ADMIN-03 id별 계정 조회 end-to-end")
    class GetAccount {

        @Test
        @DisplayName("TC-012 운영지원팀(HOST_ACCOUNT_READ)은 HOST 계정 상세를 보고 운영진 계정 상세는 ACCESS_DENIED")
        void supportReadsHostOnly() {
            Admin support = saveAdmin(Admin.Role.TEAM, Admin.TeamName.운영지원팀, "Team1234!");
            Admin host = saveAdmin(Admin.Role.HOST, Admin.TeamName.그룹리더, "Host1234!");
            Admin operator = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            flushAndClear();

            assertThat(adminService.getAccount(host.getId(), support, permissionsOf(support)).getRole())
                    .isEqualTo("HOST");
            assertThatThrownBy(() -> adminService.getAccount(operator.getId(), support, permissionsOf(support)))
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
        }
    }

    @Nested
    @DisplayName("ADMIN-11 계정별 권한 조회 end-to-end")
    class GetPermissions {

        @Test
        @DisplayName("TC-007 SUPER·TEAM은 커스텀을 반영하고, MASTER에 남은 커스텀 행은 응답·계산 모두 무시한다")
        void appliesOverridesOnlyToCustomizable() {
            Admin team = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            Admin master = saveMaster("Master1234!");
            saveOverride(team.getId(), Permission.CONTENT_WRITE, GRANT);
            saveOverride(team.getId(), Permission.MEMBER_ACTIVE_READ, REVOKE);
            saveOverride(master.getId(), Permission.ADMIN_ACCOUNT_CREATE_DELETE, REVOKE);
            flushAndClear();

            AdminPermissionResponse teamRes = adminPermissionService.getPermissions(team.getId());
            assertThat(teamRes.getOverrides()).hasSize(2);
            assertThat(teamRes.getEffectivePermissions()).contains("CONTENT_WRITE").doesNotContain("MEMBER_ACTIVE_READ");

            AdminPermissionResponse masterRes = adminPermissionService.getPermissions(master.getId());
            assertThat(masterRes.getOverrides()).isEmpty();
            assertThat(masterRes.getEffectivePermissions()).contains("ADMIN_ACCOUNT_CREATE_DELETE");
        }
    }

    @Nested
    @DisplayName("ADMIN-12 계정별 커스텀 권한 저장 end-to-end")
    class UpdatePermissions {

        @Test
        @DisplayName("TC-012 같은 permission을 다시 보내도 전체 교체가 UNIQUE에 걸리지 않고, 빠진 항목은 지워진다")
        void replacesWholeSet() {
            Admin master = saveMaster("Master1234!");
            Admin target = saveAdmin(Admin.Role.TEAM, Admin.TeamName.기획팀, "Team1234!");
            saveOverride(target.getId(), Permission.CONTENT_WRITE, GRANT);
            saveOverride(target.getId(), Permission.AUDIT_LOG_READ, GRANT);
            saveRefreshToken(target.getId());
            flushAndClear();

            AdminPermissionResponse res = adminPermissionService.updatePermissions(target.getId(),
                    permissionReq(Permission.CONTENT_WRITE, GRANT, Permission.MEMBER_ACTIVE_READ, REVOKE), master);
            flushAndClear();

            assertThat(overrideRepository.findByAdminId(target.getId()))
                    .extracting(AdminPermissionOverride::getPermission, AdminPermissionOverride::getEffect,
                            AdminPermissionOverride::getGrantedBy)
                    .containsExactlyInAnyOrder(tuple(Permission.CONTENT_WRITE, GRANT, master.getId()),
                            tuple(Permission.MEMBER_ACTIVE_READ, REVOKE, master.getId()));
            assertThat(res.getEffectivePermissions()).contains("CONTENT_WRITE").doesNotContain("AUDIT_LOG_READ");
            // 권한은 요청마다 계산하므로 저장만으로 재로그인시키지 않는다.
            assertThat(refreshTokenRepository.findByAccountTypeAndAccountId(AccountType.ADMIN, target.getId()))
                    .isPresent();
        }

        @Test
        @DisplayName("TC-013 본인·MASTER·HOST 계정은 빈 배열 초기화도 ACCESS_DENIED, 기존 행 유지")
        void deniedTargets() {
            Admin master = saveMaster("Master1234!");
            Admin otherMaster = saveMaster("Master1234!");
            Admin host = saveAdmin(Admin.Role.HOST, Admin.TeamName.그룹리더, "Host1234!");
            saveOverride(host.getId(), Permission.CONTENT_WRITE, GRANT);
            flushAndClear();

            assertThatThrownBy(() -> adminPermissionService.updatePermissions(master.getId(), permissionReq(), master))
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            assertThatThrownBy(() -> adminPermissionService.updatePermissions(otherMaster.getId(), permissionReq(), master))
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            assertThatThrownBy(() -> adminPermissionService.updatePermissions(host.getId(), permissionReq(), master))
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            assertThat(overrideRepository.findByAdminId(host.getId())).hasSize(1);
        }
    }
}
