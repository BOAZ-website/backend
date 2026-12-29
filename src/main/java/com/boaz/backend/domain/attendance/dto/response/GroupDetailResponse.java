package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 그룹 상세(ATT-25). */
public record GroupDetailResponse(
        @Schema(description = "그룹 id", example = "21") Long id,
        @Schema(description = "소속 반기 id", example = "1") Long seasonId,
        @Schema(description = "그룹 이름", example = "멘멘 스터디 A") String name,
        @Schema(description = "그룹 종류", example = "STUDY") ActivityGroup.GroupType groupType,
        @Schema(description = "스터디 종류. ADV 팀이면 null", nullable = true) ActivityGroup.StudyKind studyKind,
        @Schema(description = "ADV 팀·멘멘 부문. 일반 스터디면 null", nullable = true) Track track,
        @Schema(description = "스터디 기간 id. ADV 팀이면 null", nullable = true) Long seasonPeriodId,
        @Schema(description = "스터디 기간 종류. ADV 팀이면 null", nullable = true) SeasonPeriod.Type periodType,
        @Schema(description = "스터디 계획 회차. ADV 팀이면 null", nullable = true) Integer plannedSessions,
        @Schema(description = "활동 1주차. 반기 시작일이 속한 공통 주차(휴강 주차여도 그대로)")
        GroupResponse.FirstWeek activityFirstWeek,
        @Schema(description = "구성원 수. 그룹장도 구성원이라 포함", example = "2") Integer memberCount,
        @Schema(description = "계획 회차의 구조적 하한. 기간 하한(방학 7·학기 10)과 이미 쓴 가장 큰 회차 번호 중 큰 값이다. ADV 팀이면 null",
                nullable = true, example = "7") Integer minAllowed,
        @Schema(description = "현재 그룹장. 팀장 없는 그룹은 허용하지 않아 항상 있다") GroupResponse.Leader leader,
        @Schema(description = "구성원. term 내림차순 → name 순. 그룹장은 구성원이면 포함") List<Member> members,
        @Schema(description = "동시 수정 값(activity_group.version)", example = "2") Long version
) {

    public record Member(
            @Schema(description = "소속 id(group_membership.id)", example = "53") Long membershipId,
            @Schema(description = "등록 id", example = "205") Long enrollmentId,
            @Schema(description = "회원 id", example = "5") Long memberId,
            @Schema(description = "이름", example = "최유진") String name,
            @Schema(description = "동명이인 표시값", nullable = true) String nameSuffix,
            @Schema(description = "기수", example = "28") Integer term,
            @Schema(description = "이번 반기 구분", example = "BASE") MemberEnrollment.SeasonRole seasonRole
    ) {
    }
}
