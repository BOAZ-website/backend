package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.attendance.dto.request.SeasonCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonPeriodItem;
import com.boaz.backend.domain.attendance.dto.request.SeasonPreviewRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.ActivityWeekNosResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterCountResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonActivateResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonCreateResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonPreviewResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.SeasonBaseWeekdayRepository;
import com.boaz.backend.domain.attendance.repository.SeasonPeriodRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.repository.StudyRoundRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Activity;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Period;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.StartDates;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.domain.attendance.service.SeasonSettings.Plan;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 반기 설정 미리보기(ATT-82)·확정(ATT-03)·수정(ATT-04)·활성화(ATT-05)·삭제(ATT-83).
 *
 * <p>잠금은 {@link SeasonWriteGuard}의 전역 순서를 따른다. 확정은 새 반기 행을 넣은 뒤 대상 회원을 {@code FOR SHARE}로
 * 잠그고, 수정은 반기 행을 처음부터 {@code FOR UPDATE}로, 활성화는 모든 반기 행을 id 오름차순 {@code FOR UPDATE}로 잠근다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class SeasonCommandService {

    /** 활성화(ATT-05)의 {@code SEASON_NOT_DRAFT} 메시지. 기본 메시지는 수정(ATT-04)용이다. */
    static final String ACTIVATE_NOT_DRAFT = "예정 상태의 반기만 활성화할 수 있습니다.";

    private static final String UK_YEAR_HALF = "uk_activity_season_year_half";
    private static final String UK_BASE_TERM = "uk_activity_season_base_term";
    private static final String UK_ADV_TERM = "uk_activity_season_adv_term";

    /** 재번호 때 {@code week_no} UNIQUE 충돌을 피하려고 잠시 옮겨 두는 차이. {@code ck_season_week_week_no}(1 이상)를 지킨다. */
    private static final int RENUMBER_OFFSET = 10_000;

    /** 미리보기 명단 순서: 구분(BASE → ADV) → 기수 내림차순 → 이름 → 동명이인 표시(없음 먼저) → 회원 id. */
    private static final Comparator<SeasonPreviewResponse.RosterMember> ROSTER_MEMBER_ORDER = Comparator
            .comparing(SeasonPreviewResponse.RosterMember::seasonRole)
            .thenComparing(SeasonPreviewResponse.RosterMember::term, Comparator.reverseOrder())
            .thenComparing(SeasonPreviewResponse.RosterMember::name)
            .thenComparing(SeasonPreviewResponse.RosterMember::nameSuffix,
                    Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(SeasonPreviewResponse.RosterMember::memberId);

    private final ActivitySeasonRepository seasonRepository;
    private final SeasonPeriodRepository periodRepository;
    private final SeasonWeekRepository weekRepository;
    private final SeasonBaseWeekdayRepository weekdayRepository;
    private final MemberRepository memberRepository;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final AttendanceSessionRepository sessionRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final SubmissionItemRepository submissionItemRepository;
    private final StudyRoundRepository studyRoundRepository;
    private final ActivityGroupRepository groupRepository;
    private final AdminGroupLeaderRepository groupLeaderRepository;
    private final GroupMembershipRepository membershipRepository;
    private final SeasonWriteGuard seasonWriteGuard;
    private final SeasonQueryService seasonQueryService;
    private final ScoreRuleSetValidator scoreRuleSetValidator;

    // ── ATT-82 ──────────────────────────────────────────────────────

    /** 저장하지 않는다. 기존 반기와 겹치는 연도·반기·BASE 기수는 거부하지 않고 {@code conflicts}로 알린다. */
    @Transactional(readOnly = true)
    public SeasonPreviewResponse preview(SeasonPreviewRequest request) {
        Plan plan = SeasonSettings.plan(request);
        SeasonSchedule schedule = plan.schedule();

        List<SeasonPreviewResponse.Week> weeks = schedule.weeks().stream()
                .map(w -> new SeasonPreviewResponse.Week(w.weekNo(), w.periodType(), w.periodWeekNo(), w.startDate(),
                        w.endDate(), w.isVoid(), ActivityWeekNosResponse.from(schedule.activityWeekNos(w.weekNo()))))
                .toList();
        SeasonPreviewResponse.FirstWeeks firstWeeks = new SeasonPreviewResponse.FirstWeeks(
                weekNoRef(schedule, Activity.BASE), weekNoRef(schedule, Activity.ADV),
                weekNoRef(schedule, Activity.VACATION_STUDY), weekNoRef(schedule, Activity.SEMESTER_STUDY));
        SeasonPreviewResponse.Conflicts conflicts = new SeasonPreviewResponse.Conflicts(
                seasonRepository.existsByYearAndHalf(plan.year(), request.getHalf()),
                seasonRepository.existsByBaseTerm(request.getBaseTerm()));

        List<SeasonPreviewResponse.RosterMember> members = memberRepository
                .findActiveByTermIn(List.of(request.getBaseTerm(), request.getAdvTerm())).stream()
                .map(m -> new SeasonPreviewResponse.RosterMember(m.getId(), m.getName(), m.getNameSuffix(),
                        m.getTerm(), m.getTrack(), roleOf(m.getTerm(), request.getBaseTerm())))
                .sorted(ROSTER_MEMBER_ORDER)
                .toList();

        return new SeasonPreviewResponse(plan.year(), request.getHalf(), conflicts, weeks.size(), weeks, firstWeeks,
                schedule.defaultAdvLeaderEntryWeekNo(), summaryOf(members), members);
    }

    private static SeasonPreviewResponse.WeekNoRef weekNoRef(SeasonSchedule schedule, Activity activity) {
        return schedule.firstWeek(activity).map(w -> new SeasonPreviewResponse.WeekNoRef(w.weekNo())).orElse(null);
    }

    /** 기수 내림차순 → 구분 순. 미리보기는 기수마다 구분이 하나다. */
    private static List<RosterCountResponse> summaryOf(List<SeasonPreviewResponse.RosterMember> members) {
        Map<Integer, List<SeasonPreviewResponse.RosterMember>> byTerm = new TreeMap<>(Comparator.reverseOrder());
        members.forEach(m -> byTerm.computeIfAbsent(m.term(), t -> new ArrayList<>()).add(m));
        return byTerm.entrySet().stream()
                .map(e -> new RosterCountResponse(e.getKey(), e.getValue().get(0).seasonRole(), e.getValue().size()))
                .toList();
    }

    // ── ATT-03 ──────────────────────────────────────────────────────

    /**
     * 반기·기간·주차·BASE 요일·명단을 한 트랜잭션으로 저장한다. 반기는 DRAFT, ADV 리더 입력 시작 주차는 4(ADV 4주차가 없으면
     * null)다. 같은 연도·반기나 BASE·ADV 기수를 동시에 확정하면 UNIQUE가 하나만 통과시킨다.
     */
    public SeasonCreateResponse create(SeasonCreateRequest request) {
        Plan plan = SeasonSettings.plan(request);
        SeasonSchedule schedule = plan.schedule();
        scoreRuleSetValidator.requireComplete(request.getScoreRuleSetId());
        if (seasonRepository.existsByYearAndHalf(plan.year(), request.getHalf())) {
            throw new CustomException(ErrorCode.DUPLICATE_ACTIVITY_SEASON);
        }
        if (seasonRepository.existsByBaseTerm(request.getBaseTerm())) {
            throw new CustomException(ErrorCode.DUPLICATE_BASE_TERM);
        }
        if (seasonRepository.existsByAdvTerm(request.getAdvTerm())) {
            throw new CustomException(ErrorCode.DUPLICATE_ADV_TERM);
        }

        ActivitySeason season = saveSeason(ActivitySeason.builder()
                .name(request.getName()).year(plan.year()).half(request.getHalf())
                .baseTerm(request.getBaseTerm()).advTerm(request.getAdvTerm())
                .baseStartOn(request.getBaseStartOn()).advStartOn(request.getAdvStartOn())
                .vacationStudyStartOn(request.getVacationStudyStartOn())
                .semesterStudyStartOn(request.getSemesterStudyStartOn())
                .status(ActivitySeason.Status.DRAFT)
                .advLeaderEntryFromWeekNo(schedule.defaultAdvLeaderEntryWeekNo())
                .scoreRuleSetId(request.getScoreRuleSetId())
                .build());

        Map<SeasonPeriod.Type, Long> periodIds = new EnumMap<>(SeasonPeriod.Type.class);
        for (Period period : plan.periods()) {
            SeasonPeriod saved = periodRepository.save(SeasonPeriod.builder().activitySeasonId(season.getId())
                    .periodType(period.type()).startDate(period.startDate()).endDate(period.endDate()).build());
            periodIds.put(period.type(), saved.getId());
        }
        Map<Integer, SeasonWeek> weekByNo = new HashMap<>();
        for (Week week : schedule.weeks()) {
            weekByNo.put(week.weekNo(), weekRepository.save(SeasonWeek.builder().activitySeasonId(season.getId())
                    .periodId(periodIds.get(week.periodType())).weekNo(week.weekNo()).startDate(week.startDate())
                    .voided(week.isVoid()).build()));
        }
        plan.weekdays().forEach((track, day) -> weekdayRepository.save(SeasonBaseWeekday.builder()
                .activitySeasonId(season.getId()).track(track).dayOfWeek(day).build()));
        createRoster(season);

        return new SeasonCreateResponse(season.getId(), season.getName(), season.getYear(), season.getHalf(),
                season.getStatus(), weekByNo.size(), voidWeeksOf(schedule, weekByNo), firstWeeksOf(schedule, weekByNo),
                season.getAdvLeaderEntryFromWeekNo(), entryWeekOf(schedule, weekByNo, season),
                RosterCountResponse.sorted(enrollmentRepository.countLiveByTermAndRole(season.getId())));
    }

    /**
     * BASE·ADV 기수의 ACTIVE 회원을 명단에 넣는다. 대상 id를 먼저 읽고 id 오름차순으로 {@code FOR SHARE} 잠근 뒤 상태와
     * 기수를 다시 본다. 그사이 탈퇴·수료 처리되거나 기수를 고친 회원은 넣지 않는다.
     */
    private void createRoster(ActivitySeason season) {
        List<Integer> terms = List.of(season.getBaseTerm(), season.getAdvTerm());
        List<Long> memberIds = memberRepository.findActiveIdsByTermIn(terms);
        if (memberIds.isEmpty()) {
            return;
        }
        List<MemberEnrollment> enrollments = memberRepository.findAllLiveByIdInForShare(memberIds).stream()
                .filter(m -> m.getStatus() == Member.Status.ACTIVE && terms.contains(m.getTerm()))
                .map(m -> MemberEnrollment.builder()
                        .memberId(m.getId()).activitySeasonId(season.getId())
                        .seasonRole(roleOf(m.getTerm(), season.getBaseTerm())).menmenJoined(false)
                        .build())
                .toList();
        enrollmentRepository.saveAll(enrollments);
    }

    private static MemberEnrollment.SeasonRole roleOf(Integer term, Integer baseTerm) {
        return term.equals(baseTerm) ? MemberEnrollment.SeasonRole.BASE : MemberEnrollment.SeasonRole.ADV;
    }

    private static List<SeasonDetailResponse.VoidWeek> voidWeeksOf(SeasonSchedule schedule,
                                                                  Map<Integer, SeasonWeek> weekByNo) {
        return schedule.voidWeeks().stream()
                .map(w -> new SeasonDetailResponse.VoidWeek(weekByNo.get(w.weekNo()).getId(), w.weekNo(),
                        w.periodType(), w.periodWeekNo(), w.startDate(), w.endDate()))
                .toList();
    }

    private static SeasonDetailResponse.FirstWeeks firstWeeksOf(SeasonSchedule schedule,
                                                                Map<Integer, SeasonWeek> weekByNo) {
        Function<Activity, SeasonDetailResponse.WeekRef> ref = activity -> schedule.firstWeek(activity)
                .map(w -> new SeasonDetailResponse.WeekRef(weekByNo.get(w.weekNo()).getId(), w.weekNo()))
                .orElse(null);
        return new SeasonDetailResponse.FirstWeeks(ref.apply(Activity.BASE), ref.apply(Activity.ADV),
                ref.apply(Activity.VACATION_STUDY), ref.apply(Activity.SEMESTER_STUDY));
    }

    private static SeasonDetailResponse.EntryWeek entryWeekOf(SeasonSchedule schedule,
                                                              Map<Integer, SeasonWeek> weekByNo,
                                                              ActivitySeason season) {
        return schedule.weekOfAdvActivityNo(season.getAdvLeaderEntryFromWeekNo())
                .map(w -> new SeasonDetailResponse.EntryWeek(weekByNo.get(w.weekNo()).getId(), w.weekNo(),
                        w.startDate(), w.endDate()))
                .orElse(null);
    }

    // ── ATT-04 ──────────────────────────────────────────────────────

    /**
     * DRAFT 반기 설정을 고친다. 모든 검사를 마친 뒤에만 쓰므로, 하나라도 걸리면 아무것도 바뀌지 않는다.
     * 점수 규칙 버전은 지금 값과 다를 때만 필수 키를 검사한다.
     */
    public SeasonDetailResponse update(Long seasonId, SeasonUpdateRequest request) {
        ActivitySeason season = seasonWriteGuard.lockDraftForUpdate(seasonId);
        rejectExplicitNulls(request);

        String name = valueOr(request.getName(), season.getName());
        ActivitySeason.Half half = valueOr(request.getHalf(), season.getHalf());
        SeasonSettings.checkNameAndHalf(name, half);
        int year = SeasonSettings.yearOf(name);
        Map<Track, DayOfWeek> weekdays = request.getBaseWeekdays().isPresent()
                ? SeasonSettings.baseWeekdays(request.getBaseWeekdays().get()) : null;
        StartDates starts = new StartDates(valueOr(request.getBaseStartOn(), season.getBaseStartOn()),
                valueOr(request.getAdvStartOn(), season.getAdvStartOn()),
                valueOr(request.getVacationStudyStartOn(), season.getVacationStudyStartOn()),
                valueOr(request.getSemesterStudyStartOn(), season.getSemesterStudyStartOn()));

        StoredSeasonSchedule stored = seasonQueryService.load(season);
        boolean periodsChanged = request.getPeriods().isPresent();
        List<Period> periods = mergedPeriods(stored.periods(), request.getPeriods());
        List<Week> weeks = periodsChanged
                ? carryVoids(SeasonSchedule.generateWeeks(periods), stored.schedule().weeks())
                : stored.schedule().weeks();
        SeasonSchedule schedule = SeasonSchedule.of(weeks, starts);
        schedule.validateStartDates();

        Integer entryFrom = request.getAdvLeaderEntryFromWeekNo().isPresent()
                ? request.getAdvLeaderEntryFromWeekNo().get() : season.getAdvLeaderEntryFromWeekNo();
        if (entryFrom != null && (entryFrom < 1 || entryFrom > schedule.advActivityWeekCount())) {
            throw SeasonSettings.invalid();
        }
        Long scoreRuleSetId = valueOr(request.getScoreRuleSetId(), season.getScoreRuleSetId());
        if (!scoreRuleSetId.equals(season.getScoreRuleSetId())) {
            scoreRuleSetValidator.requireComplete(scoreRuleSetId);
        }
        boolean yearHalfChanged = year != season.getYear() || half != season.getHalf();
        if (yearHalfChanged && seasonRepository.existsByYearAndHalfAndIdNot(year, half, seasonId)) {
            throw new CustomException(ErrorCode.DUPLICATE_ACTIVITY_SEASON);
        }

        if (periodsChanged) {
            applyWeeks(season.getId(), stored, periods, weeks, starts.semesterStudy());
        } else if (!starts.semesterStudy().equals(season.getSemesterStudyStartOn())) {
            checkStudyDatesInRange(season.getId(), stored, periods, weeks, starts.semesterStudy());
        }
        if (weekdays != null) {
            applyWeekdays(season.getId(), weekdays);
        }
        season.changeSettings(name, year, half, starts.base(), starts.adv(), starts.vacationStudy(),
                starts.semesterStudy(), entryFrom, scoreRuleSetId);
        saveSeason(season);
        return seasonQueryService.detail(season);
    }

    /** {@code adv_leader_entry_from_week_no} 말고는 null을 보낼 수 없다. */
    private static void rejectExplicitNulls(SeasonUpdateRequest request) {
        List<JsonNullable<?>> required = List.of(request.getName(), request.getHalf(), request.getBaseStartOn(),
                request.getAdvStartOn(), request.getVacationStudyStartOn(), request.getSemesterStudyStartOn(),
                request.getBaseWeekdays(), request.getScoreRuleSetId(), request.getPeriods());
        if (required.stream().anyMatch(field -> field.isPresent() && field.get() == null)) {
            throw SeasonSettings.invalid();
        }
    }

    private static <T> T valueOr(JsonNullable<T> requested, T current) {
        return requested.isPresent() ? requested.get() : current;
    }

    /** 보낸 기간만 바꾸고 나머지는 저장된 값을 쓴다. 같은 종류를 두 번 보내면 400이다. */
    private static List<Period> mergedPeriods(List<SeasonPeriod> current,
                                              JsonNullable<List<SeasonPeriodItem>> requested) {
        Map<SeasonPeriod.Type, Period> merged = new EnumMap<>(SeasonPeriod.Type.class);
        current.forEach(p -> merged.put(p.getPeriodType(),
                new Period(p.getPeriodType(), p.getStartDate(), p.getEndDate())));
        if (requested.isPresent()) {
            Set<SeasonPeriod.Type> seen = EnumSet.noneOf(SeasonPeriod.Type.class);
            for (SeasonPeriodItem item : requested.get()) {
                if (item == null || item.getPeriodType() == null || !seen.add(item.getPeriodType())) {
                    throw SeasonSettings.invalid();
                }
                merged.put(item.getPeriodType(),
                        new Period(item.getPeriodType(), item.getStartDate(), item.getEndDate()));
            }
        }
        return List.copyOf(merged.values());
    }

    /** 같은 기간 안의 같은 달력 주. 기간을 고쳐도 이 키가 같은 주차는 id와 휴강 여부를 유지한다. */
    private record WeekKey(SeasonPeriod.Type periodType, LocalDate startDate) {

        static WeekKey of(Week week) {
            return new WeekKey(week.periodType(), week.startDate());
        }
    }

    /** 새로 계산한 주차에 기존 휴강을 옮긴다. 새로 생긴 주차는 휴강이 아니다. */
    private static List<Week> carryVoids(List<Week> generated, List<Week> current) {
        Set<WeekKey> voided = current.stream().filter(Week::isVoid).map(WeekKey::of).collect(Collectors.toSet());
        return generated.stream().map(w -> w.withVoid(voided.contains(WeekKey.of(w)))).toList();
    }

    /**
     * 기간 날짜를 고치고 주차를 맞춘다. 없어지는 주차를 출석부나 제출이 가리키면 409 {@code SEASON_WEEK_IN_USE}, 스터디
     * 진행일이 새 범위를 벗어나면 409 {@code SEASON_SCHEDULE_OUT_OF_RANGE}다. 출석부와 제출을 만드는 쪽은 반기를
     * 먼저 공유 잠금하므로, 반기를 배타 잠금한 지금은 일반 읽기로 참조를 본다.
     * 남는 주차는 번호를 임시값으로 옮긴 뒤 새 번호를 매겨 {@code week_no} UNIQUE 충돌을 피한다.
     */
    private void applyWeeks(Long seasonId, StoredSeasonSchedule stored, List<Period> periods, List<Week> weeks,
                            LocalDate semesterStudyStartOn) {
        Map<WeekKey, SeasonWeek> existing = new LinkedHashMap<>();
        for (Week week : stored.schedule().weeks()) {
            existing.put(WeekKey.of(week), stored.stored(week.weekNo()));
        }
        Set<WeekKey> targetKeys = weeks.stream().map(WeekKey::of).collect(Collectors.toSet());
        List<SeasonWeek> removed = existing.entrySet().stream()
                .filter(e -> !targetKeys.contains(e.getKey())).map(Map.Entry::getValue).toList();
        List<Long> removedIds = removed.stream().map(SeasonWeek::getId).toList();
        if (!removed.isEmpty() && (sessionRepository.existsByWeekIdIn(removedIds)
                || submissionRepository.existsByWeekIdIn(removedIds))) {
            throw new CustomException(ErrorCode.SEASON_WEEK_IN_USE);
        }
        checkStudyDatesInRange(seasonId, stored, periods, weeks, semesterStudyStartOn);
        if (!removed.isEmpty()) {
            try {
                weekRepository.deleteAll(removed);
                weekRepository.flush();
            } catch (DataIntegrityViolationException e) {
                // fk_attendance_session_week와 fk_submission_week가 최종 방어선이다.
                throw new CustomException(ErrorCode.SEASON_WEEK_IN_USE);
            }
        }

        Map<SeasonPeriod.Type, SeasonPeriod> periodByType = stored.periods().stream()
                .collect(Collectors.toMap(SeasonPeriod::getPeriodType, Function.identity()));
        periods.forEach(p -> periodByType.get(p.type()).changeDates(p.startDate(), p.endDate()));

        List<SeasonWeek> kept = existing.entrySet().stream()
                .filter(e -> targetKeys.contains(e.getKey())).map(Map.Entry::getValue).toList();
        kept.forEach(w -> w.renumber(w.getWeekNo() + RENUMBER_OFFSET));
        weekRepository.flush();
        for (Week week : weeks) {
            SeasonWeek row = existing.get(WeekKey.of(week));
            if (row != null) {
                row.renumber(week.weekNo());
            } else {
                weekRepository.save(SeasonWeek.builder().activitySeasonId(seasonId)
                        .periodId(periodByType.get(week.periodType()).getId()).weekNo(week.weekNo())
                        .startDate(week.startDate()).voided(false).build());
            }
        }
        weekRepository.flush();
    }

    /**
     * 스터디 회차와 승인 대기 제출 항목의 진행일은 새 주차와 그 그룹의 새 운영 기간({@link StudyCalendar}) 안에 있어야 한다.
     * BASE 진행일은 보지 않는다(출결 담당 결정 2026-12-20).
     */
    private void checkStudyDatesInRange(Long seasonId, StoredSeasonSchedule stored, List<Period> periods,
                                        List<Week> weeks, LocalDate semesterStudyStartOn) {
        Map<SeasonPeriod.Type, Period> newPeriods = periods.stream()
                .collect(Collectors.toMap(Period::type, Function.identity()));
        List<SubmissionItemRepository.HeldDate> heldDates = new ArrayList<>(studyRoundRepository.findHeldDates(seasonId));
        heldDates.addAll(submissionItemRepository.findHeldDates(seasonId, AttendanceSubmission.Status.PENDING));
        for (SubmissionItemRepository.HeldDate held : heldDates) {
            LocalDate date = held.getHeldOn();
            boolean inWeek = weeks.stream().anyMatch(w -> w.contains(date));
            SeasonPeriod groupPeriod = stored.periodById().get(held.getSeasonPeriodId());
            Period period = groupPeriod == null ? null : newPeriods.get(groupPeriod.getPeriodType());
            boolean inPeriod = period == null
                    || !date.isBefore(period.startDate()) && !date.isAfter(StudyCalendar.operationEnd(
                            period.type(), period.endDate(), semesterStudyStartOn));
            if (!inWeek || !inPeriod) {
                throw new CustomException(ErrorCode.SEASON_SCHEDULE_OUT_OF_RANGE);
            }
        }
    }

    /** 세 부문을 통째로 바꾼다. 부문별 행이 이미 있으므로 요일만 고친다. */
    private void applyWeekdays(Long seasonId, Map<Track, DayOfWeek> weekdays) {
        Map<Track, SeasonBaseWeekday> rows = weekdayRepository.findByActivitySeasonId(seasonId).stream()
                .collect(Collectors.toMap(SeasonBaseWeekday::getTrack, Function.identity()));
        weekdays.forEach((track, day) -> {
            SeasonBaseWeekday row = rows.get(track);
            if (row == null) {
                weekdayRepository.save(SeasonBaseWeekday.builder()
                        .activitySeasonId(seasonId).track(track).dayOfWeek(day).build());
            } else {
                row.changeDay(day);
            }
        });
    }

    // ── ATT-05 ──────────────────────────────────────────────────────

    /**
     * DRAFT 반기를 ACTIVE로 바꾼다. 모든 반기 행을 잠근 뒤 최신 상태로 판정한다.
     *
     * <p>대상이 DRAFT인지를 다른 ACTIVE 반기보다 먼저 본다. 대상이 ARCHIVED면 다른 반기를 종료해도 활성화할 수 없어서,
     * {@code ACTIVE_SEASON_EXISTS}("먼저 종료해 주세요")를 주면 운영진이 할 수 없는 일을 안내하게 된다. 동시에 두 반기를
     * 활성화하면 뒤 요청은 대상이 아직 DRAFT라 409 {@code ACTIVE_SEASON_EXISTS}, 같은 반기를 두 번 보내면 대상이 이미
     * ACTIVE라 409 {@code SEASON_NOT_DRAFT}다.
     */
    public SeasonActivateResponse activate(Long seasonId) {
        List<ActivitySeason> seasons = seasonWriteGuard.lockAllForUpdate();
        ActivitySeason target = seasons.stream().filter(s -> s.getId().equals(seasonId)).findFirst()
                .orElseThrow(() -> new CustomException(ErrorCode.SEASON_NOT_FOUND));
        if (target.getStatus() != ActivitySeason.Status.DRAFT) {
            throw CustomException.withMessage(ErrorCode.SEASON_NOT_DRAFT, ACTIVATE_NOT_DRAFT);
        }
        seasons.stream()
                .filter(s -> s.getStatus() == ActivitySeason.Status.ACTIVE && !s.getId().equals(seasonId))
                .findFirst()
                .ifPresent(active -> {
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("active_season_id", active.getId());
                    data.put("active_season_name", active.getName());
                    throw CustomException.withData(ErrorCode.ACTIVE_SEASON_EXISTS, data);
                });
        target.activate();
        seasonRepository.flush();
        return new SeasonActivateResponse(target.getId(), target.getName(), target.getYear(), target.getHalf(),
                target.getStatus(), false);
    }

    // ── ATT-83 ──────────────────────────────────────────────────────

    /**
     * DRAFT 반기와 딸린 기간·주차·BASE 요일·명단·그룹·그룹 구성원·그룹장 이력을 한 트랜잭션에서 물리 삭제한다. 수정(ATT-04)이 기수를
     * 바꾸지 않으므로, 잘못 확정한 반기는 지우고 다시 확정한다.
     *
     * <p><b>READ COMMITTED로 실행한다.</b> 반기를 잠그기 전에 존재를 일반 읽기로 확인한다(없는 키에 잠금 읽기를 하지
     * 않으려고). REPEATABLE READ에서는 이 읽기가 스냅숏을 고정해, 반기 잠금을 기다리는 사이 커밋된 명단·주차를 뒤의
     * 읽기가 보지 못하고 지우지 못한 행 때문에 FK 위반으로 끝난다. READ COMMITTED에서는 잠근 뒤의 읽기가 최신 커밋을
     * 보고, 갭 잠금도 걸지 않는다. 반기 행의 배타 잠금은 커밋까지 유지된다.
     *
     * <p>반기에 쓰는 경로(명단·그룹·그룹장·출석부·출결 기록·제출 쓰기, 설정 수정·휴강 변경·활성화)는 모두 반기 행을 먼저
     * 잠근다. 그래서 배타 잠금을 얻은 뒤에는 이 반기에 커밋되지 않은 딸린 행이 없고 새로 생기지도 않으며, FK 자식부터
     * (전역 잠금 순서의 역순으로) 지워도 순환 대기가 없다. 알려진 대기: 행을 지울 때 FK 검사가 자식 표 인덱스(명단·기간·
     * 주차·BASE 요일·그룹·그룹 구성원·출석부·출결 기록·그룹장)를 잠금 읽기해, 같은 인덱스 범위에 넣는 다른 반기의 쓰기(확정, 명단
     * 추가, 출석부·기록 저장 등)가 이 삭제가 커밋할 때까지 기다릴 수 있다(교착 아님).
     *
     * <p>출석부나 리더 제출이 하나라도 있으면 지우지 않는다. 아직 없는 표(행사)는 보지 않는다. 방어 검사가 놓친 참조가 남으면 FK 위반을 409
     * {@code SEASON_NOT_DELETABLE}로 바꾸고 모두 롤백한다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long seasonId) {
        seasonWriteGuard.lockDraftForDelete(seasonId);
        if (sessionRepository.existsByActivitySeasonId(seasonId) || submissionRepository.existsBySeasonId(seasonId)) {
            throw new CustomException(ErrorCode.SEASON_NOT_DELETABLE);
        }
        try {
            List<Long> groupIds = groupRepository.findIdsBySeasonId(seasonId);
            if (!groupIds.isEmpty()) {
                groupLeaderRepository.deleteByGroupIdIn(groupIds);
                membershipRepository.deleteByGroupIdIn(groupIds);
            }
            groupRepository.deleteBySeasonId(seasonId);
            enrollmentRepository.deleteBySeasonId(seasonId);
            weekRepository.deleteBySeasonId(seasonId);
            weekdayRepository.deleteBySeasonId(seasonId);
            periodRepository.deleteBySeasonId(seasonId);
            seasonRepository.deleteRowById(seasonId);
        } catch (DataIntegrityViolationException e) {
            throw new CustomException(ErrorCode.SEASON_NOT_DELETABLE);
        }
    }

    // ── 공통 ──────────────────────────────────────────────────────

    /** 앞의 중복 검사를 동시에 통과한 요청은 UNIQUE 위반으로 막고, 위반한 제약 이름으로 409를 고른다. */
    private ActivitySeason saveSeason(ActivitySeason season) {
        try {
            return seasonRepository.saveAndFlush(season);
        } catch (DataIntegrityViolationException e) {
            throw new CustomException(duplicateErrorOf(e));
        }
    }

    private static ErrorCode duplicateErrorOf(DataIntegrityViolationException e) {
        String message = Objects.toString(e.getMostSpecificCause().getMessage());
        if (message.contains(UK_YEAR_HALF)) {
            return ErrorCode.DUPLICATE_ACTIVITY_SEASON;
        }
        if (message.contains(UK_BASE_TERM)) {
            return ErrorCode.DUPLICATE_BASE_TERM;
        }
        if (message.contains(UK_ADV_TERM)) {
            return ErrorCode.DUPLICATE_ADV_TERM;
        }
        throw e;
    }
}
