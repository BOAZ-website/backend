package com.boaz.backend.domain.admin.dto.response;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.member.entity.Member;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Builder
public class AdminAccountResponse {

    @Schema(description = "계정 ID", example = "2")
    private Long adminId;

    @Schema(description = "계정 소유 회원 ID. 회원 연결 백필 전 계정은 null", example = "100", nullable = true)
    private Long memberId;

    @Schema(description = "로그인 ID", example = "boaz_team1")
    private String username;

    @Schema(description = "역할", example = "TEAM", allowableValues = {"MASTER", "SUPER", "TEAM", "HOST"})
    private String role;

    @Schema(description = "원본 이름", example = "이보아즈")
    private String name;

    @Schema(description = "동명이인 suffix를 구분자 없이 붙인 표시 이름. 회원 연결 백필 전 계정은 name과 같음",
            example = "이보아즈")
    private String displayName;

    @Schema(description = "부문", example = "ANALYSIS",
            allowableValues = {"ANALYSIS", "VISUALIZATION", "ENGINEERING"})
    private String track;

    @Schema(description = "기수", example = "27")
    private Integer term;

    @Schema(description = "소속", example = "서비스운영팀",
            allowableValues = {"대표진", "차기대표진", "디자인팀", "자료연구팀", "운영지원팀", "기획팀", "대외협력팀", "서비스운영팀", "그룹리더"})
    private String teamName;

    // Boolean으로 둬야 Lombok getter가 getIsLeader()가 되어 JSON 이름이 is_leader로 나간다.
    @Schema(description = "운영진 팀장 여부. HOST는 false. ADV·스터디 리더와 별개", example = "false")
    private Boolean isLeader;

    @Schema(description = "이 계정을 만든 관리자 ID. 직접 DB에 넣은 계정은 null", example = "1", nullable = true)
    private Long createdBy;

    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss", timezone = "Asia/Seoul")
    @Schema(description = "생성 일시", example = "2025-01-02T00:00:00")
    private LocalDateTime createdAt;

    @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss", timezone = "Asia/Seoul")
    @Schema(description = "수정 일시", example = "2025-01-02T00:00:00")
    private LocalDateTime updatedAt;

    /**
     * @param member 계정 소유 회원. 회원 연결 백필 전 계정이면 null이고, 표시 이름은 계정의 이름을 쓴다
     */
    public static AdminAccountResponse of(Admin admin, Member member) {
        return AdminAccountResponse.builder()
                .adminId(admin.getId())
                .memberId(admin.getMemberId())
                .username(admin.getUsername())
                .role(admin.getRole().name())
                .name(admin.getName())
                .displayName(displayName(admin, member))
                .track(admin.getTrack().name())
                .term(admin.getTerm())
                .teamName(admin.getTeamName().name())
                .isLeader(admin.isLeader())
                .createdBy(admin.getCreatedBy())
                .createdAt(admin.getCreatedAt())
                .updatedAt(admin.getUpdatedAt())
                .build();
    }

    /** 회원의 이름과 suffix로 만든다. 회원 연결 백필 전 계정은 계정의 이름이다. */
    static String displayName(Admin admin, Member member) {
        return member == null ? admin.getName() : member.getDisplayName();
    }
}
