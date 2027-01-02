package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.RosterRow;
import com.boaz.backend.domain.attendance.repository.SeasonBaseWeekdayRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * BASE 출석부 조회(ATT-37). 조회만으로 출석부나 기록을 만들지 않는다. 출석부가 없는 주차는 {@code session_id}가 null이고
 * 진행일은 반기의 부문 활동 요일로 계산한다.
 *
 * <p>날짜 판정(이번 주, 마감)은 {@link Clock}(Asia/Seoul)의 오늘로 하고, 주차 목록(ATT-08)과 같은 계산을 쓴다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BaseSheetQueryService {

    /** 병행 아님 → 기수 내림차순 → 이름 → 동명이인 표시(NULL 먼저). ADV 부문 출석 현황(ATT-85)도 쓴다. */
    static Comparator<RosterRow> rowOrder(Track track) {
        return Comparator.comparing((RosterRow r) -> isParallel(r, track))
                .thenComparing(r -> r.member().getTerm(), Comparator.reverseOrder())
                .thenComparing(r -> r.member().getName())
                .thenComparing(r -> r.member().getNameSuffix(), Comparator.nullsFirst(Comparator.naturalOrder()));
    }

    private final SeasonQueryService seasonQueryService;
    private final SeasonWeekRepository weekRepository;
    private final SeasonBaseWeekdayRepository weekdayRepository;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final AttendanceSessionRepository sessionRepository;
    private final AttendanceRecordRepository recordRepository;
    private final Clock clock;

    /**
     * {@code weekId}가 있으면 그 주차 하나, 없으면 {@code seasonId} 반기의 전체 주차를 준다. 요청만으로 판정하는 400을
     * 먼저 보고, 반기 불일치 400은 주차를 읽은 뒤에 본다.
     */
    public BaseSheetResponse getSheet(Long seasonId, Long weekId, Track track) {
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
        Integer selectedNo = selected == null ? null : selected.getWeekNo();
        List<Week> weeks = schedule.weeks().stream()
                .filter(w -> selectedNo == null || w.weekNo() == selectedNo).toList();

        Map<Long, AttendanceSession> sessionByWeek = sessionsByWeek(stored, weeks, track);
        Map<Long, Map<Long, AttendanceRecord>> recordsByWeek = recordsByWeek(sessionByWeek);
        List<RosterRow> roster = enrollmentRepository.findTrackRoster(season.getId(),
                        MemberEnrollment.SeasonRole.BASE, track).stream()
                .sorted(rowOrder(track)).toList();
        List<BaseSheetResponse.Row> rows = roster.stream()
                .map(row -> toRow(row, track, weeks, stored, recordsByWeek)).toList();

        DayOfWeek weekday = weekdayRepository.findByActivitySeasonId(season.getId()).stream()
                .filter(w -> w.getTrack() == track).map(SeasonBaseWeekday::getDayOfWeek).findFirst().orElse(null);
        LocalDate today = LocalDate.now(clock);
        List<BaseSheetResponse.Week> weekResponses = weeks.stream().map(week -> {
            Long id = stored.stored(week.weekNo()).getId();
            Integer activityWeekNo = schedule.activityWeekNos(week.weekNo()).base();
            ErrorCode blocked = BaseWeekState.of(season.getStatus(), schedule, week).blockedReason();
            AttendanceSession session = sessionByWeek.get(id);
            return new BaseSheetResponse.Week(id, week.weekNo(), activityWeekNo, week.periodType(),
                    week.periodWeekNo(), week.startDate(), week.endDate(), week.isVoid(), week.contains(today),
                    today.isAfter(week.endDate()),
                    new BaseSheetResponse.Session(session == null ? null : session.getId(),
                            heldOn(session, week, activityWeekNo, weekday)),
                    blocked == null, blocked == null ? null : blocked.getCode(),
                    summary(recordsByWeek.getOrDefault(id, Map.of()), idsOf(roster),
                            AttendanceSession.ActivityType.BASE));
        }).toList();

        return new BaseSheetResponse(new BaseSheetResponse.Season(season.getId(), season.getStatus()), track,
                AttendanceSession.ActivityType.BASE.allowedStatuses(), weekResponses, rows);
    }

    private Map<Long, AttendanceSession> sessionsByWeek(StoredSeasonSchedule stored, List<Week> weeks, Track track) {
        List<Long> weekIds = weeks.stream().map(w -> stored.stored(w.weekNo()).getId()).toList();
        return sessionRepository.findByActivityTypeAndTrackAndWeekIdIn(AttendanceSession.ActivityType.BASE, track,
                        weekIds).stream()
                .collect(Collectors.toMap(AttendanceSession::getWeekId, Function.identity()));
    }

    /** 주차 id → 등록 id → 기록. BASE 출석부에는 게스트 기록이 없다. */
    private Map<Long, Map<Long, AttendanceRecord>> recordsByWeek(Map<Long, AttendanceSession> sessionByWeek) {
        if (sessionByWeek.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> weekBySession = sessionByWeek.values().stream()
                .collect(Collectors.toMap(AttendanceSession::getId, AttendanceSession::getWeekId));
        return recordRepository.findBySessionIdIn(weekBySession.keySet()).stream()
                .filter(r -> r.getEnrollmentId() != null)
                .collect(Collectors.groupingBy(r -> weekBySession.get(r.getSessionId()),
                        Collectors.toMap(AttendanceRecord::getEnrollmentId, Function.identity())));
    }

    /** 출석부가 있으면 저장값, 없으면 BASE 활동 주차에만 부문 요일 날짜. */
    private static LocalDate heldOn(AttendanceSession session, Week week, Integer activityWeekNo,
                                    DayOfWeek weekday) {
        if (session != null) {
            return session.getHeldOn();
        }
        if (activityWeekNo == null || weekday == null) {
            return null;
        }
        return week.dateOf(weekday).orElse(null);
    }

    private static BaseSheetResponse.Row toRow(RosterRow row, Track track, List<Week> weeks,
                                               StoredSeasonSchedule stored,
                                               Map<Long, Map<Long, AttendanceRecord>> recordsByWeek) {
        Long enrollmentId = row.enrollment().getId();
        List<BaseSheetResponse.Cell> cells = weeks.stream().map(week -> {
            Long weekId = stored.stored(week.weekNo()).getId();
            AttendanceRecord record = recordsByWeek.getOrDefault(weekId, Map.of()).get(enrollmentId);
            return new BaseSheetResponse.Cell(weekId, record == null ? null : new BaseSheetResponse.Record(
                    record.getId(), record.getStatus(), record.getSource(), record.getVersion()));
        }).toList();
        boolean parallel = isParallel(row, track);
        return new BaseSheetResponse.Row(enrollmentId, row.member().getId(), row.member().getName(),
                row.member().getNameSuffix(), row.member().getTerm(), parallel, row.enrollment().getIsOnLeave(),
                parallel ? row.enrollment().getParallelQuitOn() : null, cells);
    }

    /** 병행 부문이 이 부문인 행. 회원 부문을 나중에 고쳐 두 부문이 같아져도 병행으로 본다. */
    static boolean isParallel(RosterRow row, Track track) {
        return row.enrollment().getParallelTrack() == track;
    }

    static List<Long> idsOf(List<RosterRow> roster) {
        return roster.stream().map(row -> row.enrollment().getId()).toList();
    }

    /**
     * 명단 인원 기준. 명단에 없는 등록의 기록(예: 부문을 바꾼 회원)은 세지 않는다. BASE 입력(ATT-38) 응답과 ADV
     * 출석부(ATT-41·42)도 쓴다.
     */
    static BaseSheetResponse.Summary summary(Map<Long, AttendanceRecord> records, List<Long> roster,
                                             AttendanceSession.ActivityType activityType) {
        return summary(roster.stream().map(records::get).filter(Objects::nonNull).map(AttendanceRecord::getStatus)
                .toList(), roster.size(), activityType);
    }

    /** {@code recorded}는 명단 회원의 기록 상태다. 기록이 여러 출석부에 나뉜 ADV 부문 출석 현황(ATT-85)이 바로 쓴다. */
    static BaseSheetResponse.Summary summary(List<AttendanceRecord.Status> recorded, int rosterSize,
                                             AttendanceSession.ActivityType activityType) {
        Map<AttendanceRecord.Status, Long> counts = recorded.stream()
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        List<BaseSheetResponse.StatusCount> statusCounts = activityType.allowedStatuses().stream()
                .filter(counts::containsKey)
                .map(status -> new BaseSheetResponse.StatusCount(status, counts.get(status).intValue())).toList();
        return new BaseSheetResponse.Summary(rosterSize, recorded.size(), rosterSize - recorded.size(), statusCounts);
    }
}
