package com.boaz.backend.domain.admin.dto.request;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;

/**
 * 이름·기수·부문은 받지 않고 회원에서 복사한다. 역할은 팀으로 정한다.
 * {@code username}·{@code password}의 필수 여부는 대상 회원의 계정을 조회한 뒤 서비스가 검사한다
 * (계정이 없는 회원은 필수, HOST 계정이 있는 회원은 보내면 안 됨).
 */
@Getter
public class AdminCreateRequest extends BaseRequest {

    /** 로그인 ID 형식. HOST 계정 발급(ATT-81)도 같다(BE 7차 회의 2026-11-15 결정). */
    public static final String USERNAME_REGEXP = "^[a-z0-9_]{4,20}$";

    /** 초기 비밀번호 형식. HOST 계정 발급(ATT-81)도 같다. */
    public static final String PASSWORD_REGEXP = "^(?=.*[A-Za-z])(?=.*\\d)(?=.*[!@#$%^&*]).{8,}$";

    @NotNull(message = "member_id는 필수입니다.")
    @JsonDeserialize(using = AdminRequestValueDeserializer.class)
    @Schema(description = "계정 소유 회원 ID. 삭제되지 않은 ACTIVE 회원", example = "100")
    private Long memberId;

    @Pattern(regexp = USERNAME_REGEXP, message = "username은 4~20자의 영문 소문자, 숫자, _만 쓸 수 있습니다.")
    @Schema(description = "로그인 ID. 계정이 없는 회원이면 필수, HOST 계정이 있는 회원이면 보내지 않음", example = "boaz_operator")
    private String username;

    @Pattern(regexp = PASSWORD_REGEXP,
            message = "비밀번호는 최소 8자 이상, 영문+숫자+특수문자(!@#$%^&*)를 포함해야 합니다.")
    @Schema(description = "초기 비밀번호 (8자 이상, 영문+숫자+특수문자 포함). 계정이 없는 회원이면 필수, "
            + "HOST 계정이 있는 회원이면 보내지 않음", example = "Boaz1234!")
    private String password;

    @NotNull(message = "team_name은 필수입니다.")
    @JsonDeserialize(using = AdminRequestValueDeserializer.class)
    @Schema(description = "운영진 팀. 그룹리더 불가. 대표진·차기대표진이면 SUPER, 그 밖의 팀이면 TEAM으로 생성",
            example = "운영지원팀",
            allowableValues = {"대표진", "차기대표진", "디자인팀", "자료연구팀", "운영지원팀", "기획팀", "대외협력팀", "서비스운영팀"})
    private Admin.TeamName teamName;

    @NotNull(message = "is_leader는 필수입니다.")
    @JsonDeserialize(using = AdminRequestValueDeserializer.class)
    @Schema(description = "운영진 팀장 여부", example = "false")
    private Boolean isLeader;
}
