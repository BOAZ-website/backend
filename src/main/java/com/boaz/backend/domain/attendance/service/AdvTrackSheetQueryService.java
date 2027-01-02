package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.AdvTrackSheetResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.RosterRow;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.service.AdvSheetLoader.Sheet;
import com.boaz.backend.domain.attendance.service.AdvSheetLoader.TeamWeekKey;
import com.boaz.backend.domain.attendance.service.AdvSheetLoader.TrackWeekKey;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * ADV 부문 출석 현황 조회(ATT-85). 팀이 없는 회원도 나온다. 조회만으로 출석부나 기록을 만들지 않는다.
 *
 * <p>부문 입력 주차의 칸은 부문 출석부, 팀 입력 주차의 칸은 지금 소속한 이 부문 팀의 출석부를 본다. 팀 입력 주차의 계산은 ATT-41과
 * 같은 {@link AdvWeekState}·{@link AdvRosterPolicy}를 쓴다.
 *
 * <p>날짜 판정(이번 주, 마감)은 {@link Clock}(Asia/Seoul)의 오늘로 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdvTrackSheetQueryService {

    private final SeasonQueryService seasonQueryService;
    private final SeasonWeekRepository weekRepository;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final AdvSheetLoader sheetLoader;
    private final Clock clock;

    /** 조회한 주차 하나. */
    private record Column(Long weekId, Week week, AdvWeekState state) {
    }

    /**
     * {@code weekId}가 있으면 그 주차 하나, 없으면 {@code seasonId} 반기의 전체 주차를 준다. 요청 검사 순서는 BASE 출석부
     * 조회(ATT-37)와 같다.
     */
    public AdvTrackSheetResponse getSheet(Long seasonId, Long weekId, Track track) {
        track.validateNotAll();
        if (seasonId == null && weekId == null) {
            throw new CustomException(ErrorCode.INVALID_PARAMETER);
        }
        SeasonWeek selected = null;
        if (weekId != null) {
            selected = weekRepository.findById(weekId)
                    .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));
            if (seasonId != null && !seasonId.equals(selected.getActivitySeasonId())) {
                throw new CustomException(ErrorCode.INVALID_PARAMETER);
            }
        }
        ActivitySeason season = seasonQueryService.findSeason(
                selected == null ? seasonId : selected.getActivitySeasonId());
        StoredSeasonSchedule stored = seasonQueryService.load(season);
        SeasonSchedule schedule = stored.schedule();
        LocalDate today = LocalDate.now(clock);
        Integer selectedNo = selected == null ? null : selected.getWeekNo();
        List<Column> columns = schedule.weeks().stream()
                .filter(w -> selectedNo == null || w.weekNo() == selectedNo)
                .map(w -> new Column(stored.stored(w.weekNo()).getId(), w,
                        AdvWeekState.of(season, schedule, w, today))).toList();

        List<ActivityGroup> teams = sheetLoader.teamsOf(season.getId()).stream()
                .filter(team -> team.getTrack() == track).toList();
        Sheet sheet = sheetLoader.load(teams, List.of(track),
                columns.stream().collect(Collectors.toMap(Column::weekId, Column::state)));
        Map<Long, ActivityGroup> teamById = teams.stream()
                .collect(Collectors.toMap(ActivityGroup::getId, Function.identity()));
        // ADV 회원은 부문마다 한 팀에만 속한다.
        Map<Long, TeamMemberRow> membershipByEnrollment = sheet.members().values().stream().flatMap(List::stream)
                .collect(Collectors.toMap(TeamMemberRow::getEnrollmentId, Function.identity(), (a, b) -> a));

        List<AdvTrackSheetResponse.Row> rows = enrollmentRepository
                .findTrackRoster(season.getId(), MemberEnrollment.SeasonRole.ADV, track).stream()
                .sorted(BaseSheetQueryService.rowOrder(track))
                .map(row -> toRow(row, track, membershipByEnrollment.get(row.enrollment().getId()), teamById, columns,
                        sheet)).toList();

        return new AdvTrackSheetResponse(new BaseSheetResponse.Season(season.getId(), season.getStatus()), track,
                AttendanceSession.ActivityType.ADV.allowedStatuses(),
                columns.stream().map(column -> toWeek(column, season, schedule, today, rows)).toList(), rows);
    }

    private static AdvTrackSheetResponse.Row toRow(RosterRow row, Track track, TeamMemberRow membership,
                                                   Map<Long, ActivityGroup> teamById, List<Column> columns,
                                                   Sheet sheet) {
        Long enrollmentId = row.enrollment().getId();
        ActivityGroup team = membership == null ? null : teamById.get(membership.getGroupId());
        boolean parallel = BaseSheetQueryService.isParallel(row, track);
        return new AdvTrackSheetResponse.Row(enrollmentId, row.member().getId(), row.member().getName(),
                row.member().getNameSuffix(), row.member().getTerm(), parallel, row.enrollment().getIsOnLeave(),
                parallel ? row.enrollment().getParallelQuitOn() : null,
                team == null ? null : team.getId(), team == null ? null : team.getName(),
                columns.stream().map(column -> column.state().isTrackEntry()
                        ? trackCell(column, sheet.recordsOf(new TrackWeekKey(track, column.weekId())).get(enrollmentId))
                        : teamCell(column, membership, sheet)).toList());
    }

    /** 부문 입력 주차의 칸. 마감 뒤에 기록이 없어도 결석으로 계산하지 않고, 팀장 제출도 없다. */
    private static AdvTrackSheetResponse.Cell trackCell(Column column, AttendanceRecord record) {
        return new AdvTrackSheetResponse.Cell(column.weekId(), BaseRecordCommandService.toRecord(record),
                record == null ? null : record.getStatus(), false, null);
    }

    /** 팀 입력 주차의 칸. 이 부문에 팀이 없으면 비어 있고 결석이 아니다. */
    private static AdvTrackSheetResponse.Cell teamCell(Column column, TeamMemberRow membership, Sheet sheet) {
        if (membership == null) {
            return new AdvTrackSheetResponse.Cell(column.weekId(), null, null, false, null);
        }
        TeamWeekKey key = new TeamWeekKey(membership.getGroupId(), column.weekId());
        AttendanceRecord record = sheet.recordsOf(key).get(membership.getEnrollmentId());
        AttendanceRecord.Status status = record == null ? null : record.getStatus();
        AttendanceSubmission submission = sheet.submissions().get(key);
        AttendanceSubmission.Status submissionStatus = submission == null ? null : submission.getStatus();
        boolean target = AdvRosterPolicy.isTarget(membership, column.week().endDate());
        return new AdvTrackSheetResponse.Cell(column.weekId(), BaseRecordCommandService.toRecord(record),
                column.state().effectiveStatus(status, submissionStatus, target),
                column.state().isMissingSubmission(status, submissionStatus, target), submissionStatus);
    }

    private static AdvTrackSheetResponse.Week toWeek(Column column, ActivitySeason season, SeasonSchedule schedule,
                                                     LocalDate today, List<AdvTrackSheetResponse.Row> rows) {
        Week week = column.week();
        ErrorCode blocked = column.state().trackEditBlockedReason(season.getStatus());
        List<AttendanceRecord.Status> statuses = rows.stream().flatMap(row -> row.cells().stream())
                .filter(cell -> cell.weekId().equals(column.weekId()) && cell.record() != null)
                .map(cell -> cell.record().status()).toList();
        return new AdvTrackSheetResponse.Week(column.weekId(), week.weekNo(),
                schedule.activityWeekNos(week.weekNo()).adv(), week.periodType(), week.periodWeekNo(),
                week.startDate(), week.endDate(), week.isVoid(), week.contains(today), column.state().closed(),
                column.state().entryMode(), blocked == null, blocked == null ? null : blocked.getCode(),
                BaseSheetQueryService.summary(statuses, rows.size(), AttendanceSession.ActivityType.ADV));
    }
}
