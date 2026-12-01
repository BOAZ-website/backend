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
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.DefaultPermissions;
import com.boaz.backend.global.security.authz.EffectivePermissions;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 기본 권한 매트릭스 조회(ADMIN-10), 계정별 권한 조회(ADMIN-11)와 커스텀 권한 저장(ADMIN-12).
 *
 * <p>기본 권한의 원본은 서버 코드({@link DefaultPermissions})다. 매트릭스를 바꾸는 API는 두지 않는다.
 * 계정별 커스텀은 SUPER·TEAM 계정에만 적용한다({@link Admin#isPermissionCustomizable()}).
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminPermissionService {

    private final AdminRepository adminRepository;
    private final MemberRepository memberRepository;
    private final AdminPermissionOverrideRepository overrideRepository;
    private final EffectivePermissions effectivePermissions;
    private final ScopeGuard scopeGuard;

    /** 유효한 역할·팀 조합만 role → team_name 선언 순서로 담는다. 없는 조합을 만들지 않는다. */
    public AdminPermissionDefaultsResponse getDefaults() {
        List<AdminPermissionDefaultsResponse.Combination> combinations = new ArrayList<>();
        for (Admin.Role role : Admin.Role.values()) {
            for (Admin.TeamName team : Admin.TeamName.values()) {
                if (DefaultPermissions.isValidCombination(role, team)) {
                    combinations.add(new AdminPermissionDefaultsResponse.Combination(
                            role, team, DefaultPermissions.of(role, team)));
                }
            }
        }
        List<AdminPermissionDefaultsResponse.CatalogItem> catalog = Arrays.stream(Permission.values())
                .map(AdminPermissionDefaultsResponse.CatalogItem::new)
                .toList();
        return new AdminPermissionDefaultsResponse(combinations, catalog);
    }

    /** 본인이라는 이유로 허용하지 않는다. 본인 권한은 ADMIN-07에서 본다. */
    public AdminPermissionResponse getPermissions(Long id) {
        Admin admin = adminRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new CustomException(ErrorCode.ADMIN_NOT_FOUND));
        return permissionsOf(admin);
    }

    /**
     * 대상 계정의 커스텀 설정 전체를 요청의 목록으로 바꾼다. 기본 권한(과 이후 그룹 리더 권한)은 그대로다.
     *
     * <p>대상 admin을 {@code FOR UPDATE}로 잠근 뒤 검증하고 교체한다. 팀 변경·계정 삭제·다른 권한 저장도 같은 행을
     * 잠그므로 순서대로 처리된다. member는 잠그지 않는다. 권한은 요청마다 DB에서 계산하므로 refresh token은 지우지 않는다.
     */
    @Transactional
    public AdminPermissionResponse updatePermissions(Long id, AdminPermissionUpdateRequest request, Admin currentAdmin) {
        List<AdminPermissionUpdateRequest.Item> items = request.getOverrides();
        validateItems(items);

        Admin admin = adminRepository.findLiveByIdForUpdate(id)
                .orElseThrow(() -> new CustomException(ErrorCode.ADMIN_NOT_FOUND));
        scopeGuard.checkPermissionWrite(currentAdmin, admin);

        // 기본 권한과 같은 설정은 저장해도 결과가 바뀌지 않는다. 프론트엔드는 기본 권한과 다른 항목만 보낸다.
        Set<Permission> base = DefaultPermissions.of(admin.getRole(), admin.getTeamName());
        for (AdminPermissionUpdateRequest.Item item : items) {
            boolean inBase = base.contains(item.getPermission());
            boolean grant = item.getEffect() == AdminPermissionOverride.Effect.GRANT;
            if (grant == inBase) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }

        overrideRepository.deleteByAdminId(id);
        // 삭제를 먼저 내보낸다. Hibernate는 flush 때 INSERT를 DELETE보다 먼저 실행해서, 같은 permission을 다시 넣으면
        // uk_admin_permission에 걸린다.
        overrideRepository.flush();
        overrideRepository.saveAll(items.stream()
                .map(item -> AdminPermissionOverride.builder()
                        .adminId(id)
                        .permission(item.getPermission())
                        .effect(item.getEffect())
                        .grantedBy(currentAdmin.getId())
                        .build())
                .toList());

        return permissionsOf(admin);
    }

    /** 중복 permission과 담당 그룹에서 파생되는 권한을 거부한다. null 항목과 필드 누락은 요청 검증에서 막는다. */
    private static void validateItems(List<AdminPermissionUpdateRequest.Item> items) {
        Set<Permission> seen = EnumSet.noneOf(Permission.class);
        for (AdminPermissionUpdateRequest.Item item : items) {
            if (!item.getPermission().isCustomizable() || !seen.add(item.getPermission())) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }
    }

    private AdminPermissionResponse permissionsOf(Admin admin) {
        // MASTER·HOST는 남아 있는 override가 있어도 계산에 쓰지 않으므로 응답에도 넣지 않는다.
        List<AdminPermissionOverride> overrides = admin.isPermissionCustomizable()
                ? overrideRepository.findByAdminId(admin.getId())
                : List.of();
        // 서버 인가와 같은 계산을 쓴다.
        Set<Permission> effective = effectivePermissions.of(admin);
        return AdminPermissionResponse.of(admin, memberOf(admin),
                DefaultPermissions.of(admin.getRole(), admin.getTeamName()), overrides, effective);
    }

    /** 회원 연결 백필 전 계정이면 null이다. */
    private Member memberOf(Admin admin) {
        if (admin.getMemberId() == null) {
            return null;
        }
        return memberRepository.findById(admin.getMemberId()).orElse(null);
    }
}
