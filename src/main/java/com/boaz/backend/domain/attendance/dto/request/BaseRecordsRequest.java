package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.global.common.BaseRequest;
import com.boaz.backend.global.common.enums.Track;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import org.openapitools.jackson.nullable.JsonNullable;

import java.util.List;

/**
 * BASE 출결 입력(ATT-38). 바꾼 칸만 보낸다. 빈 {@code cells}와 같은 등록의 중복은 서비스가 400으로 거부한다. 셀의
 * {@code status}·{@code record_id}·{@code version} 누락, 허용되지 않은 상태, 사유 길이 같은 셀 검증은 400이 아니라 그
 * 셀만 {@code INVALID}다. 세 필드는 필수(null 허용)라, 필드를 뺀 것과 {@code null}을 보낸 것을 구분하려고
 * {@link JsonNullable}로 받는다.
 */
@Getter
public class BaseRecordsRequest extends BaseRequest {

    @NotNull(message = "week_id는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "공통 주차 id", example = "101")
    private Long weekId;

    @NotNull(message = "track은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "부문. ALL은 400 INVALID_TRACK_SELECTION", example = "ENGINEERING")
    private Track track;

    @NotNull(message = "cells는 필수입니다.")
    @Valid
    @Schema(description = "바꾼 칸. 1개 이상, 같은 등록 중복 불가")
    private List<@NotNull(message = "cells에 null 항목을 넣을 수 없습니다.") Cell> cells;

    /** 바꾼 칸 하나. ADV·스터디 입력(ATT-42·50)도 쓴다. */
    @Getter
    public static class Cell extends BaseRequest {

        @NotNull(message = "enrollment_id는 필수입니다.")
        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "등록 id. 이 출석부 명단의 회원", example = "201")
        private Long enrollmentId;

        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "출결 상태(BASE 7종, ADV 8종, 스터디 2종). null이면 미기록(기록 삭제). 필드를 빼면 그 셀만 INVALID",
                nullable = true, example = "PRESENT")
        private JsonNullable<AttendanceRecord.Status> status = JsonNullable.undefined();

        @Schema(description = "정정 사유. 기존 기록의 상태를 바꾸거나 지우면 필수(공백·특수기호·이모지를 뺀 5자 이상, "
                + "200자 이하). 최초 입력에는 와도 저장하지 않음", nullable = true, example = "지각 사유 증빙 확인")
        private String reason;

        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "조회한 기록 id. 새 칸은 null. version과 둘 다 null이거나 둘 다 값이 있어야 함. "
                + "필드를 빼면 그 셀만 INVALID", nullable = true, example = "601")
        private JsonNullable<Long> recordId = JsonNullable.undefined();

        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "조회한 기록 version. 새 칸은 null. 필드를 빼면 그 셀만 INVALID", nullable = true,
                example = "1")
        private JsonNullable<Long> version = JsonNullable.undefined();
    }
}
