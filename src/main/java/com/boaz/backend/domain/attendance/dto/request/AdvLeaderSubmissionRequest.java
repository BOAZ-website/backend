package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import org.openapitools.jackson.nullable.JsonNullable;

import java.util.List;

/**
 * HOST ADV 주차 제출(ATT-69)의 {@code data} 파트. 증빙 파일은 {@code photo}·{@code pdf} 파트로 따로 온다.
 *
 * <p>{@code version}은 필수(null 허용)라, 필드를 뺀 것과 {@code null}을 보낸 것을 구분하려고 {@link JsonNullable}로 받는다.
 * 빠졌는지, 같은 등록이 겹치는지, 허용 상태인지는 서비스가 400으로 거부한다.
 */
@Getter
public class AdvLeaderSubmissionRequest extends BaseRequest {

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "조회한 제출 version. 첫 제출은 null. 필드를 빼면 400", nullable = true, example = "0")
    private JsonNullable<Long> version = JsonNullable.undefined();

    @NotNull(message = "items는 필수입니다.")
    @Valid
    @Schema(description = "그 주차 출결 대상 팀원 전원의 항목. 같은 등록 중복 불가")
    private List<@NotNull(message = "items에 null 항목을 넣을 수 없습니다.") Item> items;

    @Getter
    public static class Item extends BaseRequest {

        @NotNull(message = "enrollment_id는 필수입니다.")
        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "팀 구성원의 등록 id", example = "203")
        private Long enrollmentId;

        @NotNull(message = "status는 필수입니다.")
        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "출결 상태. ADV 8종에서 인정결석(APPROVED_ABSENCE)을 뺀 7종", example = "PRESENT")
        private AttendanceRecord.Status status;
    }
}
