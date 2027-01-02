package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.response.AdvTrackSheetResponse;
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
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * ADV 부문 출석 현황 조회(ATT-85). 실제 MySQL로 확인한다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), ADV 시작 07-13(2주차), 휴강 5주차, 팀장 입력 시작은
 * ADV 3주차(공통 4주차). 오늘은 2026-08-12(6주차)다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvTrackSheetQueryService.class, AdvSheetLoader.class, AdvRosterPolicy.class,
        SeasonQueryService.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("ATT-85 ADV 부문 출석 현황 조회")
class AdvTrackSheetQueryServiceTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired AdvTrackSheetQueryService service;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private ActivityGroup team;
    private MemberEnrollment seoyeon;
    private MemberEnrollment jihun;

    /** 이서연은 엔지니어링 팀에 있고 박지훈은 팀이 없다. */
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
        seoyeon = enroll("이서연", null, 27, Track.ENGINEERING, SeasonRole.ADV, null);
        fx.addMember(team, seoyeon);
        jihun = enroll("박지훈", null, 27, Track.ENGINEERING, SeasonRole.ADV, null);
    }

    private MemberEnrollment enroll(String name, String suffix, int term, Track track, SeasonRole role,
                                    Track parallel) {
        return fx.enroll(fx.member(name, suffix, term, track, Member.Status.ACTIVE), season, role, parallel);
    }

    private void updateSeason(String field, Object value) {
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s." + field + " = :v WHERE s.id = :id")
                .setParameter("v", value).setParameter("id", season.getId()).executeUpdate();
        em.clear();
    }

    private AdvTrackSheetResponse sheet(Integer weekNo) {
        return sheet(weekNo, Track.ENGINEERING);
    }

    private AdvTrackSheetResponse sheet(Integer weekNo, Track track) {
        em.flush();
        em.clear();
        return weekNo == null ? service.getSheet(season.getId(), null, track)
                : service.getSheet(null, s.week(weekNo).getId(), track);
    }

    private static AdvTrackSheetResponse.Row rowOf(AdvTrackSheetResponse sheet, MemberEnrollment enrollment) {
        return sheet.rows().stream().filter(r -> r.enrollmentId().equals(enrollment.getId())).findFirst()
                .orElseThrow();
    }

    private AdvTrackSheetResponse.Cell cellAt(int weekNo, MemberEnrollment enrollment) {
        return rowOf(sheet(weekNo), enrollment).cells().get(0);
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    @DisplayName("TC-001 부문 입력 주차의 칸은 부문 기록이다. 팀이 없는 회원도 나오고, 미기록이어도 결석이 아니며 제출 상태는 null이다. 조회로 "
            + "출석부를 만들지 않는다")
    void trackEntryWeek() {
        assertThat(sheet(3).weeks().get(0).summary()).isEqualTo(new BaseSheetResponse.Summary(2, 0, 2, List.of()));
        assertThat(em.getEntityManager().createQuery("SELECT COUNT(x) FROM AttendanceSession x", Long.class)
                .getSingleResult()).isZero();
        AttendanceRecord record = fx.advTrackRecord(Track.ENGINEERING, s.week(3), jihun, Status.REMOTE);
        fx.advSubmission(team, s.week(3), AttendanceSubmission.Status.PENDING, seoyeon);

        AdvTrackSheetResponse response = sheet(3);

        assertThat(response.season()).isEqualTo(
                new BaseSheetResponse.Season(season.getId(), ActivitySeason.Status.ACTIVE));
        assertThat(response.track()).isEqualTo(Track.ENGINEERING);
        assertThat(response.allowedStatuses()).hasSize(8).contains(Status.REMOTE);
        assertThat(response.weeks()).containsExactly(new AdvTrackSheetResponse.Week(s.week(3).getId(), 3, 2,
                SeasonPeriod.Type.VACATION, 3, LocalDate.of(2026, 7, 20), LocalDate.of(2026, 7, 26), false, false,
                true, EntryMode.DIRECT, true, null, new BaseSheetResponse.Summary(2, 1, 1,
                List.of(new BaseSheetResponse.StatusCount(Status.REMOTE, 1)))));
        assertThat(rowOf(response, jihun)).extracting(AdvTrackSheetResponse.Row::groupId,
                AdvTrackSheetResponse.Row::groupName).containsExactly(null, null);
        assertThat(rowOf(response, jihun).cells()).containsExactly(new AdvTrackSheetResponse.Cell(s.week(3).getId(),
                new BaseSheetResponse.Record(record.getId(), Status.REMOTE, AttendanceRecord.Source.DIRECT, 0L),
                Status.REMOTE, false, null));
        assertThat(rowOf(response, seoyeon)).extracting(AdvTrackSheetResponse.Row::groupId,
                AdvTrackSheetResponse.Row::groupName).containsExactly(team.getId(), "ADV 1팀");
        assertThat(rowOf(response, seoyeon).cells()).containsExactly(
                new AdvTrackSheetResponse.Cell(s.week(3).getId(), null, null, false, null));
    }

    @Test
    @DisplayName("TC-002 팀 입력 주차의 칸은 현재 소속 팀의 기록·제출 상태이고, 마감 뒤 미제출은 결석으로 계산한다(배정 전 주차와 휴동 제외). 팀이 "
            + "없는 회원의 칸은 비어 있고 결석이 아니다")
    void teamEntryWeek() {
        MemberEnrollment haneul = enroll("정하늘", null, 27, Track.ENGINEERING, SeasonRole.ADV, null);
        fx.addMember(team, haneul, s.week(6).getStartDate());
        MemberEnrollment yujin = enroll("최유진", null, 27, Track.ENGINEERING, SeasonRole.ADV, null);
        fx.addMember(team, yujin);
        fx.setOnLeave(yujin, true);

        assertThat(cellAt(4, seoyeon)).isEqualTo(new AdvTrackSheetResponse.Cell(s.week(4).getId(), null,
                Status.UNEXCUSED_ABSENCE, true, null));
        for (MemberEnrollment none : List.of(jihun, haneul, yujin)) {
            assertThat(cellAt(4, none)).isEqualTo(
                    new AdvTrackSheetResponse.Cell(s.week(4).getId(), null, null, false, null));
        }

        AttendanceRecord record = fx.advRecord(team, s.week(4), seoyeon, Status.LATE);
        fx.advSubmission(team, s.week(4), AttendanceSubmission.Status.PENDING, seoyeon);
        assertThat(cellAt(4, seoyeon)).isEqualTo(new AdvTrackSheetResponse.Cell(s.week(4).getId(),
                new BaseSheetResponse.Record(record.getId(), Status.LATE, AttendanceRecord.Source.DIRECT, 0L),
                Status.LATE, false, AttendanceSubmission.Status.PENDING));
        assertThat(cellAt(4, jihun).submissionStatus()).isNull();
        assertThat(sheet(4).weeks().get(0).summary().recordedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-003 명단은 회원 부문이나 병행 부문이 이 부문인 ADV 등록이고 취소·BASE·다른 부문은 뺀다. 병행은 맨 뒤, 그 안에서 기수 "
            + "내림차순 → 이름 → 동명이인 표시 순. 병행 포기일은 병행 행에만 준다")
    void roster() {
        MemberEnrollment parallel = enroll("강다은", null, 28, Track.ANALYSIS, SeasonRole.ADV, Track.ENGINEERING);
        fx.quitParallel(parallel, LocalDate.of(2026, 8, 5), MemberEnrollment.ParallelQuitType.GIVE_UP);
        MemberEnrollment leaving = enroll("하은우", null, 26, Track.ENGINEERING, SeasonRole.ADV, Track.ANALYSIS);
        fx.quitParallel(leaving, LocalDate.of(2026, 8, 5), MemberEnrollment.ParallelQuitType.GIVE_UP);
        MemberEnrollment suffixed = enroll("박지훈", "B", 27, Track.ENGINEERING, SeasonRole.ADV, null);
        fx.setOnLeave(suffixed, true);
        fx.cancel(enroll("취소", null, 27, Track.ENGINEERING, SeasonRole.ADV, null));
        enroll("베이스", null, 28, Track.ENGINEERING, SeasonRole.BASE, null);
        enroll("시각화", null, 27, Track.VISUALIZATION, SeasonRole.ADV, null);

        assertThat(sheet(3).rows()).extracting(AdvTrackSheetResponse.Row::enrollmentId,
                        AdvTrackSheetResponse.Row::isParallel, AdvTrackSheetResponse.Row::isOnLeave,
                        AdvTrackSheetResponse.Row::parallelQuitOn)
                .containsExactly(tuple(jihun.getId(), false, false, null), tuple(suffixed.getId(), false, true, null),
                        tuple(seoyeon.getId(), false, false, null), tuple(leaving.getId(), false, false, null),
                        tuple(parallel.getId(), true, false, LocalDate.of(2026, 8, 5)));
    }

    @Test
    @DisplayName("TC-004 병행 회원은 두 부문에 각각 나오고, 칸과 소속 팀은 조회한 부문의 것만 본다")
    void parallelMember() {
        MemberEnrollment both = enroll("강다은", null, 27, Track.ENGINEERING, SeasonRole.ADV, Track.ANALYSIS);
        ActivityGroup analysis = fx.advTeam(season, "ADV 분석팀", Track.ANALYSIS);
        fx.addMember(analysis, both);
        fx.advTrackRecord(Track.ENGINEERING, s.week(2), both, Status.PRESENT);
        fx.advTrackRecord(Track.ANALYSIS, s.week(2), both, Status.LATE);
        fx.advRecord(analysis, s.week(4), both, Status.REMOTE);

        AdvTrackSheetResponse.Row own = rowOf(sheet(null, Track.ENGINEERING), both);
        AdvTrackSheetResponse.Row parallel = rowOf(sheet(null, Track.ANALYSIS), both);

        assertThat(own.groupId()).isNull();
        assertThat(parallel.groupId()).isEqualTo(analysis.getId());
        assertThat(own.cells().get(1).effectiveStatus()).isEqualTo(Status.PRESENT);
        assertThat(parallel.cells().get(1).effectiveStatus()).isEqualTo(Status.LATE);
        assertThat(own.cells().get(3).record()).isNull();
        assertThat(parallel.cells().get(3).effectiveStatus()).isEqualTo(Status.REMOTE);
    }

    @Test
    @DisplayName("TC-005 week_id를 생략하면 반기 전체 주차를 week_no 순으로 주고 칸도 같은 순서·길이다. 팀장 입력 시작 전은 DIRECT, 그 뒤는 "
            + "LEADER_SUBMISSION이고, 시작 번호가 없으면 모두 DIRECT다")
    void allWeeks() {
        AdvTrackSheetResponse response = sheet(null);

        assertThat(response.weeks()).extracting(AdvTrackSheetResponse.Week::weekNo)
                .containsExactlyElementsOf(IntStream.rangeClosed(1, 22).boxed().toList());
        assertThat(response.weeks().subList(0, 6)).extracting(AdvTrackSheetResponse.Week::activityWeekNo,
                        AdvTrackSheetResponse.Week::entryMode, AdvTrackSheetResponse.Week::isCurrent)
                .containsExactly(tuple(null, EntryMode.DIRECT, false), tuple(1, EntryMode.DIRECT, false),
                        tuple(2, EntryMode.DIRECT, false), tuple(3, EntryMode.LEADER_SUBMISSION, false),
                        tuple(null, EntryMode.LEADER_SUBMISSION, false), tuple(4, EntryMode.LEADER_SUBMISSION, true));
        assertThat(rowOf(response, jihun).cells()).extracting(AdvTrackSheetResponse.Cell::weekId)
                .containsExactlyElementsOf(response.weeks().stream().map(AdvTrackSheetResponse.Week::weekId).toList());

        updateSeason("advLeaderEntryFromWeekNo", null);
        assertThat(sheet(null).weeks()).allSatisfy(w -> {
            assertThat(w.entryMode()).isEqualTo(EntryMode.DIRECT);
            assertThat(w.canEdit()).isTrue();
        });
    }

    @Test
    @DisplayName("TC-006 입력할 수 없는 이유: ARCHIVED SEASON_ARCHIVED, DRAFT SEASON_NOT_ACTIVE가 팀 입력 주차 ADV_TEAM_ENTRY_WEEK보다 먼저다. "
            + "ADV 1주차 전·마감된 부문 입력 주차는 입력할 수 있다")
    void editBlockedReason() {
        for (int weekNo : List.of(1, 2, 3)) {
            assertThat(sheet(weekNo).weeks().get(0)).as("%d주차", weekNo).extracting(
                    AdvTrackSheetResponse.Week::canEdit, AdvTrackSheetResponse.Week::editBlockedReason)
                    .containsExactly(true, null);
        }
        assertThat(sheet(4).weeks().get(0)).extracting(AdvTrackSheetResponse.Week::canEdit,
                AdvTrackSheetResponse.Week::editBlockedReason).containsExactly(false, "ADV_TEAM_ENTRY_WEEK");

        updateSeason("status", ActivitySeason.Status.DRAFT);
        assertThat(sheet(4).weeks().get(0).editBlockedReason()).isEqualTo("SEASON_NOT_ACTIVE");
        updateSeason("status", ActivitySeason.Status.ARCHIVED);
        assertThat(sheet(3).weeks().get(0).editBlockedReason()).isEqualTo("SEASON_ARCHIVED");
        assertThat(sheet(3).weeks().get(0).canEdit()).isFalse();
    }

    @Test
    @DisplayName("TC-007 [예외] track=ALL → 400 INVALID_TRACK_SELECTION(먼저), week_id·season_id가 모두 없거나 반기가 다름 → 400 "
            + "INVALID_PARAMETER, 없는 주차 → 404 WEEK_NOT_FOUND, 없는 반기 → 404 SEASON_NOT_FOUND")
    void errors() {
        assertError(() -> service.getSheet(null, null, Track.ALL), ErrorCode.INVALID_TRACK_SELECTION);
        assertError(() -> service.getSheet(null, null, Track.ENGINEERING), ErrorCode.INVALID_PARAMETER);
        assertError(() -> service.getSheet(999_999L, 999_999L, Track.ENGINEERING), ErrorCode.WEEK_NOT_FOUND);
        assertError(() -> service.getSheet(999_999L, s.week(3).getId(), Track.ENGINEERING),
                ErrorCode.INVALID_PARAMETER);
        assertError(() -> service.getSheet(999_999L, null, Track.ENGINEERING), ErrorCode.SEASON_NOT_FOUND);
    }
}
