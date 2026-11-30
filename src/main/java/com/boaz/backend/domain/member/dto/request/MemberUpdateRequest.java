package com.boaz.backend.domain.member.dto.request;

import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.BaseRequest;
import com.boaz.backend.global.common.enums.Track;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import org.openapitools.jackson.nullable.JsonNullable;

import java.time.LocalDate;

/**
 * {@code JsonNullable} 필드의 검증 어노테이션은 안의 값에 적용된다. 필수 항목(name, term, track, status)에 보낸
 * null은 서비스에서 거부한다.
 */
@Getter
public class MemberUpdateRequest extends BaseRequest {

    @NotNull(message = "version은 필수입니다.")
    @JsonDeserialize(using = MemberRequestValueDeserializer.class)
    @Schema(description = "조회 때 받은 version", example = "3")
    private Long version;

    @Size(max = 255, message = "name은 255자 이하여야 합니다.")
    @Schema(description = "이름 오기입 정정. ACTIVE 회원은 바꿀 수 없음", example = "김보아즈")
    private JsonNullable<String> name = JsonNullable.undefined();

    @Min(value = 1, message = "term은 1 이상이어야 합니다.")
    @JsonDeserialize(using = MemberRequestValueDeserializer.class)
    @Schema(description = "입부 기수 오기입 정정. ACTIVE 회원은 바꿀 수 없음", example = "25")
    private JsonNullable<Integer> term = JsonNullable.undefined();

    @JsonDeserialize(using = MemberRequestValueDeserializer.class)
    @Schema(description = "부문 오기입 정정 (ALL 제외). ACTIVE 회원은 바꿀 수 없음", example = "ANALYSIS",
            allowableValues = {"ANALYSIS", "VISUALIZATION", "ENGINEERING"})
    private JsonNullable<Track> track = JsonNullable.undefined();

    @JsonDeserialize(using = MemberRequestValueDeserializer.class)
    @Schema(description = "회원 상태", example = "WITHDRAWN")
    private JsonNullable<Member.Status> status = JsonNullable.undefined();

    @Pattern(regexp = MemberCreateRequest.NOT_BLANK_IF_PRESENT, message = "phone은 빈 문자열일 수 없습니다.")
    @Size(max = 20, message = "phone은 20자 이하여야 합니다.")
    @Schema(description = "전화번호. null이면 지움", example = "010-0000-0000")
    private JsonNullable<String> phone = JsonNullable.undefined();

    @Pattern(regexp = MemberCreateRequest.NOT_BLANK_IF_PRESENT, message = "email은 빈 문자열일 수 없습니다.")
    @Size(max = 255, message = "email은 255자 이하여야 합니다.")
    @Email(message = "email 형식이 올바르지 않습니다.")
    @Schema(description = "이메일. null이면 지움", example = "member@example.com")
    private JsonNullable<String> email = JsonNullable.undefined();

    @JsonDeserialize(using = MemberRequestValueDeserializer.class)
    @Schema(description = "생년월일 (YYYY-MM-DD). null이면 지움(동명이인 구분에 필요하면 거부)", example = "1998-03-15")
    private JsonNullable<LocalDate> birthDate = JsonNullable.undefined();

    @Pattern(regexp = MemberCreateRequest.NOT_BLANK_IF_PRESENT, message = "university는 빈 문자열일 수 없습니다.")
    @Size(max = 100, message = "university는 100자 이하여야 합니다.")
    @Schema(description = "학교. null이면 지움", example = "예시대학교")
    private JsonNullable<String> university = JsonNullable.undefined();

    @Pattern(regexp = MemberCreateRequest.NOT_BLANK_IF_PRESENT, message = "major는 빈 문자열일 수 없습니다.")
    @Size(max = 100, message = "major는 100자 이하여야 합니다.")
    @Schema(description = "전공. null이면 지움", example = "컴퓨터공학")
    private JsonNullable<String> major = JsonNullable.undefined();

    public boolean hasNoChangeField() {
        return !name.isPresent() && !term.isPresent() && !track.isPresent() && !status.isPresent()
                && !phone.isPresent() && !email.isPresent() && !birthDate.isPresent()
                && !university.isPresent() && !major.isPresent();
    }
}
