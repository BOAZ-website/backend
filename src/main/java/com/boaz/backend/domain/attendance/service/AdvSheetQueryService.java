package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.AdvDashboardResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvSheetResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvWeekSheetResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Activity;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * ADV 출석부 조회(ATT-41). 조회만으로 출석부나 기록을 만들지 않는다. 입력 구간, 마감 뒤 미제출 결석, 직접 입력 가능 여부는
 * {@link AdvWeekState}, 팀원은 {@link AdvRosterPolicy}가 정한다.
 *
 * <p>날짜 판정(이번 주, 마감, 미래)은 {@link Clock}(Asia/Seoul)의 오늘로 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdvSheetQueryService {

    /** 부문(enum 선언 순서) → 이름. 이름은 같은 반기·부문 안에서 겹치지 않는다. */
    private static final Comparator<ActivityGroup> TEAM_ORDER = Comparator
            .comparing(ActivityGroup::getTrack).thenComparing(ActivityGroup::getName);

    private final SeasonQueryService seasonQueryService;
    private final SeasonWeekRepository weekRepository;
    private final ActivityGroupRepository groupRepository;
    private final AttendanceSessionRepository sessionRepository;
    private final AttendanceRecordRepository recordRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final AdvRosterPolicy rosterPolicy;
    private final Clock clock;

    /** {@code weekId}가 있으면 그 주차 하나({@code seasonId}는 보지 않음), 없으면 {@code seasonId} 반기의 전체 주차를 준다. */
    public AdvSheetResponse getSheet(Long seasonId, Long weekId) {
        if (weekId != null) {
            return weekSheet(weekId);
        }
        if (seasonId == null) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        return dashboard(seasonId);
    }

    // ── 주차 조회 ──────────────────────────────────────────────────

    private AdvWeekSheetResponse weekSheet(Long weekId) {
        SeasonWeek selected = weekRepository.findById(weekId)
                .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));
        ActivitySeason season = seasonQueryService.findSeason(selected.getActivitySeasonId());
        StoredSeasonSchedule stored = seasonQueryService.load(season);
        SeasonSchedule schedule = stored.schedule();
        Week week = schedule.weeks().stream().filter(w -> w.weekNo() == selected.getWeekNo()).findFirst()
                .orElseThrow();
        LocalDate today = LocalDate.now(clock);
        AdvWeekState state = AdvWeekState.of(season, schedule, week, today);

        List<ActivityGroup> teams = teamsOf(season.getId());
        Sheet sheet = load(teams, List.of(weekId));
        Map<Long, Integer> remoteCounts = remoteCounts(stored, teams, week.weekNo());
        Integer activityWeekNo = schedule.activityWeekNos(week.weekNo()).adv();

        return new AdvWeekSheetResponse(new BaseSheetResponse.Season(season.getId(), season.getStatus()),
                new AdvWeekSheetResponse.Week(weekId, week.weekNo(), week.periodType(), week.periodWeekNo(),
                        week.startDate(), week.endDate(), week.isVoid(), week.contains(today), state.closed()),
                season.getAdvLeaderEntryFromWeekNo(),
                schedule.weekOfAdvActivityNo(season.getAdvLeaderEntryFromWeekNo())
                        .map(w -> new AdvWeekSheetResponse.EntryWeek(stored.stored(w.weekNo()).getId(), w.weekNo()))
                        .orElse(null),
                state.entryMode(), AttendanceSession.ActivityType.ADV.allowedStatuses(),
                teams.stream().map(team -> toTeam(team, new TeamWeekKey(team.getId(), weekId), sheet, season, state,
                        week.endDate(), activityWeekNo, remoteCounts.getOrDefault(team.getId(), 0))).toList());
    }

    private AdvWeekSheetResponse.Team toTeam(ActivityGroup team, TeamWeekKey key, Sheet sheet, ActivitySeason season,
                                             AdvWeekState state, LocalDate weekEndDate, Integer activityWeekNo,
                                             int remoteCount) {
        AttendanceSession session = sheet.sessions().get(key);
        AttendanceSubmission submission = sheet.submissions().get(key);
        AttendanceSubmission.Status submissionStatus = submission == null ? null : submission.getStatus();
        Map<Long, AttendanceRecord> records = sheet.recordsOf(key);
        List<TeamMemberRow> roster = sheet.members().getOrDefault(team.getId(), List.of());

        List<AdvWeekSheetResponse.Member> members = roster.stream().map(row -> {
            AttendanceRecord record = records.get(row.getEnrollmentId());
            AttendanceRecord.Status status = record == null ? null : record.getStatus();
            boolean target = AdvRosterPolicy.isTarget(row, weekEndDate);
            return new AdvWeekSheetResponse.Member(row.getEnrollmentId(), row.getMemberId(), row.getName(),
                    row.getNameSuffix(), row.getTerm(), row.getIsOnLeave(), row.getParallelQuitOn(),
                    BaseRecordCommandService.toRecord(record),
                    state.effectiveStatus(status, submissionStatus, target),
                    state.isMissingSubmission(status, submissionStatus, target));
        }).toList();
        BaseSheetResponse.Summary summary = summary(records, roster);
        int missing = (int) members.stream().filter(AdvWeekSheetResponse.Member::isMissingSubmission).count();
        ErrorCode blocked = AdvWeekState.directEditBlockedReason(season.getStatus(),
                submissionStatus == AttendanceSubmission.Status.PENDING);

        return new AdvWeekSheetResponse.Team(team.getId(), team.getName(), team.getTrack(), activityWeekNo,
                new AdvWeekSheetResponse.Session(session == null ? null : session.getId(), null),
                toSubmission(submission), blocked == null, blocked == null ? null : blocked.getCode(),
                isTeamRemote(records, roster, weekEndDate), remoteCount,
                new AdvWeekSheetResponse.Summary(summary.totalCount(), summary.recordedCount(),
                        summary.unrecordedCount(), missing, summary.statusCounts()),
                members);
    }

    private AdvWeekSheetResponse.Submission toSubmission(AttendanceSubmission submission) {
        if (submission == null) {
            return new AdvWeekSheetResponse.Submission(null, null, null, null);
        }
        return new AdvWeekSheetResponse.Submission(submission.getId(), submission.getStatus(),
                submission.getVersion(), withOffset(submission.getSubmittedAt()));
    }

    /** 저장된 시각은 Asia/Seoul 기준이다. 오프셋을 붙여 준다. */
    private OffsetDateTime withOffset(LocalDateTime dateTime) {
        return dateTime == null ? null : dateTime.atZone(clock.getZone()).toOffsetDateTime();
    }

    /** 팀 id → 반기 처음부터 {@code untilWeekNo} 주차까지 팀 비대면 횟수. 없는 팀은 결과에 없다. */
    private Map<Long, Integer> remoteCounts(StoredSeasonSchedule stored, List<ActivityGroup> teams, int untilWeekNo) {
        if (teams.isEmpty()) {
            return Map.of();
        }
        Set<Long> weekIds = stored.weeks().stream().filter(w -> w.getWeekNo() <= untilWeekNo).map(SeasonWeek::getId)
                .collect(Collectors.toSet());
        return recordRepository.findRemoteTeamWeeks(idsOf(teams)).stream()
                .filter(remote -> weekIds.contains(remote.getWeekId()))
                .collect(Collectors.toMap(AttendanceRecordRepository.TeamWeek::getGroupId, remote -> 1, Integer::sum));
    }

    // ── 전체 주차 대시보드 ─────────────────────────────────────────

    private AdvDashboardResponse dashboard(Long seasonId) {
        ActivitySeason season = seasonQueryService.findSeason(seasonId);
        StoredSeasonSchedule stored = seasonQueryService.load(season);
        SeasonSchedule schedule = stored.schedule();
        LocalDate today = LocalDate.now(clock);
        List<Column> columns = schedule.weeks().stream()
                .map(week -> new Column(stored.stored(week.weekNo()).getId(), week,
                        AdvWeekState.of(season, schedule, week, today), isBeforeAdvStart(schedule, week)))
                .toList();

        List<ActivityGroup> teams = teamsOf(seasonId);
        Sheet sheet = load(teams, columns.stream().map(Column::weekId).toList());
        // 행 정렬은 backend-docs#37에서 정한다. 그 전까지 주차 조회와 같은 순서(팀 → 팀원)로 준다.
        List<AdvDashboardResponse.Row> rows = teams.stream()
                .flatMap(team -> sheet.members().getOrDefault(team.getId(), List.of()).stream()
                        .map(member -> toRow(team, member, columns, sheet)))
                .toList();

        return new AdvDashboardResponse(new BaseSheetResponse.Season(season.getId(), season.getStatus()),
                AttendanceSession.ActivityType.ADV.allowedStatuses(),
                columns.stream().map(column -> {
                    Week week = column.week();
                    return new AdvDashboardResponse.Week(column.weekId(), week.weekNo(),
                            schedule.activityWeekNos(week.weekNo()).adv(), week.periodType(), week.periodWeekNo(),
                            week.startDate(), week.endDate(), week.isVoid(), column.state().closed(),
                            week.startDate().isAfter(today));
                }).toList(), rows);
    }

    /** 대시보드의 열 하나. */
    private record Column(Long weekId, Week week, AdvWeekState state, boolean beforeAdvStart) {
    }

    private static boolean isBeforeAdvStart(SeasonSchedule schedule, Week week) {
        return schedule.firstWeek(Activity.ADV).map(first -> week.weekNo() < first.weekNo()).orElse(true);
    }

    private static AdvDashboardResponse.Row toRow(ActivityGroup team, TeamMemberRow member, List<Column> columns,
                                                  Sheet sheet) {
        List<AdvDashboardResponse.Cell> cells = columns.stream().map(column -> {
            if (column.beforeAdvStart()) {
                return new AdvDashboardResponse.Cell(column.weekId(), null, null, false, null);
            }
            TeamWeekKey key = new TeamWeekKey(team.getId(), column.weekId());
            AttendanceRecord record = sheet.recordsOf(key).get(member.getEnrollmentId());
            AttendanceRecord.Status status = record == null ? null : record.getStatus();
            AttendanceSubmission submission = sheet.submissions().get(key);
            AttendanceSubmission.Status submissionStatus = submission == null ? null : submission.getStatus();
            boolean target = AdvRosterPolicy.isTarget(member, column.week().endDate());
            return new AdvDashboardResponse.Cell(column.weekId(), status,
                    column.state().effectiveStatus(status, submissionStatus, target),
                    column.state().isMissingSubmission(status, submissionStatus, target), submissionStatus);
        }).toList();
        return new AdvDashboardResponse.Row(member.getEnrollmentId(), member.getMemberId(), member.getName(),
                member.getNameSuffix(), member.getTerm(), member.getIsOnLeave(), member.getParallelQuitOn(),
                team.getId(), team.getName(), team.getTrack(), cells);
    }

    // ── 공통 ──────────────────────────────────────────────────────

    private record TeamWeekKey(Long groupId, Long weekId) {
    }

    /**
     * 팀들의 주차별 출석부·기록·제출과 팀원.
     *
     * @param records 팀·주차 → 등록 id → 기록
     */
    private record Sheet(Map<Long, List<TeamMemberRow>> members, Map<TeamWeekKey, AttendanceSession> sessions,
                         Map<TeamWeekKey, Map<Long, AttendanceRecord>> records,
                         Map<TeamWeekKey, AttendanceSubmission> submissions) {

        Map<Long, AttendanceRecord> recordsOf(TeamWeekKey key) {
            return records.getOrDefault(key, Map.of());
        }
    }

    private Sheet load(List<ActivityGroup> teams, List<Long> weekIds) {
        if (teams.isEmpty()) {
            return new Sheet(Map.of(), Map.of(), Map.of(), Map.of());
        }
        List<Long> groupIds = idsOf(teams);
        Map<TeamWeekKey, AttendanceSession> sessions = sessionRepository
                .findByGroupIdInAndWeekIdIn(groupIds, weekIds).stream()
                .collect(Collectors.toMap(s -> new TeamWeekKey(s.getGroupId(), s.getWeekId()), Function.identity()));
        Map<Long, TeamWeekKey> keyBySession = sessions.entrySet().stream()
                .collect(Collectors.toMap(e -> e.getValue().getId(), Map.Entry::getKey));
        Map<TeamWeekKey, Map<Long, AttendanceRecord>> records = keyBySession.isEmpty() ? Map.of()
                : recordRepository.findBySessionIdIn(keyBySession.keySet()).stream()
                .collect(Collectors.groupingBy(r -> keyBySession.get(r.getSessionId()),
                        Collectors.toMap(AttendanceRecord::getEnrollmentId, Function.identity())));
        Map<TeamWeekKey, AttendanceSubmission> submissions = submissionRepository
                .findByGroupIdInAndWeekIdInAndRoundNoIsNull(groupIds, weekIds).stream()
                .collect(Collectors.toMap(s -> new TeamWeekKey(s.getGroupId(), s.getWeekId()), Function.identity()));
        return new Sheet(rosterPolicy.membersOf(groupIds), sessions, records, submissions);
    }

    private List<ActivityGroup> teamsOf(Long seasonId) {
        return groupRepository.findLiveBySeason(seasonId).stream()
                .filter(group -> group.getGroupType() == ActivityGroup.GroupType.ADV_TEAM).sorted(TEAM_ORDER).toList();
    }

    private static List<Long> idsOf(List<ActivityGroup> teams) {
        return teams.stream().map(ActivityGroup::getId).toList();
    }

    /**
     * 비대면 기록이 한 명이라도 있으면 팀 비대면이다. 배정 전 주차에 적은 그 팀원의 기록은 이 팀의 활동이 아니라 보지 않고,
     * 지금은 팀원이 아닌 회원의 기록은 본다. 누적 횟수({@link AttendanceRecordRepository#findRemoteTeamWeeks})와 같은
     * 기준이다. ADV 입력(ATT-42) 응답도 쓴다.
     *
     * @param records 그 팀·주차의 등록 id → 기록
     */
    static boolean isTeamRemote(Map<Long, AttendanceRecord> records, List<TeamMemberRow> roster,
                                LocalDate weekEndDate) {
        Set<Long> beforeAssignment = roster.stream()
                .filter(row -> AdvRosterPolicy.isBeforeAssignment(row.getAssignedOn(), weekEndDate))
                .map(TeamMemberRow::getEnrollmentId).collect(Collectors.toSet());
        return records.entrySet().stream().anyMatch(e -> e.getValue().getStatus() == AttendanceRecord.Status.REMOTE
                && !beforeAssignment.contains(e.getKey()));
    }

    /** 팀원 기준. 팀원이 아닌 등록의 기록(예: 해제한 회원)은 세지 않는다. ADV 입력(ATT-42) 응답도 쓴다. */
    static BaseSheetResponse.Summary summary(Map<Long, AttendanceRecord> records, List<TeamMemberRow> roster) {
        return BaseSheetQueryService.summary(records, roster.stream().map(TeamMemberRow::getEnrollmentId).toList(),
                AttendanceSession.ActivityType.ADV);
    }
}
