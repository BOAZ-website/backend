package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.attendance.dto.response.ActivityWeekNosResponse;
import com.boaz.backend.domain.attendance.dto.response.CurrentSeasonResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterCountResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonSummaryResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonWeekResponse;
import com.boaz.backend.domain.attendance.dto.response.TermOptionResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.ScoreRuleSet;
import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.ScoreRuleSetRepository;
import com.boaz.backend.domain.attendance.repository.SeasonBaseWeekdayRepository;
import com.boaz.backend.domain.attendance.repository.SeasonPeriodRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Activity;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.ActivityWeekNos;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 반기 조회(ATT-01·02·06·07·08). 읽기 전용 트랜잭션 하나로 읽어 여러 쿼리가 같은 시점의 데이터를 본다. 잠그지 않는다.
 *
 * <p>날짜 판정(이번 주, 마감, 현재 주차)은 {@link Clock}(Asia/Seoul)의 오늘로 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SeasonQueryService {

    /** 반기 조회 권한. 하나라도 있으면 운영진으로 보고 대상 조건이 없다. */
    public static final Set<Permission> SEASON_READ_PERMISSIONS = Collections.unmodifiableSet(EnumSet.of(
            Permission.SEASON_CONFIG_WRITE,
            Permission.ATTENDANCE_BASE_READ, Permission.ATTENDANCE_ADV_READ, Permission.ATTENDANCE_STUDY_READ,
            Permission.ATTENDANCE_EVENT_READ, Permission.ATTENDANCE_SCORE_READ));

    /** 상태(DRAFT → ACTIVE → ARCHIVED) → 연도 내림차순 → 반기 내림차순(H2 먼저). */
    private static final Comparator<ActivitySeason> SEASON_ORDER = Comparator
            .comparing(ActivitySeason::getStatus)
            .thenComparing(ActivitySeason::getYear, Comparator.reverseOrder())
            .thenComparing(ActivitySeason::getHalf, Comparator.reverseOrder());

    private final ActivitySeasonRepository seasonRepository;
    private final SeasonPeriodRepository periodRepository;
    private final SeasonWeekRepository weekRepository;
    private final SeasonBaseWeekdayRepository weekdayRepository;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final ActivityGroupRepository groupRepository;
    private final AdminGroupLeaderRepository leaderRepository;
    private final ScoreRuleSetRepository scoreRuleSetRepository;
    private final Clock clock;

    // ── ATT-01 ──────────────────────────────────────────────────────

    public List<SeasonSummaryResponse> getSeasons() {
        List<ActivitySeason> seasons = seasonRepository.findAll();
        Map<Long, List<SeasonPeriod>> periodsBySeason = periodRepository
                .findByActivitySeasonIdIn(seasons.stream().map(ActivitySeason::getId).toList()).stream()
                .collect(Collectors.groupingBy(SeasonPeriod::getActivitySeasonId));
        return seasons.stream().sorted(SEASON_ORDER).map(season -> {
            List<SeasonPeriod> periods = periodsBySeason.getOrDefault(season.getId(), List.of());
            return new SeasonSummaryResponse(season.getId(), season.getName(), season.getYear(), season.getHalf(),
                    season.getStatus(), season.getBaseTerm(), season.getAdvTerm(),
                    periods.stream().map(SeasonPeriod::getStartDate).min(Comparator.naturalOrder()).orElse(null),
                    periods.stream().map(SeasonPeriod::getEndDate).max(Comparator.naturalOrder()).orElse(null),
                    isEditable(season));
        }).toList();
    }

    // ── ATT-02 ──────────────────────────────────────────────────────

    public SeasonDetailResponse getSeason(Long seasonId) {
        return detail(findSeason(seasonId));
    }

    /** 반기 상세 응답. 반기 수정(ATT-04)도 같은 형태로 돌려준다. */
    public SeasonDetailResponse detail(ActivitySeason season) {
        StoredSeasonSchedule stored = load(season);
        SeasonSchedule schedule = stored.schedule();

        List<SeasonDetailResponse.BaseWeekday> weekdays = weekdayRepository.findByActivitySeasonId(season.getId())
                .stream()
                .sorted(Comparator.comparing(SeasonBaseWeekday::getDayOfWeek)
                        .thenComparing(SeasonBaseWeekday::getTrack))
                .map(w -> new SeasonDetailResponse.BaseWeekday(w.getTrack(), w.getDayOfWeek()))
                .toList();
        SeasonDetailResponse.FirstWeeks firstWeeks = new SeasonDetailResponse.FirstWeeks(
                firstWeek(stored, Activity.BASE), firstWeek(stored, Activity.ADV),
                firstWeek(stored, Activity.VACATION_STUDY), firstWeek(stored, Activity.SEMESTER_STUDY));
        SeasonDetailResponse.EntryWeek entryWeek = schedule.weekOfAdvActivityNo(season.getAdvLeaderEntryFromWeekNo())
                .map(w -> new SeasonDetailResponse.EntryWeek(
                        stored.stored(w.weekNo()).getId(), w.weekNo(), w.startDate(), w.endDate()))
                .orElse(null);
        Map<Long, Long> weekCountByPeriod = stored.weeks().stream()
                .collect(Collectors.groupingBy(SeasonWeek::getPeriodId, Collectors.counting()));
        List<SeasonDetailResponse.Period> periods = stored.periods().stream()
                .map(p -> new SeasonDetailResponse.Period(p.getId(), p.getPeriodType(), p.getStartDate(),
                        p.getEndDate(), weekCountByPeriod.getOrDefault(p.getId(), 0L).intValue()))
                .toList();
        List<SeasonDetailResponse.VoidWeek> voidWeeks = schedule.voidWeeks().stream()
                .map(w -> new SeasonDetailResponse.VoidWeek(stored.stored(w.weekNo()).getId(), w.weekNo(),
                        w.periodType(), w.periodWeekNo(), w.startDate(), w.endDate()))
                .toList();

        return new SeasonDetailResponse(season.getId(), season.getName(), season.getYear(), season.getHalf(),
                season.getStatus(), isEditable(season), season.getBaseTerm(), season.getAdvTerm(),
                season.getBaseStartOn(), season.getAdvStartOn(), season.getVacationStudyStartOn(),
                season.getSemesterStudyStartOn(), weekdays, firstWeeks, season.getAdvLeaderEntryFromWeekNo(),
                entryWeek, scoreRuleSetOf(season), periods, stored.weeks().size(), voidWeeks,
                RosterCountResponse.sorted(enrollmentRepository.countLiveByTermAndRole(season.getId())));
    }

    /** FK라 버전은 항상 있다. */
    private SeasonDetailResponse.ScoreRuleSet scoreRuleSetOf(ActivitySeason season) {
        ScoreRuleSet ruleSet = scoreRuleSetRepository.findById(season.getScoreRuleSetId())
                .orElseThrow(() -> new IllegalStateException("점수 규칙 버전이 없다: " + season.getScoreRuleSetId()));
        return new SeasonDetailResponse.ScoreRuleSet(ruleSet.getId(), ruleSet.getName());
    }

    private static SeasonDetailResponse.WeekRef firstWeek(StoredSeasonSchedule stored, Activity activity) {
        return stored.schedule().firstWeek(activity)
                .map(w -> new SeasonDetailResponse.WeekRef(stored.stored(w.weekNo()).getId(), w.weekNo()))
                .orElse(null);
    }

    // ── ATT-06 ──────────────────────────────────────────────────────

    public CurrentSeasonResponse getCurrentSeason() {
        List<ActivitySeason> actives = seasonRepository.findByStatusOrderByIdAsc(ActivitySeason.Status.ACTIVE);
        if (actives.isEmpty()) {
            return CurrentSeasonResponse.noActiveSeason();
        }
        ActivitySeason season = actives.get(0);
        StoredSeasonSchedule stored = load(season);
        List<Week> weeks = stored.schedule().weeks();
        LocalDate today = LocalDate.now(clock);
        CurrentSeasonResponse.Season seasonRef =
                new CurrentSeasonResponse.Season(season.getId(), season.getName(), season.getStatus());

        Optional<Week> current = stored.weekContaining(today);
        if (current.isPresent()) {
            Week week = current.get();
            return new CurrentSeasonResponse(seasonRef, CurrentSeasonResponse.State.IN_WEEK, week.periodType(),
                    currentWeekItem(stored, week, today), null);
        }
        if (weeks.isEmpty() || today.isBefore(weeks.get(0).startDate())) {
            return new CurrentSeasonResponse(seasonRef, CurrentSeasonResponse.State.BEFORE_SEASON, null, null,
                    weeks.isEmpty() ? null : currentWeekItem(stored, weeks.get(0), today));
        }
        if (today.isAfter(weeks.get(weeks.size() - 1).endDate())) {
            return new CurrentSeasonResponse(seasonRef, CurrentSeasonResponse.State.AFTER_SEASON, null, null, null);
        }
        Week next = weeks.stream().filter(w -> w.startDate().isAfter(today)).findFirst().orElseThrow();
        return new CurrentSeasonResponse(seasonRef, CurrentSeasonResponse.State.BETWEEN_PERIODS, null, null,
                currentWeekItem(stored, next, today));
    }

    private static CurrentSeasonResponse.Week currentWeekItem(StoredSeasonSchedule stored, Week week, LocalDate today) {
        SeasonSchedule schedule = stored.schedule();
        Integer entryFrom = stored.season().getAdvLeaderEntryFromWeekNo();
        return new CurrentSeasonResponse.Week(stored.stored(week.weekNo()).getId(), week.weekNo(), week.periodType(),
                week.periodWeekNo(), week.startDate(), week.endDate(), week.isVoid(), week.contains(today),
                today.isAfter(week.endDate()), ActivityWeekNosResponse.from(schedule.activityWeekNos(week.weekNo())),
                schedule.isAdvLeaderEntryOpen(week.weekNo(), entryFrom));
    }

    // ── ATT-07 ──────────────────────────────────────────────────────

    public List<TermOptionResponse> getTermOptions(Long seasonId) {
        findSeason(seasonId);
        Map<Integer, List<MemberEnrollmentRepository.TermRoleCount>> byTerm = new TreeMap<>(Comparator.reverseOrder());
        for (MemberEnrollmentRepository.TermRoleCount count : enrollmentRepository.countLiveByTermAndRole(seasonId)) {
            byTerm.computeIfAbsent(count.getTerm(), t -> new ArrayList<>()).add(count);
        }
        return byTerm.entrySet().stream().map(entry -> {
            List<TermOptionResponse.RoleCount> roleCounts = entry.getValue().stream()
                    .sorted(Comparator.comparing(MemberEnrollmentRepository.TermRoleCount::getSeasonRole))
                    .map(c -> new TermOptionResponse.RoleCount(c.getSeasonRole(), c.getCount().intValue()))
                    .toList();
            List<MemberEnrollment.SeasonRole> roles =
                    roleCounts.stream().map(TermOptionResponse.RoleCount::seasonRole).toList();
            int total = roleCounts.stream().mapToInt(TermOptionResponse.RoleCount::count).sum();
            return new TermOptionResponse(entry.getKey(), total, roles, roleCounts);
        }).toList();
    }

    // ── ATT-08 ──────────────────────────────────────────────────────

    /**
     * 공통 주차 목록. 반기 조회 권한이 없고 HOST 담당 그룹 권한만 있으면 {@code groupId}가 필수이고, 요청 계정이 그 그룹의
     * 현재 그룹장이어야 한다. 아니면 403이다. 다른 그룹이 있는지 알려 주지 않도록 반기·그룹 검사보다 먼저 본다.
     */
    public List<SeasonWeekResponse> getWeeks(Long seasonId, Long groupId, Long adminId, Set<Permission> permissions) {
        if (permissions.stream().noneMatch(SEASON_READ_PERMISSIONS::contains)) {
            checkCurrentLeader(groupId, adminId);
        }
        ActivitySeason season = findSeason(seasonId);
        ActivityGroup group = groupId == null ? null : findGroupOfSeason(groupId, seasonId);
        StoredSeasonSchedule stored = load(season);
        SeasonSchedule schedule = stored.schedule();
        Activity groupActivity = group == null ? null : activityOf(group, stored);
        Integer entryFrom = season.getAdvLeaderEntryFromWeekNo();
        LocalDate today = LocalDate.now(clock);

        return schedule.weeks().stream().map(week -> {
            SeasonWeek row = stored.stored(week.weekNo());
            ActivityWeekNos nos = schedule.activityWeekNos(week.weekNo());
            return new SeasonWeekResponse(row.getId(), week.weekNo(), row.getPeriodId(), week.periodType(),
                    week.periodWeekNo(), week.startDate(), week.endDate(), week.isVoid(), week.contains(today),
                    today.isAfter(week.endDate()), ActivityWeekNosResponse.from(nos), weekNoOf(nos, groupActivity),
                    schedule.isAdvLeaderEntryStart(week.weekNo(), entryFrom),
                    schedule.isAdvLeaderEntryOpen(week.weekNo(), entryFrom));
        }).toList();
    }

    private void checkCurrentLeader(Long groupId, Long adminId) {
        boolean leader = groupId != null && leaderRepository.findCurrentLeader(groupId)
                .map(AdminGroupLeaderRepository.CurrentGroupLeader::getAdminId)
                .filter(adminId::equals)
                .isPresent();
        if (!leader) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
    }

    private ActivityGroup findGroupOfSeason(Long groupId, Long seasonId) {
        ActivityGroup group = groupRepository.findById(groupId)
                .filter(g -> g.getDeletedAt() == null)
                .orElseThrow(() -> new CustomException(ErrorCode.GROUP_NOT_FOUND));
        if (!group.getActivitySeasonId().equals(seasonId)) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        return group;
    }

    /** ADV 팀은 ADV, 스터디는 소속 기간에 따라 방학·학기 스터디 시작일 기준이다. */
    private static Activity activityOf(ActivityGroup group, StoredSeasonSchedule stored) {
        if (group.getGroupType() == ActivityGroup.GroupType.ADV_TEAM) {
            return Activity.ADV;
        }
        SeasonPeriod period = stored.periodById().get(group.getSeasonPeriodId());
        if (period == null) {
            return null;
        }
        return period.getPeriodType() == SeasonPeriod.Type.VACATION ? Activity.VACATION_STUDY : Activity.SEMESTER_STUDY;
    }

    private static Integer weekNoOf(ActivityWeekNos nos, Activity activity) {
        if (activity == null) {
            return null;
        }
        return switch (activity) {
            case BASE -> nos.base();
            case ADV -> nos.adv();
            case VACATION_STUDY -> nos.vacationStudy();
            case SEMESTER_STUDY -> nos.semesterStudy();
        };
    }

    // ── 공통 ──────────────────────────────────────────────────────

    public ActivitySeason findSeason(Long seasonId) {
        return seasonRepository.findById(seasonId)
                .orElseThrow(() -> new CustomException(ErrorCode.SEASON_NOT_FOUND));
    }

    /** 저장된 기간·주차로 주차 계산기를 만든다. */
    public StoredSeasonSchedule load(ActivitySeason season) {
        return StoredSeasonSchedule.of(season,
                periodRepository.findByActivitySeasonIdOrderByStartDateAsc(season.getId()),
                weekRepository.findByActivitySeasonIdOrderByWeekNoAsc(season.getId()));
    }

    private static boolean isEditable(ActivitySeason season) {
        return season.getStatus() == ActivitySeason.Status.DRAFT;
    }
}
