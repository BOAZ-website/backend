package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.member.entity.Member;
import io.swagger.v3.oas.annotations.media.Schema;

/** HOST 계정 발급(ATT-81) 결과. 비밀번호는 담지 않는다. FE는 {@code leader}로 "발급 필요" 표시를 지운다. */
public record HostAccountIssueResponse(
        @Schema(description = "만든 계정 id", example = "903") Long adminId,
        @Schema(description = "로그인 ID", example = "minsu_kim") String username,
        @Schema(description = "계정 역할. 항상 HOST", example = "HOST") Admin.Role role,
        @Schema(description = "팀명. 항상 그룹리더", example = "그룹리더") Admin.TeamName teamName,
        @Schema(description = "계정 소유 회원 id", example = "1") Long memberId,
        @Schema(description = "발급을 요청한 그룹 id", example = "21") Long groupId,
        @Schema(description = "발급 뒤 그룹장 정보") Leader leader
) {

    /** 그룹장의 계정 상태. 이 API의 응답은 늘 {@link #HAS_ACCOUNT}다. */
    public enum HostAccountStatus {
        @Schema(description = "활성 관리자 계정이 있음") HAS_ACCOUNT,
        @Schema(description = "활성 관리자 계정이 없어 발급이 필요함") ISSUE_REQUIRED
    }

    public record Leader(
            @Schema(description = "그룹장 등록 id", example = "201") Long enrollmentId,
            @Schema(description = "그룹장 회원 id", example = "1") Long memberId,
            @Schema(description = "이름", example = "김민수") String name,
            @Schema(description = "동명이인 표시값", nullable = true) String nameSuffix,
            @Schema(description = "그룹장 계정 상태. 항상 HAS_ACCOUNT", example = "HAS_ACCOUNT")
            HostAccountStatus hostAccountStatus,
            @Schema(description = "만든 계정 로그인 ID", example = "minsu_kim") String username
    ) {
    }

    public static HostAccountIssueResponse of(Admin admin, Long groupId, Long enrollmentId, Member member) {
        return new HostAccountIssueResponse(admin.getId(), admin.getUsername(), admin.getRole(), admin.getTeamName(),
                admin.getMemberId(), groupId,
                new Leader(enrollmentId, member.getId(), member.getName(), member.getNameSuffix(),
                        HostAccountStatus.HAS_ACCOUNT, admin.getUsername()));
    }
}
