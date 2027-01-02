package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository.ParallelRecord;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.EnrollmentGroup;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Activity;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 병행 부문의 결석 횟수와 연속 결석(ATT-72 병행 결석 규칙). 재병행 금지(ATT-19·21)가 쓰고, 점수 집계(ATT-72)도 이 계산을
 * 쓴다. BASE 병행은 병행 부문의 BASE 출석부, ADV 병행은 부문 입력 주차면 병행 부문의 부문 출석부, 팀 입력 주차면
 * 병행 부문 팀의 출석부를 본다.
 *
 * <ul>
 *     <li>결석은 {@code EXCUSED_ABSENCE}, {@code UNEXCUSED_ABSENCE}, 마감 뒤 미제출({@link AdvWeekState})이다.
 *     {@code APPROVED_ABSENCE}와 무단지각 환산 결석은 세지 않는다. 등록 하나, 곧 반기 하나 안에서만 센다.</li>
 *     <li>연속은 출석 대상 주차만 이어서 본다. 대상 주차는 활동 1주차부터 휴강이 아니면서 마감됐거나 공식 기록이 있는
 *     주차다. ADV는 공식 기록이 있는 휴강 주차도 넣는다. 마감됐지만 기록이 없는 주차(BASE 미기록, ADV 부문 입력 주차의
 *     미기록, 승인 대기 제출)는 대상이지만 결석이 아니라서 연속을 끊는다.</li>
 *     <li>휴동한 등록은 결석을 세지 않는다.</li>
 *     <li>ADV 부문 입력 주차의 기록은 팀 소속과 관계없이 센다. 팀이 없거나 팀을 옮겨도 같다. 기록이 없으면 지금 소속한 병행
 *     부문 팀이 있고 배정 전이 아닐 때만 대상이다.</li>
 *     <li>ADV는 팀 배정일이 든 주차보다 앞 주차에 기록이 없으면 대상에서 뺀다. 공식 기록이 있으면 센다.</li>
 *     <li>병행 포기일부터(당일 포함) 세지 않는다. BASE는 진행일로 본다. ADV 기록에는 날짜가 없어 그 날짜가 든
 *     주차부터 뺀다.</li>
 *     <li>ADV 팀 입력 주차는 지금 소속한 병행 부문 팀만 본다. 병행을 포기한 회원은 소속을 해제한 병행 부문 팀도 보되,
 *     언제까지 팀원이었는지 남지 않으므로 공식 기록이 있는 주차만 센다.</li>
 * </ul>
 *
 * <p>결석 조건에 해당해도 불가항력으로 인정한 포기({@code FORCE_MAJEURE})면 감점하지 않는다. 그 판정은 호출하는 쪽이 한다.
 */
@Component
@RequiredArgsConstructor
class ParallelAbsenceCalculator {

    /** 연속 결석 기준. 점수 규칙 버전에서 바꾸지 않는 고정값이다. */
    static final int CONSECUTIVE_LIMIT = 4;

    /** 총 결석 기준. 점수 규칙 버전에서 바꾸지 않는 고정값이다. */
    static final int TOTAL_LIMIT = 6;

    /**
     * 병행 부문의 결석.
     *
     * @param totalCount    총 결석 수
     * @param longestStreak 가장 긴 연속 결석 수
     */
    record ParallelAbsence(int totalCount, int longestStreak) {

        /** 병행 결석 조건(연속 4주 또는 총 6회 이상)에 해당하는지. */
        boolean isExceeded() {
            return longestStreak >= CONSECUTIVE_LIMIT || totalCount >= TOTAL_LIMIT;
        }
    }

    private enum WeekResult { ABSENT, NOT_ABSENT, NOT_TARGET }

    /** {@code groupId}가 null이면 부문 출석부다. */
    private record TeamWeek(Long groupId, Long weekId) {
    }

    private final SeasonQueryService seasonQueryService;
    private final AttendanceRecordRepository recordRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final GroupMembershipRepository membershipRepository;
    private final Clock clock;

    /** 등록 id → 결석. {@code enrollments}는 모두 {@code season}의 병행 등록({@code parallel_track} 있음)이다. */
    Map<Long, ParallelAbsence> calculate(ActivitySeason season, Collection<MemberEnrollment> enrollments) {
        if (enrollments.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = enrollments.stream().map(MemberEnrollment::getId).toList();
        StoredSeasonSchedule stored = seasonQueryService.load(season);
        Map<Long, List<ParallelRecord>> records = recordRepository.findParallelRecords(ids).stream()
                .collect(Collectors.groupingBy(ParallelRecord::getEnrollmentId));
        Map<Long, Map<Long, EnrollmentGroup>> teams = currentParallelTeams(enrollments);
        Map<TeamWeek, AttendanceSubmission.Status> submissions = submissionsOf(teams, stored);
        LocalDate today = LocalDate.now(clock);

        return enrollments.stream().collect(Collectors.toMap(MemberEnrollment::getId, enrollment -> {
            if (enrollment.getIsOnLeave()) {
                return new ParallelAbsence(0, 0);
            }
            List<ParallelRecord> own = records.getOrDefault(enrollment.getId(), List.of());
            return count(enrollment.getSeasonRole() == SeasonRole.BASE
                    ? baseWeeks(stored, enrollment, own, today)
                    : advWeeks(stored, enrollment, own, teams.getOrDefault(enrollment.getId(), Map.of()), submissions,
                    today));
        }));
    }

    private static ParallelAbsence count(List<WeekResult> weeks) {
        int total = 0;
        int streak = 0;
        int longest = 0;
        for (WeekResult week : weeks) {
            switch (week) {
                case ABSENT -> {
                    total++;
                    streak++;
                    longest = Math.max(longest, streak);
                }
                case NOT_ABSENT -> streak = 0;
                case NOT_TARGET -> { }
            }
        }
        return new ParallelAbsence(total, longest);
    }

    private static List<WeekResult> baseWeeks(StoredSeasonSchedule stored, MemberEnrollment enrollment,
                                              List<ParallelRecord> records, LocalDate today) {
        Map<Long, ParallelRecord> byWeek = records.stream()
                .collect(Collectors.toMap(ParallelRecord::getWeekId, Function.identity()));
        return weeksFrom(stored, Activity.BASE).filter(week -> !week.isVoid()).map(week -> {
            ParallelRecord record = byWeek.get(stored.stored(week.weekNo()).getId());
            // 기록이 없는 주차는 결석이 아니라서, 포기일이 든 주차를 넣고 빼는 것이 결과를 바꾸지 않는다.
            if (record != null && isQuit(enrollment, record.getHeldOn())) {
                return WeekResult.NOT_TARGET;
            }
            return resultOf(record == null ? null : record.getStatus(), today.isAfter(week.endDate()));
        }).toList();
    }

    private static List<WeekResult> advWeeks(StoredSeasonSchedule stored, MemberEnrollment enrollment,
                                             List<ParallelRecord> records, Map<Long, EnrollmentGroup> currentTeams,
                                             Map<TeamWeek, AttendanceSubmission.Status> submissions, LocalDate today) {
        Map<TeamWeek, AttendanceRecord.Status> statuses = records.stream().collect(Collectors.toMap(
                r -> new TeamWeek(r.getGroupId(), r.getWeekId()), ParallelRecord::getStatus));
        Set<Long> teams = new TreeSet<>(currentTeams.keySet());
        if (enrollment.getParallelQuitOn() != null) {
            records.stream().map(ParallelRecord::getGroupId).filter(Objects::nonNull).forEach(teams::add);
        }
        List<WeekResult> results = new ArrayList<>();
        weeksFrom(stored, Activity.ADV).filter(week -> !isQuit(enrollment, week.endDate())).forEach(week -> {
            Long weekId = stored.stored(week.weekNo()).getId();
            AdvWeekState state = AdvWeekState.of(stored.season(), stored.schedule(), week, today);
            if (state.isTrackEntry()) {
                AttendanceRecord.Status status = statuses.get(new TeamWeek(null, weekId));
                boolean assigned = currentTeams.values().stream()
                        .anyMatch(team -> !AdvRosterPolicy.isBeforeAssignment(team.getAssignedOn(), week.endDate()));
                results.add(status == null && (week.isVoid() || !assigned) ? WeekResult.NOT_TARGET
                        : resultOf(status, state.closed()));
                return;
            }
            for (Long team : teams) {
                TeamWeek key = new TeamWeek(team, weekId);
                AttendanceRecord.Status status = statuses.get(key);
                EnrollmentGroup current = currentTeams.get(team);
                if (status == null && (week.isVoid() || current == null
                        || AdvRosterPolicy.isBeforeAssignment(current.getAssignedOn(), week.endDate()))) {
                    results.add(WeekResult.NOT_TARGET);
                } else {
                    results.add(resultOf(state.effectiveStatus(status, submissions.get(key), true), state.closed()));
                }
            }
        });
        return results;
    }

    private static WeekResult resultOf(AttendanceRecord.Status status, boolean closed) {
        if (status == null) {
            return closed ? WeekResult.NOT_ABSENT : WeekResult.NOT_TARGET;
        }
        return status == AttendanceRecord.Status.EXCUSED_ABSENCE || status == AttendanceRecord.Status.UNEXCUSED_ABSENCE
                ? WeekResult.ABSENT : WeekResult.NOT_ABSENT;
    }

    /** {@code date}가 병행 포기일 이후(당일 포함)인지. */
    private static boolean isQuit(MemberEnrollment enrollment, LocalDate date) {
        return enrollment.getParallelQuitOn() != null && !date.isBefore(enrollment.getParallelQuitOn());
    }

    private static Stream<Week> weeksFrom(StoredSeasonSchedule stored, Activity activity) {
        int first = stored.schedule().firstWeek(activity).map(Week::weekNo).orElse(Integer.MAX_VALUE);
        return stored.schedule().weeks().stream().filter(week -> week.weekNo() >= first);
    }

    /** 등록 id → 지금 소속한 병행 부문 ADV 팀(id → 소속). */
    private Map<Long, Map<Long, EnrollmentGroup>> currentParallelTeams(Collection<MemberEnrollment> enrollments) {
        Map<Long, MemberEnrollment> advById = enrollments.stream()
                .filter(e -> e.getSeasonRole() == SeasonRole.ADV)
                .collect(Collectors.toMap(MemberEnrollment::getId, Function.identity()));
        if (advById.isEmpty()) {
            return Map.of();
        }
        return membershipRepository.findLiveGroupsOf(advById.keySet()).stream()
                .filter(g -> g.getGroupType() == ActivityGroup.GroupType.ADV_TEAM
                        && g.getTrack() == advById.get(g.getEnrollmentId()).getParallelTrack())
                .collect(Collectors.groupingBy(EnrollmentGroup::getEnrollmentId,
                        Collectors.toMap(EnrollmentGroup::getGroupId, Function.identity())));
    }

    private Map<TeamWeek, AttendanceSubmission.Status> submissionsOf(Map<Long, Map<Long, EnrollmentGroup>> teams,
                                                                     StoredSeasonSchedule stored) {
        Set<Long> groupIds = teams.values().stream().flatMap(own -> own.keySet().stream())
                .collect(Collectors.toSet());
        if (groupIds.isEmpty()) {
            return Map.of();
        }
        return submissionRepository.findByGroupIdInAndWeekIdInAndRoundNoIsNull(groupIds,
                        stored.weeks().stream().map(SeasonWeek::getId).toList()).stream()
                .collect(Collectors.toMap(s -> new TeamWeek(s.getGroupId(), s.getWeekId()),
                        AttendanceSubmission::getStatus));
    }
}
