package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 제출 승인(ATT-46). */
@Getter
public class SubmissionApproveRequest extends BaseRequest {

    @NotNull(message = "version은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "제출 상세(ATT-44)에서 받은 제출 version", example = "0")
    private Long version;

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "직접 입력 기록을 덮어쓸지. 기본 false. 409 SESSION_HAS_DIRECT_RECORDS를 받은 뒤에만 true로 다시 보냄",
            nullable = true, example = "false")
    private Boolean overwrite;

    @Schema(description = "운영지원팀 사유. 승인으로 기존 공식 기록의 상태가 바뀌거나 스터디 지각 제출(is_late=true)이면 필수"
            + "(공백·특수기호·이모지를 뺀 5자 이상, 200자 이하). 둘 다 아니면 와도 저장하지 않음", nullable = true, example = "스터디 진행 사진으로 출석 확인")
    private String reason;

    public boolean isOverwrite() {
        return Boolean.TRUE.equals(overwrite);
    }
}
