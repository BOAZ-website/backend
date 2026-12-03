package com.boaz.backend.domain.admin.dto.response;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.global.security.authz.Permission;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Collection;
import java.util.List;

/** 기본 권한 매트릭스(ADMIN-10). 계정별 override는 반영하지 않는다. */
@Getter
@RequiredArgsConstructor
public class AdminPermissionDefaultsResponse {

    @Schema(description = "유효한 역할·팀 조합별 기본 권한. role → team_name 선언 순서")
    private final List<Combination> combinations;

    @Schema(description = "전체 권한 목록. Permission 선언 순서")
    private final List<CatalogItem> catalog;

    @Getter
    public static class Combination {

        @Schema(description = "역할", example = "TEAM", allowableValues = {"MASTER", "SUPER", "TEAM", "HOST"})
        private final String role;

        @Schema(description = "팀 이름. HOST는 그룹리더", example = "운영지원팀")
        private final String teamName;

        @Schema(description = "이 조합의 기본 권한. Permission 선언 순서. 없으면 빈 배열")
        private final List<String> permissions;

        public Combination(Admin.Role role, Admin.TeamName teamName, Collection<Permission> permissions) {
            this.role = role.name();
            this.teamName = teamName.name();
            this.permissions = PermissionNames.inDeclarationOrder(permissions);
        }
    }

    @Getter
    public static class CatalogItem {

        @Schema(description = "권한 이름", example = "CONTENT_WRITE")
        private final String permission;

        @Schema(description = "화면 표시 이름", example = "콘텐츠(아카이빙, FAQ, 수료자 후기, 커리큘럼) 관리 (CUD)")
        private final String displayName;

        @Schema(description = "커스텀 권한 저장(ADMIN-12)으로 추가·회수할 수 있는지. _OWN_GROUP_ 권한은 false",
                example = "true")
        private final boolean customizable;

        public CatalogItem(Permission permission) {
            this.permission = permission.name();
            this.displayName = permission.getDisplayName();
            this.customizable = permission.isCustomizable();
        }
    }
}
