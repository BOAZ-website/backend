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
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import lombok.RequiredArgsConstructor;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * <b>인가 판정이 이 클래스에 없다.</b> permission 보유 여부는 2층({@code AdminController}의
 * {@code @PreAuthorize})이, 대상 계정에 따라 갈리는 판정은 3층({@link ScopeGuard})이 본다.
 * 여기 남은 것은 락아웃 방지처럼 <b>대상을 저장 직전에 다시 세어야만</b> 판정되는 것과 본인 계정 변경 금지뿐이다.
 *
 * <p>잠금은 member → admin 순서다(출결관리 설계요약 v0.8 5장의 전역 잠금 순서). admin을 먼저 잠그면 member를 먼저
 * 잠그는 회원 수정·탈퇴 처리와 교착 상태가 날 수 있다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminService {

    /** 운영진 목록 순서. team_name → 팀장 먼저 → track → name. 동률이면 id로 순서를 고정한다. 모두 enum 선언 순서다. */
    private static final Comparator<Admin> ACCOUNT_LIST_ORDER = Comparator
            .comparing(Admin::getTeamName)
            .thenComparing(Admin::isLeader, Comparator.reverseOrder())
            .thenComparing(Admin::getTrack)
            .thenComparing(Admin::getName)
            .thenComparing(Admin::getId);

    private static final String LIVE_USERNAME_CONSTRAINT = "uk_admin_live_username";
    private static final String LIVE_MEMBER_CONSTRAINT = "uk_admin_live_member";

    private final AdminRepository adminRepository;
    private final MemberRepository memberRepository;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenRepository refreshTokenRepository;
    private final AdminPermissionOverrideRepository overrideRepository;
    private final ScopeGuard scopeGuard;

    /**
     * 주체를 안 받는다 — 대상 판정이 없는 행이라 2층({@code ADMIN_ACCOUNT_READ})에서 끝난다.
     * HOST 계정은 그룹 리더 목록(ADMIN-09)을 공개하는 배포 단계까지 이 목록에 남는다.
     */
    public List<AdminAccountResponse> getAccounts() {
        List<Admin> admins = adminRepository.findAllByDeletedAtIsNullOrderByCreatedAtAsc();
        Map<Long, Member> members = membersById(admins);
        return admins.stream()
                .sorted(ACCOUNT_LIST_ORDER)
                .map(a -> AdminAccountResponse.of(a, members.get(a.getMemberId())))
                .toList();
    }

    /**
     * 회원에게 운영진 계정을 만든다. 그 회원에게 HOST 계정이 있으면 새로 만들지 않고 그 계정을 운영진 계정으로 바꾼다.
     * 회원 상태 검사와 생성·전환을 한 트랜잭션에서 하고, 회원을 {@code FOR SHARE}로 잠가 그사이 상태 변경을 막는다.
     *
     * <p><b>READ COMMITTED로 실행한다.</b> 계정이 없는 회원이면 {@code findLiveByMemberIdForUpdate}가 잠글 행이 없다.
     * 기본 격리 수준(REPEATABLE READ)에서는 이때 빈 범위에 갭 잠금이 걸리고, 같은 범위를 잠근 두 요청이 서로의
     * INSERT를 막아 교착 상태로 끝난다(서로 다른 회원의 정상 요청끼리도). READ COMMITTED에는 갭 잠금이 없어서
     * 겹친 요청은 UNIQUE({@code uk_admin_live_member}, {@code uk_admin_live_username})에서 기다렸다가 위반으로
     * 끝나고, 아래에서 409로 바꾼다. 회원 행과 기존 HOST 계정 행의 잠금은 READ COMMITTED에서도 커밋까지 유지된다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdminIdResponse createAccount(AdminCreateRequest request, Admin currentAdmin) {
        requireOperatorTeam(request.getTeamName());

        Member member = memberRepository.findLiveByIdForShare(request.getMemberId())
                .orElseThrow(() -> new CustomException(ErrorCode.MEMBER_NOT_FOUND));
        requireActive(member);

        Admin existing = adminRepository.findLiveByMemberIdForUpdate(member.getId()).orElse(null);
        if (existing != null) {
            return convertHostToOperator(existing, request);
        }

        if (request.getUsername() == null || request.getPassword() == null) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (adminRepository.existsByUsernameAndDeletedAtIsNull(request.getUsername())) {
            throw new CustomException(ErrorCode.DUPLICATE_USERNAME);
        }

        // 이름에는 suffix를 붙이지 않는다. 표시 이름은 응답에서 회원의 suffix로 만든다.
        Admin admin = Admin.builder()
                .username(request.getUsername())
                .password(passwordEncoder.encode(request.getPassword()))
                .role(Admin.Role.ofOperatorTeam(request.getTeamName()))
                .name(member.getName())
                .track(member.getTrack())
                .term(member.getTerm())
                .teamName(request.getTeamName())
                .createdBy(currentAdmin.getId())
                .memberId(member.getId())
                .isLeader(request.getIsLeader())
                .build();

        try {
            adminRepository.saveAndFlush(admin);
        } catch (DataIntegrityViolationException e) {
            // 위 검사를 동시에 통과한 요청이 먼저 저장한 경우다. 어느 UNIQUE인지로 에러를 가른다.
            throw new CustomException(duplicateErrorOf(e));
        }
        return new AdminIdResponse(admin.getId());
    }

    /**
     * admin_id·username·password·member_id·created_by는 그대로 두고 팀·역할·팀장 여부만 바꾼다.
     * HOST 때 쓰던 override와 refresh token을 지워 새 팀의 기본 권한으로 다시 로그인하게 한다.
     */
    private AdminIdResponse convertHostToOperator(Admin existing, AdminCreateRequest request) {
        if (existing.isOperator()) {
            throw new CustomException(ErrorCode.DUPLICATE_MEMBER_ACCOUNT);
        }
        if (request.getUsername() != null || request.getPassword() != null) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        existing.assignOperatorTeam(request.getTeamName(), request.getIsLeader());
        clearPermissionState(existing.getId());
        return new AdminIdResponse(existing.getId());
    }

    private static ErrorCode duplicateErrorOf(DataIntegrityViolationException e) {
        String message = String.valueOf(e.getMostSpecificCause().getMessage());
        if (message.contains(LIVE_MEMBER_CONSTRAINT)) {
            return ErrorCode.DUPLICATE_MEMBER_ACCOUNT;
        }
        if (message.contains(LIVE_USERNAME_CONSTRAINT)) {
            return ErrorCode.DUPLICATE_USERNAME;
        }
        throw e;
    }

    /** 액세스 토큰으로 정한 본인. 권한은 인증할 때 계산한 값을 그대로 쓰고, 표시 이름을 만들려고 회원만 읽는다. */
    public AdminMeResponse getMe(Admin currentAdmin, Set<Permission> currentPermissions) {
        return AdminMeResponse.of(currentAdmin, memberOf(currentAdmin), currentPermissions);
    }

    public AdminAccountResponse getAccount(Long id, Admin currentAdmin, Set<Permission> currentPermissions) {
        Admin admin = adminRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new CustomException(ErrorCode.ADMIN_NOT_FOUND));
        // 요청자가 보낸 값이 아니라 서버가 읽은 대상 role로 판정한다.
        scopeGuard.checkAccountRead(currentAdmin, currentPermissions, admin);

        return AdminAccountResponse.of(admin, memberOf(admin));
    }

    /**
     * 운영진 계정의 팀과 팀장 여부를 바꾼다. 역할은 팀으로 정한다.
     *
     * <p>잠금 순서: 대상 admin을 잠그지 않고 member_id만 읽는다 → member {@code FOR SHARE} → 대상 admin
     * {@code FOR UPDATE}. MASTER 변경을 거부하므로 활성 MASTER 수가 바뀌지 않아 활성 admin 전체를 잠그지 않는다.
     *
     * <p><b>READ COMMITTED로 실행한다.</b> 첫 읽기가 잠금 없는 조회라서, 기본 격리 수준(REPEATABLE READ)에서는
     * 이때 스냅숏이 고정된다. 그러면 대상 admin을 잠근 뒤 override·refresh token을 지울 때도 그사이 커밋된 커스텀 권한
     * 저장(ADMIN-12)의 새 행을 보지 못해 이전 팀 기준의 커스텀이 남는다. READ COMMITTED에서는 잠근 뒤의 읽기가 최신
     * 커밋을 본다. 회원 {@code FOR SHARE}와 대상 {@code FOR UPDATE} 잠금은 커밋까지 유지된다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdminIdResponse updateAccount(Long id, AdminUpdateRequest request, Admin currentAdmin) {
        validateUpdateRequest(request);

        // 본인 계정 판정은 DB 조회 전에 한다. 주체 자신의 현재 값과 비교한다.
        if (currentAdmin.getId().equals(id) && changesTeamOrLeader(currentAdmin, request)) {
            throw new CustomException(ErrorCode.CANNOT_MODIFY_OWN_ROLE);
        }

        AdminRepository.LiveAdminRef ref = adminRepository.findLiveRefById(id)
                .orElseThrow(() -> new CustomException(ErrorCode.ADMIN_NOT_FOUND));
        scopeGuard.checkOperatorTeamWrite(ref.getRole());

        if (ref.getMemberId() == null) {
            // 회원 연결 백필 전 계정이다.
            throw new CustomException(ErrorCode.MEMBER_NOT_FOUND);
        }
        Member member = memberRepository.findLiveByIdForShare(ref.getMemberId())
                .orElseThrow(() -> new CustomException(ErrorCode.MEMBER_NOT_FOUND));
        requireActive(member);

        // 잠근 뒤 다시 읽어 그사이 삭제되거나 역할이 바뀌었는지 본다.
        Admin admin = adminRepository.findLiveByIdForUpdate(id)
                .orElseThrow(() -> new CustomException(ErrorCode.ADMIN_NOT_FOUND));
        scopeGuard.checkOperatorTeamWrite(admin.getRole());

        Admin.TeamName newTeam = request.getTeamName().orElse(admin.getTeamName());
        boolean teamChanged = newTeam != admin.getTeamName();
        // 이전 팀의 팀장 여부가 새 팀에 그대로 남지 않게 한다.
        if (teamChanged && !request.getIsLeader().isPresent()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        boolean newLeader = request.getIsLeader().orElse(admin.isLeader());

        if (teamChanged) {
            // override는 기본 권한 대비 차이라서 팀(기본 권한의 키)이 바뀌면 의미가 달라진다.
            // 팀장 여부는 권한 계산에 쓰지 않으므로 팀장 여부만 바꿀 때는 지우지 않는다.
            clearPermissionState(id);
        }
        admin.assignOperatorTeam(newTeam, newLeader);

        return new AdminIdResponse(admin.getId());
    }

    /** 생략과 명시적 null을 구분한다. 두 필드 모두 필수 항목이라 null로 지울 수 없다. */
    private static void validateUpdateRequest(AdminUpdateRequest request) {
        JsonNullable<Admin.TeamName> teamName = request.getTeamName();
        JsonNullable<Boolean> isLeader = request.getIsLeader();
        if (!teamName.isPresent() && !isLeader.isPresent()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if ((teamName.isPresent() && teamName.get() == null) || (isLeader.isPresent() && isLeader.get() == null)) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (teamName.isPresent()) {
            requireOperatorTeam(teamName.get());
        }
    }

    /** 같은 값을 다시 보낸 것은 변경이 아니다. */
    private static boolean changesTeamOrLeader(Admin admin, AdminUpdateRequest request) {
        return request.getTeamName().orElse(admin.getTeamName()) != admin.getTeamName()
                || request.getIsLeader().orElse(admin.isLeader()) != admin.isLeader();
    }

    /**
     * 주체를 안 받는다 — 2층이 {@code ADMIN_ACCOUNT_CREATE_DELETE} 를 보고, 락아웃 검사는 대상만 본다.
     * MASTER가 아닌 계정은 본인 계정도 삭제할 수 있다.
     */
    @Transactional
    public void deleteAccount(Long id) {
        // 활성 MASTER 수는 집합에 걸린 조건이라 활성 계정 전체를 잠근다. 대상도 이 목록에서 꺼낸다.
        List<Admin> live = adminRepository.findAllLiveForUpdate();
        Admin admin = live.stream()
                .filter(a -> a.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new CustomException(ErrorCode.ADMIN_NOT_FOUND));

        guardMasterRemains(live, admin);

        // member_id와 그룹 리더 관계는 남긴다. 회원·users는 지우지 않는다.
        admin.softDelete();
        clearPermissionState(id);
    }

    @Transactional
    public void resetPassword(Long id, AdminPasswordResetRequest request, Admin currentAdmin,
                              Set<Permission> currentPermissions) {
        Admin admin = adminRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new CustomException(ErrorCode.ADMIN_NOT_FOUND));
        // HOST_ACCOUNT_WRITE는 대상 role이 HOST일 때만 통하므로 대상을 읽은 뒤 판정한다.
        scopeGuard.checkPasswordWrite(currentAdmin, currentPermissions, admin);

        // 본인 비밀번호 변경에는 권한과 관계없이 현재 비밀번호를 요구한다. 액세스 토큰만 탈취해서는 바꿀 수 없게 한다.
        // 타인 초기화는 면제 — 남의 현재 비밀번호를 알 수 없어서다.
        if (currentAdmin.getId().equals(id)) {
            if (request.getCurrentPassword() == null || request.getCurrentPassword().isBlank()) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
            if (!passwordEncoder.matches(request.getCurrentPassword(), admin.getPassword())) {
                throw new CustomException(ErrorCode.INVALID_CURRENT_PASSWORD);
            }
        }

        admin.resetPassword(passwordEncoder.encode(request.getNewPassword()));
        refreshTokenRepository.deleteByAccountTypeAndAccountId(AccountType.ADMIN, id);
    }

    /** 그룹리더를 뺀 운영진 팀. 원본은 서버 enum이라 DB를 읽지 않는다. */
    public List<String> getTeams() {
        return Arrays.stream(Admin.TeamName.values())
                .filter(t -> t != Admin.TeamName.그룹리더)
                .map(Enum::name)
                .toList();
    }

    /**
     * 락아웃 방지 — 삭제 후에도 활성 MASTER가 최소 1명 남아야 한다. 다른 계정에 계정 생성·삭제 권한을 커스텀으로
     * 줬더라도 마지막 MASTER는 지울 수 없다. MASTER는 커스텀으로 계정 관리 기본 권한을 잃지 않으므로 role 수로 센다.
     *
     * @param live 활성 계정 전원. 대상 포함, {@link AdminRepository#findAllLiveForUpdate()}로 잠긴 상태여야 한다
     */
    private static void guardMasterRemains(List<Admin> live, Admin target) {
        if (target.getRole() != Admin.Role.MASTER) {
            return;
        }
        boolean anotherMaster = live.stream()
                .anyMatch(a -> a.getRole() == Admin.Role.MASTER && !a.getId().equals(target.getId()));
        if (!anotherMaster) {
            throw new CustomException(ErrorCode.LAST_MASTER);
        }
    }

    /** 계정별 권한 조정과 refresh token을 지운다. 다음 로그인부터 바뀐 기본 권한으로 인가한다. */
    private void clearPermissionState(Long adminId) {
        overrideRepository.deleteByAdminId(adminId);
        refreshTokenRepository.deleteByAccountTypeAndAccountId(AccountType.ADMIN, adminId);
    }

    private static void requireOperatorTeam(Admin.TeamName teamName) {
        if (teamName == Admin.TeamName.그룹리더) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    private static void requireActive(Member member) {
        if (member.getStatus() != Member.Status.ACTIVE) {
            throw new CustomException(ErrorCode.MEMBER_NOT_ACTIVE);
        }
    }

    /** 회원 연결 백필 전 계정이면 null이다. */
    private Member memberOf(Admin admin) {
        if (admin.getMemberId() == null) {
            return null;
        }
        return memberRepository.findById(admin.getMemberId()).orElse(null);
    }

    private Map<Long, Member> membersById(Collection<Admin> admins) {
        List<Long> memberIds = admins.stream()
                .map(Admin::getMemberId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        // HashMap이라 회원 연결 백필 전 계정의 get(null)도 null을 돌려준다. 빈 목록이면 쿼리를 보내지 않는다.
        return memberRepository.findAllById(memberIds).stream()
                .collect(Collectors.toMap(Member::getId, Function.identity()));
    }
}
