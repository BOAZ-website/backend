package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.global.common.BaseRequest;
import com.boaz.backend.global.common.enums.Track;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;

import java.util.List;

/** 반기 명단 추가(ATT-19). 한 명만 추가할 때도 길이 1인 배열로 보낸다. */
@Getter
public class EnrollmentCreateRequest extends BaseRequest {

    /** 빈 문자열·공백만 있는 값을 막는다. null은 통과시킨다. */
    static final String NOT_BLANK_IF_PRESENT = "(?s).*\\S.*";

    @NotEmpty(message = "enrollments는 1명 이상이어야 합니다.")
    @Valid
    @Schema(description = "등록할 회원 목록. 같은 member_id 중복 불가")
    private List<@NotNull(message = "enrollments에 null 항목을 넣을 수 없습니다.") Item> enrollments;

    @Getter
    public static class Item extends BaseRequest {

        @NotNull(message = "member_id는 필수입니다.")
        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "기존 회원 id(member.id)", example = "1")
        private Long memberId;

        @NotNull(message = "season_role은 필수입니다.")
        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "이번 반기 구분", example = "COMPLETED")
        private MemberEnrollment.SeasonRole seasonRole;

        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "멘멘 참여 속성. 생략·null이면 true", example = "true", nullable = true)
        private Boolean menmenJoined;

        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "병행 부문 하나. BASE·ADV만 받고 본래 부문과 같으면 안 됨. 생략·null이면 병행 안 함",
                nullable = true, allowableValues = {"ANALYSIS", "VISUALIZATION", "ENGINEERING"})
        private Track parallelTrack;

        @Pattern(regexp = NOT_BLANK_IF_PRESENT, message = "note는 빈 문자열일 수 없습니다.")
        @Size(max = 500, message = "note는 500자 이하여야 합니다.")
        @Schema(description = "비고. 500자 이하", nullable = true)
        private String note;
    }
}
