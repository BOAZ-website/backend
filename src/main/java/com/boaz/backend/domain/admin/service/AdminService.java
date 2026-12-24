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
import org.springframework.transaction.annotation.Propagation;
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

    /** 운영진(MASTER·SUPER·TEAM) 계정만 돌려준다. HOST 계정은 그룹 리더 목록(ADMIN-09)에서 조회한다. */
    public List<AdminAccountResponse> getAccounts() {
        List<Admin> admins = adminRepository.findAllByDeletedAtIsNullOrderByCreatedAtAsc().stream()
                .filter(Admin::isOperator)
                .toList();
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

        Member member = lockAccountHolder(request.getMemberId(), AccountHolderRule.OPERATOR);

        Admin existing = adminRepository.findLiveByMemberIdForUpdate(member.getId()).orElse(null);
        if (existing != null) {
            return convertHostToOperator(existing, request);
        }

        if (request.getUsername() == null || request.getPassword() == null) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        Admin admin = insertAccount(member, new NewAccount(request.getUsername(), request.getPassword(),
                Admin.Role.ofOperatorTeam(request.getTeamName()), request.getTeamName(), request.getIsLeader(),
                currentAdmin.getId()));
        return new AdminIdResponse(admin.getId());
    }

    /**
     * 계정 발급 검증의 첫 단계. 회원을 {@code FOR SHARE}로 잠그고 상태를 본다. 운영진 계정 생성(ADMIN-02)과 HOST 계정
     * 발급(ATT-81)이 같이 쓰고 상태 조건({@link AccountHolderRule})만 다르게 넘긴다(HOST 설계 3.2 "발급 검증").
     * 잠금은 탈퇴 처리와 동시에 실행돼도 탈퇴한 회원에게 계정이 생기지 않게 하려는 것이다.
     *
     * @throws CustomException 회원이 없거나 삭제됐으면 404 {@code MEMBER_NOT_FOUND}, 상태가 맞지 않으면 409
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Member lockAccountHolder(Long memberId, AccountHolderRule rule) {
        Member member = memberRepository.findLiveByIdForShare(memberId)
                .orElseThrow(() -> new CustomException(ErrorCode.MEMBER_NOT_FOUND));
        rule.check(member);
        return member;
    }

    /**
     * 계정 발급 검증의 마지막 단계. username 중복을 본 뒤 계정을 넣는다. 이름·기수·부문은 회원에서 복사하고 이름에는
     * suffix를 붙이지 않는다(표시 이름은 응답에서 회원의 suffix로 만든다). 같은 회원의 활성 계정 검사는 두 경로가
     * 달라 호출하는 쪽이 먼저 한다. 그 검사와 이 INSERT 사이에 다른 요청이 같은 회원·username으로 먼저 저장하면
     * UNIQUE 위반을 같은 409로 돌려준다. 호출하는 트랜잭션은 READ COMMITTED여야 한다({@link #createAccount} 설명).
     *
     * @param holder {@link #lockAccountHolder}로 잠근 회원
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Admin insertAccount(Member holder, NewAccount account) {
        if (adminRepository.existsByUsernameAndDeletedAtIsNull(account.username())) {
            throw new CustomException(ErrorCode.DUPLICATE_USERNAME);
        }
        Admin admin = Admin.builder()
                .username(account.username())
                .password(passwordEncoder.encode(account.rawPassword()))
                .role(account.role())
                .name(holder.getName())
                .track(holder.getTrack())
                .term(holder.getTerm())
                .teamName(account.teamName())
                .createdBy(account.createdBy())
                .memberId(holder.getId())
                .isLeader(account.isLeader())
                .build();
        try {
            adminRepository.saveAndFlush(admin);
        } catch (DataIntegrityViolationException e) {
            // 위 검사를 동시에 통과한 요청이 먼저 저장한 경우다.
            throw new CustomException(duplicateErrorOf(e));
        }
        return admin;
    }

    /** {@link #insertAccount}에 넘기는 새 계정 값. 역할·팀은 호출하는 쪽이 정한다. */
    public record NewAccount(String username, String rawPassword, Admin.Role role, Admin.TeamName teamName,
                             boolean isLeader, Long createdBy) {
    }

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

    public AdminMeResponse getMe(Admin currentAdmin, Set<Permission> currentPermissions) {
        return AdminMeResponse.of(currentAdmin, memberOf(currentAdmin), currentPermissions);
    }

    public AdminAccountResponse getAccount(Long id, Admin currentAdmin, Set<Permission> currentPermissions) {
        Admin admin = adminRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new CustomException(ErrorCode.ADMIN_NOT_FOUND));
        scopeGuard.checkAccountRead(currentAdmin, currentPermissions, admin);

        return AdminAccountResponse.of(admin, memberOf(admin));
    }

    /**
     * MASTER 변경을 거부하므로 활성 MASTER 수가 바뀌지 않아 활성 admin 전체를 잠그지 않는다.
     *
     * <p><b>READ COMMITTED로 실행한다.</b> 첫 읽기가 잠금 없는 조회라서, 기본 격리 수준(REPEATABLE READ)에서는
     * 이때 스냅숏이 고정된다. 그러면 대상 admin을 잠근 뒤 override·refresh token을 지울 때도 그사이 커밋된 커스텀 권한
     * 저장(ADMIN-12)의 새 행을 보지 못해 이전 팀 기준의 커스텀이 남는다. READ COMMITTED에서는 잠근 뒤의 읽기가 최신
     * 커밋을 본다. 회원 {@code FOR SHARE}와 대상 {@code FOR UPDATE} 잠금은 커밋까지 유지된다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdminIdResponse updateAccount(Long id, AdminUpdateRequest request, Admin currentAdmin) {
        validateUpdateRequest(request);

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
        lockAccountHolder(ref.getMemberId(), AccountHolderRule.OPERATOR);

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

    /** MASTER가 아닌 계정은 본인 계정도 삭제할 수 있다. */
    @Transactional
    public void deleteAccount(Long id) {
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

    /**
     * 대상 계정을 {@code FOR UPDATE}로 잠근다. Admin은 저장할 때 모든 컬럼을 다시 쓰므로, 잠그지 않고 읽으면 그사이 커밋된
     * HOST → 운영진 전환(ADMIN-02)의 role·team_name이나 계정 삭제(ADMIN-05)의 deleted_at이 되돌아간다.
     */
    @Transactional
    public void resetPassword(Long id, AdminPasswordResetRequest request, Admin currentAdmin,
                              Set<Permission> currentPermissions) {
        Admin admin = adminRepository.findLiveByIdForUpdate(id)
                .orElseThrow(() -> new CustomException(ErrorCode.ADMIN_NOT_FOUND));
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

    /**
     * 계정별 권한 조정과 refresh token을 지운다. 권한은 요청마다 다시 계산하므로 바뀐 기본 권한은 바로 적용되고,
     * refresh token은 바뀐 계정이 다시 로그인하게 하려고 지운다.
     */
    private void clearPermissionState(Long adminId) {
        overrideRepository.deleteByAdminId(adminId);
        refreshTokenRepository.deleteByAccountTypeAndAccountId(AccountType.ADMIN, adminId);
    }

    private static void requireOperatorTeam(Admin.TeamName teamName) {
        if (teamName == Admin.TeamName.그룹리더) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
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
