package com.boaz.backend.domain.attendance.dto.request;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 반기 확정(ATT-03). 미리보기(ATT-82) 입력에 점수 규칙 버전을 더한다. */
@Getter
public class SeasonCreateRequest extends SeasonSettingRequest {

    @NotNull(message = "score_rule_set_id는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "점수 규칙 버전 id. 필수 점수 키를 모두 가진 버전", example = "801")
    private Long scoreRuleSetId;
}
