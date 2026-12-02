package com.boaz.backend.domain.member.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

public record MemberIdResponse(
        @Schema(description = "생성한 회원 ID", example = "130") Long memberId
) {
}
