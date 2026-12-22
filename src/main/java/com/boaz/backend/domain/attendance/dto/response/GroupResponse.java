package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

/** 그룹 목록의 한 행(ATT-24). */
public record GroupResponse(
        @Schema(description = "그룹 id", example = "20") Long groupId,
        @Schema(description = "그룹 이름", example = "ADV 1팀") String name,
        @Schema(description = "그룹 종류", example = "ADV_TEAM") ActivityGroup.GroupType groupType,
        @Schema(description = "스터디 종류. ADV 팀이면 null", nullable = true) ActivityGroup.StudyKind studyKind,
        @Schema(description = "ADV 팀·멘멘 부문. 일반 스터디면 null", nullable = true) Track track,
        @Schema(description = "스터디 기간 id. ADV 팀이면 null", nullable = true) Long seasonPeriodId,
        @Schema(description = "스터디 기간 종류. ADV 팀이면 null", nullable = true) SeasonPeriod.Type periodType,
        @Schema(description = "스터디 계획 회차. ADV 팀이면 null", nullable = true) Integer plannedSessions,
        @Schema(description = "활동 1주차. 반기 시작일이 속한 공통 주차(휴강 주차여도 그대로)")
        FirstWeek activityFirstWeek,
        @Schema(description = "구성원 수(group_membership 행 수). 그룹장도 구성원이라 포함", example = "2") Integer memberCount,
        @Schema(description = "현재 그룹장. 팀장 없는 그룹은 허용하지 않아 항상 있다") Leader leader,
        @Schema(description = "동시 수정 값(activity_group.version)", example = "1") Long version
) {

    public record FirstWeek(
            @Schema(description = "공통 주차 id", example = "101") Long weekId,
            @Schema(description = "공통 주차 번호", example = "1") Integer weekNo
    ) {
    }

    /** 그룹장 이름만 준다. 계정 정보는 그룹 계정 관리(ADMIN-13)에서 본다. */
    public record Leader(
            @Schema(description = "그룹장 등록 id", example = "204") Long enrollmentId,
            @Schema(description = "그룹장 회원 id", example = "4") Long memberId,
            @Schema(description = "이름", example = "박지훈") String name,
            @Schema(description = "동명이인 표시값", nullable = true) String nameSuffix
    ) {
    }
}
