package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 주차 휴강 설정·해제(ATT-09). 목표 상태를 받는다. */
@Getter
public class WeekVoidRequest extends BaseRequest {

    @NotNull(message = "is_void는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "목표 상태. true 휴강, false 해제", example = "true")
    private Boolean isVoid;
}
