package com.boaz.backend.domain.member.dto.response;

import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

@Getter
public class MemberOptionResponse {

    @Schema(description = "회원 ID. 계정 생성 요청의 member_id로 보냄", example = "100")
    private final Long memberId;

    @Schema(description = "원본 이름. 이름 검색에 사용", example = "김민수")
    private final String name;

    @Schema(description = "표시 이름", example = "김민수98")
    private final String displayName;

    @Schema(description = "입부 기수", example = "27")
    private final Integer term;

    @Schema(description = "부문", example = "ENGINEERING")
    private final Track track;

    @Schema(description = "활성 HOST 계정 ID. 없으면 null. 있으면 계정 생성 요청에 username과 password를 넣지 않음",
            example = "42", nullable = true)
    private final Long adminId;

    private MemberOptionResponse(Member member, Long hostAdminId) {
        this.memberId = member.getId();
        this.name = member.getName();
        this.displayName = member.getDisplayName();
        this.term = member.getTerm();
        this.track = member.getTrack();
        this.adminId = hostAdminId;
    }

    public static MemberOptionResponse of(Member member, Long hostAdminId) {
        return new MemberOptionResponse(member, hostAdminId);
    }
}
