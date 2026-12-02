package com.boaz.backend.domain.member.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

public record MemberCompletionResponse(
        @Schema(description = "처리한 기수", example = "27") Integer term,
        @Schema(description = "COMPLETED로 바꾼 회원 수", example = "32") Integer completedCount
) {
}
