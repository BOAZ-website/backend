package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;

/** HOST 담당 그룹 목록(ATT-67)의 그룹 하나. */
public record LeaderGroupResponse(
        @Schema(description = "그룹 id", example = "20") Long groupId,
        @Schema(description = "그룹 이름", example = "ADV 1팀") String name,
        @Schema(description = "그룹 종류") ActivityGroup.GroupType groupType,
        @Schema(description = "스터디 종류. ADV면 null", nullable = true) ActivityGroup.StudyKind studyKind,
        @Schema(description = "스터디 계획 회차 수. ADV면 null", nullable = true) Integer plannedSessions,
        @Schema(description = "그룹 부문", nullable = true) Track track,
        @Schema(description = "반기") Season season,
        @Schema(description = "스터디 기간. ADV면 null", nullable = true) SeasonPeriod.Type periodType,
        @Schema(description = "구성원 수", example = "2") int memberCount,
        @Schema(description = "입력 대상. ADV는 이번 주(기간 사이 빈 주면 null), 스터디는 추천 회차(없으면 null)",
                nullable = true)
        CurrentTarget currentTarget,
        @Schema(description = "스터디의 다음 추천 회차. ADV이거나 계획 회차를 모두 썼으면 null", nullable = true) Integer suggestedRoundNo
) {

    public record Season(
            @Schema(description = "반기 id", example = "1") Long seasonId,
            @Schema(description = "반기 이름", example = "26-2") String name
    ) {
    }

    public record CurrentTarget(
            @Schema(description = "공통 주차 id. 진행일을 모르는 일반 스터디 회차는 이번 주(빈 주면 null), 놓일 주차가 없는 멘멘 "
                    + "회차는 null", nullable = true, example = "104") Long weekId,
            @Schema(description = "반기 공통 주차 번호. week_id가 null이면 null", nullable = true, example = "4")
            Integer weekNo,
            @Schema(description = "그룹 실질 주차 번호. 활동 1주차 전·휴강 주차면 null", nullable = true, example = "4")
            Integer activityWeekNo,
            @Schema(description = "스터디 회차. ADV면 null", nullable = true) Integer roundNo,
            @Schema(description = "마감 여부. 지금이 종료일 다음 날 00:00(Asia/Seoul) 이후") boolean isClosed,
            @Schema(description = "제출 상태. 미제출이면 null", nullable = true) AttendanceSubmission.Status submissionStatus,
            @Schema(description = "지금 제출(재제출)할 수 있는지. 마감 뒤에도 막지 않는다(지각 제출)") boolean canSubmit,
            @Schema(description = "제출할 수 없는 이유. ADV는 LEADER_ENTRY_NOT_OPEN, WEEK_NOT_STARTED, "
                    + "SUBMISSION_ALREADY_CONFIRMED, 스터디는 ATT-70과 같은 값. 제출할 수 있으면 null", nullable = true)
            String blockedReason
    ) {
    }
}
