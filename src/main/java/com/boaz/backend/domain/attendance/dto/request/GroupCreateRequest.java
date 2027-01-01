package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.global.common.BaseRequest;
import com.boaz.backend.global.common.enums.Track;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;

import java.util.List;

/**
 * 그룹 생성(ATT-26). 종류별 필수·금지 칸, 계획 회차, 스터디 인원은 서비스가 판정한다. 기간을 읽어야 판정되는 것이 섞여 있어
 * 한 곳에서 명세 순서대로 보기 위해서다.
 */
@Getter
public class GroupCreateRequest extends BaseRequest {

    @NotNull(message = "group_type은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "그룹 종류", example = "STUDY")
    private ActivityGroup.GroupType groupType;

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "스터디 종류. STUDY면 필수, ADV 팀은 보내지 않음", nullable = true, example = "GENERAL")
    private ActivityGroup.StudyKind studyKind;

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "스터디 기간 id. STUDY면 필수, ADV 팀은 보내지 않음", nullable = true, example = "11")
    private Long seasonPeriodId;

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "ADV 팀·멘멘이면 필수, 일반 스터디는 보내지 않음", nullable = true,
            allowableValues = {"ANALYSIS", "VISUALIZATION", "ENGINEERING"})
    private Track track;

    @NotNull(message = "name은 필수입니다.")
    @Pattern(regexp = EnrollmentCreateRequest.NOT_BLANK_IF_PRESENT, message = "name은 빈 문자열일 수 없습니다.")
    @Size(max = 50, message = "name은 50자 이하여야 합니다.")
    @Schema(description = "그룹 이름. 1~50자", example = "SQL 심화 스터디")
    private String name;

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "STUDY면 필수. 방학 7 이상, 학기 10 이상, 100 이하. ADV 팀은 보내지 않음", nullable = true,
            example = "12")
    private Integer plannedSessions;

    @NotNull(message = "leader_enrollment_id는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "그룹장 등록 id. member_enrollment_ids 중 하나여야 함", example = "204")
    private Long leaderEnrollmentId;

    @NotNull(message = "member_enrollment_ids는 필수입니다.")
    @JsonDeserialize(contentUsing = AttendanceRequestValueDeserializer.class)
    @Schema(description = "구성원 등록 id. 그룹장을 반드시 포함. STUDY는 서로 다른 등록이 2명 이상, ADV 팀은 그룹장 1명 이상. "
            + "중복 불가. 멘멘은 menmen_joined=true, ADV 팀은 season_role=ADV인 등록만", example = "[203, 204]")
    private List<@NotNull(message = "member_enrollment_ids에 null 항목을 넣을 수 없습니다.") Long> memberEnrollmentIds;

    /** 생략·null이면 빈 목록. 컨트롤러는 {@code @Valid}로 null을 먼저 막고, 서비스는 빈 목록이면 그룹장이 없어 400으로 본다. */
    public List<Long> memberEnrollmentIdsOrEmpty() {
        return memberEnrollmentIds == null ? List.of() : memberEnrollmentIds;
    }

    @AssertTrue(message = "member_enrollment_ids에 같은 등록을 두 번 넣을 수 없습니다.")
    @Schema(hidden = true)
    private boolean isMemberEnrollmentIdsDistinct() {
        return memberEnrollmentIds == null
                || memberEnrollmentIds.stream().distinct().count() == memberEnrollmentIds.size();
    }
}
