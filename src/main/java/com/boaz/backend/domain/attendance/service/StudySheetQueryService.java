package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyRoundsResponse;
import com.boaz.backend.domain.attendance.dto.response.StudySheetResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordHistoryRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordHistoryRepository.CellReason;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 스터디 출결표(ATT-48)와 회차 목록(ATT-49) 조회. 회차 상태와 집계는 {@link StudyBoard}가 계산하고 여기서는 응답 모양만 만든다.
 * 조회만으로 회차나 출석부를 만들지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StudySheetQueryService {

    private static final Comparator<AttendanceSubmission> SUBMITTED_ORDER = Comparator
            .comparing(AttendanceSubmission::getSubmittedAt).thenComparing(AttendanceSubmission::getId);

    private final ActivityGroupRepository groupRepository;
    private final SeasonQueryService seasonQueryService;
    private final StudyBoardLoader boardLoader;
    private final AttendanceRecordHistoryRepository historyRepository;
    private final AdminRepository adminRepository;
    private final Clock clock;

    public StudyRoundsResponse getRounds(Long groupId) {
        ActivityGroup group = findGroup(groupId);
        StudyBoard board = load(group);
        return new StudyRoundsResponse(groupId, group.getStudyKind(), board.calendar().periodType(),
                new StudyRoundsResponse.Summary(group.getPlannedSessions(), board.confirmedRoundCount()),
                board.rounds().stream().map(round -> new StudyRoundsResponse.Round(round.roundNo(),
                        studyRoundId(round), round.heldOn(), toWeek(board.calendar(), round.week()), round.closed(),
                        round.displayStatus(), toSubmission(round.submission()))).toList());
    }

    public StudySheetResponse getSheet(Long groupId) {
        ActivityGroup group = findGroup(groupId);
        StudyBoard board = load(group);
        StudyCalendar calendar = board.calendar();
        Map<CellKey, String> reasons = reasonsOf(board);
        return new StudySheetResponse(
                new StudySheetResponse.Group(groupId, group.getName(), group.getStudyKind(), group.getTrack(),
                        calendar.periodType(), calendar.firstWeek()
                        .map(week -> new GroupResponse.FirstWeek(calendar.weekId(week), week.weekNo())).orElse(null),
                        board.seasonStatus()),
                StudyBoard.ALLOWED_STATUSES,
                new StudySheetResponse.Summary(group.getPlannedSessions(), group.getPlannedSessions(),
                        board.confirmedRoundCount()),
                board.members().stream().map(member -> toMember(board, member)).toList(),
                board.rounds().stream().map(round -> new StudySheetResponse.Round(round.roundNo(), studyRoundId(round),
                        round.heldOn(), toWeek(calendar, round.week()), board.canDirectEdit(round), round.closed(),
                        round.displayStatus(), toSubmission(round.submission()), toCells(board, round, reasons)))
                        .toList(),
                pendingSubmissions(board));
    }

    /** 삭제한 그룹은 404다. */
    private ActivityGroup findGroup(Long groupId) {
        return groupRepository.findById(groupId).filter(group -> !group.isDeleted())
                .orElseThrow(() -> new CustomException(ErrorCode.GROUP_NOT_FOUND));
    }

    private StudyBoard load(ActivityGroup group) {
        return boardLoader.load(
                seasonQueryService.load(seasonQueryService.findSeason(group.getActivitySeasonId())), group);
    }

    private static StudySheetResponse.Member toMember(StudyBoard board, TeamMemberRow member) {
        Long enrollmentId = member.getEnrollmentId();
        return new StudySheetResponse.Member(enrollmentId, member.getMemberId(), member.getName(),
                member.getNameSuffix(), member.getTerm(), member.getSeasonRole(), board.rows(),
                board.presentCount(enrollmentId), board.absentCount(enrollmentId),
                board.missingSubmissionCount(enrollmentId), board.attendanceRate(enrollmentId),
                board.studyResult(enrollmentId));
    }

    private static List<StudySheetResponse.Cell> toCells(StudyBoard board, StudyBoard.Round round,
                                                         Map<CellKey, String> reasons) {
        return board.members().stream().flatMap(member -> board.rows().stream().map(row -> {
            Long enrollmentId = member.getEnrollmentId();
            AttendanceSession session = round.sessions().get(row);
            Long sessionId = session == null ? null : session.getId();
            AttendanceRecord record = round.record(row, enrollmentId);
            boolean missing = board.isMissingSubmission(round, row, enrollmentId);
            AttendanceRecord.Status effective = record != null ? record.getStatus()
                    : missing ? AttendanceRecord.Status.ABSENT_STUDY : null;
            return new StudySheetResponse.Cell(enrollmentId, row, sessionId, BaseRecordCommandService.toRecord(record),
                    reasons.get(new CellKey(sessionId, enrollmentId)), effective, missing);
        })).toList();
    }

    private record CellKey(Long sessionId, Long enrollmentId) {
    }

    /** 칸마다 가장 최근 이력의 사유. 최근 변경에 사유가 없으면 결과에 없다. */
    private Map<CellKey, String> reasonsOf(StudyBoard board) {
        List<Long> sessionIds = board.rounds().stream().flatMap(round -> round.sessions().values().stream())
                .map(AttendanceSession::getId).toList();
        List<Long> enrollmentIds = board.members().stream().map(TeamMemberRow::getEnrollmentId).toList();
        Map<CellKey, String> reasons = new HashMap<>();
        if (!sessionIds.isEmpty() && !enrollmentIds.isEmpty()) {
            for (CellReason latest : historyRepository.findLatestReasons(sessionIds, enrollmentIds)) {
                reasons.put(new CellKey(latest.getSessionId(), latest.getEnrollmentId()), latest.getReason());
            }
        }
        return reasons;
    }

    private List<StudySheetResponse.PendingSubmission> pendingSubmissions(StudyBoard board) {
        List<AttendanceSubmission> pending = board.rounds().stream().filter(StudyBoard.Round::isPending)
                .map(StudyBoard.Round::submission).sorted(SUBMITTED_ORDER).toList();
        Map<Long, String> names = adminRepository
                .findAllById(pending.stream().map(AttendanceSubmission::getSubmittedBy).distinct().toList()).stream()
                .collect(Collectors.toMap(Admin::getId, Admin::getName));
        return pending.stream().map(submission -> new StudySheetResponse.PendingSubmission(submission.getId(),
                submission.getRoundNo(), new SubmissionDetailResponse.Account(submission.getSubmittedBy(),
                names.get(submission.getSubmittedBy())),
                submission.getSubmittedAt().atZone(clock.getZone()).toOffsetDateTime(), submission.getVersion()))
                .toList();
    }

    private static Long studyRoundId(StudyBoard.Round round) {
        return round.studyRound() == null ? null : round.studyRound().getId();
    }

    private static StudyRoundsResponse.RoundWeek toWeek(StudyCalendar calendar, Week week) {
        return week == null ? null : new StudyRoundsResponse.RoundWeek(calendar.weekId(week), week.weekNo(),
                calendar.activityWeekNo(week));
    }

    private static StudyRoundsResponse.RoundSubmission toSubmission(AttendanceSubmission submission) {
        return submission == null ? new StudyRoundsResponse.RoundSubmission(null, null, null)
                : new StudyRoundsResponse.RoundSubmission(submission.getId(), submission.getStatus(),
                submission.getVersion());
    }
}
