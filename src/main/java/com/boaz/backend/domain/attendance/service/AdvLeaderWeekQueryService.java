package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.AdvLeaderWeekResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionEvidenceRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.util.S3Service;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * HOST의 ADV 주차 입력 화면(ATT-68). 리더 입력 시작 전·미래 주차·승인된 제출도 에러 없이 보여 주고, 제출할 수 있는지는
 * {@code can_submit}·{@code blocked_reason}으로 알린다({@link AdvWeekState#leaderSubmitBlockedReason}).
 *
 * <p>날짜 판정은 {@link Clock}(Asia/Seoul)의 오늘로 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdvLeaderWeekQueryService {

    private final LeaderGroupAccess leaderGroupAccess;
    private final SeasonQueryService seasonQueryService;
    private final SeasonWeekRepository weekRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final SubmissionItemRepository itemRepository;
    private final SubmissionEvidenceRepository evidenceRepository;
    private final AdvRosterPolicy rosterPolicy;
    private final SubmissionEvidenceStorage evidenceStorage;
    private final Clock clock;

    /** 담당 팀이 아니면 403, 주차가 없거나 다른 반기 주차면 404다. 팀 검사를 먼저 해 다른 팀이 있는지 알려 주지 않는다. */
    public AdvLeaderWeekResponse getWeek(Long adminId, Long groupId, Long weekId) {
        ActivityGroup team = leaderGroupAccess.advTeam(adminId, groupId);
        SeasonWeek selected = weekRepository.findById(weekId)
                .filter(week -> week.getActivitySeasonId().equals(team.getActivitySeasonId()))
                .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));
        ActivitySeason season = seasonQueryService.findSeason(team.getActivitySeasonId());
        StoredSeasonSchedule stored = seasonQueryService.load(season);
        SeasonSchedule schedule = stored.schedule();
        Week week = schedule.weeks().stream().filter(w -> w.weekNo() == selected.getWeekNo()).findFirst()
                .orElseThrow();
        LocalDate today = LocalDate.now(clock);
        AdvWeekState state = AdvWeekState.of(season, schedule, week, today);

        Optional<AttendanceSubmission> submission =
                submissionRepository.findByGroupIdAndWeekIdAndRoundNoIsNull(groupId, weekId);
        AttendanceSubmission.Status status = submission.map(AttendanceSubmission::getStatus).orElse(null);
        Map<Long, AttendanceRecord.Status> items = submission
                .map(s -> itemRepository.findBySubmissionId(s.getId()).stream()
                        .collect(Collectors.toMap(SubmissionItem::getEnrollmentId, SubmissionItem::getStatus)))
                .orElse(Map.of());
        ErrorCode blocked = state.leaderSubmitBlockedReason(week.startDate().isAfter(today), status);

        return new AdvLeaderWeekResponse(
                new AdvLeaderWeekResponse.Group(team.getId(), team.getName(), team.getTrack()),
                new AdvLeaderWeekResponse.Week(weekId, week.weekNo(), schedule.activityWeekNos(week.weekNo()).adv(),
                        week.periodType(), week.periodWeekNo(), week.startDate(), week.endDate(), week.isVoid(),
                        week.contains(today), state.closed()),
                blocked == null, blocked == null ? null : blocked.getCode(), AdvWeekState.LEADER_STATUSES,
                toSubmission(submission.orElse(null), week),
                rosterPolicy.membersOf(List.of(team.getId())).getOrDefault(team.getId(), List.of()).stream()
                        .map(row -> toMember(row, items.get(row.getEnrollmentId()))).toList(),
                toEvidences(submission.orElse(null)));
    }

    private AdvLeaderWeekResponse.Submission toSubmission(AttendanceSubmission submission, Week week) {
        if (submission == null) {
            return new AdvLeaderWeekResponse.Submission(null, null, null, null, null);
        }
        return new AdvLeaderWeekResponse.Submission(submission.getId(), submission.getStatus(),
                submission.getVersion(), withOffset(submission.getSubmittedAt()),
                AdvWeekState.isLateSubmission(submission.getSubmittedAt(), week.endDate()));
    }

    private static AdvLeaderWeekResponse.Member toMember(TeamMemberRow row, AttendanceRecord.Status itemStatus) {
        return new AdvLeaderWeekResponse.Member(row.getEnrollmentId(), row.getMemberId(), row.getName(),
                row.getNameSuffix(), row.getTerm(), itemStatus == null ? null : new AdvLeaderWeekResponse.Item(itemStatus));
    }

    private AdvLeaderWeekResponse.Evidences toEvidences(AttendanceSubmission submission) {
        if (submission == null) {
            return new AdvLeaderWeekResponse.Evidences(null, null);
        }
        Map<SubmissionEvidence.EvidenceType, SubmissionEvidence> current = evidenceRepository
                .findBySubmissionIdAndReplacedAtIsNull(submission.getId()).stream()
                .collect(Collectors.toMap(SubmissionEvidence::getEvidenceType, Function.identity()));
        return new AdvLeaderWeekResponse.Evidences(toEvidence(current.get(SubmissionEvidence.EvidenceType.PHOTO)),
                toEvidence(current.get(SubmissionEvidence.EvidenceType.PDF)));
    }

    private AdvLeaderWeekResponse.Evidence toEvidence(SubmissionEvidence evidence) {
        if (evidence == null) {
            return null;
        }
        S3Service.PresignedUrl url = evidenceStorage.presign(evidence);
        return new AdvLeaderWeekResponse.Evidence(evidence.getId(), evidence.getContentType(), evidence.getFileSize(),
                url.url(), url.expiresAt());
    }

    /** 저장된 시각은 Asia/Seoul 기준이다. 오프셋을 붙여 준다. */
    private OffsetDateTime withOffset(LocalDateTime dateTime) {
        return dateTime == null ? null : dateTime.atZone(clock.getZone()).toOffsetDateTime();
    }
}
