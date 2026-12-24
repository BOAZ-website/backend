package com.boaz.backend.global.security.authz;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminPermissionOverride;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.admin.repository.AdminPermissionOverrideRepository;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 유효 권한 = 기본 권한 - REVOKE + GRANT + 리더십 파생
 * 권한은 JWT에 담지 않는다. 토큰에 담으면 권한을 회수해도 토큰이 만료될 때까지 적용되지 않는다.
 *
 * <p>리더십 파생: 계정 주인 회원({@code admin.member_id})이 현재 그룹장인 그룹마다 그 그룹 종류의 담당 그룹 입력 권한
 * ({@code ATTENDANCE_*_ENTRY_OWN_GROUP_READ·WRITE})을 더한다. 그룹은 삭제되지 않았고 반기가 ACTIVE인 것만 센다
 * ({@link AdminGroupLeaderRepository#findCurrentGroupsByAdminId}). 스터디 운영 기간이 끝나도 반기가 ACTIVE면 HOST가 제출할 수
 * 있어(ATT-70·71, 출결 담당 결정 2026-12-19) 운영 기간으로 거르지 않는다(#285 오너 결정 2026-12-24). 역할과 관계없이
 * 더하므로 운영진이 그룹장을 겸해도 포함된다(ADMIN-07·11). 이 권한은 "담당 그룹이 하나 이상 있다"만 뜻하고, 어느 그룹인지는
 * {@link ScopeGuard#checkGroupEntry}가 본다. 그룹장 지정·해임은 다음 요청부터 반영된다.
 */
@Component
@RequiredArgsConstructor
public class EffectivePermissions {

    private final AdminPermissionOverrideRepository overrideRepository;
    private final AdminGroupLeaderRepository leaderRepository;

    /**
     * 여러 계정의 유효 권한을 한 번에 계산한다. <b>리더십 파생은 넣지 않는다.</b> 호출하는 두 곳(계정 삭제의 락아웃 검사,
     * 서류 평가자 풀 계산)은 담당 그룹 권한을 보지 않아, 계정마다 그룹장 조회를 보내지 않는다(HOST 설계 4.1). 담당 그룹 권한이
     * 필요한 경로가 생기면 그때 일괄 조회를 더한다.
     *
     * @return 계정 id별 유효 권한. 오버라이드가 없는 계정도 기본 권한으로 들어간다
     */
    public Map<Long, Set<Permission>> of(Collection<Admin> admins) {
        Map<Long, Set<Permission>> result = new HashMap<>();
        for (Admin admin : admins) {
            Set<Permission> base = EnumSet.noneOf(Permission.class);
            base.addAll(DefaultPermissions.of(admin.getRole(), admin.getTeamName()));
            result.put(admin.getId(), base);
        }

        List<Long> ids = admins.stream()
                .filter(Admin::isPermissionCustomizable)
                .map(Admin::getId)
                .toList();
        if (ids.isEmpty()) {
            return result;
        }
        for (AdminPermissionOverride o : overrideRepository.findByAdminIdIn(ids)) {
            Set<Permission> permissions = result.get(o.getAdminId());
            if (permissions == null) {
                continue;
            }
            apply(permissions, o);
        }
        return result;
    }

    private static void apply(Set<Permission> permissions, AdminPermissionOverride o) {
        if (o.getEffect() == AdminPermissionOverride.Effect.REVOKE) {
            permissions.remove(o.getPermission());
        } else {
            permissions.add(o.getPermission());
        }
    }

    public Set<Permission> of(Admin admin) {
        // 기본 권한이 빈 집합일 수 있어서 EnumSet.copyOf 대신 noneOf로 만든다. copyOf는 빈 컬렉션이면 예외를 던진다.
        Set<Permission> result = EnumSet.noneOf(Permission.class);
        result.addAll(DefaultPermissions.of(admin.getRole(), admin.getTeamName()));
        if (admin.isPermissionCustomizable()) {
            for (AdminPermissionOverride o : overrideRepository.findByAdminId(admin.getId())) {
                apply(result, o);
            }
        }
        addLeadership(result, admin);
        return result;
    }

    /** 리더십 파생. 회원 연결 백필 전 계정은 그룹장일 수 없어 조회하지 않는다. */
    private void addLeadership(Set<Permission> permissions, Admin admin) {
        if (admin.getMemberId() == null) {
            return;
        }
        for (ActivityGroup group : leaderRepository.findCurrentGroupsByAdminId(admin.getId())) {
            switch (group.getGroupType()) {
                case ADV_TEAM -> permissions.addAll(EnumSet.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ,
                        Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE));
                case STUDY -> permissions.addAll(EnumSet.of(Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ,
                        Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE));
            }
        }
    }
}
