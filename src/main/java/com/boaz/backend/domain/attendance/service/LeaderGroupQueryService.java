package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.LeaderGroupResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * HOST 담당 그룹 목록(ATT-67). 요청 계정이 지금 그룹장인 ACTIVE 반기의 그룹이다.
 *
 * <p>ADV 팀은 이번 주 입력 대상({@code current_target})까지 계산한다. 스터디는 회차가 생기는 출결-06(#284)에서 채우므로
 * 지금은 기본 정보만 주고 {@code current_target}·{@code suggested_round_no}는 null이다. 날짜 판정은 {@link Clock}(Asia/Seoul)의
 * 오늘로 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LeaderGroupQueryService {

    /** 종류(ADV 팀 → 스터디) → 이름. */
    private static final Comparator<ActivityGroup> GROUP_ORDER = Comparator
            .comparing(ActivityGroup::getGroupType).thenComparing(ActivityGroup::getName);

    private final LeaderGroupAccess leaderGroupAccess;
    private final SeasonQueryService seasonQueryService;
    private final GroupMembershipRepository membershipRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final Clock clock;

    public List<LeaderGroupResponse> getGroups(Long adminId) {
        List<ActivityGroup> groups = leaderGroupAccess.currentGroups(adminId).stream().sorted(GROUP_ORDER).toList();
        if (groups.isEmpty()) {
            return List.of();
        }
        Map<Long, Long> memberCounts = membershipRepository.countByGroupIdIn(groups.stream().map(ActivityGroup::getId)
                        .toList()).stream()
                .collect(Collectors.toMap(GroupMembershipRepository.MemberCount::getGroupId,
                        GroupMembershipRepository.MemberCount::getMemberCount));
        LocalDate today = LocalDate.now(clock);
        // ACTIVE 반기는 하나라 보통 한 번만 읽는다.
        Map<Long, SeasonContext> contexts = groups.stream().map(ActivityGroup::getActivitySeasonId).distinct()
                .collect(Collectors.toMap(Function.identity(), seasonId -> context(seasonId, groups, today)));

        return groups.stream().map(group -> {
            SeasonContext context = contexts.get(group.getActivitySeasonId());
            ActivitySeason season = context.stored().season();
            return new LeaderGroupResponse(group.getId(), group.getName(), group.getGroupType(), group.getStudyKind(),
                    group.getPlannedSessions(), group.getTrack(),
                    new LeaderGroupResponse.Season(season.getId(), season.getName()), periodTypeOf(group, context),
                    memberCounts.getOrDefault(group.getId(), 0L).intValue(),
                    group.getGroupType() == ActivityGroup.GroupType.ADV_TEAM ? advTarget(group, context, today) : null,
                    null);
        }).toList();
    }

    /**
     * 반기의 주차와 이번 주 ADV 제출.
     *
     * @param thisWeek       오늘이 속한 공통 주차. 기간 사이 빈 주면 비어 있다
     * @param advSubmissions 팀 id → 이번 주 ADV 제출
     */
    private record SeasonContext(StoredSeasonSchedule stored, Optional<Week> thisWeek,
                                 Map<Long, AttendanceSubmission> advSubmissions) {
    }

    private SeasonContext context(Long seasonId, List<ActivityGroup> groups, LocalDate today) {
        StoredSeasonSchedule stored = seasonQueryService.load(seasonQueryService.findSeason(seasonId));
        Optional<Week> thisWeek = stored.weekContaining(today);
        List<Long> teamIds = groups.stream()
                .filter(group -> group.getActivitySeasonId().equals(seasonId))
                .filter(group -> group.getGroupType() == ActivityGroup.GroupType.ADV_TEAM)
                .map(ActivityGroup::getId).toList();
        Map<Long, AttendanceSubmission> submissions = thisWeek.isEmpty() || teamIds.isEmpty() ? Map.of()
                : submissionRepository.findByGroupIdInAndWeekIdInAndRoundNoIsNull(teamIds,
                        List.of(stored.stored(thisWeek.get().weekNo()).getId())).stream()
                .collect(Collectors.toMap(AttendanceSubmission::getGroupId, Function.identity()));
        return new SeasonContext(stored, thisWeek, submissions);
    }

    private LeaderGroupResponse.CurrentTarget advTarget(ActivityGroup team, SeasonContext context, LocalDate today) {
        if (context.thisWeek().isEmpty()) {
            return null;
        }
        Week week = context.thisWeek().get();
        StoredSeasonSchedule stored = context.stored();
        AdvWeekState state = AdvWeekState.of(stored.season(), stored.schedule(), week, today);
        AttendanceSubmission submission = context.advSubmissions().get(team.getId());
        AttendanceSubmission.Status status = submission == null ? null : submission.getStatus();
        ErrorCode blocked = state.leaderSubmitBlockedReason(week.startDate().isAfter(today), status);
        return new LeaderGroupResponse.CurrentTarget(stored.stored(week.weekNo()).getId(), week.weekNo(),
                stored.schedule().activityWeekNos(week.weekNo()).adv(), null, state.closed(), status,
                blocked == null, blocked == null ? null : blocked.getCode());
    }

    private static SeasonPeriod.Type periodTypeOf(ActivityGroup group, SeasonContext context) {
        if (group.getSeasonPeriodId() == null) {
            return null;
        }
        SeasonPeriod period = context.stored().periodById().get(group.getSeasonPeriodId());
        return period == null ? null : period.getPeriodType();
    }
}
