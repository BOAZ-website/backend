package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository.LeaderName;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupMembershipResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.MemberCount;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.MemberRow;
import com.boaz.backend.domain.attendance.repository.SeasonPeriodRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.repository.StudyRoundRepository;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Activity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 그룹 응답(ATT-24 목록 행, ATT-25 상세)을 만든다.
 *
 * <p>구성원 수·활동 1주차·계획 회차 하한은 서버가 계산한다. 트랜잭션은 호출한 쪽 것을 쓴다.
 */
@Component
@RequiredArgsConstructor
class GroupAssembler {

    /** 구성원: 기수 내림차순 → 이름 → 동명이인 표시(NULL 먼저) → 등록 id. */
    private static final Comparator<MemberRow> MEMBER_ORDER = Comparator
            .comparing(MemberRow::getTerm, Comparator.reverseOrder())
            .thenComparing(MemberRow::getName)
            .thenComparing(MemberRow::getNameSuffix, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(MemberRow::getEnrollmentId);

    private final ActivitySeasonRepository seasonRepository;
    private final SeasonPeriodRepository periodRepository;
    private final SeasonWeekRepository weekRepository;
    private final GroupMembershipRepository membershipRepository;
    private final AdminGroupLeaderRepository leaderRepository;
    private final StudyRoundRepository studyRoundRepository;
    private final AttendanceSubmissionRepository submissionRepository;

    /** 한 반기의 그룹들. 그룹 순서를 그대로 지킨다. */
    List<GroupResponse> toSummaries(ActivitySeason season, List<ActivityGroup> groups) {
        if (groups.isEmpty()) {
            return List.of();
        }
        SeasonContext context = load(season);
        List<Long> groupIds = groups.stream().map(ActivityGroup::getId).toList();
        Map<Long, Long> counts = membershipRepository.countByGroupIdIn(groupIds).stream()
                .collect(Collectors.toMap(MemberCount::getGroupId, MemberCount::getMemberCount));
        Map<Long, GroupResponse.Leader> leaders = leadersOf(groupIds);
        return groups.stream().map(group -> new GroupResponse(group.getId(), group.getName(), group.getGroupType(),
                group.getStudyKind(), group.getTrack(), group.getSeasonPeriodId(), context.periodTypeOf(group),
                group.getPlannedSessions(), context.firstWeekOf(group),
                counts.getOrDefault(group.getId(), 0L).intValue(), leaders.get(group.getId()), group.getVersion()))
                .toList();
    }

    GroupDetailResponse toDetail(ActivityGroup group) {
        ActivitySeason season = seasonRepository.findById(group.getActivitySeasonId()).orElseThrow();
        SeasonContext context = load(season);
        List<GroupDetailResponse.Member> members = membersOf(group);
        SeasonPeriod.Type periodType = context.periodTypeOf(group);
        Integer minAllowed = periodType == null ? null : minAllowed(periodType, maxUsedRoundNo(group.getId()));
        return new GroupDetailResponse(group.getId(), group.getActivitySeasonId(), group.getName(),
                group.getGroupType(), group.getStudyKind(), group.getTrack(), group.getSeasonPeriodId(), periodType,
                group.getPlannedSessions(), context.firstWeekOf(group), members.size(), minAllowed,
                leadersOf(List.of(group.getId())).get(group.getId()), members, group.getVersion());
    }

    /** 이미 쓴 가장 큰 회차 번호. 제출은 상태와 관계없이 센다. 없으면 0이다. */
    int maxUsedRoundNo(Long groupId) {
        return Math.max(studyRoundRepository.findMaxRoundNo(groupId), submissionRepository.findMaxRoundNo(groupId));
    }

    /** 계획 회차를 줄일 수 있는 최솟값. */
    static int minAllowed(SeasonPeriod.Type periodType, int maxUsedRoundNo) {
        return Math.max(ActivityGroup.minPlannedSessions(periodType), maxUsedRoundNo);
    }

    GroupMembershipResponse toMemberships(ActivityGroup group) {
        List<GroupDetailResponse.Member> members = membersOf(group);
        return new GroupMembershipResponse(group.getId(), members.size(), members, group.getVersion());
    }

    private List<GroupDetailResponse.Member> membersOf(ActivityGroup group) {
        return membershipRepository.findMembers(group.getId()).stream()
                .sorted(MEMBER_ORDER)
                .map(m -> new GroupDetailResponse.Member(m.getMembershipId(), m.getEnrollmentId(), m.getMemberId(),
                        m.getName(), m.getNameSuffix(), m.getTerm(), m.getSeasonRole()))
                .toList();
    }

    private Map<Long, GroupResponse.Leader> leadersOf(List<Long> groupIds) {
        return leaderRepository.findCurrentLeaderNames(groupIds).stream()
                .collect(Collectors.toMap(LeaderName::getGroupId, l -> new GroupResponse.Leader(
                        l.getEnrollmentId(), l.getMemberId(), l.getName(), l.getNameSuffix())));
    }

    private SeasonContext load(ActivitySeason season) {
        return new SeasonContext(StoredSeasonSchedule.of(season,
                periodRepository.findByActivitySeasonIdOrderByStartDateAsc(season.getId()),
                weekRepository.findByActivitySeasonIdOrderByWeekNoAsc(season.getId())));
    }

    /** 반기의 기간·주차. 활동 1주차와 기간 종류를 그룹마다 계산한다. */
    private record SeasonContext(StoredSeasonSchedule schedule) {

        SeasonPeriod.Type periodTypeOf(ActivityGroup group) {
            if (group.getSeasonPeriodId() == null) {
                return null;
            }
            Map<Long, SeasonPeriod> periods = schedule.periodById();
            SeasonPeriod period = periods.get(group.getSeasonPeriodId());
            return period == null ? null : period.getPeriodType();
        }

        /** 반기 시작일(ADV 팀은 ADV 시작일, 스터디는 기간별 스터디 시작일)이 속한 공통 주차. 휴강이어도 그 주차다. */
        GroupResponse.FirstWeek firstWeekOf(ActivityGroup group) {
            Activity activity = group.getGroupType() == ActivityGroup.GroupType.ADV_TEAM ? Activity.ADV
                    : periodTypeOf(group) == SeasonPeriod.Type.VACATION ? Activity.VACATION_STUDY
                    : Activity.SEMESTER_STUDY;
            return schedule.schedule().firstWeek(activity)
                    .map(week -> new GroupResponse.FirstWeek(schedule.stored(week.weekNo()).getId(), week.weekNo()))
                    .orElse(null);
        }
    }
}
