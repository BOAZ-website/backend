package com.boaz.backend.domain.member.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/** 변경이 없으면 version은 요청한 값 그대로다. */
public record MemberVersionResponse(
        @Schema(description = "수정한 회원 ID", example = "100") Long memberId,
        @Schema(description = "저장 후 version", example = "4") Long version
) {
}
