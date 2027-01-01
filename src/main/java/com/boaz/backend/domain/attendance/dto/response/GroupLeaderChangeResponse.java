package com.boaz.backend.domain.attendance.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/** 그룹장 교체(ATT-31) 결과. 같은 등록을 다시 지정하면 {@code changed=false}이고 version은 그대로다. */
public record GroupLeaderChangeResponse(
        @Schema(description = "그룹 id", example = "21") Long groupId,
        @Schema(description = "새 그룹장. 계정 정보는 넣지 않는다") GroupResponse.Leader leader,
        @Schema(description = "해임한 이전 그룹장. changed=false면 null", nullable = true)
        GroupResponse.Leader previousLeader,
        @Schema(description = "이전 그룹장의 HOST 전용 계정을 정리했는지. 맡은 그룹이 남지 않은 HOST 계정을 soft delete했으면 "
                + "true. 운영진 계정은 정리하지 않는다. changed=false면 false", example = "true")
        boolean previousLeaderAccountRemoved,
        @Schema(description = "실제로 그룹장이 바뀌었는지", example = "true") boolean changed,
        @Schema(description = "새 activity_group.version. changed=false면 그대로", example = "3") Long version
) {
}
