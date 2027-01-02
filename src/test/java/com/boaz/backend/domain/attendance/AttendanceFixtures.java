package com.boaz.backend.domain.attendance;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.ScoreRule;
import com.boaz.backend.domain.attendance.entity.ScoreRuleSet;
import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.domain.attendance.service.RequiredScoreRuleKeys;
import com.boaz.backend.domain.attendance.service.SeasonSchedule;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 출결 테스트 데이터. 그룹 생성 API 없이 반기·기간·반기 등록·그룹·그룹장 지정을 바로 저장한다.
 * 모든 메서드는 저장 후 flush해서 DB 제약을 그 자리에서 확인한다.
 */
public class AttendanceFixtures {

    private final TestEntityManager em;
    private Long ruleCreatorId;
    private Long defaultRuleSetId;

    public AttendanceFixtures(TestEntityManager em) {
        this.em = em;
    }

    /** 점수 규칙 버전을 만든 운영진 계정. 픽스처마다 하나다. */
    public Long ruleCreatorId() {
        if (ruleCreatorId == null) {
            ruleCreatorId = em.persistFlushFind(Admin.builder()
                    .username("rule_creator_" + System.nanoTime()).password("{noop}pw")
                    .role(Admin.Role.MASTER).name("규칙 작성자").track(Track.ENGINEERING).term(20)
                    .teamName(Admin.TeamName.서비스운영팀)
                    .build()).getId();
        }
        return ruleCreatorId;
    }

    /** 반기가 가리킬 기본 점수 규칙 버전. 규칙 행이 없어 필수 키 검사를 통과하지 못한다. */
    public Long ruleSetId() {
        if (defaultRuleSetId == null) {
            defaultRuleSetId = scoreRuleSet("기본 규칙").getId();
        }
        return defaultRuleSetId;
    }

    /** 점수 규칙 버전과 주어진 키의 규칙 행(모두 1.00점). */
    public ScoreRuleSet scoreRuleSet(String name, RequiredScoreRuleKeys.RuleKey... rules) {
        return scoreRuleSet(name, Arrays.asList(rules));
    }

    public ScoreRuleSet scoreRuleSet(String name, Collection<RequiredScoreRuleKeys.RuleKey> rules) {
        ScoreRuleSet ruleSet = em.persistFlushFind(ScoreRuleSet.builder()
                .name(name).calcVersion(1).unexcusedLateBundleSize(3).studyCompleteMaxAbsences(2)
                .createdAt(LocalDateTime.now()).createdBy(ruleCreatorId())
                .build());
        for (RequiredScoreRuleKeys.RuleKey rule : rules) {
            em.persist(ScoreRule.builder().ruleSetId(ruleSet.getId()).scope(rule.scope()).ruleKey(rule.ruleKey())
                    .points(BigDecimal.ONE).build());
        }
        em.flush();
        return ruleSet;
    }

    /** {@code year}년 {@code half} 반기. 기수는 반기마다 겹치지 않게 연도·반기로 정한다. */
    public ActivitySeason season(int year, ActivitySeason.Half half, ActivitySeason.Status status) {
        int baseTerm = (year - 2000) * 2 + (half == ActivitySeason.Half.H1 ? 0 : 1) - 24;
        LocalDate start = LocalDate.of(year, half == ActivitySeason.Half.H1 ? 1 : 7, 6);
        return em.persistFlushFind(ActivitySeason.builder()
                .name("%d-%d".formatted(year % 100, half == ActivitySeason.Half.H1 ? 1 : 2))
                .baseTerm(baseTerm).advTerm(baseTerm - 1)
                .baseStartOn(start).advStartOn(start)
                .vacationStudyStartOn(start).semesterStudyStartOn(start.plusMonths(2))
                .year(year).half(half).status(status).scoreRuleSetId(ruleSetId())
                .build());
    }

    public SeasonPeriod period(ActivitySeason season, SeasonPeriod.Type type) {
        LocalDate start = type == SeasonPeriod.Type.VACATION
                ? season.getVacationStudyStartOn() : season.getSemesterStudyStartOn();
        return em.persistFlushFind(SeasonPeriod.builder()
                .activitySeasonId(season.getId()).periodType(type)
                .startDate(start).endDate(start.plusWeeks(7))
                .build());
    }

    /**
     * 기간에 붙은 공통 주차. 시작일은 기간 시작일이 속한 주 월요일에서 {@code weekNo - 1}주 뒤다.
     * 출석부의 {@code week_id}는 FK라 실제 주차가 있어야 한다.
     */
    public SeasonWeek week(SeasonPeriod period, int weekNo) {
        LocalDate monday = period.getStartDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return em.persistFlushFind(SeasonWeek.builder()
                .activitySeasonId(period.getActivitySeasonId()).periodId(period.getId())
                .weekNo(weekNo).startDate(monday.plusWeeks(weekNo - 1L))
                .build());
    }

    /** 시작일·리더 입력 시작 주차를 직접 정한 반기. */
    public ActivitySeason season(ActivitySeason season) {
        return em.persistFlushFind(season);
    }

    /** 저장한 기간과 공통 주차. */
    public record Schedule(Map<SeasonPeriod.Type, SeasonPeriod> periods, List<SeasonWeek> weeks) {

        public SeasonPeriod period(SeasonPeriod.Type type) {
            return periods.get(type);
        }

        /** 공통 주차 번호의 주차. */
        public SeasonWeek week(int weekNo) {
            return weeks.get(weekNo - 1);
        }
    }

    /** 방학·학기 기간을 저장하고 {@link SeasonSchedule}로 계산한 공통 주차를 그대로 저장한다. */
    public Schedule schedule(ActivitySeason season, LocalDate vacationStart, LocalDate vacationEnd,
                             LocalDate semesterStart, LocalDate semesterEnd, Integer... voidWeekNos) {
        Map<SeasonPeriod.Type, SeasonPeriod> periods = new EnumMap<>(SeasonPeriod.Type.class);
        periods.put(SeasonPeriod.Type.VACATION, em.persistFlushFind(SeasonPeriod.builder()
                .activitySeasonId(season.getId()).periodType(SeasonPeriod.Type.VACATION)
                .startDate(vacationStart).endDate(vacationEnd).build()));
        periods.put(SeasonPeriod.Type.SEMESTER, em.persistFlushFind(SeasonPeriod.builder()
                .activitySeasonId(season.getId()).periodType(SeasonPeriod.Type.SEMESTER)
                .startDate(semesterStart).endDate(semesterEnd).build()));
        List<SeasonSchedule.Week> weeks = SeasonSchedule.markVoid(SeasonSchedule.generateWeeks(List.of(
                new SeasonSchedule.Period(SeasonPeriod.Type.VACATION, vacationStart, vacationEnd),
                new SeasonSchedule.Period(SeasonPeriod.Type.SEMESTER, semesterStart, semesterEnd))),
                Arrays.asList(voidWeekNos));
        List<SeasonWeek> saved = weeks.stream().map(w -> em.persistFlushFind(SeasonWeek.builder()
                .activitySeasonId(season.getId()).periodId(periods.get(w.periodType()).getId())
                .weekNo(w.weekNo()).startDate(w.startDate()).voided(w.isVoid())
                .build())).toList();
        return new Schedule(periods, saved);
    }

    public Member member(String name, String nameSuffix, int term, Track track, Member.Status status) {
        return em.persistFlushFind(Member.builder()
                .term(term).track(track).name(name).nameSuffix(nameSuffix).status(status)
                .build());
    }

    public MemberEnrollment enroll(Member member, ActivitySeason season, MemberEnrollment.SeasonRole role,
                                   Track parallelTrack) {
        return em.persistFlushFind(MemberEnrollment.builder()
                .memberId(member.getId()).activitySeasonId(season.getId())
                .seasonRole(role).menmenJoined(role != MemberEnrollment.SeasonRole.COMPLETED)
                .parallelTrack(parallelTrack)
                .build());
    }

    /** 등록 취소(deleted_at 채움). version도 1 오른다. */
    public void cancel(MemberEnrollment enrollment) {
        em.find(MemberEnrollment.class, enrollment.getId()).cancel(LocalDateTime.now());
        em.flush();
        em.clear();
    }

    /** 휴동 여부 변경(ATT-21). version도 1 오른다. */
    public void setOnLeave(MemberEnrollment enrollment, boolean onLeave) {
        MemberEnrollment managed = em.find(MemberEnrollment.class, enrollment.getId());
        managed.changeActivity(managed.getBaseSessionPresented(), onLeave, managed.getParallelQuitOn(),
                managed.getParallelQuitType(), managed.getParallelQuitReason());
        em.flush();
        em.clear();
    }

    /** 병행 포기 정보 입력(ATT-21). version도 1 오른다. */
    public void quitParallel(MemberEnrollment enrollment, LocalDate quitOn, MemberEnrollment.ParallelQuitType type) {
        MemberEnrollment managed = em.find(MemberEnrollment.class, enrollment.getId());
        managed.changeActivity(managed.getBaseSessionPresented(), managed.getIsOnLeave(), quitOn, type,
                "취업으로 세션 참여가 어려움");
        em.flush();
        em.clear();
    }

    /** 등록에 BASE 출결 기록 하나를 남긴다. 반기의 방학 기간·1주차·출석부를 함께 만든다. */
    public AttendanceRecord record(ActivitySeason season, MemberEnrollment enrollment) {
        SeasonWeek week = week(period(season, SeasonPeriod.Type.VACATION), 1);
        AttendanceSession session = em.persistFlushFind(
                AttendanceSession.base(season.getId(), week.getId(), Track.ANALYSIS, week.getStartDate()));
        return em.persistFlushFind(AttendanceRecord.builder()
                .sessionId(session.getId()).enrollmentId(enrollment.getId())
                .status(AttendanceRecord.Status.PRESENT).source(AttendanceRecord.Source.DIRECT)
                .build());
    }

    public Member member(String name) {
        return em.persistFlushFind(Member.builder()
                .term(27).track(Track.ENGINEERING).name(name).status(Member.Status.ACTIVE)
                .build());
    }

    /** 회원에 연결된 그룹리더 관리자 계정. */
    public Admin admin(Member member) {
        return em.persistFlushFind(Admin.builder()
                .username("leader" + member.getId()).password("{noop}pw")
                .role(Admin.Role.HOST).name(member.getName()).track(member.getTrack()).term(member.getTerm())
                .teamName(Admin.TeamName.그룹리더).memberId(member.getId())
                .build());
    }

    public MemberEnrollment enroll(Member member, ActivitySeason season) {
        return em.persistFlushFind(MemberEnrollment.builder()
                .memberId(member.getId()).activitySeasonId(season.getId())
                .seasonRole(MemberEnrollment.SeasonRole.ADV).menmenJoined(true)
                .build());
    }

    public ActivityGroup generalStudy(SeasonPeriod period, String name) {
        return em.persistFlushFind(ActivityGroup.builder()
                .activitySeasonId(period.getActivitySeasonId()).seasonPeriodId(period.getId())
                .groupType(ActivityGroup.GroupType.STUDY).studyKind(ActivityGroup.StudyKind.GENERAL)
                .name(name).plannedSessions(10)
                .build());
    }

    public ActivityGroup menmen(SeasonPeriod period, String name, Track track) {
        return em.persistFlushFind(ActivityGroup.builder()
                .activitySeasonId(period.getActivitySeasonId()).seasonPeriodId(period.getId())
                .groupType(ActivityGroup.GroupType.STUDY).studyKind(ActivityGroup.StudyKind.MENMEN)
                .name(name).track(track).plannedSessions(7)
                .build());
    }

    public ActivityGroup advTeam(ActivitySeason season, String name) {
        return advTeam(season, name, Track.ENGINEERING);
    }

    public ActivityGroup advTeam(ActivitySeason season, String name, Track track) {
        return em.persistFlushFind(ActivityGroup.builder()
                .activitySeasonId(season.getId())
                .groupType(ActivityGroup.GroupType.ADV_TEAM)
                .name(name).track(track)
                .build());
    }

    /** 팀·주차의 ADV 제출. 제출 API(출결-05 #283) 없이 행을 바로 넣는다. 회원마다 출석 항목을 하나씩 넣는다. */
    public AttendanceSubmission advSubmission(ActivityGroup team, SeasonWeek week, AttendanceSubmission.Status status,
                                              MemberEnrollment... members) {
        AttendanceSubmission submission = em.persistFlushFind(AttendanceSubmission.builder()
                .groupId(team.getId()).weekId(week.getId()).status(status)
                .submittedBy(ruleCreatorId()).submittedAt(LocalDateTime.of(2026, 8, 1, 21, 10))
                .build());
        for (MemberEnrollment member : members) {
            em.persistAndFlush(SubmissionItem.builder()
                    .submissionId(submission.getId()).slotKey(SubmissionItem.ADV_SLOT_KEY)
                    .enrollmentId(member.getId()).status(AttendanceRecord.Status.PRESENT)
                    .build());
        }
        return submission;
    }

    /** 일반 스터디 {@code roundNo}회차 제출과 {@code heldOn}에 출석한 회원 항목 하나. */
    public AttendanceSubmission studySubmission(ActivityGroup study, SeasonWeek week, int roundNo, LocalDate heldOn,
                                                AttendanceSubmission.Status status, MemberEnrollment member) {
        AttendanceSubmission submission = em.persistFlushFind(AttendanceSubmission.builder()
                .groupId(study.getId()).weekId(week.getId()).roundNo(roundNo).status(status)
                .submittedBy(ruleCreatorId()).submittedAt(LocalDateTime.of(2026, 8, 1, 21, 10))
                .build());
        em.persistAndFlush(SubmissionItem.builder()
                .submissionId(submission.getId()).slotKey("R" + roundNo + ":GENERAL").roundNo(roundNo).heldOn(heldOn)
                .studyRow(AttendanceSession.StudyRow.GENERAL)
                .enrollmentId(member.getId()).status(AttendanceRecord.Status.PRESENT)
                .build());
        return submission;
    }

    /** 반기의 부문별 BASE 활동 요일: 시각화 월, 엔지니어링 수, 분석 목. */
    public void baseWeekdays(ActivitySeason season) {
        Map.of(Track.VISUALIZATION, DayOfWeek.MONDAY, Track.ENGINEERING, DayOfWeek.WEDNESDAY,
                Track.ANALYSIS, DayOfWeek.THURSDAY).forEach((track, day) -> em.persist(SeasonBaseWeekday.builder()
                .activitySeasonId(season.getId()).track(track).dayOfWeek(day).build()));
        em.flush();
    }

    /** 스터디 회차 행. */
    public StudyRound studyRound(ActivityGroup study, int roundNo, LocalDate heldOn) {
        return em.persistFlushFind(StudyRound.builder().groupId(study.getId()).roundNo(roundNo).heldOn(heldOn).build());
    }

    /** 회차·출결 행 출석부의 공식 기록. 출석부가 없으면 만든다. */
    public AttendanceRecord studyRecord(ActivityGroup study, StudyRound round, AttendanceSession.StudyRow row,
                                        MemberEnrollment member, AttendanceRecord.Status status) {
        return record(AttendanceSession.study(study.getActivitySeasonId(), round.getId(), row), member, status);
    }

    /** 부문·주차 BASE 출석부의 공식 기록. 출석부가 없으면 {@code heldOn} 진행일로 만든다. */
    public AttendanceRecord baseRecord(Track track, SeasonWeek week, LocalDate heldOn, MemberEnrollment member,
                                       AttendanceRecord.Status status) {
        return record(AttendanceSession.base(week.getActivitySeasonId(), week.getId(), track, heldOn), member, status);
    }

    /** 팀·주차 ADV 출석부의 공식 기록. 출석부가 없으면 만든다. */
    public AttendanceRecord advRecord(ActivityGroup team, SeasonWeek week, MemberEnrollment member,
                                      AttendanceRecord.Status status) {
        return record(AttendanceSession.adv(team.getActivitySeasonId(), week.getId(), team.getId()), member, status);
    }

    /** 부문·주차 ADV 부문 출석부의 공식 기록(부문 입력 주차). 출석부가 없으면 만든다. */
    public AttendanceRecord advTrackRecord(Track track, SeasonWeek week, MemberEnrollment member,
                                           AttendanceRecord.Status status) {
        return record(AttendanceSession.advTrack(week.getActivitySeasonId(), week.getId(), track), member, status);
    }

    private AttendanceRecord record(AttendanceSession draft, MemberEnrollment member, AttendanceRecord.Status status) {
        AttendanceSession session = em.getEntityManager()
                .createQuery("SELECT s FROM AttendanceSession s WHERE s.sessionKey = :key", AttendanceSession.class)
                .setParameter("key", draft.key()).getResultStream().findFirst()
                .orElseGet(() -> em.persistFlushFind(draft));
        return em.persistFlushFind(AttendanceRecord.builder()
                .sessionId(session.getId()).enrollmentId(member.getId())
                .status(status).source(AttendanceRecord.Source.DIRECT)
                .build());
    }

    /** 반기는 그룹의 반기로 넣는다. 등록이 다른 반기면 복합 FK가 막는다. */
    public AdminGroupLeader assignLeader(ActivityGroup group, MemberEnrollment enrollment) {
        return em.persistFlushFind(AdminGroupLeader.builder()
                .groupId(group.getId()).enrollmentId(enrollment.getId())
                .activitySeasonId(group.getActivitySeasonId())
                .assignedAt(LocalDateTime.now())
                .build());
    }

    /** 반기는 그룹의 반기로 넣는다. 등록이 다른 반기면 복합 FK가 막는다. */
    public GroupMembership addMember(ActivityGroup group, MemberEnrollment enrollment) {
        return addMember(group, enrollment, null);
    }

    public GroupMembership addMember(ActivityGroup group, MemberEnrollment enrollment, LocalDate assignedOn) {
        return em.persistFlushFind(GroupMembership.builder()
                .groupId(group.getId()).enrollmentId(enrollment.getId())
                .activitySeasonId(group.getActivitySeasonId()).assignedOn(assignedOn)
                .build());
    }

    /** 그룹장 교체: 현재 그룹장을 해임하고 새 그룹장을 지정한다. */
    public AdminGroupLeader changeLeader(AdminGroupLeader current, MemberEnrollment next) {
        AdminGroupLeader managed = em.find(AdminGroupLeader.class, current.getId());
        managed.revoke(LocalDateTime.now());
        em.flush();
        return em.persistFlushFind(AdminGroupLeader.builder()
                .groupId(managed.getGroupId()).enrollmentId(next.getId())
                .activitySeasonId(managed.getActivitySeasonId())
                .assignedAt(LocalDateTime.now())
                .build());
    }
}
