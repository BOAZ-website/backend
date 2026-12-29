package com.boaz.backend.domain.admin.dto.response;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.GroupLeaderAccountRepository.LeaderAccountRow;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

/** 그룹 리더 계정 현황(ADMIN-13)의 한 그룹. */
@Getter
@Builder
public class GroupLeaderAccountResponse {

    @Schema(description = "그룹 ID", example = "20")
    private Long groupId;

    @Schema(description = "그룹 이름(팀 이름)", example = "A조")
    private String groupName;

    @Schema(description = "그룹 종류", example = "STUDY")
    private ActivityGroup.GroupType groupType;

    @Schema(description = "스터디 유형. ADV 팀이면 null", example = "MENMEN", nullable = true)
    private ActivityGroup.StudyKind studyKind;

    @Schema(description = "리더의 member ID", example = "101")
    private Long memberId;

    @Schema(description = "리더 원본 이름", example = "이서연")
    private String name;

    @Schema(description = "suffix를 구분자 없이 붙인 표시 이름", example = "이서연")
    private String displayName;

    @Schema(description = "리더의 입부 기수", example = "26")
    private Integer term;

    @Schema(description = "리더의 부문", example = "ANALYSIS")
    private Track track;

    @Schema(description = "리더의 활성 관리자 계정 ID. 비밀번호 재설정(ADMIN-06) 경로에 쓴다. 계정이 없으면 null",
            example = "43", nullable = true)
    private Long adminId;

    @Schema(description = "로그인 아이디. 계정이 없으면 null이며 화면은 \"발급 필요\"를 표시한다",
            example = "seoyeon26", nullable = true)
    private String username;

    @Schema(description = "계정의 역할. HOST이면 그룹 리더 계정, MASTER·SUPER·TEAM이면 운영진 계정. 계정이 없으면 null",
            example = "TEAM", nullable = true)
    private Admin.Role role;

    public static GroupLeaderAccountResponse of(LeaderAccountRow row) {
        return GroupLeaderAccountResponse.builder()
                .groupId(row.getGroupId())
                .groupName(row.getGroupName())
                .groupType(row.getGroupType())
                .studyKind(row.getStudyKind())
                .memberId(row.getMemberId())
                .name(row.getName())
                .displayName(row.getDisplayName())
                .term(row.getTerm())
                .track(row.getTrack())
                .adminId(row.getAdminId())
                .username(row.getUsername())
                .role(row.getRole())
                .build();
    }
}
