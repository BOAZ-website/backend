package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.response.AdvDashboardResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvWeekSheetResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.AdvWeekState.EntryMode;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.MutableClock;
import com.boaz.backend.support.TestcontainersBase;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * ADV 출석부 조회(ATT-41). 실제 MySQL에 반기·주차·팀·기록·제출을 저장해 확인한다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), ADV 시작 07-13(2주차), 휴강 5주차, 리더 입력 시작은
 * ADV 3주차(공통 4주차). 오늘은 2026-08-12(6주차)다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvSheetQueryService.class, AdvSheetLoader.class, AdvRosterPolicy.class, SeasonQueryService.class,
        MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("ATT-41 ADV 출석부 조회")
class AdvSheetQueryServiceTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired AdvSheetQueryService service;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private ActivityGroup team;
    private MemberEnrollment seoyeon;
    private MemberEnrollment jihun;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        clock.setToday(LocalDate.of(2026, 8, 12));
        season = fx.season(ActivitySeason.builder()
                .name("26-2").baseTerm(28).advTerm(27)
                .baseStartOn(LocalDate.of(2026, 7, 6)).advStartOn(LocalDate.of(2026, 7, 13))
                .vacationStudyStartOn(LocalDate.of(2026, 7, 20)).semesterStudyStartOn(LocalDate.of(2026, 9, 7))
                .year(2026).half(ActivitySeason.Half.H2).status(ActivitySeason.Status.ACTIVE)
                .advLeaderEntryFromWeekNo(3).scoreRuleSetId(fx.ruleSetId())
                .build());
        s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 5);
        team = fx.advTeam(season, "ADV 1팀");
        seoyeon = join(team, "이서연", null, 27);
        jihun = join(team, "박지훈", null, 27);
    }

    private MemberEnrollment join(ActivityGroup group, String name, String suffix, int term) {
        MemberEnrollment enrollment = fx.enroll(
                fx.member(name, suffix, term, Track.ENGINEERING, Member.Status.ACTIVE), season, SeasonRole.ADV, null);
        fx.addMember(group, enrollment);
        return enrollment;
    }

    private void updateSeason(String field, Object value) {
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s." + field + " = :v WHERE s.id = :id")
                .setParameter("v", value).setParameter("id", season.getId()).executeUpdate();
        em.clear();
    }

    private AdvWeekSheetResponse sheet(int weekNo) {
        em.flush();
        em.clear();
        return (AdvWeekSheetResponse) service.getSheet(null, s.week(weekNo).getId());
    }

    private AdvWeekSheetResponse.Team teamAt(int weekNo) {
        return teamAt(weekNo, team);
    }

    private AdvWeekSheetResponse.Team teamAt(int weekNo, ActivityGroup group) {
        return sheet(weekNo).teams().stream().filter(t -> t.groupId().equals(group.getId())).findFirst().orElseThrow();
    }

    private AdvDashboardResponse dashboard() {
        em.flush();
        em.clear();
        return (AdvDashboardResponse) service.getSheet(season.getId(), null);
    }

    private static AdvWeekSheetResponse.Member memberOf(AdvWeekSheetResponse.Team team, MemberEnrollment enrollment) {
        return team.members().stream().filter(m -> m.enrollmentId().equals(enrollment.getId())).findFirst()
                .orElseThrow();
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    // ── 주차 조회 ──────────────────────────────────────────────────

    @Test
    @DisplayName("TC-001 주차 정보, 리더 입력 시작 주차(휴강을 건너뛴 ADV 번호와 그 공통 주차), 허용 상태 8종, ADV 실질 주차 번호를 준다. "
            + "진행일은 null이고 조회로 출석부를 만들지 않는다")
    void week() {
        AdvWeekSheetResponse response = sheet(6);

        assertThat(response.season()).isEqualTo(
                new BaseSheetResponse.Season(season.getId(), ActivitySeason.Status.ACTIVE));
        assertThat(response.week()).isEqualTo(new AdvWeekSheetResponse.Week(s.week(6).getId(), 6,
                SeasonPeriod.Type.VACATION, 6, LocalDate.of(2026, 8, 10), LocalDate.of(2026, 8, 16), false, true,
                false));
        assertThat(response.advLeaderEntryFromWeekNo()).isEqualTo(3);
        assertThat(response.advLeaderEntryFromWeek())
                .isEqualTo(new AdvWeekSheetResponse.EntryWeek(s.week(4).getId(), 4));
        assertThat(response.allowedStatuses()).containsExactly(Status.PRESENT, Status.LATE, Status.EARLY_LEAVE,
                Status.EXCUSED_ABSENCE, Status.APPROVED_ABSENCE, Status.REMOTE, Status.UNEXCUSED_LATE,
                Status.UNEXCUSED_ABSENCE);
        assertThat(response.teams()).singleElement().satisfies(t -> {
            assertThat(t.activityWeekNo()).isEqualTo(4);
            assertThat(t.session()).isEqualTo(new AdvWeekSheetResponse.Session(null, null));
            assertThat(t.submission()).isEqualTo(new AdvWeekSheetResponse.Submission(null, null, null, null));
        });
        assertThat(teamAt(1).activityWeekNo()).isNull();
        assertThat(teamAt(5).activityWeekNo()).isNull();
        assertThat(em.getEntityManager().createQuery("SELECT COUNT(s) FROM AttendanceSession s", Long.class)
                .getSingleResult()).isZero();
    }

    @Test
    @DisplayName("TC-002 팀은 부문 → 이름 순, 팀원은 기수 내림차순 → 이름 → 동명이인 표시(없는 회원 먼저) 순. 삭제한 팀, 스터디, 다른 "
            + "반기 팀은 뺀다")
    void order() {
        ActivityGroup second = fx.advTeam(season, "ADV 2팀");
        ActivityGroup analysis = fx.advTeam(season, "ADV 3팀", Track.ANALYSIS);
        ActivityGroup deleted = fx.advTeam(season, "ADV 0팀");
        em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = NOW() WHERE id = :id")
                .setParameter("id", deleted.getId()).executeUpdate();
        fx.generalStudy(s.period(SeasonPeriod.Type.VACATION), "스터디 A");
        fx.advTeam(fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT), "ADV 9팀");
        MemberEnrollment suffixed = join(team, "박지훈", "B", 27);
        MemberEnrollment senior = join(team, "하은우", null, 26);
        MemberEnrollment junior = join(team, "하은우", null, 28);

        AdvWeekSheetResponse response = sheet(6);

        assertThat(response.teams()).extracting(AdvWeekSheetResponse.Team::groupId)
                .containsExactly(analysis.getId(), team.getId(), second.getId());
        assertThat(response.teams().get(0).members()).isEmpty();
        assertThat(response.teams().get(1).members()).extracting(AdvWeekSheetResponse.Member::enrollmentId)
                .containsExactly(junior.getId(), jihun.getId(), suffixed.getId(), seoyeon.getId(), senior.getId());
    }

    @Test
    @DisplayName("TC-003 입력 구간: ADV 번호가 시작 번호 이상이면 LEADER_SUBMISSION, ADV 1주차 전과 그보다 앞은 DIRECT. 휴강 주차는 바로 앞 "
            + "ADV 주차 번호로 정한다. 시작 번호가 없으면 모두 DIRECT, 가리키는 주차가 없으면 시작 주차는 null")
    void entryMode() {
        assertThat(sheet(1).entryMode()).isEqualTo(EntryMode.DIRECT);
        assertThat(sheet(3).entryMode()).isEqualTo(EntryMode.DIRECT);
        assertThat(sheet(4).entryMode()).isEqualTo(EntryMode.LEADER_SUBMISSION);
        assertThat(sheet(5).entryMode()).isEqualTo(EntryMode.LEADER_SUBMISSION);

        updateSeason("advLeaderEntryFromWeekNo", 4);
        assertThat(sheet(5).entryMode()).isEqualTo(EntryMode.DIRECT);
        assertThat(sheet(6).entryMode()).isEqualTo(EntryMode.LEADER_SUBMISSION);
        assertThat(sheet(6).advLeaderEntryFromWeek().weekNo()).isEqualTo(6);

        updateSeason("advLeaderEntryFromWeekNo", 99);
        assertThat(sheet(22).entryMode()).isEqualTo(EntryMode.DIRECT);
        assertThat(sheet(22).advLeaderEntryFromWeek()).isNull();

        updateSeason("advLeaderEntryFromWeekNo", null);
        assertThat(sheet(22).entryMode()).isEqualTo(EntryMode.DIRECT);
        assertThat(sheet(22).advLeaderEntryFromWeekNo()).isNull();
        assertThat(sheet(22).advLeaderEntryFromWeek()).isNull();
    }

    @Test
    @DisplayName("TC-004 리더 입력 구간이 마감됐는데 기록도 승인 대기 제출도 없는 팀원은 미제출 결석(UNEXCUSED_ABSENCE)으로 계산하고 저장하지 "
            + "않는다. 직접 기록한 무단결석은 미제출이 아니고, 승인 대기면 계산하지 않으며, 승인했는데 기록이 없으면 계산한다")
    void missingSubmission() {
        fx.advRecord(team, s.week(4), jihun, Status.UNEXCUSED_ABSENCE);
        ActivityGroup pending = fx.advTeam(season, "ADV 2팀");
        MemberEnrollment waiting = join(pending, "정하늘", null, 27);
        fx.advSubmission(pending, s.week(4), AttendanceSubmission.Status.PENDING, waiting);
        ActivityGroup confirmed = fx.advTeam(season, "ADV 3팀");
        MemberEnrollment deleted = join(confirmed, "최유진", null, 27);
        fx.advSubmission(confirmed, s.week(4), AttendanceSubmission.Status.CONFIRMED, deleted);

        AdvWeekSheetResponse.Team own = teamAt(4);
        assertThat(memberOf(own, seoyeon))
                .extracting(AdvWeekSheetResponse.Member::record, AdvWeekSheetResponse.Member::effectiveStatus,
                        AdvWeekSheetResponse.Member::isMissingSubmission)
                .containsExactly(null, Status.UNEXCUSED_ABSENCE, true);
        assertThat(memberOf(own, jihun).effectiveStatus()).isEqualTo(Status.UNEXCUSED_ABSENCE);
        assertThat(memberOf(own, jihun).isMissingSubmission()).isFalse();
        assertThat(own.summary()).isEqualTo(new AdvWeekSheetResponse.Summary(2, 1, 1, 1,
                List.of(new BaseSheetResponse.StatusCount(Status.UNEXCUSED_ABSENCE, 1))));
        assertThat(memberOf(teamAt(4, pending), waiting).effectiveStatus()).isNull();
        assertThat(teamAt(4, pending).summary().missingSubmissionCount()).isZero();
        assertThat(memberOf(teamAt(4, confirmed), deleted).isMissingSubmission()).isTrue();
        assertThat(em.getEntityManager().createQuery("SELECT COUNT(r) FROM AttendanceRecord r", Long.class)
                .getSingleResult()).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-005 부문 입력 주차, 휴강 주차, 마감 전 주차의 빈 칸은 미제출 결석이 아니다. 마감은 종료일 다음 날부터다")
    void notMissing() {
        for (int weekNo : List.of(1, 3, 5, 6)) {
            assertThat(teamAt(weekNo).summary().missingSubmissionCount()).as("%d주차", weekNo).isZero();
            assertThat(memberOf(teamAt(weekNo), seoyeon).effectiveStatus()).as("%d주차", weekNo).isNull();
        }

        clock.setNow(LocalDate.of(2026, 8, 2).atTime(23, 59, 59));
        assertThat(sheet(4).week().isClosed()).isFalse();
        assertThat(teamAt(4).summary().missingSubmissionCount()).isZero();
        clock.setNow(LocalDate.of(2026, 8, 3).atStartOfDay());
        assertThat(sheet(4).week().isClosed()).isTrue();
        assertThat(teamAt(4).summary().missingSubmissionCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("TC-006 직접 입력 가능 여부: 진행 중 반기의 팀 입력 주차면 미래·휴강·마감 주차도 true. 승인 대기 제출 SUBMISSION_PENDING, DRAFT "
            + "SEASON_NOT_ACTIVE, ARCHIVED SEASON_ARCHIVED(반기 상태가 먼저). 승인한 제출은 막지 않는다")
    void canDirectEdit() {
        for (int weekNo : List.of(4, 5, 6, 22)) {
            assertThat(teamAt(weekNo).canDirectEdit()).as("%d주차", weekNo).isTrue();
            assertThat(teamAt(weekNo).directEditBlockedReason()).isNull();
        }
        fx.advSubmission(team, s.week(4), AttendanceSubmission.Status.PENDING, seoyeon);
        fx.advSubmission(team, s.week(6), AttendanceSubmission.Status.CONFIRMED, seoyeon);

        assertThat(teamAt(4).canDirectEdit()).isFalse();
        assertThat(teamAt(4).directEditBlockedReason()).isEqualTo("SUBMISSION_PENDING");
        assertThat(teamAt(6).canDirectEdit()).isTrue();
        updateSeason("status", ActivitySeason.Status.DRAFT);
        assertThat(teamAt(4).directEditBlockedReason()).isEqualTo("SEASON_NOT_ACTIVE");
        updateSeason("status", ActivitySeason.Status.ARCHIVED);
        assertThat(teamAt(4).directEditBlockedReason()).isEqualTo("SEASON_ARCHIVED");
        assertThat(teamAt(4).canDirectEdit()).isFalse();
    }

    @Test
    @DisplayName("TC-007 제출의 id·상태·version과 +09:00을 붙인 제출 일시, 출석부 id와 기록의 id·상태·출처·version을 준다")
    void submissionAndRecord() {
        AttendanceSubmission submission = fx.advSubmission(team, s.week(4), AttendanceSubmission.Status.PENDING,
                seoyeon);
        AttendanceRecord record = fx.advRecord(team, s.week(4), jihun, Status.EARLY_LEAVE);

        AdvWeekSheetResponse.Team result = teamAt(4);

        assertThat(result.submission()).isEqualTo(new AdvWeekSheetResponse.Submission(submission.getId(),
                AttendanceSubmission.Status.PENDING, 0L, OffsetDateTime.parse("2026-08-01T21:10:00+09:00")));
        assertThat(result.submission().submittedAt()).hasToString("2026-08-01T21:10+09:00");
        assertThat(result.session()).isEqualTo(new AdvWeekSheetResponse.Session(record.getSessionId(), null));
        assertThat(memberOf(result, jihun).record()).isEqualTo(new BaseSheetResponse.Record(record.getId(),
                Status.EARLY_LEAVE, AttendanceRecord.Source.DIRECT, 0L));
        assertThat(memberOf(result, jihun).effectiveStatus()).isEqualTo(Status.EARLY_LEAVE);
    }

    @Test
    @DisplayName("TC-008 비대면 기록이 한 명이라도 있으면 팀 비대면이고 개인 상태는 그대로다. 누적 횟수는 이 주차까지, 한 주차에 여러 명이어도 "
            + "1회, 팀마다 따로 센다")
    void teamRemote() {
        ActivityGroup other = fx.advTeam(season, "ADV 2팀");
        MemberEnrollment haneul = join(other, "정하늘", null, 27);
        fx.advTrackRecord(Track.ENGINEERING, s.week(2), seoyeon, Status.REMOTE);
        fx.advTrackRecord(Track.ENGINEERING, s.week(2), jihun, Status.REMOTE);
        fx.advTrackRecord(Track.ENGINEERING, s.week(3), seoyeon, Status.PRESENT);
        fx.advRecord(team, s.week(4), seoyeon, Status.REMOTE);
        fx.advRecord(team, s.week(4), jihun, Status.PRESENT);
        fx.advRecord(team, s.week(7), seoyeon, Status.REMOTE);
        fx.advTrackRecord(Track.ENGINEERING, s.week(3), haneul, Status.REMOTE);

        assertThat(teamAt(1)).extracting(AdvWeekSheetResponse.Team::isTeamRemote,
                AdvWeekSheetResponse.Team::teamRemoteCount).containsExactly(false, 0);
        assertThat(teamAt(3)).extracting(AdvWeekSheetResponse.Team::isTeamRemote,
                AdvWeekSheetResponse.Team::teamRemoteCount).containsExactly(false, 1);
        assertThat(teamAt(4)).extracting(AdvWeekSheetResponse.Team::isTeamRemote,
                AdvWeekSheetResponse.Team::teamRemoteCount).containsExactly(true, 2);
        assertThat(memberOf(teamAt(4), jihun).effectiveStatus()).isEqualTo(Status.PRESENT);
        assertThat(teamAt(4, other).teamRemoteCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-009 집계는 지금 팀원 기준이고 상태별 인원은 허용 상태 순서로 0명을 뺀다. 팀에서 뺀 회원의 팀 출석부 기록은 세지 않지만 팀 "
            + "비대면에는 들어간다")
    void summary() {
        MemberEnrollment haneul = join(team, "정하늘", null, 27);
        MemberEnrollment left = fx.enroll(fx.member("한지민"), season);
        fx.advRecord(team, s.week(6), seoyeon, Status.UNEXCUSED_LATE);
        fx.advRecord(team, s.week(6), jihun, Status.PRESENT);
        fx.advRecord(team, s.week(6), left, Status.REMOTE);

        AdvWeekSheetResponse.Team result = teamAt(6);

        assertThat(result.summary()).isEqualTo(new AdvWeekSheetResponse.Summary(3, 2, 1, 0, List.of(
                new BaseSheetResponse.StatusCount(Status.PRESENT, 1),
                new BaseSheetResponse.StatusCount(Status.UNEXCUSED_LATE, 1))));
        assertThat(result.members()).extracting(AdvWeekSheetResponse.Member::enrollmentId)
                .containsExactlyInAnyOrder(seoyeon.getId(), jihun.getId(), haneul.getId());
        assertThat(result.isTeamRemote()).isTrue();
    }

    @Test
    @DisplayName("TC-010 [예외] week_id·season_id 둘 다 없음 → 400 INVALID_INPUT_VALUE, 없는 주차 → 404 WEEK_NOT_FOUND, 없는 반기 → 404 "
            + "SEASON_NOT_FOUND. week_id가 있으면 season_id는 보지 않는다")
    void errors() {
        assertError(() -> service.getSheet(null, null), ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> service.getSheet(null, 999_999L), ErrorCode.WEEK_NOT_FOUND);
        assertError(() -> service.getSheet(999_999L, null), ErrorCode.SEASON_NOT_FOUND);
        assertThat(service.getSheet(999_999L, s.week(4).getId())).isInstanceOf(AdvWeekSheetResponse.class);
    }

    // ── 전체 주차 대시보드 ─────────────────────────────────────────

    @Test
    @DisplayName("TC-011 week_id 없이 season_id를 보내면 반기 전체 주차를 week_no 순 열로 준다. 휴강·ADV 1주차 전의 실질 주차 번호는 null, "
            + "마감·미래 여부는 오늘 기준이다")
    void dashboardWeeks() {
        AdvDashboardResponse response = dashboard();

        assertThat(response.season().seasonId()).isEqualTo(season.getId());
        assertThat(response.allowedStatuses()).hasSize(8);
        assertThat(response.weeks()).hasSize(22);
        assertThat(response.weeks().subList(0, 8))
                .extracting(AdvDashboardResponse.Week::weekNo, AdvDashboardResponse.Week::activityWeekNo,
                        AdvDashboardResponse.Week::isVoid, AdvDashboardResponse.Week::isClosed,
                        AdvDashboardResponse.Week::isFuture)
                .containsExactly(tuple(1, null, false, true, false), tuple(2, 1, false, true, false),
                        tuple(3, 2, false, true, false), tuple(4, 3, false, true, false),
                        tuple(5, null, true, true, false), tuple(6, 4, false, false, false),
                        tuple(7, 5, false, false, true), tuple(8, 6, false, false, true));
        assertThat(response.weeks().get(7)).extracting(AdvDashboardResponse.Week::weekId,
                AdvDashboardResponse.Week::periodType, AdvDashboardResponse.Week::periodWeekNo)
                .containsExactly(s.week(8).getId(), SeasonPeriod.Type.SEMESTER, 1);
    }

    @Test
    @DisplayName("TC-012 칸은 열과 같은 순서·길이이고 기록 상태, 미제출 결석, 제출 상태를 준다. 미래 주차 기록도 보이고, ADV 1주차 전 칸은 "
            + "기록이 있어도 null·false다")
    void dashboardCells() {
        fx.advTrackRecord(Track.ENGINEERING, s.week(1), jihun, Status.PRESENT);
        fx.advTrackRecord(Track.ENGINEERING, s.week(2), jihun, Status.REMOTE);
        fx.advRecord(team, s.week(7), jihun, Status.LATE);
        fx.advSubmission(team, s.week(6), AttendanceSubmission.Status.PENDING, jihun);

        AdvDashboardResponse response = dashboard();

        AdvDashboardResponse.Row row = response.rows().stream()
                .filter(r -> r.enrollmentId().equals(jihun.getId())).findFirst().orElseThrow();
        assertThat(row).extracting(AdvDashboardResponse.Row::name, AdvDashboardResponse.Row::term,
                AdvDashboardResponse.Row::groupId, AdvDashboardResponse.Row::groupName,
                AdvDashboardResponse.Row::track)
                .containsExactly("박지훈", 27, team.getId(), "ADV 1팀", Track.ENGINEERING);
        assertThat(row.cells()).extracting(AdvDashboardResponse.Cell::weekId)
                .containsExactlyElementsOf(response.weeks().stream().map(AdvDashboardResponse.Week::weekId).toList());
        assertThat(row.cells().subList(0, 7))
                .extracting(AdvDashboardResponse.Cell::status, AdvDashboardResponse.Cell::effectiveStatus,
                        AdvDashboardResponse.Cell::isMissingSubmission, AdvDashboardResponse.Cell::submissionStatus)
                .containsExactly(tuple(null, null, false, null),
                        tuple(Status.REMOTE, Status.REMOTE, false, null),
                        tuple(null, null, false, null),
                        tuple(null, Status.UNEXCUSED_ABSENCE, true, null),
                        tuple(null, null, false, null),
                        tuple(null, null, false, AttendanceSubmission.Status.PENDING),
                        tuple(Status.LATE, Status.LATE, false, null));
    }

    @Test
    @DisplayName("TC-013 두 팀에 속한 병행 회원은 팀마다 한 행이고 칸은 그 팀(부문 입력 주차는 그 팀 부문) 기록만 본다. 삭제한 팀의 팀원과 팀이 없는 ADV 회원은 행이 없다")
    void dashboardRows() {
        ActivityGroup analysis = fx.advTeam(season, "ADV 1팀", Track.ANALYSIS);
        fx.addMember(analysis, jihun);
        fx.advTrackRecord(Track.ANALYSIS, s.week(2), jihun, Status.LATE);
        ActivityGroup deleted = fx.advTeam(season, "ADV 2팀");
        join(deleted, "정하늘", null, 27);
        em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = NOW() WHERE id = :id")
                .setParameter("id", deleted.getId()).executeUpdate();
        fx.enroll(fx.member("한지민"), season);

        AdvDashboardResponse response = dashboard();

        assertThat(response.rows()).extracting(AdvDashboardResponse.Row::enrollmentId, AdvDashboardResponse.Row::groupId)
                .containsExactlyInAnyOrder(tuple(jihun.getId(), analysis.getId()), tuple(jihun.getId(), team.getId()),
                        tuple(seoyeon.getId(), team.getId()));
        assertThat(response.rows()).filteredOn(r -> r.enrollmentId().equals(jihun.getId()))
                .extracting(AdvDashboardResponse.Row::groupId, r -> r.cells().get(1).status())
                .containsExactlyInAnyOrder(tuple(analysis.getId(), Status.LATE), tuple(team.getId(), null));
    }

    @Test
    @DisplayName("TC-015 주차 조회에서 두 팀에 속한 병행 회원은 두 팀의 구성원으로 나오고, 기록·미제출 결석·집계는 그 팀 것만 본다")
    void weekSheetOfTwoTeams() {
        ActivityGroup analysis = fx.advTeam(season, "ADV 1팀", Track.ANALYSIS);
        fx.addMember(analysis, jihun);
        // 4주차: ADV 3주차라 리더 입력 구간이고 마감됐다. 엔지니어링 팀에만 기록이 있다.
        fx.advRecord(team, s.week(4), jihun, Status.PRESENT);

        AdvWeekSheetResponse.Team own = teamAt(4, team);
        AdvWeekSheetResponse.Team parallel = teamAt(4, analysis);

        assertThat(memberOf(own, jihun).record().status()).isEqualTo(Status.PRESENT);
        assertThat(memberOf(own, jihun).isMissingSubmission()).isFalse();
        assertThat(own.summary().totalCount()).isEqualTo(2);
        assertThat(memberOf(parallel, jihun).effectiveStatus()).isEqualTo(Status.UNEXCUSED_ABSENCE);
        assertThat(memberOf(parallel, jihun).isMissingSubmission()).isTrue();
        assertThat(parallel.summary().totalCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-014 ADV 팀이 없는 반기도 열은 주고 행은 빈 배열이다. 주차 조회의 팀도 빈 배열이다")
    void noTeams() {
        em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = NOW()").executeUpdate();

        assertThat(dashboard().weeks()).hasSize(22);
        assertThat(dashboard().rows()).isEmpty();
        assertThat(sheet(4).teams()).isEmpty();
    }

    // ── 휴동·병행 포기·배정 전 ──────────────────────────────────────

    /** 주차 조회와 대시보드에서 {@code member}가 미제출 결석인 공통 주차(4, 6, 7, 8주차 가운데). 두 조회가 같은지도 본다. */
    private List<Integer> missingWeeks(ActivityGroup group, MemberEnrollment member) {
        AdvDashboardResponse.Row row = dashboard().rows().stream()
                .filter(r -> r.groupId().equals(group.getId()) && r.enrollmentId().equals(member.getId()))
                .findFirst().orElseThrow();
        return Stream.of(4, 6, 7, 8).filter(no -> {
            AdvWeekSheetResponse.Team result = teamAt(no, group);
            AdvWeekSheetResponse.Member cell = memberOf(result, member);
            assertThat(cell.effectiveStatus()).isEqualTo(cell.isMissingSubmission() ? Status.UNEXCUSED_ABSENCE : null);
            assertThat(row.cells().get(no - 1)).extracting(AdvDashboardResponse.Cell::isMissingSubmission,
                            AdvDashboardResponse.Cell::effectiveStatus)
                    .containsExactly(cell.isMissingSubmission(), cell.effectiveStatus());
            return cell.isMissingSubmission();
        }).toList();
    }

    @Test
    @DisplayName("TC-018 휴동 회원은 모든 주차의 미제출 결석에서 빠진다. 명단과 집계 인원에는 남고 이미 있는 기록은 그대로 준다")
    void onLeaveMember() {
        clock.setToday(LocalDate.of(2026, 9, 9));
        fx.advTrackRecord(Track.ENGINEERING, s.week(3), jihun, Status.LATE);
        assertThat(missingWeeks(team, jihun)).containsExactly(4, 6, 7, 8);

        fx.setOnLeave(jihun, true);

        assertThat(missingWeeks(team, jihun)).isEmpty();
        assertThat(missingWeeks(team, seoyeon)).containsExactly(4, 6, 7, 8);
        AdvWeekSheetResponse.Team recorded = teamAt(3);
        assertThat(memberOf(recorded, jihun).isOnLeave()).isTrue();
        assertThat(memberOf(recorded, jihun).effectiveStatus()).isEqualTo(Status.LATE);
        assertThat(teamAt(4).summary()).extracting(AdvWeekSheetResponse.Summary::totalCount,
                AdvWeekSheetResponse.Summary::missingSubmissionCount).containsExactly(2, 1);
    }

    @Test
    @DisplayName("TC-019 병행 부문 팀에서는 포기일이 든 주차(7주차)부터 미제출 결석에서 빠진다. 본래 부문 팀에서는 빠지지 않고 포기일도 "
            + "주지 않는다")
    void parallelQuitMember() {
        clock.setToday(LocalDate.of(2026, 9, 9));
        MemberEnrollment haneul = fx.enroll(fx.member("정하늘", null, 27, Track.ENGINEERING, Member.Status.ACTIVE),
                season, SeasonRole.ADV, Track.ANALYSIS);
        ActivityGroup analysis = fx.advTeam(season, "ADV 분석 1팀", Track.ANALYSIS);
        fx.addMember(team, haneul);
        fx.addMember(analysis, haneul);
        fx.quitParallel(haneul, LocalDate.of(2026, 8, 20), MemberEnrollment.ParallelQuitType.GIVE_UP);

        assertThat(missingWeeks(analysis, haneul)).containsExactly(4, 6);
        assertThat(missingWeeks(team, haneul)).containsExactly(4, 6, 7, 8);
        assertThat(memberOf(teamAt(4, analysis), haneul).parallelQuitOn()).isEqualTo(LocalDate.of(2026, 8, 20));
        assertThat(memberOf(teamAt(4, team), haneul).parallelQuitOn()).isNull();
        assertThat(dashboard().rows()).filteredOn(r -> r.enrollmentId().equals(haneul.getId()))
                .extracting(AdvDashboardResponse.Row::groupId, AdvDashboardResponse.Row::parallelQuitOn)
                .containsExactlyInAnyOrder(tuple(analysis.getId(), LocalDate.of(2026, 8, 20)),
                        tuple(team.getId(), null));
    }

    @Test
    @DisplayName("TC-020 배정일이 든 주차(7주차)보다 앞 주차는 미제출 결석이 아니다. 배정일이 없는 기존 회원은 모든 주차를 본다")
    void assignedMember() {
        clock.setToday(LocalDate.of(2026, 9, 9));
        MemberEnrollment haneul = fx.enroll(fx.member("정하늘"), season);
        fx.addMember(team, haneul, LocalDate.of(2026, 8, 20));

        assertThat(missingWeeks(team, haneul)).containsExactly(7, 8);
        assertThat(missingWeeks(team, jihun)).containsExactly(4, 6, 7, 8);
    }

    @Test
    @DisplayName("TC-021 배정 전 주차에 적은 비대면 기록은 팀 비대면과 누적 횟수에 세지 않고 그 회원의 상태만 그대로 준다. 배정한 주차부터는 "
            + "세고, 같은 주차에 다른 팀원의 비대면이 있으면 센다")
    void remoteBeforeAssignment() {
        MemberEnrollment haneul = fx.enroll(fx.member("정하늘"), season);
        fx.addMember(team, haneul, LocalDate.of(2026, 7, 29));
        for (int weekNo : List.of(2, 3)) {
            fx.advTrackRecord(Track.ENGINEERING, s.week(weekNo), haneul, Status.REMOTE);
        }
        for (int weekNo : List.of(4, 5)) {
            fx.advRecord(team, s.week(weekNo), haneul, Status.REMOTE);
        }
        fx.advTrackRecord(Track.ENGINEERING, s.week(3), jihun, Status.REMOTE);

        assertThat(Stream.of(2, 3, 4, 5).map(this::teamAt)).extracting(AdvWeekSheetResponse.Team::isTeamRemote,
                        AdvWeekSheetResponse.Team::teamRemoteCount)
                .containsExactly(tuple(false, 0), tuple(true, 1), tuple(true, 2), tuple(true, 3));
        assertThat(memberOf(teamAt(2), haneul).effectiveStatus()).isEqualTo(Status.REMOTE);
    }

    // ── 부문 입력 주차 ─────────────────────────────────────────────

    @Test
    @DisplayName("TC-022 부문 입력 주차는 팀 부문의 부문 출석부 기록을 보여 주기만 한다. 출석부 id는 null, 직접 입력은 ADV_TRACK_ENTRY_WEEK로 "
            + "막는다(반기 상태가 먼저, 승인 대기 제출보다 먼저). 팀을 옮겨도 기록은 그대로 보인다")
    void trackEntryWeek() {
        AttendanceRecord record = fx.advTrackRecord(Track.ENGINEERING, s.week(3), jihun, Status.LATE);
        fx.advTrackRecord(Track.ANALYSIS, s.week(3), seoyeon, Status.PRESENT);
        fx.advSubmission(team, s.week(3), AttendanceSubmission.Status.PENDING, seoyeon);

        AdvWeekSheetResponse.Team result = teamAt(3);

        assertThat(memberOf(result, jihun).record()).isEqualTo(new BaseSheetResponse.Record(record.getId(),
                Status.LATE, AttendanceRecord.Source.DIRECT, 0L));
        assertThat(memberOf(result, seoyeon).record()).isNull();
        assertThat(result.session().sessionId()).isNull();
        assertThat(result.summary()).extracting(AdvWeekSheetResponse.Summary::totalCount,
                AdvWeekSheetResponse.Summary::recordedCount).containsExactly(2, 1);
        for (int weekNo : List.of(1, 2, 3)) {
            assertThat(teamAt(weekNo).canDirectEdit()).as("%d주차", weekNo).isFalse();
            assertThat(teamAt(weekNo).directEditBlockedReason()).isEqualTo("ADV_TRACK_ENTRY_WEEK");
        }
        updateSeason("status", ActivitySeason.Status.DRAFT);
        assertThat(teamAt(3).directEditBlockedReason()).isEqualTo("SEASON_NOT_ACTIVE");

        ActivityGroup moved = fx.advTeam(season, "ADV 2팀");
        em.getEntityManager().createQuery("UPDATE GroupMembership gm SET gm.groupId = :to WHERE gm.enrollmentId = :id")
                .setParameter("to", moved.getId()).setParameter("id", jihun.getId()).executeUpdate();
        assertThat(memberOf(teamAt(3, moved), jihun).effectiveStatus()).isEqualTo(Status.LATE);
        assertThat(dashboard().rows()).filteredOn(r -> r.enrollmentId().equals(jihun.getId())).singleElement()
                .satisfies(r -> assertThat(r.cells().get(2).status()).isEqualTo(Status.LATE));
    }

    @Test
    @DisplayName("TC-023 부문 입력 주차의 팀 비대면은 지금 그 팀 팀원의 기록으로만 센다. 같은 부문의 다른 팀이나 팀이 없는 회원의 비대면은 세지 "
            + "않는다")
    void trackEntryRemote() {
        MemberEnrollment noTeam = fx.enroll(fx.member("정하늘"), season);
        MemberEnrollment otherTeam = join(fx.advTeam(season, "ADV 2팀"), "최유진", null, 27);
        fx.advTrackRecord(Track.ENGINEERING, s.week(2), noTeam, Status.REMOTE);
        fx.advTrackRecord(Track.ENGINEERING, s.week(2), otherTeam, Status.REMOTE);
        fx.advTrackRecord(Track.ENGINEERING, s.week(3), jihun, Status.REMOTE);

        assertThat(Stream.of(1, 2, 3, 4).map(this::teamAt)).extracting(AdvWeekSheetResponse.Team::isTeamRemote,
                        AdvWeekSheetResponse.Team::teamRemoteCount)
                .containsExactly(tuple(false, 0), tuple(false, 0), tuple(true, 1), tuple(false, 1));
    }
}
