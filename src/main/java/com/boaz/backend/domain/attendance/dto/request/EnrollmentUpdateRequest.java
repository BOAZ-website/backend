package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.global.common.BaseRequest;
import com.boaz.backend.global.common.enums.Track;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import org.openapitools.jackson.nullable.JsonNullable;

import java.time.LocalDate;

/**
 * 반기 등록 수정(ATT-21). 생략한 필드는 유지한다. 선택 항목({@code leave_on}, {@code parallel_track},
 * 병행 포기 세 값, {@code note})에 null을 보내면 지운다. 필수 항목({@code season_role}, {@code menmen_joined},
 * {@code base_session_presented})에 보낸 null은 서비스에서 거부한다.
 */
@Getter
public class EnrollmentUpdateRequest extends BaseRequest {

    @NotNull(message = "version은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "조회 때 받은 version", example = "0")
    private Long version;

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "이번 반기 구분. 생략=유지, null 불가", example = "COMPLETED")
    private JsonNullable<MemberEnrollment.SeasonRole> seasonRole = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "멘멘 참여 속성. 생략=유지, null 불가", example = "true")
    private JsonNullable<Boolean> menmenJoined = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "BASE 세션 발표 여부. ADV만 true. 생략=유지, null 불가", example = "true")
    private JsonNullable<Boolean> baseSessionPresented = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "휴동 시작일. 반기 기간 안. COMPLETED는 안 됨. 생략=유지, null=지움", example = "2026-08-10",
            nullable = true)
    private JsonNullable<LocalDate> leaveOn = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "병행 부문 하나. 생략=유지, null=지움", nullable = true,
            allowableValues = {"ANALYSIS", "VISUALIZATION", "ENGINEERING"})
    private JsonNullable<Track> parallelTrack = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "병행 포기일. 반기 기간 안. 포기 세 값은 모두 있거나 모두 null. 생략=유지, null=지움",
            example = "2026-09-14", nullable = true)
    private JsonNullable<LocalDate> parallelQuitOn = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "병행 포기 종류. 생략=유지, null=지움", nullable = true)
    private JsonNullable<MemberEnrollment.ParallelQuitType> parallelQuitType = JsonNullable.undefined();

    @Schema(description = "병행 포기 사유. 200자 이하, 공백·특수기호·이모지를 뺀 5자 이상. 생략=유지, null=지움",
            example = "취업으로 분석 세션 참여가 어려움", nullable = true)
    private JsonNullable<String> parallelQuitReason = JsonNullable.undefined();

    @Pattern(regexp = EnrollmentCreateRequest.NOT_BLANK_IF_PRESENT, message = "note는 빈 문자열일 수 없습니다.")
    @Size(max = 500, message = "note는 500자 이하여야 합니다.")
    @Schema(description = "비고. 500자 이하. 생략=유지, null=지움", nullable = true)
    private JsonNullable<String> note = JsonNullable.undefined();
}
