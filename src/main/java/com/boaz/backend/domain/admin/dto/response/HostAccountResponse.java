package com.boaz.backend.domain.admin.dto.response;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.GroupLeaderAccountRepository.LeaderAccountRow;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.util.List;

/** 계정이 있는 그룹 리더 목록(ADMIN-09)의 한 사람. */
@Getter
@Builder
public class HostAccountResponse {

    @Schema(description = "리더의 member ID", example = "100")
    private Long memberId;

    @Schema(description = "연결된 활성 admin ID", example = "42")
    private Long adminId;

    @Schema(description = "원본 이름", example = "김민수")
    private String name;

    @Schema(description = "suffix를 구분자 없이 붙인 표시 이름", example = "김민수98")
    private String displayName;

    @Schema(description = "입부 기수", example = "27")
    private Integer term;

    @Schema(description = "부문", example = "ENGINEERING")
    private Track track;

    @Schema(description = "로그인 아이디", example = "minsu27")
    private String username;

    @Schema(description = "역할", example = "TEAM")
    private Admin.Role role;

    @Schema(description = "운영진 팀 이름. HOST이면 null", example = "서비스운영팀", nullable = true)
    private Admin.TeamName teamName;

    // Boolean으로 둬야 Lombok getter가 getIsLeader()가 되어 JSON 이름이 is_leader로 나간다.
    @Schema(description = "운영진 팀장 여부. HOST이면 false", example = "false")
    private Boolean isLeader;

    @Schema(description = "맡고 있는 ADV 팀. 그룹 이름 → 그룹 ID 순. 없으면 []")
    private List<GroupRef> advTeams;

    @Schema(description = "맡고 있는 스터디. 그룹 이름 → 그룹 ID 순. 없으면 []")
    private List<GroupRef> studyTeams;

    public record GroupRef(
            @Schema(description = "그룹 ID", example = "10") Long groupId,
            @Schema(description = "그룹 이름", example = "데이터 파이프라인") String name
    ) {
    }

    /**
     * @param rows 한 사람의 행들. 그룹 하나당 한 행이고 사람·계정 칸은 모두 같다. 그룹 순서를 그대로 배열 순서로 쓴다
     */
    public static HostAccountResponse of(List<LeaderAccountRow> rows) {
        LeaderAccountRow first = rows.get(0);
        boolean host = first.getRole() == Admin.Role.HOST;
        return HostAccountResponse.builder()
                .memberId(first.getMemberId())
                .adminId(first.getAdminId())
                .name(first.getName())
                .displayName(first.getDisplayName())
                .term(first.getTerm())
                .track(first.getTrack())
                .username(first.getUsername())
                .role(first.getRole())
                .teamName(host ? null : first.getTeamName())
                .isLeader(!host && Boolean.TRUE.equals(first.getIsLeader()))
                .advTeams(groupsOf(rows, ActivityGroup.GroupType.ADV_TEAM))
                .studyTeams(groupsOf(rows, ActivityGroup.GroupType.STUDY))
                .build();
    }

    private static List<GroupRef> groupsOf(List<LeaderAccountRow> rows, ActivityGroup.GroupType type) {
        return rows.stream()
                .filter(r -> r.getGroupType() == type)
                .map(r -> new GroupRef(r.getGroupId(), r.getGroupName()))
                .toList();
    }
}
