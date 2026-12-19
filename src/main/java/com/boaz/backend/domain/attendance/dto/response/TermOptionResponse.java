package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 기수 필터 목록(ATT-07)의 한 행. */
public record TermOptionResponse(
        @Schema(description = "기수(member.term)", example = "28") Integer term,
        @Schema(description = "그 기수의 등록 인원(등록 취소 제외)", example = "2") Integer count,
        @Schema(description = "그 기수 회원의 이번 반기 구분. BASE → ADV → COMPLETED 순")
        List<MemberEnrollment.SeasonRole> seasonRoles,
        @Schema(description = "구분별 인원. season_roles와 같은 순서") List<RoleCount> roleCounts
) {

    public record RoleCount(
            @Schema(description = "구분", example = "BASE") MemberEnrollment.SeasonRole seasonRole,
            @Schema(description = "인원", example = "2") Integer count
    ) {
    }
}
