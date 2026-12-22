package com.boaz.backend.domain.attendance.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** 구성원 배정(ATT-29)·해제(ATT-30) 뒤 구성원 목록과 새 version. */
public record GroupMembershipResponse(
        @Schema(description = "그룹 id", example = "20") Long groupId,
        @Schema(description = "배정·해제 뒤 구성원 수", example = "2") Integer memberCount,
        @Schema(description = "배정·해제 뒤 구성원 전체. term 내림차순 → name 순") List<GroupDetailResponse.Member> members,
        @Schema(description = "새 activity_group.version", example = "2") Long version
) {
}
