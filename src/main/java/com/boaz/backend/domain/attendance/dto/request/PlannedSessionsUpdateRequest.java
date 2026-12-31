package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 계획 회차 변경(ATT-32). 기간별 하한과 상한은 서비스에서 본다. */
@Getter
public class PlannedSessionsUpdateRequest extends BaseRequest {

    @NotNull(message = "planned_sessions는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "새 계획 회차 수. 기간 하한과 이미 쓴 가장 큰 회차 번호 이상, 100 이하", example = "8")
    private Integer plannedSessions;

    @NotNull(message = "version은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "조회 때 받은 version", example = "0")
    private Long version;
}
