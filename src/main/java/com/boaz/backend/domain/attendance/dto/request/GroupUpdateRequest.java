package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.global.common.BaseRequest;
import com.boaz.backend.global.common.enums.Track;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import org.openapitools.jackson.nullable.JsonNullable;

/**
 * 그룹 수정(ATT-27). 생략한 필드는 유지한다. {@code name}·{@code track}에 보낸 null은 서비스에서 거부한다.
 * 종류·스터디 종류·기간은 바꿀 수 없어 필드가 없다(보내면 400).
 */
@Getter
public class GroupUpdateRequest extends BaseRequest {

    @NotNull(message = "version은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "조회 때 받은 version", example = "0")
    private Long version;

    @Pattern(regexp = EnrollmentCreateRequest.NOT_BLANK_IF_PRESENT, message = "name은 빈 문자열일 수 없습니다.")
    @Size(max = 50, message = "name은 50자 이하여야 합니다.")
    @Schema(description = "그룹 이름. 1~50자. 생략=유지, null 불가", example = "SQL 심화 스터디")
    private JsonNullable<String> name = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "ADV 팀·멘멘 부문. 생략=유지, null 불가. 일반 스터디에 보내면 400",
            allowableValues = {"ANALYSIS", "VISUALIZATION", "ENGINEERING"})
    private JsonNullable<Track> track = JsonNullable.undefined();
}
