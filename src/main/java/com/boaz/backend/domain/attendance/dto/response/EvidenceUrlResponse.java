package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/** 증빙 URL 다시 받기(ATT-45). */
public record EvidenceUrlResponse(
        @Schema(description = "증빙 id", example = "901") Long evidenceId,
        @Schema(description = "제출 id", example = "701") Long submissionId,
        @Schema(description = "증빙 종류") SubmissionEvidence.EvidenceType evidenceType,
        @Schema(description = "MIME 형식", example = "image/png") String contentType,
        @Schema(description = "바이트", example = "2097152") Long fileSize,
        @Schema(description = "현재 파일인지(교체되지 않았는지)") boolean isCurrent,
        @Schema(description = "5분 동안 유효한 조회 URL. 브라우저에서 바로 열린다") String url,
        @Schema(description = "URL 만료 일시(+09:00)", example = "2026-08-02T09:15:00+09:00") OffsetDateTime urlExpiresAt
) {
}
