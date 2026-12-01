package com.boaz.backend.domain.admin.dto.response;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.security.authz.Permission;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.util.Collection;
import java.util.List;

@Getter
@Builder
public class AdminMeResponse {

    @Schema(description = "계정 ID", example = "42")
    private Long adminId;

    @Schema(description = "원본 이름", example = "김민수")
    private String name;

    @Schema(description = "동명이인 suffix를 구분자 없이 붙인 표시 이름. 회원 연결 백필 전 계정은 name과 같음",
            example = "김민수98")
    private String displayName;

    @Schema(description = "소속. HOST는 그룹리더", example = "운영지원팀",
            allowableValues = {"대표진", "차기대표진", "디자인팀", "자료연구팀", "운영지원팀", "기획팀", "대외협력팀", "서비스운영팀", "그룹리더"})
    private String teamName;

    @Schema(description = "서버 인가에 쓰는 최종 권한. Permission 선언 순서. 없으면 빈 배열",
            example = "[\"HOST_ACCOUNT_READ\", \"MEMBER_ACTIVE_READ\"]")
    private List<String> effectivePermissions;

    /**
     * @param member      계정 소유 회원. 회원 연결 백필 전 계정이면 null
     * @param permissions 인증할 때 계산한 최종 권한
     */
    public static AdminMeResponse of(Admin admin, Member member, Collection<Permission> permissions) {
        return AdminMeResponse.builder()
                .adminId(admin.getId())
                .name(admin.getName())
                .displayName(AdminAccountResponse.displayName(admin, member))
                .teamName(admin.getTeamName().name())
                .effectivePermissions(PermissionNames.inDeclarationOrder(permissions))
                .build();
    }
}
