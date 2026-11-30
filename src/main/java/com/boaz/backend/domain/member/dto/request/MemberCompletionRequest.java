package com.boaz.backend.domain.member.dto.request;

import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

@Getter
public class MemberCompletionRequest extends BaseRequest {

    @NotNull(message = "term은 필수입니다.")
    @Min(value = 1, message = "term은 1 이상이어야 합니다.")
    @JsonDeserialize(using = MemberRequestValueDeserializer.class)
    @Schema(description = "수료 처리할 입부 기수", example = "27")
    private Integer term;
}
