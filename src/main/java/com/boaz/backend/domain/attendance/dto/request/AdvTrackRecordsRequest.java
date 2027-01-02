package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.global.common.BaseRequest;
import com.boaz.backend.global.common.enums.Track;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

import java.util.List;

/**
 * ADV 부문 출결 입력(ATT-86). 바꾼 칸만 보낸다. 셀의 형식과 검증 방식은 BASE 입력(ATT-38)과 같아 {@link BaseRecordsRequest.Cell}을
 * 그대로 쓴다.
 */
@Getter
public class AdvTrackRecordsRequest extends BaseRequest {

    @NotNull(message = "week_id는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "공통 주차 id. 부문 입력 주차만", example = "101")
    private Long weekId;

    @NotNull(message = "track은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "부문. ALL은 400 INVALID_TRACK_SELECTION", example = "ENGINEERING")
    private Track track;

    @NotNull(message = "cells는 필수입니다.")
    @Valid
    @Schema(description = "바꾼 칸. 1개 이상, 같은 등록 중복 불가")
    private List<BaseRecordsRequest.@NotNull(message = "cells에 null 항목을 넣을 수 없습니다.") Cell> cells;
}
