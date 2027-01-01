package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.global.exception.ErrorCode;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 주차 하나의 ADV 입력 구간과, 그 주차 칸의 미제출 결석·직접 입력 가능 여부. ADV 출석부 조회(ATT-41)와 직접 입력(ATT-42),
 * 리더 제출(출결-05 #283)이 같은 판정을 쓰도록 한곳에 둔다.
 *
 * <p>직접 입력은 미래 주차, 휴강 주차, 마감, 입력 구간으로 막지 않는다. 휴강 주차에도 실제로 활동한 팀은 입력한다.
 *
 * @param entryMode 휴강 주차는 바로 앞 ADV 활동 주차 번호로 정한다({@link SeasonSchedule#isAdvLeaderEntryOpen})
 * @param voided    공통 휴강 주차인지
 * @param closed    마감됐는지(오늘이 주차 종료일보다 뒤)
 */
public record AdvWeekState(EntryMode entryMode, boolean voided, boolean closed) {

    /** HOST가 고를 수 있는 출결 상태(ATT-68·69). ADV 8종에서 운영진이 정하는 인정결석을 뺀다. */
    public static final List<AttendanceRecord.Status> LEADER_STATUSES =
            AttendanceSession.ActivityType.ADV.allowedStatuses().stream()
                    .filter(status -> status != AttendanceRecord.Status.APPROVED_ABSENCE).toList();

    public enum EntryMode {
        @Schema(description = "운영지원팀 직접 입력 구간") DIRECT,
        @Schema(description = "팀장 제출·승인 구간") LEADER_SUBMISSION
    }

    static AdvWeekState of(ActivitySeason season, SeasonSchedule schedule, SeasonSchedule.Week week,
                           LocalDate today) {
        boolean leaderEntry = schedule.isAdvLeaderEntryOpen(week.weekNo(), season.getAdvLeaderEntryFromWeekNo());
        return new AdvWeekState(leaderEntry ? EntryMode.LEADER_SUBMISSION : EntryMode.DIRECT, week.isVoid(),
                today.isAfter(week.endDate()));
    }

    /**
     * 마감 뒤 미제출이라 결석으로 계산하는 칸인지. 저장하지 않고 조회할 때 계산한다. 휴강 주차에 기록이 없는 팀은 쉰
     * 것으로 보고 뺀다.
     *
     * @param recordStatus     공식 기록의 상태. 미기록이면 null
     * @param submissionStatus 그 팀·주차 제출의 상태. 미제출이면 null
     * @param target           그 주차의 출결 대상인지({@link AdvRosterPolicy#isTarget})
     */
    boolean isMissingSubmission(AttendanceRecord.Status recordStatus, AttendanceSubmission.Status submissionStatus,
                                boolean target) {
        return target && entryMode == EntryMode.LEADER_SUBMISSION && !voided && closed && recordStatus == null
                && submissionStatus != AttendanceSubmission.Status.PENDING;
    }

    /** 표시·집계용 상태. 기록이 있으면 그 상태, 마감 뒤 미제출이면 무단결석, 그 밖에는 null이다. */
    AttendanceRecord.Status effectiveStatus(AttendanceRecord.Status recordStatus,
                                            AttendanceSubmission.Status submissionStatus, boolean target) {
        return isMissingSubmission(recordStatus, submissionStatus, target)
                ? AttendanceRecord.Status.UNEXCUSED_ABSENCE : recordStatus;
    }

    /**
     * HOST 제출을 막는 이유. 제출할 수 있으면 null이다. 담당 그룹 목록(ATT-67)·주차 입력 화면(ATT-68)의 표시와 제출(ATT-69)의
     * 409가 함께 쓴다. 휴강 주차와 마감은 막지 않는다. 마감 뒤 제출은 지각 제출이다.
     *
     * @param notStarted       주차 시작일이 오늘(Asia/Seoul)보다 뒤인지
     * @param submissionStatus 그 팀·주차 제출의 상태. 미제출이면 null
     */
    ErrorCode leaderSubmitBlockedReason(boolean notStarted, AttendanceSubmission.Status submissionStatus) {
        if (entryMode != EntryMode.LEADER_SUBMISSION) {
            return ErrorCode.LEADER_ENTRY_NOT_OPEN;
        }
        if (notStarted) {
            return ErrorCode.WEEK_NOT_STARTED;
        }
        return submissionStatus == AttendanceSubmission.Status.CONFIRMED ? ErrorCode.SUBMISSION_ALREADY_CONFIRMED : null;
    }

    /** 마감 뒤 제출(지각 제출)인지. 제출 시각이 주차 종료일 다음 날 00:00(Asia/Seoul) 이후다. */
    static boolean isLateSubmission(LocalDateTime submittedAt, LocalDate weekEndDate) {
        return submittedAt.toLocalDate().isAfter(weekEndDate);
    }

    /** 운영지원팀 직접 입력을 막는 이유. 입력할 수 있으면 null이다. ATT-41의 표시와 ATT-42의 409가 함께 쓴다. */
    static ErrorCode directEditBlockedReason(ActivitySeason.Status seasonStatus, boolean submissionPending) {
        if (seasonStatus == ActivitySeason.Status.ARCHIVED) {
            return ErrorCode.SEASON_ARCHIVED;
        }
        if (seasonStatus != ActivitySeason.Status.ACTIVE) {
            return ErrorCode.SEASON_NOT_ACTIVE;
        }
        return submissionPending ? ErrorCode.SUBMISSION_PENDING : null;
    }
}
