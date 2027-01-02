package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.global.common.enums.Track;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * ADV 팀들의 주차별 공식 기록·제출과 팀원을 한 번에 읽는다. 팀 출석부 조회(ATT-41)와 부문 출석 현황(ATT-85)이 함께 쓴다.
 *
 * <p>공식 기록은 주차마다 한곳에서만 읽는다. 부문 입력 주차는 부문 출석부, 팀 입력 주차는 팀 출석부다
 * ({@link AdvWeekState#isTrackEntry}).
 */
@Component
@RequiredArgsConstructor
class AdvSheetLoader {

    /** 부문(enum 선언 순서) → 이름. 이름은 같은 반기·부문 안에서 겹치지 않는다. */
    private static final Comparator<ActivityGroup> TEAM_ORDER = Comparator
            .comparing(ActivityGroup::getTrack).thenComparing(ActivityGroup::getName);

    private final ActivityGroupRepository groupRepository;
    private final AttendanceSessionRepository sessionRepository;
    private final AttendanceRecordRepository recordRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final AdvRosterPolicy rosterPolicy;

    record TeamWeekKey(Long groupId, Long weekId) {
    }

    record TrackWeekKey(Track track, Long weekId) {
    }

    /**
     * 팀들의 주차별 출석부·기록·제출과 팀원.
     *
     * @param sessions     팀 출석부. 부문 입력 주차는 없다
     * @param records      팀·주차 → 등록 id → 기록. 부문 입력 주차는 팀 부문의 부문 출석부에서 지금 팀원의 기록만 넣는다
     * @param trackRecords 부문·주차 → 등록 id → 기록. 부문 입력 주차의 부문 출석부 전체. 팀이 없는 회원의 기록도 있다
     */
    record Sheet(Map<Long, List<TeamMemberRow>> members, Map<TeamWeekKey, AttendanceSession> sessions,
                 Map<TeamWeekKey, Map<Long, AttendanceRecord>> records,
                 Map<TrackWeekKey, Map<Long, AttendanceRecord>> trackRecords,
                 Map<TeamWeekKey, AttendanceSubmission> submissions) {

        Map<Long, AttendanceRecord> recordsOf(TeamWeekKey key) {
            return records.getOrDefault(key, Map.of());
        }

        Map<Long, AttendanceRecord> recordsOf(TrackWeekKey key) {
            return trackRecords.getOrDefault(key, Map.of());
        }
    }

    /** 반기의 살아 있는 ADV 팀. 부문 → 이름 순. */
    List<ActivityGroup> teamsOf(Long seasonId) {
        return groupRepository.findLiveBySeason(seasonId).stream()
                .filter(group -> group.getGroupType() == ActivityGroup.GroupType.ADV_TEAM).sorted(TEAM_ORDER).toList();
    }

    /**
     * @param teams  ADV 팀
     * @param tracks 부문 출석부를 읽을 부문. {@code teams}의 부문을 모두 넣는다
     * @param weeks  주차 id → 주차 상태
     */
    Sheet load(List<ActivityGroup> teams, Collection<Track> tracks, Map<Long, AdvWeekState> weeks) {
        Map<Boolean, List<Long>> weekIds = weeks.entrySet().stream().collect(Collectors.partitioningBy(
                e -> e.getValue().isTrackEntry(), Collectors.mapping(Map.Entry::getKey, Collectors.toList())));
        List<Long> trackWeekIds = weekIds.get(true);
        List<Long> teamWeekIds = weekIds.get(false);

        Map<TrackWeekKey, Map<Long, AttendanceRecord>> trackRecords = tracks.isEmpty() || trackWeekIds.isEmpty()
                ? Map.of()
                : recordsBy(sessionRepository.findByActivityTypeAndTrackInAndWeekIdIn(
                        AttendanceSession.ActivityType.ADV, tracks, trackWeekIds),
                s -> new TrackWeekKey(s.getTrack(), s.getWeekId()));
        if (teams.isEmpty()) {
            return new Sheet(Map.of(), Map.of(), Map.of(), trackRecords, Map.of());
        }

        List<Long> groupIds = idsOf(teams);
        Map<Long, List<TeamMemberRow>> members = rosterPolicy.membersOf(groupIds);
        List<AttendanceSession> teamSessions = teamWeekIds.isEmpty() ? List.of()
                : sessionRepository.findByGroupIdInAndWeekIdIn(groupIds, teamWeekIds);
        Map<TeamWeekKey, Map<Long, AttendanceRecord>> records = new HashMap<>(
                recordsBy(teamSessions, s -> new TeamWeekKey(s.getGroupId(), s.getWeekId())));
        for (ActivityGroup team : teams) {
            Set<Long> memberIds = members.getOrDefault(team.getId(), List.of()).stream()
                    .map(TeamMemberRow::getEnrollmentId).collect(Collectors.toSet());
            for (Long weekId : trackWeekIds) {
                records.put(new TeamWeekKey(team.getId(), weekId),
                        trackRecords.getOrDefault(new TrackWeekKey(team.getTrack(), weekId), Map.of()).entrySet()
                                .stream().filter(e -> memberIds.contains(e.getKey()))
                                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
            }
        }
        Map<TeamWeekKey, AttendanceSession> sessions = teamSessions.stream()
                .collect(Collectors.toMap(s -> new TeamWeekKey(s.getGroupId(), s.getWeekId()), Function.identity()));
        Map<TeamWeekKey, AttendanceSubmission> submissions = submissionRepository
                .findByGroupIdInAndWeekIdInAndRoundNoIsNull(groupIds, weeks.keySet()).stream()
                .collect(Collectors.toMap(s -> new TeamWeekKey(s.getGroupId(), s.getWeekId()), Function.identity()));
        return new Sheet(members, sessions, records, trackRecords, submissions);
    }

    /** 출석부의 키 → 등록 id → 기록. ADV 출석부에는 게스트 기록이 없다. */
    private <K> Map<K, Map<Long, AttendanceRecord>> recordsBy(List<AttendanceSession> sessions,
                                                              Function<AttendanceSession, K> key) {
        if (sessions.isEmpty()) {
            return Map.of();
        }
        Map<Long, K> keyBySession = sessions.stream().collect(Collectors.toMap(AttendanceSession::getId, key));
        return recordRepository.findBySessionIdIn(keyBySession.keySet()).stream()
                .filter(r -> Objects.nonNull(r.getEnrollmentId()))
                .collect(Collectors.groupingBy(r -> keyBySession.get(r.getSessionId()),
                        Collectors.toMap(AttendanceRecord::getEnrollmentId, Function.identity())));
    }

    static List<Long> idsOf(List<ActivityGroup> teams) {
        return teams.stream().map(ActivityGroup::getId).toList();
    }
}
