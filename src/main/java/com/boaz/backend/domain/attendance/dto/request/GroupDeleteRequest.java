package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 그룹 삭제(ATT-28). */
@Getter
public class GroupDeleteRequest extends BaseRequest {

    @NotNull(message = "version은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "조회 때 받은 version", example = "3")
    private Long version;
}
