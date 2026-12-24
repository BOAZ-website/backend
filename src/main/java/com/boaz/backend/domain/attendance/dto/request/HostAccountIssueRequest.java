package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.domain.admin.dto.request.AdminCreateRequest;
import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;

/**
 * HOST 계정 발급(ATT-81). 대상은 경로 그룹의 현재 그룹장이고, {@code enrollment_id}로 발급 창을 연 뒤 그룹장이 바뀌지
 * 않았는지 확인한다. 이름·기수·부문·역할·팀은 받지 않는다. username·비밀번호 형식은 운영진 계정 생성(ADMIN-02)과 같다.
 */
@Getter
public class HostAccountIssueRequest extends BaseRequest {

    @NotNull(message = "enrollment_id는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "발급 대상 그룹장 등록 id. 현재 그룹장과 같아야 함", example = "201")
    private Long enrollmentId;

    @NotNull(message = "username은 필수입니다.")
    @Pattern(regexp = AdminCreateRequest.USERNAME_REGEXP,
            message = "username은 4~20자의 영문 소문자, 숫자, _만 쓸 수 있습니다.")
    @Schema(description = "로그인 ID. 4~20자, 영문 소문자·숫자·_만", example = "minsu_kim")
    private String username;

    @NotNull(message = "password는 필수입니다.")
    @Pattern(regexp = AdminCreateRequest.PASSWORD_REGEXP,
            message = "비밀번호는 최소 8자 이상, 영문+숫자+특수문자(!@#$%^&*)를 포함해야 합니다.")
    @Schema(description = "초기 비밀번호 (8자 이상, 영문+숫자+특수문자 포함). 응답에 돌려주지 않음", example = "Boaz!2026host")
    private String password;
}
