package com.boaz.backend.domain.admin.dto.response;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminPermissionOverride;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.security.authz.Permission;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/** 계정별 권한 조회(ADMIN-11)와 커스텀 권한 저장(ADMIN-12)의 응답. */
@Getter
@Builder
public class AdminPermissionResponse {

    @Schema(description = "대상 계정 ID", example = "42")
    private Long adminId;

    @Schema(description = "원본 이름", example = "김민수")
    private String name;

    @Schema(description = "동명이인 suffix를 구분자 없이 붙인 표시 이름. 회원 연결 백필 전 계정은 name과 같음",
            example = "김민수98")
    private String displayName;

    @Schema(description = "역할. SUPER·TEAM만 커스텀 편집 가능", example = "TEAM",
            allowableValues = {"MASTER", "SUPER", "TEAM", "HOST"})
    private String role;

    @Schema(description = "대상 계정 팀. HOST는 그룹리더", example = "운영지원팀")
    private String teamName;

    // Boolean으로 둬야 Lombok getter가 getIsLeader()가 되어 JSON 이름이 is_leader로 나간다.
    @Schema(description = "운영진 팀장 여부. HOST는 false", example = "true")
    private Boolean isLeader;

    @Schema(description = "역할·팀의 기본 권한. Permission 선언 순서")
    private List<String> basePermissions;

    @Schema(description = "계정별 변경 목록. permission의 선언 순서. MASTER·HOST이거나 설정이 없으면 빈 배열")
    private List<OverrideItem> overrides;

    @Schema(description = "기본 권한과 허용된 override를 반영한 최종 권한. Permission 선언 순서. 없으면 빈 배열")
    private List<String> effectivePermissions;

    @Getter
    public static class OverrideItem {

        @Schema(description = "권한 이름", example = "CONTENT_WRITE")
        private final String permission;

        @Schema(description = "GRANT 또는 REVOKE", example = "GRANT")
        private final String effect;

        OverrideItem(AdminPermissionOverride override) {
            this.permission = override.getPermission().name();
            this.effect = override.getEffect().name();
        }
    }

    /**
     * @param member     계정 소유 회원. 회원 연결 백필 전 계정이면 null
     * @param base       역할·팀의 기본 권한
     * @param overrides  계산에 적용한 override. MASTER·HOST는 빈 목록을 넘긴다
     * @param effective  서버 인가와 같은 계산의 최종 권한
     */
    public static AdminPermissionResponse of(Admin admin, Member member, Collection<Permission> base,
                                             Collection<AdminPermissionOverride> overrides,
                                             Collection<Permission> effective) {
        return AdminPermissionResponse.builder()
                .adminId(admin.getId())
                .name(admin.getName())
                .displayName(AdminAccountResponse.displayName(admin, member))
                .role(admin.getRole().name())
                .teamName(admin.getTeamName().name())
                .isLeader(admin.isLeader())
                .basePermissions(PermissionNames.inDeclarationOrder(base))
                .overrides(overrides.stream()
                        .sorted(Comparator.comparing(AdminPermissionOverride::getPermission))
                        .map(OverrideItem::new)
                        .toList())
                .effectivePermissions(PermissionNames.inDeclarationOrder(effective))
                .build();
    }
}
