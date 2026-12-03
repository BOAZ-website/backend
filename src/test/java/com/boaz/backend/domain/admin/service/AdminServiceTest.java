package com.boaz.backend.domain.admin.service;

import com.boaz.backend.domain.admin.dto.request.AdminCreateRequest;
import com.boaz.backend.domain.admin.dto.request.AdminPasswordResetRequest;
import com.boaz.backend.domain.admin.dto.request.AdminUpdateRequest;
import com.boaz.backend.domain.admin.dto.response.AdminAccountResponse;
import com.boaz.backend.domain.admin.dto.response.AdminIdResponse;
import com.boaz.backend.domain.admin.dto.response.AdminMeResponse;
import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminPermissionOverrideRepository;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.auth.repository.RefreshTokenRepository;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.AccountType;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.SQLIntegrityConstraintViolationException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code AdminService} — <b>인가 판정이 여기 없다.</b>
 *
 * <p>permission 보유 여부는 2층({@code AdminPermissionGridTest})이, 대상 계정에 따라 갈리는 판정은 3층
 * ({@link ScopeGuard})이 본다. 여기서는 서비스가 대상을 읽은 뒤 {@code ScopeGuard}에 넘기는지와, 거부되면 더
 * 나아가지 않는지만 확인한다. 실제 판정은 {@code ScopeGuardTest}가 본다.
 *
 * <p>주체 기본값은 {@code (MASTER, 서비스운영팀)}이다 — 계정 CRUD 권한을 다 가진 기본 세트다.
 */
@ExtendWith(MockitoExtension.class)
class AdminServiceTest {

    @InjectMocks AdminService adminService;

    @Mock AdminRepository adminRepository;
    @Mock MemberRepository memberRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock RefreshTokenRepository refreshTokenRepository;
    @Mock AdminPermissionOverrideRepository overrideRepository;
    @Mock ScopeGuard scopeGuard;

    /**
     * 컨트롤러가 {@code AdminUserDetails} 에서 꺼내 넘기는 유효 권한 자리. {@code ScopeGuard} 가 목이라
     * 값 자체는 판정에 쓰이지 않고, 스텁·검증 인자와 맞추기 위해 하나로 고정한다.
     */
    private static final Set<Permission> PERMISSIONS = Set.of();

    // ──────────────────────────────────────────────
    // 헬퍼
    // ──────────────────────────────────────────────

    private Admin master(Long id) {
        return adminWith(id, Admin.Role.MASTER, Track.ANALYSIS, "name" + id, Admin.TeamName.서비스운영팀);
    }

    private Admin admin(Long id, Admin.Role role) {
        Admin.TeamName team = role == Admin.Role.HOST ? Admin.TeamName.그룹리더 : Admin.TeamName.기획팀;
        return adminWith(id, role, Track.ANALYSIS, "name" + id, team);
    }

    private Admin adminWith(Long id, Admin.Role role, Track track, String name, Admin.TeamName team) {
        return adminWith(id, role, track, name, team, false, null);
    }

    private Admin adminWith(Long id, Admin.Role role, Track track, String name, Admin.TeamName team,
                            boolean isLeader, Long memberId) {
        Admin a = Admin.builder()
                .username("user" + id).password("OLD_HASH").role(role).name(name)
                .track(track).term(25).teamName(team).createdBy(null)
                .memberId(memberId).isLeader(isLeader)
                .build();
        ReflectionTestUtils.setField(a, "id", id);
        return a;
    }

    private Member member(Long id, Member.Status status) {
        return member(id, "김민수", null, status);
    }

    private Member member(Long id, String name, String suffix, Member.Status status) {
        Member m = Member.builder()
                .term(27).track(Track.ENGINEERING).name(name).nameSuffix(suffix).status(status)
                .build();
        ReflectionTestUtils.setField(m, "id", id);
        return m;
    }

    private AdminCreateRequest createRequest(Long memberId, String username, String password,
                                             Admin.TeamName team, boolean isLeader) {
        AdminCreateRequest req = new AdminCreateRequest();
        ReflectionTestUtils.setField(req, "memberId", memberId);
        ReflectionTestUtils.setField(req, "username", username);
        ReflectionTestUtils.setField(req, "password", password);
        ReflectionTestUtils.setField(req, "teamName", team);
        ReflectionTestUtils.setField(req, "isLeader", isLeader);
        return req;
    }

    private AdminCreateRequest createRequest(Long memberId) {
        return createRequest(memberId, "boaz_team2", "Boaz1234!", Admin.TeamName.기획팀, false);
    }

    private AdminUpdateRequest updateRequest(JsonNullable<Admin.TeamName> team, JsonNullable<Boolean> isLeader) {
        AdminUpdateRequest req = new AdminUpdateRequest();
        ReflectionTestUtils.setField(req, "teamName", team);
        ReflectionTestUtils.setField(req, "isLeader", isLeader);
        return req;
    }

    private AdminPasswordResetRequest pwRequest(String current, String newPw) {
        AdminPasswordResetRequest req = new AdminPasswordResetRequest();
        ReflectionTestUtils.setField(req, "currentPassword", current);
        ReflectionTestUtils.setField(req, "newPassword", newPw);
        return req;
    }

    private static AdminRepository.LiveAdminRef ref(Long memberId, Admin.Role role) {
        return new AdminRepository.LiveAdminRef() {
            @Override
            public Long getMemberId() {
                return memberId;
            }

            @Override
            public Admin.Role getRole() {
                return role;
            }
        };
    }

    // ──────────────────────────────────────────────
    // ADMIN-01: getAccounts (모든 계정 조회)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-01 getAccounts")
    class GetAccounts {

        @Test
        @DisplayName("TC-002 계정 없음 → 빈 배열 (예외 없음)")
        void empty() {
            when(adminRepository.findAllByDeletedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of());

            assertThat(adminService.getAccounts()).isEmpty();
        }

        @Test
        @DisplayName("TC-008 팀(enum 순) → 팀장 먼저 → 부문(enum 순) → 이름 순으로 정렬한다")
        void sorted() {
            // 생성 순서(조회 결과 순서)를 일부러 뒤섞는다.
            Admin planningMember = adminWith(1L, Admin.Role.TEAM, Track.ANALYSIS, "나", Admin.TeamName.기획팀);
            Admin opsEngB = adminWith(2L, Admin.Role.TEAM, Track.ENGINEERING, "나", Admin.TeamName.서비스운영팀);
            Admin opsEngA = adminWith(3L, Admin.Role.TEAM, Track.ENGINEERING, "가", Admin.TeamName.서비스운영팀);
            Admin opsAnalysis = adminWith(4L, Admin.Role.TEAM, Track.ANALYSIS, "다", Admin.TeamName.서비스운영팀);
            Admin opsLeader = adminWith(5L, Admin.Role.MASTER, Track.VISUALIZATION, "라", Admin.TeamName.서비스운영팀,
                    true, null);
            Admin rep = adminWith(6L, Admin.Role.SUPER, Track.ENGINEERING, "마", Admin.TeamName.대표진);
            Admin planningLeader = adminWith(7L, Admin.Role.TEAM, Track.ENGINEERING, "바", Admin.TeamName.기획팀,
                    true, null);
            when(adminRepository.findAllByDeletedAtIsNullOrderByCreatedAtAsc()).thenReturn(
                    List.of(planningMember, opsEngB, opsEngA, opsAnalysis, opsLeader, rep, planningLeader));

            List<AdminAccountResponse> result = adminService.getAccounts();

            // 대표진 → 기획팀(팀장 → 팀원) → 서비스운영팀(팀장 → ANALYSIS → ENGINEERING 가·나)
            assertThat(result).extracting(AdminAccountResponse::getAdminId)
                    .containsExactly(6L, 7L, 1L, 5L, 4L, 3L, 2L);
        }

        @Test
        @DisplayName("TC-009 display_name은 회원 이름과 suffix를 붙이고, 회원 연결 전 계정은 계정 이름을 쓴다")
        void displayName() {
            Admin linked = adminWith(1L, Admin.Role.TEAM, Track.ANALYSIS, "김민수", Admin.TeamName.기획팀, false, 100L);
            Admin unlinked = adminWith(2L, Admin.Role.TEAM, Track.ANALYSIS, "이보아즈", Admin.TeamName.기획팀);
            when(adminRepository.findAllByDeletedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of(linked, unlinked));
            when(memberRepository.findAllById(List.of(100L))).thenReturn(List.of(
                    member(100L, "김민수", "98", Member.Status.ACTIVE)));

            List<AdminAccountResponse> result = adminService.getAccounts();

            assertThat(result).extracting(AdminAccountResponse::getAdminId).containsExactly(1L, 2L);
            assertThat(result.get(0).getDisplayName()).isEqualTo("김민수98");
            assertThat(result.get(0).getName()).isEqualTo("김민수");
            assertThat(result.get(0).getMemberId()).isEqualTo(100L);
            assertThat(result.get(1).getDisplayName()).isEqualTo("이보아즈");
            assertThat(result.get(1).getMemberId()).isNull();
        }

        @Test
        @DisplayName("TC-010 HOST 계정은 빼고 MASTER·SUPER·TEAM 계정만 반환한다. HOST 계정의 회원은 조회하지 않는다")
        void excludesHost() {
            Admin master = adminWith(1L, Admin.Role.MASTER, Track.ANALYSIS, "가", Admin.TeamName.서비스운영팀, true, 100L);
            Admin rep = adminWith(2L, Admin.Role.SUPER, Track.ANALYSIS, "나", Admin.TeamName.대표진, false, 101L);
            Admin team = adminWith(3L, Admin.Role.TEAM, Track.ANALYSIS, "다", Admin.TeamName.기획팀, false, 102L);
            Admin host = adminWith(4L, Admin.Role.HOST, Track.ANALYSIS, "라", Admin.TeamName.그룹리더, false, 103L);
            when(adminRepository.findAllByDeletedAtIsNullOrderByCreatedAtAsc())
                    .thenReturn(List.of(master, rep, team, host));
            when(memberRepository.findAllById(List.of(100L, 101L, 102L))).thenReturn(List.of());

            List<AdminAccountResponse> result = adminService.getAccounts();

            assertThat(result).extracting(AdminAccountResponse::getRole)
                    .containsExactlyInAnyOrder("MASTER", "SUPER", "TEAM");
        }
    }

    // ──────────────────────────────────────────────
    // ADMIN-02: createAccount (계정 생성)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-02 createAccount")
    class CreateAccount {

        private void stubActiveMemberWithoutAccount(Long memberId) {
            when(memberRepository.findLiveByIdForShare(memberId))
                    .thenReturn(Optional.of(member(memberId, "김민수", "98", Member.Status.ACTIVE)));
            when(adminRepository.findLiveByMemberIdForUpdate(memberId)).thenReturn(Optional.empty());
        }

        @Test
        @DisplayName("TC-001 생성 → password 인코딩, createdBy 기록, 회원의 이름·기수·부문 복사(suffix 없이)")
        void success() {
            stubActiveMemberWithoutAccount(100L);
            when(adminRepository.existsByUsernameAndDeletedAtIsNull("boaz_team2")).thenReturn(false);
            when(passwordEncoder.encode("Boaz1234!")).thenReturn("ENCODED");
            when(adminRepository.saveAndFlush(any(Admin.class))).thenAnswer(inv -> {
                Admin a = inv.getArgument(0);
                ReflectionTestUtils.setField(a, "id", 13L);
                return a;
            });

            AdminIdResponse res = adminService.createAccount(
                    createRequest(100L, "boaz_team2", "Boaz1234!", Admin.TeamName.기획팀, true), master(1L));

            assertThat(res.getAdminId()).isEqualTo(13L);
            ArgumentCaptor<Admin> captor = ArgumentCaptor.forClass(Admin.class);
            verify(adminRepository).saveAndFlush(captor.capture());
            Admin saved = captor.getValue();
            assertThat(saved.getPassword()).isEqualTo("ENCODED");
            assertThat(saved.getCreatedBy()).isEqualTo(1L);
            assertThat(saved.getMemberId()).isEqualTo(100L);
            assertThat(saved.getName()).isEqualTo("김민수");
            assertThat(saved.getTerm()).isEqualTo(27);
            assertThat(saved.getTrack()).isEqualTo(Track.ENGINEERING);
            assertThat(saved.getRole()).isEqualTo(Admin.Role.TEAM);
            assertThat(saved.getTeamName()).isEqualTo(Admin.TeamName.기획팀);
            assertThat(saved.isLeader()).isTrue();
        }

        @Test
        @DisplayName("TC-005 username 중복 → DUPLICATE_USERNAME, 저장 안 함")
        void duplicateUsername() {
            stubActiveMemberWithoutAccount(100L);
            when(adminRepository.existsByUsernameAndDeletedAtIsNull("boaz_team2")).thenReturn(true);

            assertThatThrownBy(() -> adminService.createAccount(createRequest(100L), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.DUPLICATE_USERNAME);
            verify(adminRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("TC-012 대표진·차기대표진은 SUPER, 서비스운영팀을 포함한 그 밖의 팀은 TEAM으로 만든다(MASTER 아님)")
        void roleFromTeam() {
            assertThat(Admin.Role.ofOperatorTeam(Admin.TeamName.대표진)).isEqualTo(Admin.Role.SUPER);
            assertThat(Admin.Role.ofOperatorTeam(Admin.TeamName.차기대표진)).isEqualTo(Admin.Role.SUPER);
            for (Admin.TeamName team : List.of(Admin.TeamName.디자인팀, Admin.TeamName.자료연구팀,
                    Admin.TeamName.운영지원팀, Admin.TeamName.기획팀, Admin.TeamName.대외협력팀,
                    Admin.TeamName.서비스운영팀)) {
                assertThat(Admin.Role.ofOperatorTeam(team)).as(team.name()).isEqualTo(Admin.Role.TEAM);
            }

            stubActiveMemberWithoutAccount(100L);
            when(adminRepository.saveAndFlush(any(Admin.class))).thenAnswer(inv -> inv.getArgument(0));
            adminService.createAccount(
                    createRequest(100L, "boaz_rep", "Boaz1234!", Admin.TeamName.차기대표진, true), master(1L));

            ArgumentCaptor<Admin> captor = ArgumentCaptor.forClass(Admin.class);
            verify(adminRepository).saveAndFlush(captor.capture());
            assertThat(captor.getValue().getRole()).isEqualTo(Admin.Role.SUPER);
        }

        @Test
        @DisplayName("TC-013 team_name이 그룹리더 → INVALID_INPUT_VALUE, 회원을 읽지 않음")
        void groupLeaderTeamRejected() {
            AdminCreateRequest req = createRequest(100L, "boaz_team2", "Boaz1234!", Admin.TeamName.그룹리더, false);

            assertThatThrownBy(() -> adminService.createAccount(req, master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            verifyNoInteractions(memberRepository, adminRepository);
        }

        @Test
        @DisplayName("TC-014 회원이 없거나 삭제됨 → MEMBER_NOT_FOUND")
        void memberNotFound() {
            when(memberRepository.findLiveByIdForShare(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> adminService.createAccount(createRequest(999L), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.MEMBER_NOT_FOUND);
            verifyNoInteractions(adminRepository);
        }

        @Test
        @DisplayName("TC-015 ACTIVE가 아닌 회원 → MEMBER_NOT_ACTIVE, 계정을 읽지 않음")
        void memberNotActive() {
            when(memberRepository.findLiveByIdForShare(100L))
                    .thenReturn(Optional.of(member(100L, Member.Status.COMPLETED)));

            assertThatThrownBy(() -> adminService.createAccount(createRequest(100L), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.MEMBER_NOT_ACTIVE);
            verifyNoInteractions(adminRepository);
        }

        @Test
        @DisplayName("TC-016 같은 회원의 활성 운영진 계정이 있음 → DUPLICATE_MEMBER_ACCOUNT")
        void duplicateMemberAccount() {
            when(memberRepository.findLiveByIdForShare(100L))
                    .thenReturn(Optional.of(member(100L, Member.Status.ACTIVE)));
            when(adminRepository.findLiveByMemberIdForUpdate(100L))
                    .thenReturn(Optional.of(adminWith(2L, Admin.Role.TEAM, Track.ANALYSIS, "김민수",
                            Admin.TeamName.기획팀, false, 100L)));

            assertThatThrownBy(() -> adminService.createAccount(createRequest(100L), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.DUPLICATE_MEMBER_ACCOUNT);
            verify(adminRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("TC-017 HOST 계정이 있는 회원 → 그 계정의 팀·역할·팀장 여부만 바꾸고 커스텀 권한과 토큰을 지운다")
        void convertsHost() {
            Admin host = adminWith(5L, Admin.Role.HOST, Track.ANALYSIS, "김민수", Admin.TeamName.그룹리더, false, 100L);
            ReflectionTestUtils.setField(host, "createdBy", 7L);
            when(memberRepository.findLiveByIdForShare(100L))
                    .thenReturn(Optional.of(member(100L, Member.Status.ACTIVE)));
            when(adminRepository.findLiveByMemberIdForUpdate(100L)).thenReturn(Optional.of(host));

            AdminIdResponse res = adminService.createAccount(
                    createRequest(100L, null, null, Admin.TeamName.대표진, true), master(1L));

            assertThat(res.getAdminId()).isEqualTo(5L);
            assertThat(host.getRole()).isEqualTo(Admin.Role.SUPER);
            assertThat(host.getTeamName()).isEqualTo(Admin.TeamName.대표진);
            assertThat(host.isLeader()).isTrue();
            assertThat(host.getUsername()).isEqualTo("user5");
            assertThat(host.getPassword()).isEqualTo("OLD_HASH");
            assertThat(host.getMemberId()).isEqualTo(100L);
            assertThat(host.getCreatedBy()).isEqualTo(7L);
            verify(overrideRepository).deleteByAdminId(5L);
            verify(refreshTokenRepository).deleteByAccountTypeAndAccountId(AccountType.ADMIN, 5L);
            verify(adminRepository, never()).saveAndFlush(any());
            verifyNoInteractions(passwordEncoder);
        }

        @Test
        @DisplayName("TC-018 HOST 계정이 있는 회원인데 username이나 password를 보냄 → INVALID_INPUT_VALUE, 전환 안 함")
        void hostWithCredentialsRejected() {
            Admin host = adminWith(5L, Admin.Role.HOST, Track.ANALYSIS, "김민수", Admin.TeamName.그룹리더, false, 100L);
            when(memberRepository.findLiveByIdForShare(100L))
                    .thenReturn(Optional.of(member(100L, Member.Status.ACTIVE)));
            when(adminRepository.findLiveByMemberIdForUpdate(100L)).thenReturn(Optional.of(host));

            assertThatThrownBy(() -> adminService.createAccount(
                    createRequest(100L, null, "Boaz1234!", Admin.TeamName.기획팀, false), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            assertThat(host.getRole()).isEqualTo(Admin.Role.HOST);
            verifyNoInteractions(overrideRepository, refreshTokenRepository);
        }

        @Test
        @DisplayName("TC-019 계정이 없는 회원인데 username이나 password가 없음 → INVALID_INPUT_VALUE")
        void newAccountWithoutCredentialsRejected() {
            stubActiveMemberWithoutAccount(100L);

            assertThatThrownBy(() -> adminService.createAccount(
                    createRequest(100L, "boaz_team2", null, Admin.TeamName.기획팀, false), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            verify(adminRepository, never()).existsByUsernameAndDeletedAtIsNull(any());
            verify(adminRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("TC-020 동시 요청으로 UNIQUE 위반 → live_username은 DUPLICATE_USERNAME, live_member_id는 DUPLICATE_MEMBER_ACCOUNT")
        void uniqueViolationMapped() {
            stubActiveMemberWithoutAccount(100L);
            when(adminRepository.saveAndFlush(any(Admin.class)))
                    .thenThrow(violation("Duplicate entry 'boaz_team2' for key 'admin.uk_admin_live_username'"))
                    .thenThrow(violation("Duplicate entry '100' for key 'admin.uk_admin_live_member'"));

            assertThatThrownBy(() -> adminService.createAccount(createRequest(100L), master(1L)))
                    .extracting("errorCode").isEqualTo(ErrorCode.DUPLICATE_USERNAME);
            assertThatThrownBy(() -> adminService.createAccount(createRequest(100L), master(1L)))
                    .extracting("errorCode").isEqualTo(ErrorCode.DUPLICATE_MEMBER_ACCOUNT);
        }

        private DataIntegrityViolationException violation(String message) {
            return new DataIntegrityViolationException("could not execute statement",
                    new SQLIntegrityConstraintViolationException(message));
        }
    }

    // ──────────────────────────────────────────────
    // ADMIN-07: getMe (내 계정 정보 조회)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-07 getMe")
    class GetMe {

        @Test
        @DisplayName("TC-001 본인 정보 → admin_id·name·display_name·team_name·최종 권한, 권한은 다시 계산하지 않음")
        void self() {
            Admin currentAdmin = adminWith(1L, Admin.Role.TEAM, Track.ANALYSIS, "김민수", Admin.TeamName.운영지원팀,
                    true, 100L);
            when(memberRepository.findById(100L)).thenReturn(Optional.of(member(100L, "김민수", "98", Member.Status.ACTIVE)));

            AdminMeResponse res = adminService.getMe(currentAdmin,
                    Set.of(Permission.MEMBER_ALL_READ, Permission.HOST_ACCOUNT_READ, Permission.MEMBER_ACTIVE_READ));

            assertThat(res.getAdminId()).isEqualTo(1L);
            assertThat(res.getName()).isEqualTo("김민수");
            assertThat(res.getDisplayName()).isEqualTo("김민수98");
            assertThat(res.getTeamName()).isEqualTo("운영지원팀");
            // Permission 선언 순서
            assertThat(res.getEffectivePermissions())
                    .containsExactly("HOST_ACCOUNT_READ", "MEMBER_ALL_READ", "MEMBER_ACTIVE_READ");
            verifyNoInteractions(adminRepository, overrideRepository, refreshTokenRepository, passwordEncoder);
        }

        @Test
        @DisplayName("TC-002 권한 0인 HOST 주체도 호출 가능 → team_name 그룹리더, 최종 권한 빈 배열")
        void anySubjectAllowed() {
            Admin currentAdmin = adminWith(5L, Admin.Role.HOST, Track.ENGINEERING, "홍길동", Admin.TeamName.그룹리더);

            AdminMeResponse res = adminService.getMe(currentAdmin, Set.of());

            assertThat(res.getAdminId()).isEqualTo(5L);
            assertThat(res.getTeamName()).isEqualTo("그룹리더");
            assertThat(res.getEffectivePermissions()).isEmpty();
            verifyNoInteractions(scopeGuard);
        }

        @Test
        @DisplayName("TC-006 회원 연결 전 계정 → display_name은 계정 이름, 회원을 읽지 않음")
        void unlinked() {
            Admin currentAdmin = adminWith(1L, Admin.Role.TEAM, Track.ANALYSIS, "이보아즈", Admin.TeamName.기획팀);

            AdminMeResponse res = adminService.getMe(currentAdmin, Set.of());

            assertThat(res.getDisplayName()).isEqualTo("이보아즈");
            verifyNoInteractions(memberRepository);
        }
    }

    // ──────────────────────────────────────────────
    // ADMIN-03: getAccount (id별 계정 조회)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-03 getAccount")
    class GetAccount {

        @Test
        @DisplayName("TC-001 타 계정 조회 → 읽은 대상 계정으로 ScopeGuard 판정 후 반환")
        void other() {
            Admin currentAdmin = master(1L);
            Admin target = admin(2L, Admin.Role.TEAM);
            when(adminRepository.findByIdAndDeletedAtIsNull(2L)).thenReturn(Optional.of(target));

            AdminAccountResponse res = adminService.getAccount(2L, currentAdmin, PERMISSIONS);

            assertThat(res.getAdminId()).isEqualTo(2L);
            verify(scopeGuard).checkAccountRead(currentAdmin, PERMISSIONS, target);
        }

        @Test
        @DisplayName("TC-002 본인 계정 조회 → 반환")
        void self() {
            Admin currentAdmin = admin(5L, Admin.Role.TEAM);
            when(adminRepository.findByIdAndDeletedAtIsNull(5L)).thenReturn(Optional.of(currentAdmin));

            assertThat(adminService.getAccount(5L, currentAdmin, PERMISSIONS).getAdminId()).isEqualTo(5L);
        }

        @Test
        @DisplayName("TC-004 존재하지 않는 계정 → ADMIN_NOT_FOUND")
        void notFound() {
            when(adminRepository.findByIdAndDeletedAtIsNull(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> adminService.getAccount(999L, master(1L), PERMISSIONS))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.ADMIN_NOT_FOUND);
            verifyNoInteractions(scopeGuard);
        }

        @Test
        @DisplayName("TC-010 대상을 읽은 뒤 ScopeGuard 거부 → ACCESS_DENIED, 회원을 읽지 않음")
        void scopeDenied() {
            Admin currentAdmin = admin(5L, Admin.Role.TEAM);
            Admin target = admin(2L, Admin.Role.HOST);
            when(adminRepository.findByIdAndDeletedAtIsNull(2L)).thenReturn(Optional.of(target));
            doThrow(new CustomException(ErrorCode.ACCESS_DENIED))
                    .when(scopeGuard).checkAccountRead(currentAdmin, PERMISSIONS, target);

            assertThatThrownBy(() -> adminService.getAccount(2L, currentAdmin, PERMISSIONS))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            verifyNoInteractions(memberRepository);
        }

        @Test
        @DisplayName("TC-011 응답에 member_id·display_name·is_leader를 넣는다")
        void newFields() {
            Admin target = adminWith(2L, Admin.Role.TEAM, Track.ANALYSIS, "김민수", Admin.TeamName.기획팀, true, 100L);
            when(adminRepository.findByIdAndDeletedAtIsNull(2L)).thenReturn(Optional.of(target));
            when(memberRepository.findById(100L)).thenReturn(Optional.of(member(100L, "김민수", "98", Member.Status.ACTIVE)));

            AdminAccountResponse res = adminService.getAccount(2L, master(1L), PERMISSIONS);

            assertThat(res.getMemberId()).isEqualTo(100L);
            assertThat(res.getName()).isEqualTo("김민수");
            assertThat(res.getDisplayName()).isEqualTo("김민수98");
            assertThat(res.getIsLeader()).isTrue();
        }
    }

    // ──────────────────────────────────────────────
    // ADMIN-04: updateAccount (id별 계정 수정)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-04 updateAccount")
    class UpdateAccount {

        /** 대상 계정(member 100, ACTIVE)을 잠금 순서대로 읽게 스텁한다. */
        private Admin stubTarget(Admin target) {
            when(adminRepository.findLiveRefById(target.getId()))
                    .thenReturn(Optional.of(ref(target.getMemberId(), target.getRole())));
            when(memberRepository.findLiveByIdForShare(target.getMemberId()))
                    .thenReturn(Optional.of(member(target.getMemberId(), Member.Status.ACTIVE)));
            when(adminRepository.findLiveByIdForUpdate(target.getId())).thenReturn(Optional.of(target));
            return target;
        }

        private Admin planningMember(Long id) {
            return adminWith(id, Admin.Role.TEAM, Track.ANALYSIS, "name" + id, Admin.TeamName.기획팀, false, 100L);
        }

        @Test
        @DisplayName("TC-006 팀 변경 → 팀·역할·팀장 여부 변경 + RefreshToken 삭제 + 커스텀 권한 전삭제")
        void teamChangeCleansUp() {
            Admin target = stubTarget(planningMember(2L));

            AdminIdResponse res = adminService.updateAccount(2L,
                    updateRequest(JsonNullable.of(Admin.TeamName.운영지원팀), JsonNullable.of(true)), master(1L));

            assertThat(res.getAdminId()).isEqualTo(2L);
            assertThat(target.getTeamName()).isEqualTo(Admin.TeamName.운영지원팀);
            assertThat(target.getRole()).isEqualTo(Admin.Role.TEAM);
            assertThat(target.isLeader()).isTrue();
            verify(overrideRepository).deleteByAdminId(2L);
            verify(refreshTokenRepository).deleteByAccountTypeAndAccountId(AccountType.ADMIN, 2L);
        }

        @Test
        @DisplayName("TC-009 본인 팀 변경 → CANNOT_MODIFY_OWN_ROLE (DB 조회 안 함)")
        void selfTeamChangeForbidden() {
            Admin currentAdmin = adminWith(1L, Admin.Role.TEAM, Track.ANALYSIS, "나", Admin.TeamName.기획팀, false, 100L);

            assertThatThrownBy(() -> adminService.updateAccount(1L,
                    updateRequest(JsonNullable.of(Admin.TeamName.운영지원팀), JsonNullable.of(false)), currentAdmin))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.CANNOT_MODIFY_OWN_ROLE);
            verifyNoInteractions(adminRepository, memberRepository);
        }

        @Test
        @DisplayName("TC-011 존재하지 않는 계정 → ADMIN_NOT_FOUND")
        void notFound() {
            when(adminRepository.findLiveRefById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> adminService.updateAccount(999L,
                    updateRequest(JsonNullable.undefined(), JsonNullable.of(true)), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.ADMIN_NOT_FOUND);
            verifyNoInteractions(memberRepository);
        }

        @Test
        @DisplayName("TC-017 본인에게 현재와 같은 팀·팀장 여부를 보내면 변경이 아니다 → 본인 금지에 걸리지 않음")
        void selfSameValuesIsNotChange() {
            Admin currentAdmin = stubTarget(planningMember(1L));

            adminService.updateAccount(1L,
                    updateRequest(JsonNullable.of(Admin.TeamName.기획팀), JsonNullable.of(false)), currentAdmin);

            verify(overrideRepository, never()).deleteByAdminId(anyLong());
            verify(refreshTokenRepository, never()).deleteByAccountTypeAndAccountId(any(), anyLong());
        }

        @Test
        @DisplayName("TC-018 타 계정도 같은 팀을 다시 보내면 정리하지 않는다 — 불필요한 재로그인·커스텀 권한 삭제 금지")
        void sameTeamSkipsCleanup() {
            stubTarget(planningMember(2L));

            adminService.updateAccount(2L, updateRequest(JsonNullable.of(Admin.TeamName.기획팀), JsonNullable.undefined()),
                    master(1L));

            verify(overrideRepository, never()).deleteByAdminId(anyLong());
            verify(refreshTokenRepository, never()).deleteByAccountTypeAndAccountId(any(), anyLong());
        }

        @Test
        @DisplayName("TC-025 빈 요청 → INVALID_INPUT_VALUE")
        void emptyRequest() {
            assertThatThrownBy(() -> adminService.updateAccount(2L,
                    updateRequest(JsonNullable.undefined(), JsonNullable.undefined()), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            verifyNoInteractions(adminRepository);
        }

        @Test
        @DisplayName("TC-026 team_name이나 is_leader에 명시적 null → INVALID_INPUT_VALUE")
        void explicitNull() {
            assertThatThrownBy(() -> adminService.updateAccount(2L,
                    updateRequest(JsonNullable.of(null), JsonNullable.of(true)), master(1L)))
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            assertThatThrownBy(() -> adminService.updateAccount(2L,
                    updateRequest(JsonNullable.of(Admin.TeamName.기획팀), JsonNullable.of(null)), master(1L)))
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            verifyNoInteractions(adminRepository);
        }

        @Test
        @DisplayName("TC-027 team_name이 그룹리더 → INVALID_INPUT_VALUE (운영진에서 HOST로 바꾸지 않음)")
        void groupLeaderTeamRejected() {
            assertThatThrownBy(() -> adminService.updateAccount(2L,
                    updateRequest(JsonNullable.of(Admin.TeamName.그룹리더), JsonNullable.of(false)), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            verifyNoInteractions(adminRepository);
        }

        @Test
        @DisplayName("TC-028 팀을 실제로 바꾸는데 is_leader 누락 → INVALID_INPUT_VALUE, 변경 안 함")
        void teamChangeWithoutLeader() {
            Admin target = stubTarget(planningMember(2L));

            assertThatThrownBy(() -> adminService.updateAccount(2L,
                    updateRequest(JsonNullable.of(Admin.TeamName.운영지원팀), JsonNullable.undefined()), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            assertThat(target.getTeamName()).isEqualTo(Admin.TeamName.기획팀);
            verifyNoInteractions(overrideRepository, refreshTokenRepository);
        }

        @Test
        @DisplayName("TC-029 팀장 여부만 변경 → 변경, 커스텀 권한·토큰 유지 (권한 계산에 쓰지 않음)")
        void leaderOnly() {
            Admin target = stubTarget(planningMember(2L));

            adminService.updateAccount(2L, updateRequest(JsonNullable.undefined(), JsonNullable.of(true)), master(1L));

            assertThat(target.isLeader()).isTrue();
            assertThat(target.getTeamName()).isEqualTo(Admin.TeamName.기획팀);
            verifyNoInteractions(overrideRepository, refreshTokenRepository);
        }

        @Test
        @DisplayName("TC-030 본인 팀장 여부 변경 → CANNOT_MODIFY_OWN_ROLE (DB 조회 안 함)")
        void selfLeaderChangeForbidden() {
            Admin currentAdmin = planningMember(1L);

            assertThatThrownBy(() -> adminService.updateAccount(1L,
                    updateRequest(JsonNullable.undefined(), JsonNullable.of(true)), currentAdmin))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.CANNOT_MODIFY_OWN_ROLE);
            verifyNoInteractions(adminRepository, memberRepository);
        }

        @Test
        @DisplayName("TC-031 대상 role로 ScopeGuard 거부(MASTER·HOST) → ACCESS_DENIED, 회원을 잠그지 않음")
        void masterOrHostDenied() {
            when(adminRepository.findLiveRefById(2L)).thenReturn(Optional.of(ref(100L, Admin.Role.HOST)));
            doThrow(new CustomException(ErrorCode.ACCESS_DENIED))
                    .when(scopeGuard).checkOperatorTeamWrite(Admin.Role.HOST);

            assertThatThrownBy(() -> adminService.updateAccount(2L,
                    updateRequest(JsonNullable.of(Admin.TeamName.기획팀), JsonNullable.of(false)), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            verifyNoInteractions(memberRepository);
            verify(adminRepository, never()).findLiveByIdForUpdate(anyLong());
        }

        @Test
        @DisplayName("TC-032 회원 연결 전 계정 → MEMBER_NOT_FOUND")
        void unlinkedAccount() {
            when(adminRepository.findLiveRefById(2L)).thenReturn(Optional.of(ref(null, Admin.Role.TEAM)));

            assertThatThrownBy(() -> adminService.updateAccount(2L,
                    updateRequest(JsonNullable.undefined(), JsonNullable.of(true)), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.MEMBER_NOT_FOUND);
            verifyNoInteractions(memberRepository);
        }

        @Test
        @DisplayName("TC-033 연결된 회원이 없거나 삭제됨 → MEMBER_NOT_FOUND")
        void memberNotFound() {
            when(adminRepository.findLiveRefById(2L)).thenReturn(Optional.of(ref(100L, Admin.Role.TEAM)));
            when(memberRepository.findLiveByIdForShare(100L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> adminService.updateAccount(2L,
                    updateRequest(JsonNullable.undefined(), JsonNullable.of(true)), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.MEMBER_NOT_FOUND);
            verify(adminRepository, never()).findLiveByIdForUpdate(anyLong());
        }

        @Test
        @DisplayName("TC-034 연결된 회원이 ACTIVE가 아님 → MEMBER_NOT_ACTIVE")
        void memberNotActive() {
            when(adminRepository.findLiveRefById(2L)).thenReturn(Optional.of(ref(100L, Admin.Role.TEAM)));
            when(memberRepository.findLiveByIdForShare(100L))
                    .thenReturn(Optional.of(member(100L, Member.Status.NOT_COMPLETED)));

            assertThatThrownBy(() -> adminService.updateAccount(2L,
                    updateRequest(JsonNullable.undefined(), JsonNullable.of(true)), master(1L)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.MEMBER_NOT_ACTIVE);
            verify(adminRepository, never()).findLiveByIdForUpdate(anyLong());
        }

        @Test
        @DisplayName("TC-035 대표진·차기대표진으로 바꾸면 SUPER, 다른 운영진 팀으로 바꾸면 TEAM이 된다")
        void roleFollowsTeam() {
            Admin target = stubTarget(planningMember(2L));

            adminService.updateAccount(2L,
                    updateRequest(JsonNullable.of(Admin.TeamName.차기대표진), JsonNullable.of(false)), master(1L));
            assertThat(target.getRole()).isEqualTo(Admin.Role.SUPER);

            adminService.updateAccount(2L,
                    updateRequest(JsonNullable.of(Admin.TeamName.서비스운영팀), JsonNullable.of(true)), master(1L));
            assertThat(target.getRole()).isEqualTo(Admin.Role.TEAM);
        }

        @Test
        @DisplayName("TC-036 잠금 순서: 대상 값 읽기 → 회원 FOR SHARE → 대상 FOR UPDATE, 잠근 뒤 대상 role을 다시 판정한다")
        void lockOrder() {
            stubTarget(planningMember(2L));

            adminService.updateAccount(2L, updateRequest(JsonNullable.undefined(), JsonNullable.of(true)), master(1L));

            InOrder order = inOrder(adminRepository, memberRepository, scopeGuard);
            order.verify(adminRepository).findLiveRefById(2L);
            order.verify(scopeGuard).checkOperatorTeamWrite(Admin.Role.TEAM);
            order.verify(memberRepository).findLiveByIdForShare(100L);
            order.verify(adminRepository).findLiveByIdForUpdate(2L);
            order.verify(scopeGuard).checkOperatorTeamWrite(Admin.Role.TEAM);
            verify(adminRepository, never()).findAllLiveForUpdate();
        }
    }

    // ──────────────────────────────────────────────
    // ADMIN-05: deleteAccount (id별 계정 삭제, soft delete)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-05 deleteAccount")
    class DeleteAccount {

        @Test
        @DisplayName("TC-001 MASTER가 아닌 대상 삭제 → soft delete + RefreshToken·커스텀 권한 삭제")
        void deletesOther() {
            Admin target = admin(2L, Admin.Role.TEAM);
            when(adminRepository.findAllLiveForUpdate()).thenReturn(List.of(target));

            adminService.deleteAccount(2L);

            assertThat(target.isDeleted()).isTrue();
            verify(refreshTokenRepository).deleteByAccountTypeAndAccountId(AccountType.ADMIN, 2L);
            verify(overrideRepository).deleteByAdminId(2L);
        }

        @Test
        @DisplayName("TC-002 다른 활성 MASTER가 있으면 MASTER 삭제 허용")
        void deletesMasterWhenAnotherRemains() {
            Admin target = master(1L);
            when(adminRepository.findAllLiveForUpdate()).thenReturn(List.of(target, master(2L)));

            adminService.deleteAccount(1L);

            assertThat(target.isDeleted()).isTrue();
            verify(refreshTokenRepository).deleteByAccountTypeAndAccountId(AccountType.ADMIN, 1L);
        }

        @Test
        @DisplayName("TC-003 마지막 활성 MASTER 삭제 시도 → LAST_MASTER, 아무것도 지우지 않음")
        void lastMasterBlocked() {
            Admin target = master(1L);
            when(adminRepository.findAllLiveForUpdate()).thenReturn(List.of(target, admin(2L, Admin.Role.SUPER)));

            assertThatThrownBy(() -> adminService.deleteAccount(1L))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.LAST_MASTER);
            assertThat(target.isDeleted()).isFalse();
            verifyNoInteractions(refreshTokenRepository, overrideRepository);
        }

        @Test
        @DisplayName("TC-005 존재하지 않는 계정 → ADMIN_NOT_FOUND")
        void notFound() {
            when(adminRepository.findAllLiveForUpdate()).thenReturn(List.of());

            assertThatThrownBy(() -> adminService.deleteAccount(999L))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.ADMIN_NOT_FOUND);
        }
    }

    // ──────────────────────────────────────────────
    // ADMIN-06: resetPassword (비밀번호 초기화/변경)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-06 resetPassword")
    class ResetPassword {

        @Test
        @DisplayName("TC-001 타인 초기화 (currentPassword 불필요) → 변경 + 토큰 삭제, matches 미호출")
        void resetsOther() {
            Admin currentAdmin = master(1L);
            Admin target = admin(2L, Admin.Role.TEAM);
            when(adminRepository.findLiveByIdForUpdate(2L)).thenReturn(Optional.of(target));
            when(passwordEncoder.encode("NewBoaz1234!")).thenReturn("ENC2");

            adminService.resetPassword(2L, pwRequest(null, "NewBoaz1234!"), currentAdmin, PERMISSIONS);

            assertThat(target.getPassword()).isEqualTo("ENC2");
            verify(refreshTokenRepository).deleteByAccountTypeAndAccountId(AccountType.ADMIN, 2L);
            verify(passwordEncoder, never()).matches(any(), any());
            verify(scopeGuard).checkPasswordWrite(currentAdmin, PERMISSIONS, target);
        }

        @Test
        @DisplayName("TC-002 본인 변경 (currentPassword 일치) → 변경 + 토큰 삭제")
        void selfChangeMatches() {
            Admin currentAdmin = admin(5L, Admin.Role.TEAM);
            when(adminRepository.findLiveByIdForUpdate(5L)).thenReturn(Optional.of(currentAdmin));
            when(passwordEncoder.matches("old", "OLD_HASH")).thenReturn(true);
            when(passwordEncoder.encode("NewBoaz1234!")).thenReturn("ENC2");

            adminService.resetPassword(5L, pwRequest("old", "NewBoaz1234!"), currentAdmin, PERMISSIONS);

            assertThat(currentAdmin.getPassword()).isEqualTo("ENC2");
            verify(refreshTokenRepository).deleteByAccountTypeAndAccountId(AccountType.ADMIN, 5L);
        }

        @Test
        @DisplayName("TC-003 본인 변경인데 currentPassword 누락 → INVALID_INPUT_VALUE")
        void selfCurrentPasswordBlank() {
            Admin currentAdmin = master(1L);
            when(adminRepository.findLiveByIdForUpdate(1L)).thenReturn(Optional.of(currentAdmin));

            assertThatThrownBy(() -> adminService.resetPassword(1L, pwRequest(null, "NewBoaz1234!"), currentAdmin, PERMISSIONS))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            verify(refreshTokenRepository, never()).deleteByAccountTypeAndAccountId(any(), anyLong());
        }

        @Test
        @DisplayName("TC-004 본인 변경인데 currentPassword 불일치 → INVALID_CURRENT_PASSWORD (400)")
        void selfCurrentPasswordMismatch() {
            Admin currentAdmin = master(1L);
            when(adminRepository.findLiveByIdForUpdate(1L)).thenReturn(Optional.of(currentAdmin));
            when(passwordEncoder.matches("wrong", "OLD_HASH")).thenReturn(false);

            assertThatThrownBy(() -> adminService.resetPassword(1L, pwRequest("wrong", "NewBoaz1234!"), currentAdmin, PERMISSIONS))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_CURRENT_PASSWORD);
            assertThat(ErrorCode.INVALID_CURRENT_PASSWORD.getHttpStatus().value()).isEqualTo(400);
            verify(refreshTokenRepository, never()).deleteByAccountTypeAndAccountId(any(), anyLong());
        }

        @Test
        @DisplayName("TC-006 존재하지 않는 계정 → ADMIN_NOT_FOUND")
        void notFound() {
            when(adminRepository.findLiveByIdForUpdate(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> adminService.resetPassword(999L, pwRequest(null, "NewBoaz1234!"), master(1L), PERMISSIONS))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.ADMIN_NOT_FOUND);
            verifyNoInteractions(scopeGuard);
        }

        @Test
        @DisplayName("TC-013 대상을 읽은 뒤 ScopeGuard 거부 → ACCESS_DENIED, 비밀번호·토큰 그대로")
        void scopeDenied() {
            Admin currentAdmin = admin(5L, Admin.Role.TEAM);
            Admin target = admin(2L, Admin.Role.TEAM);
            when(adminRepository.findLiveByIdForUpdate(2L)).thenReturn(Optional.of(target));
            doThrow(new CustomException(ErrorCode.ACCESS_DENIED))
                    .when(scopeGuard).checkPasswordWrite(currentAdmin, PERMISSIONS, target);

            assertThatThrownBy(() -> adminService.resetPassword(2L, pwRequest(null, "NewBoaz1234!"), currentAdmin, PERMISSIONS))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            assertThat(target.getPassword()).isEqualTo("OLD_HASH");
            verifyNoInteractions(passwordEncoder, refreshTokenRepository);
        }
    }

    // ──────────────────────────────────────────────
    // ADMIN-08: getTeams (운영진 팀 목록 조회)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("ADMIN-08 getTeams")
    class GetTeams {

        @Test
        @DisplayName("TC-001 그룹리더를 뺀 운영진 팀을 enum 선언 순서로 반환하고 DB를 읽지 않는다")
        void teams() {
            assertThat(adminService.getTeams()).containsExactly(
                    "대표진", "차기대표진", "디자인팀", "자료연구팀", "운영지원팀", "기획팀", "대외협력팀", "서비스운영팀");
            verifyNoInteractions(adminRepository, memberRepository);
        }
    }
}
