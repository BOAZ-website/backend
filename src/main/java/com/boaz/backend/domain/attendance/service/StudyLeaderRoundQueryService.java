package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderWeekResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyLeaderRoundResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.security.authz.AccessAction;
import com.boaz.backend.global.security.authz.Permission;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * HOST의 스터디 회차 입력 화면(ATT-70). 제출할 수 없는 회차도 에러 없이 보여 주고, 제출할 수 있는지는 {@code can_submit}·
 * {@code blocked_reason}으로 알린다({@link StudyBoard#submitBlockedReason}). 날짜 판정은 {@link Clock}(Asia/Seoul)의 오늘로 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StudyLeaderRoundQueryService {

    private final LeaderGroupAccess leaderGroupAccess;
    private final SeasonQueryService seasonQueryService;
    private final StudyBoardLoader boardLoader;
    private final SubmissionItemRepository itemRepository;
    private final SubmissionEvidenceStorage evidenceStorage;
    private final Clock clock;

    /** 담당 스터디가 아니면 403, 회차가 계획 회차 밖이면 400이다. 담당 검사를 먼저 해 다른 그룹이 있는지 알려 주지 않는다. */
    public StudyLeaderRoundResponse getRound(Admin admin, Set<Permission> permissions, Long groupId, int roundNo) {
        ActivityGroup study = leaderGroupAccess.study(admin, permissions, groupId, AccessAction.READ);
        StoredSeasonSchedule stored = seasonQueryService.load(seasonQueryService.findSeason(study.getActivitySeasonId()));
        StudyBoard board = boardLoader.load(stored, study);
        StudyBoard.Round round = board.round(roundNo);
        Week week = board.inputWeek(round);
        AttendanceSubmission submission = round.submission();
        Map<Long, List<SubmissionItem>> items = submission == null ? Map.of()
                : itemRepository.findBySubmissionId(submission.getId()).stream()
                .collect(Collectors.groupingBy(SubmissionItem::getEnrollmentId));
        String blocked = board.submitBlockedReason(round);

        return new StudyLeaderRoundResponse(
                new StudyLeaderRoundResponse.Group(study.getId(), study.getName(), study.getStudyKind(),
                        study.getPlannedSessions()),
                roundNo, board.suggestedRoundNo(), toWeek(board.calendar(), week), suggestedHeldOn(board, round, week),
                round.displayStatus(), week != null && board.calendar().isClosed(week), blocked == null, blocked,
                StudyBoard.ALLOWED_STATUSES, board.isPdfRequired(roundNo), toSubmission(board.calendar(), submission),
                board.members().stream().map(member -> toMember(board, member,
                        items.getOrDefault(member.getEnrollmentId(), List.of()))).toList(),
                evidenceStorage.currentEvidences(submission == null ? null : submission.getId()));
    }

    private static StudyLeaderRoundResponse.Week toWeek(StudyCalendar calendar, Week week) {
        return week == null ? null : new StudyLeaderRoundResponse.Week(calendar.weekId(week), week.weekNo(),
                calendar.activityWeekNo(week), week.periodWeekNo(), week.startDate(), week.endDate(), week.isVoid());
    }

    /** 정해진 진행일이 먼저고, 없는 일반 스터디 회차는 이번 주를 보여 주는 화면이라 오늘이다. */
    private static LocalDate suggestedHeldOn(StudyBoard board, StudyBoard.Round round, Week week) {
        LocalDate heldOn = board.inputHeldOn(round);
        if (heldOn != null || board.calendar().isMenmen() || week == null) {
            return heldOn;
        }
        return board.calendar().today();
    }

    /** 지각 여부는 제출한 주차의 마감으로 본다. 검토 화면(ATT-44)과 같다. */
    private AdvLeaderWeekResponse.Submission toSubmission(StudyCalendar calendar, AttendanceSubmission submission) {
        if (submission == null) {
            return new AdvLeaderWeekResponse.Submission(null, null, null, null, null);
        }
        return new AdvLeaderWeekResponse.Submission(submission.getId(), submission.getStatus(),
                submission.getVersion(), submission.getSubmittedAt().atZone(clock.getZone()).toOffsetDateTime(),
                AdvWeekState.isLateSubmission(submission.getSubmittedAt(),
                        calendar.weekById(submission.getWeekId()).endDate()));
    }

    private static StudyLeaderRoundResponse.Member toMember(StudyBoard board, TeamMemberRow member,
                                                             List<SubmissionItem> items) {
        return new StudyLeaderRoundResponse.Member(member.getEnrollmentId(), member.getMemberId(), member.getName(),
                member.getNameSuffix(), member.getTerm(), board.rows(),
                items.stream().sorted(Comparator.comparing(item -> board.rows().indexOf(item.getStudyRow())))
                        .map(item -> new StudyLeaderRoundResponse.Item(item.getStudyRow(), item.getStatus())).toList(),
                board.presentCount(member.getEnrollmentId()));
    }
}
