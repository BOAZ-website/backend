package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 그룹 구성원 배정(ATT-29)·해제(ATT-30). 한 번에 한 명이다. */
@Getter
public class GroupMembershipRequest extends BaseRequest {

    @NotNull(message = "enrollment_id는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "배정·해제할 등록 id", example = "203")
    private Long enrollmentId;

    @NotNull(message = "version은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "조회 때 받은 version", example = "1")
    private Long version;
}
