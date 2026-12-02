package com.boaz.backend.domain.member.dto.response;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

@Getter
public class MemberDetailResponse extends MemberResponse {

    @Schema(description = "활성 운영진 계정의 팀. 계정이 없거나 HOST이면 null", example = "서비스운영팀", nullable = true)
    private final Admin.TeamName teamName;

    @Schema(description = "운영진 팀장 여부. 계정이 없거나 HOST이면 null", example = "false", nullable = true)
    private final Boolean isLeader;

    private MemberDetailResponse(Member member, Track parallelTrack, Admin liveAdmin) {
        super(member, parallelTrack);
        boolean operator = liveAdmin != null && liveAdmin.isOperator();
        this.teamName = operator ? liveAdmin.getTeamName() : null;
        this.isLeader = operator ? liveAdmin.isLeader() : null;
    }

    /** @param liveAdmin 회원의 삭제되지 않은 계정. 없으면 null */
    public static MemberDetailResponse of(Member member, Track parallelTrack, Admin liveAdmin) {
        return new MemberDetailResponse(member, parallelTrack, liveAdmin);
    }
}
