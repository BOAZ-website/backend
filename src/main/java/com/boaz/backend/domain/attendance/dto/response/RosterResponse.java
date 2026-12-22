package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** 반기 명단(ATT-18). */
public record RosterResponse(
        @Schema(description = "기수·구분별 인원. 반기 전체 기준(필터 무관, 등록 취소 제외)") List<RosterCountResponse> summary,
        @Schema(description = "필터 적용 뒤 행 수", example = "5") Integer totalCount,
        @Schema(description = "명단 행. season_role → term 내림차순 → name → name_suffix(NULL 먼저) 순")
        List<Enrollment> enrollments
) {

    public record Enrollment(
            @Schema(description = "등록 id", example = "201") Long enrollmentId,
            @Schema(description = "회원 id", example = "1") Long memberId,
            @Schema(description = "이름", example = "김민수") String name,
            @Schema(description = "동명이인 표시값. null이면 이름만 표시", nullable = true) String nameSuffix,
            @Schema(description = "기수", example = "28") Integer term,
            @Schema(description = "회원 본래 부문", example = "ENGINEERING") Track track,
            @Schema(description = "회원 상태", example = "ACTIVE") Member.Status memberStatus,
            @Schema(description = "이번 반기 구분", example = "BASE") MemberEnrollment.SeasonRole seasonRole,
            @Schema(description = "멘멘 참여 속성") Boolean menmenJoined,
            @Schema(description = "ADV가 방학에 BASE 세션에서 발표했는지. ADV가 아니면 항상 false") Boolean baseSessionPresented,
            @Schema(description = "휴동 시작일. 휴동하지 않으면 null", example = "2026-08-10", nullable = true)
            LocalDate leaveOn,
            @Schema(description = "병행 부문. 병행하지 않으면 null", nullable = true) Track parallelTrack,
            @Schema(description = "병행을 포기한 날. 포기하지 않았으면 null", example = "2026-09-14", nullable = true)
            LocalDate parallelQuitOn,
            @Schema(description = "병행 포기 종류. 포기하지 않았으면 null", nullable = true)
            MemberEnrollment.ParallelQuitType parallelQuitType,
            @Schema(description = "병행 포기 사유. 포기하지 않았으면 null", nullable = true) String parallelQuitReason,
            @Schema(description = "병행 수료 여부. 병행하지 않으면 null", nullable = true) Boolean isParallelCompleted,
            @Schema(description = "비고", nullable = true) String note,
            @Schema(description = "소속 그룹. 없으면 빈 배열. 삭제한 그룹 제외, group_type(ADV_TEAM → STUDY) → name 순")
            List<Group> groups,
            @Schema(description = "등록 취소 행인지") boolean isCancelled,
            @Schema(description = "동시 수정 값. ATT-21에 보낸다", example = "0") Long version
    ) {
    }

    public record Group(
            @Schema(description = "그룹 id", example = "21") Long groupId,
            @Schema(description = "그룹 이름", example = "멘멘 스터디 A") String name,
            @Schema(description = "그룹 종류", example = "STUDY") ActivityGroup.GroupType groupType,
            @Schema(description = "스터디 종류. ADV 팀이면 null", nullable = true) ActivityGroup.StudyKind studyKind
    ) {
    }
}
