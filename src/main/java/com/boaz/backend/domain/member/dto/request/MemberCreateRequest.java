package com.boaz.backend.domain.member.dto.request;

import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.BaseRequest;
import com.boaz.backend.global.common.enums.Track;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;

import java.time.LocalDate;

@Getter
public class MemberCreateRequest extends BaseRequest {

    /** 공백만 있는 문자열을 거부한다. null은 통과한다. */
    static final String NOT_BLANK_IF_PRESENT = "(?s).*\\S.*";

    @NotBlank(message = "name은 비어 있을 수 없습니다.")
    @Size(max = 255, message = "name은 255자 이하여야 합니다.")
    @Schema(description = "원본 이름. 앞뒤 공백을 지우고 저장", example = "김보아즈")
    private String name;

    @NotNull(message = "term은 필수입니다.")
    @Min(value = 1, message = "term은 1 이상이어야 합니다.")
    @JsonDeserialize(using = MemberRequestValueDeserializer.class)
    @Schema(description = "입부 기수", example = "25")
    private Integer term;

    @NotNull(message = "track은 필수입니다.")
    @JsonDeserialize(using = MemberRequestValueDeserializer.class)
    @Schema(description = "부문 (ALL 제외)", example = "ENGINEERING",
            allowableValues = {"ANALYSIS", "VISUALIZATION", "ENGINEERING"})
    private Track track;

    @NotNull(message = "status는 필수입니다.")
    @JsonDeserialize(using = MemberRequestValueDeserializer.class)
    @Schema(description = "회원 상태", example = "COMPLETED")
    private Member.Status status;

    @Pattern(regexp = NOT_BLANK_IF_PRESENT, message = "phone은 빈 문자열일 수 없습니다.")
    @Size(max = 20, message = "phone은 20자 이하여야 합니다.")
    @Schema(description = "전화번호", example = "010-0000-0000")
    private String phone;

    @Pattern(regexp = NOT_BLANK_IF_PRESENT, message = "email은 빈 문자열일 수 없습니다.")
    @Size(max = 255, message = "email은 255자 이하여야 합니다.")
    @Email(message = "email 형식이 올바르지 않습니다.")
    @Schema(description = "이메일", example = "member@example.com")
    private String email;

    @JsonDeserialize(using = MemberRequestValueDeserializer.class)
    @Schema(description = "생년월일 (YYYY-MM-DD). 동명이인 구분에 필요할 수 있음", example = "1998-03-15")
    private LocalDate birthDate;

    @Pattern(regexp = NOT_BLANK_IF_PRESENT, message = "university는 빈 문자열일 수 없습니다.")
    @Size(max = 100, message = "university는 100자 이하여야 합니다.")
    @Schema(description = "학교", example = "예시대학교")
    private String university;

    @Pattern(regexp = NOT_BLANK_IF_PRESENT, message = "major는 빈 문자열일 수 없습니다.")
    @Size(max = 100, message = "major는 100자 이하여야 합니다.")
    @Schema(description = "전공", example = "컴퓨터공학")
    private String major;
}
