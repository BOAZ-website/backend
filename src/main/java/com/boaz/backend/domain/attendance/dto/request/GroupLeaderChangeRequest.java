package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 그룹장 교체(ATT-31). 그룹장만 해임하는 요청은 없어 새 그룹장 등록이 필수다. */
@Getter
public class GroupLeaderChangeRequest extends BaseRequest {

    @NotNull(message = "enrollment_id는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "새 그룹장 등록 id. 이 그룹 구성원이어야 함", example = "201")
    private Long enrollmentId;

    @NotNull(message = "version은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "조회 때 받은 version", example = "2")
    private Long version;
}
