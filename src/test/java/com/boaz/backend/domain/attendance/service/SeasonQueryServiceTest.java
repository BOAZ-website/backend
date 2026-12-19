package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.response.ActivityWeekNosResponse;
import com.boaz.backend.domain.attendance.dto.response.CurrentSeasonResponse;
import com.boaz.backend.domain.attendance.dto.response.CurrentSeasonResponse.State;
import com.boaz.backend.domain.attendance.dto.response.RosterCountResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonSummaryResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonWeekResponse;
import com.boaz.backend.domain.attendance.dto.response.TermOptionResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.MutableClock;
import com.boaz.backend.support.TestcontainersBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 반기 조회(ATT-01·02·06·07·08). 실제 MySQL에 반기·기간·주차·명단을 저장해 확인한다.
 *
 * <p>기본 반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차). BASE·ADV 1주차 07-09(1주차),
 * 방학 스터디 07-20(3주차), 학기 스터디 09-07(9주차). ADV 리더 입력 시작 4.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, SeasonQueryService.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("반기 조회")
class SeasonQueryServiceTest extends TestcontainersBase {

    private static final Set<Permission> OPERATOR = Set.of(Permission.ATTENDANCE_ADV_READ);
    private static final Set<Permission> HOST = Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ);

    @Autowired TestEntityManager em;
    @Autowired SeasonQueryService service;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        clock.setToday(LocalDate.of(2026, 7, 29));
    }

    private ActivitySeason season26H2(ActivitySeason.Status status, Integer entryFrom) {
        return fx.season(ActivitySeason.builder()
                .name("26-2").baseTerm(28).advTerm(27)
                .baseStartOn(LocalDate.of(2026, 7, 9)).advStartOn(LocalDate.of(2026, 7, 9))
                .vacationStudyStartOn(LocalDate.of(2026, 7, 20)).semesterStudyStartOn(LocalDate.of(2026, 9, 7))
                .year(2026).half(ActivitySeason.Half.H2).status(status).advLeaderEntryFromWeekNo(entryFrom)
                .scoreRuleSetId(fx.ruleSetId())
                .build());
    }

    private AttendanceFixtures.Schedule schedule(ActivitySeason season, Integer... voidWeekNos) {
        return fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), voidWeekNos);
    }

    private void weekday(ActivitySeason season, Track track, DayOfWeek day) {
        em.persistFlushFind(SeasonBaseWeekday.builder()
                .activitySeasonId(season.getId()).track(track).dayOfWeek(day).build());
    }

    private MemberEnrollment enroll(ActivitySeason season, String name, int term, SeasonRole role) {
        Member member = fx.member(name, null, term, Track.ENGINEERING, Member.Status.ACTIVE);
        return fx.enroll(member, season, role, null);
    }

    @Nested
    @DisplayName("ATT-01 반기 목록 조회")
    class Seasons {

        @Test
        @DisplayName("TC-001 상태(DRAFT → ACTIVE → ARCHIVED) → 연도 내림차순 → H2 먼저. 기간 최소·최대로 반기 기간, DRAFT만 수정 가능")
        void sortedSummary() {
            ActivitySeason active = season26H2(ActivitySeason.Status.ACTIVE, 4);
            schedule(active);
            ActivitySeason draftH1 = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            ActivitySeason archivedH2 = fx.season(2025, ActivitySeason.Half.H2, ActivitySeason.Status.ARCHIVED);
            ActivitySeason draftH2 = fx.season(2027, ActivitySeason.Half.H2, ActivitySeason.Status.DRAFT);
            ActivitySeason archivedH1 = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            List<Long> ours = List.of(active.getId(), draftH1.getId(), archivedH2.getId(), draftH2.getId(),
                    archivedH1.getId());

            List<SeasonSummaryResponse> result = service.getSeasons().stream()
                    .filter(s -> ours.contains(s.id())).toList();

            assertThat(result).extracting(SeasonSummaryResponse::id).containsExactly(
                    draftH2.getId(), draftH1.getId(), active.getId(), archivedH2.getId(), archivedH1.getId());
            assertThat(result.get(2)).isEqualTo(new SeasonSummaryResponse(active.getId(), "26-2", 2026,
                    ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE, 28, 27,
                    LocalDate.of(2026, 7, 6), LocalDate.of(2026, 12, 13), false));
            assertThat(result).extracting(SeasonSummaryResponse::isEditable)
                    .containsExactly(true, true, false, false, false);
        }
    }

    @Nested
    @DisplayName("ATT-02 반기 상세 조회")
    class Detail {

        @Test
        @DisplayName("TC-001 설정·요일·활동별 1주차·리더 입력 시작 주차·점수 규칙 버전·기간별 주차 수·휴강 주차·명단 인원을 계산해 준다")
        void detail() {
            ActivitySeason season = season26H2(ActivitySeason.Status.DRAFT, 4);
            AttendanceFixtures.Schedule s = schedule(season, 3, 12);
            weekday(season, Track.ANALYSIS, DayOfWeek.THURSDAY);
            weekday(season, Track.VISUALIZATION, DayOfWeek.MONDAY);
            weekday(season, Track.ENGINEERING, DayOfWeek.WEDNESDAY);
            enroll(season, "김민수", 28, SeasonRole.BASE);
            enroll(season, "이서연", 28, SeasonRole.BASE);
            enroll(season, "정하늘", 27, SeasonRole.BASE);
            enroll(season, "박지훈", 27, SeasonRole.ADV);
            fx.cancel(enroll(season, "취소됨", 27, SeasonRole.ADV));
            enroll(season, "최유진", 26, SeasonRole.COMPLETED);

            SeasonDetailResponse detail = service.getSeason(season.getId());

            assertThat(detail.isEditable()).isTrue();
            assertThat(detail.baseWeekdays()).extracting(SeasonDetailResponse.BaseWeekday::track)
                    .containsExactly(Track.VISUALIZATION, Track.ENGINEERING, Track.ANALYSIS);
            assertThat(detail.firstWeeks()).isEqualTo(new SeasonDetailResponse.FirstWeeks(
                    new SeasonDetailResponse.WeekRef(s.week(1).getId(), 1),
                    new SeasonDetailResponse.WeekRef(s.week(1).getId(), 1),
                    new SeasonDetailResponse.WeekRef(s.week(3).getId(), 3),
                    new SeasonDetailResponse.WeekRef(s.week(9).getId(), 9)));
            // 3주차 휴강으로 ADV 4주차는 공통 5주차다.
            assertThat(detail.advLeaderEntryFromWeekNo()).isEqualTo(4);
            assertThat(detail.advLeaderEntryFromWeek()).isEqualTo(new SeasonDetailResponse.EntryWeek(
                    s.week(5).getId(), 5, LocalDate.of(2026, 8, 3), LocalDate.of(2026, 8, 9)));
            assertThat(detail.scoreRuleSet()).isEqualTo(new SeasonDetailResponse.ScoreRuleSet(fx.ruleSetId(), "기본 규칙"));
            assertThat(detail.periods()).extracting(SeasonDetailResponse.Period::periodType,
                            SeasonDetailResponse.Period::weekCount)
                    .containsExactly(tuple(SeasonPeriod.Type.VACATION, 7), tuple(SeasonPeriod.Type.SEMESTER, 15));
            assertThat(detail.totalWeekCount()).isEqualTo(22);
            assertThat(detail.voidWeeks()).containsExactly(
                    new SeasonDetailResponse.VoidWeek(s.week(3).getId(), 3, SeasonPeriod.Type.VACATION, 3,
                            LocalDate.of(2026, 7, 20), LocalDate.of(2026, 7, 26)),
                    new SeasonDetailResponse.VoidWeek(s.week(12).getId(), 12, SeasonPeriod.Type.SEMESTER, 5,
                            LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 4)));
            assertThat(detail.rosterSummary()).containsExactly(
                    new RosterCountResponse(28, SeasonRole.BASE, 2),
                    new RosterCountResponse(27, SeasonRole.BASE, 1),
                    new RosterCountResponse(27, SeasonRole.ADV, 1),
                    new RosterCountResponse(26, SeasonRole.COMPLETED, 1));
        }

        @Test
        @DisplayName("TC-002 리더 입력 시작 번호가 없거나 그 번호의 ADV 주차가 반기에 없으면 시작 주차는 null")
        void entryWeekNull() {
            ActivitySeason none = season26H2(ActivitySeason.Status.ACTIVE, null);
            schedule(none);
            assertThat(service.getSeason(none.getId()).advLeaderEntryFromWeek()).isNull();
            assertThat(service.getSeason(none.getId()).isEditable()).isFalse();

            em.getEntityManager().createNativeQuery(
                    "UPDATE activity_season SET adv_leader_entry_from_week_no = 23 WHERE id = " + none.getId())
                    .executeUpdate();
            em.clear();
            assertThat(service.getSeason(none.getId()).advLeaderEntryFromWeek()).isNull();
        }

        @Test
        @DisplayName("TC-003 [예외] 없는 반기 → SEASON_NOT_FOUND")
        void notFound() {
            assertThatThrownBy(() -> service.getSeason(999_999L))
                    .extracting("errorCode").isEqualTo(ErrorCode.SEASON_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("ATT-06 현재 반기·주차 조회")
    class Current {

        @Test
        @DisplayName("TC-001 기간 안 주차(2026-07-29) → IN_WEEK, 현재 주차와 활동별 번호, 리더 입력 열림")
        void inWeek() {
            ActivitySeason season = season26H2(ActivitySeason.Status.ACTIVE, 4);
            AttendanceFixtures.Schedule s = schedule(season);

            CurrentSeasonResponse current = service.getCurrentSeason();

            assertThat(current.season()).isEqualTo(
                    new CurrentSeasonResponse.Season(season.getId(), "26-2", ActivitySeason.Status.ACTIVE));
            assertThat(current.state()).isEqualTo(State.IN_WEEK);
            assertThat(current.periodType()).isEqualTo(SeasonPeriod.Type.VACATION);
            assertThat(current.currentWeek()).isEqualTo(new CurrentSeasonResponse.Week(s.week(4).getId(), 4,
                    SeasonPeriod.Type.VACATION, 4, LocalDate.of(2026, 7, 27), LocalDate.of(2026, 8, 2),
                    false, true, false, new ActivityWeekNosResponse(4, 4, 2, null), true));
            assertThat(current.nextWeek()).isNull();
        }

        @Test
        @DisplayName("TC-002 방학·학기 사이 빈 주(2026-08-26) → BETWEEN_PERIODS, 현재 주차 없이 다음 주차(학기 1주차)")
        void betweenPeriods() {
            ActivitySeason season = season26H2(ActivitySeason.Status.ACTIVE, 4);
            AttendanceFixtures.Schedule s = schedule(season);
            clock.setToday(LocalDate.of(2026, 8, 26));

            CurrentSeasonResponse current = service.getCurrentSeason();

            assertThat(current.state()).isEqualTo(State.BETWEEN_PERIODS);
            assertThat(current.periodType()).isNull();
            assertThat(current.currentWeek()).isNull();
            assertThat(current.nextWeek()).isEqualTo(new CurrentSeasonResponse.Week(s.week(8).getId(), 8,
                    SeasonPeriod.Type.SEMESTER, 1, LocalDate.of(2026, 8, 31), LocalDate.of(2026, 9, 6),
                    false, false, false, new ActivityWeekNosResponse(8, 8, null, null), true));
        }

        @Test
        @DisplayName("TC-003 첫 기간 전 → BEFORE_SEASON과 첫 주차, 마지막 기간 뒤 → AFTER_SEASON과 주차 없음")
        void beforeAndAfter() {
            ActivitySeason season = season26H2(ActivitySeason.Status.ACTIVE, 4);
            AttendanceFixtures.Schedule s = schedule(season);

            clock.setToday(LocalDate.of(2026, 7, 5));
            CurrentSeasonResponse before = service.getCurrentSeason();
            assertThat(before.state()).isEqualTo(State.BEFORE_SEASON);
            assertThat(before.currentWeek()).isNull();
            assertThat(before.nextWeek().weekId()).isEqualTo(s.week(1).getId());
            assertThat(before.nextWeek().isAdvLeaderEntryOpen()).isFalse();

            clock.setToday(LocalDate.of(2026, 12, 14));
            CurrentSeasonResponse after = service.getCurrentSeason();
            assertThat(after.state()).isEqualTo(State.AFTER_SEASON);
            assertThat(after.season().seasonId()).isEqualTo(season.getId());
            assertThat(after.periodType()).isNull();
            assertThat(after.currentWeek()).isNull();
            assertThat(after.nextWeek()).isNull();
        }

        @Test
        @DisplayName("TC-004 ACTIVE 반기가 없음 → NO_ACTIVE_SEASON, 나머지 값은 모두 null")
        void noActiveSeason() {
            schedule(season26H2(ActivitySeason.Status.DRAFT, 4));

            assertThat(service.getCurrentSeason()).isEqualTo(CurrentSeasonResponse.noActiveSeason());
        }

        @Test
        @DisplayName("TC-005 휴강 주차가 현재 주차 → is_void, 활동 번호 null. 리더 입력은 바로 앞 ADV 번호로 판정(3 < 4라 닫힘)")
        void voidCurrentWeek() {
            ActivitySeason season = season26H2(ActivitySeason.Status.ACTIVE, 4);
            schedule(season, 4);

            CurrentSeasonResponse.Week week = service.getCurrentSeason().currentWeek();

            assertThat(week.weekNo()).isEqualTo(4);
            assertThat(week.isVoid()).isTrue();
            assertThat(week.activityWeekNos()).isEqualTo(new ActivityWeekNosResponse(null, null, null, null));
            assertThat(week.isAdvLeaderEntryOpen()).isFalse();
        }
    }

    @Nested
    @DisplayName("ATT-07 기수 필터 목록 조회")
    class TermOptions {

        @Test
        @DisplayName("TC-001 명단의 기수를 내림차순으로, 구분은 BASE → ADV → COMPLETED 순으로 센다. 등록 취소 제외, 수료 기수도 나온다")
        void termOptions() {
            ActivitySeason season = season26H2(ActivitySeason.Status.ACTIVE, 4);
            enroll(season, "김민수", 28, SeasonRole.BASE);
            enroll(season, "이서연", 28, SeasonRole.BASE);
            enroll(season, "박지훈", 27, SeasonRole.ADV);
            enroll(season, "정하늘", 27, SeasonRole.BASE);
            fx.cancel(enroll(season, "취소됨", 27, SeasonRole.ADV));
            fx.cancel(enroll(season, "취소만", 24, SeasonRole.COMPLETED));
            enroll(season, "최유진", 25, SeasonRole.COMPLETED);

            List<TermOptionResponse> options = service.getTermOptions(season.getId());

            assertThat(options).containsExactly(
                    new TermOptionResponse(28, 2, List.of(SeasonRole.BASE),
                            List.of(new TermOptionResponse.RoleCount(SeasonRole.BASE, 2))),
                    new TermOptionResponse(27, 2, List.of(SeasonRole.BASE, SeasonRole.ADV),
                            List.of(new TermOptionResponse.RoleCount(SeasonRole.BASE, 1),
                                    new TermOptionResponse.RoleCount(SeasonRole.ADV, 1))),
                    new TermOptionResponse(25, 1, List.of(SeasonRole.COMPLETED),
                            List.of(new TermOptionResponse.RoleCount(SeasonRole.COMPLETED, 1))));
        }

        @Test
        @DisplayName("TC-002 등록이 없으면 빈 배열, [예외] 없는 반기 → SEASON_NOT_FOUND")
        void emptyAndNotFound() {
            ActivitySeason season = season26H2(ActivitySeason.Status.DRAFT, 4);

            assertThat(service.getTermOptions(season.getId())).isEmpty();
            assertThatThrownBy(() -> service.getTermOptions(999_999L))
                    .extracting("errorCode").isEqualTo(ErrorCode.SEASON_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("ATT-08 주차 목록 조회")
    class Weeks {

        private ActivitySeason season;
        private AttendanceFixtures.Schedule s;

        @BeforeEach
        void setUp() {
            season = season26H2(ActivitySeason.Status.ACTIVE, 4);
            s = schedule(season);
        }

        @Test
        @DisplayName("TC-011 공통 주차 전체를 번호 순으로. 기간 안 번호, 이번 주·마감, 활동별 번호, 리더 입력 시작·열림을 계산한다")
        void weeks() {
            List<SeasonWeekResponse> weeks = service.getWeeks(season.getId(), null, 1L, OPERATOR);

            assertThat(weeks).hasSize(22);
            assertThat(weeks).extracting(SeasonWeekResponse::weekNo).isSorted();
            assertThat(weeks.get(0)).isEqualTo(new SeasonWeekResponse(s.week(1).getId(), 1,
                    s.period(SeasonPeriod.Type.VACATION).getId(), SeasonPeriod.Type.VACATION, 1,
                    LocalDate.of(2026, 7, 6), LocalDate.of(2026, 7, 12), false, false, true,
                    new ActivityWeekNosResponse(1, 1, null, null), null, false, false));
            assertThat(weeks.get(3)).extracting(SeasonWeekResponse::isCurrent, SeasonWeekResponse::isClosed,
                            SeasonWeekResponse::activityWeekNos, SeasonWeekResponse::isAdvLeaderEntryStart,
                            SeasonWeekResponse::isAdvLeaderEntryOpen)
                    .containsExactly(true, false, new ActivityWeekNosResponse(4, 4, 2, null), true, true);
            assertThat(weeks.get(7)).extracting(SeasonWeekResponse::periodId, SeasonWeekResponse::periodWeekNo,
                            SeasonWeekResponse::isCurrent, SeasonWeekResponse::isClosed,
                            SeasonWeekResponse::isAdvLeaderEntryStart, SeasonWeekResponse::isAdvLeaderEntryOpen)
                    .containsExactly(s.period(SeasonPeriod.Type.SEMESTER).getId(), 1, false, false, false, true);
            assertThat(weeks).filteredOn(SeasonWeekResponse::isClosed).hasSize(3);
            assertThat(weeks).allMatch(w -> w.activityWeekNo() == null);
        }

        @Test
        @DisplayName("TC-012 마감은 종료일 다음 날 00:00(Asia/Seoul)부터다")
        void closedAtMidnight() {
            clock.setNow(LocalDate.of(2026, 8, 2).atTime(23, 59, 59));
            assertThat(service.getWeeks(season.getId(), null, 1L, OPERATOR).get(3).isClosed()).isFalse();

            clock.setNow(LocalDate.of(2026, 8, 3).atStartOfDay());
            assertThat(service.getWeeks(season.getId(), null, 1L, OPERATOR).get(3).isClosed()).isTrue();
        }

        @Test
        @DisplayName("TC-013 group_id → ADV 팀은 ADV, 방학 스터디는 방학 스터디, 학기 스터디는 학기 스터디 번호를 activity_week_no로")
        void groupWeekNo() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            ActivityGroup vacation = fx.generalStudy(s.period(SeasonPeriod.Type.VACATION), "SQL 스터디");
            ActivityGroup semester = fx.generalStudy(s.period(SeasonPeriod.Type.SEMESTER), "통계 스터디");

            assertThat(service.getWeeks(season.getId(), adv.getId(), 1L, OPERATOR))
                    .extracting(SeasonWeekResponse::activityWeekNo).startsWith(1, 2, 3, 4);
            List<SeasonWeekResponse> vacationWeeks = service.getWeeks(season.getId(), vacation.getId(), 1L, OPERATOR);
            assertThat(vacationWeeks).extracting(SeasonWeekResponse::activityWeekNo)
                    .startsWith(null, null, 1, 2, 3, 4, 5, null);
            List<SeasonWeekResponse> semesterWeeks = service.getWeeks(season.getId(), semester.getId(), 1L, OPERATOR);
            assertThat(semesterWeeks.get(7).activityWeekNo()).isNull();
            assertThat(semesterWeeks.get(8).activityWeekNo()).isEqualTo(1);
            assertThat(semesterWeeks.get(21).activityWeekNo()).isEqualTo(14);
        }

        @Test
        @DisplayName("TC-014 [예외] 없는·삭제된 그룹 → GROUP_NOT_FOUND, 다른 반기 그룹 → INVALID_INPUT_VALUE, 없는 반기 → SEASON_NOT_FOUND")
        void groupErrors() {
            ActivityGroup deleted = fx.advTeam(season, "삭제된 팀");
            em.getEntityManager().createNativeQuery(
                    "UPDATE activity_group SET deleted_at = NOW(6) WHERE id = " + deleted.getId()).executeUpdate();
            em.clear();
            ActivityGroup other = fx.advTeam(fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT),
                    "다른 반기 팀");

            assertThatThrownBy(() -> service.getWeeks(season.getId(), 999_999L, 1L, OPERATOR))
                    .extracting("errorCode").isEqualTo(ErrorCode.GROUP_NOT_FOUND);
            assertThatThrownBy(() -> service.getWeeks(season.getId(), deleted.getId(), 1L, OPERATOR))
                    .extracting("errorCode").isEqualTo(ErrorCode.GROUP_NOT_FOUND);
            assertThatThrownBy(() -> service.getWeeks(season.getId(), other.getId(), 1L, OPERATOR))
                    .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            assertThatThrownBy(() -> service.getWeeks(999_999L, null, 1L, OPERATOR))
                    .extracting("errorCode").isEqualTo(ErrorCode.SEASON_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-015 HOST 담당 그룹 권한만 있으면 현재 그룹장인 그룹으로만 조회. group_id 없음·남의 그룹·해임된 그룹장 → ACCESS_DENIED")
        void hostScope() {
            ActivityGroup team = fx.advTeam(season, "ADV 1팀");
            ActivityGroup otherTeam = fx.advTeam(season, "ADV 2팀");
            Member leaderMember = fx.member("팀장", null, 27, Track.ENGINEERING, Member.Status.ACTIVE);
            Admin leader = fx.admin(leaderMember);
            AdminGroupLeader assignment = fx.assignLeader(team,
                    fx.enroll(leaderMember, season, SeasonRole.ADV, null));
            fx.assignLeader(otherTeam, enroll(season, "다른팀장", 27, SeasonRole.ADV));

            assertThat(service.getWeeks(season.getId(), team.getId(), leader.getId(), HOST)).hasSize(22);
            assertThatThrownBy(() -> service.getWeeks(season.getId(), null, leader.getId(), HOST))
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            assertThatThrownBy(() -> service.getWeeks(season.getId(), otherTeam.getId(), leader.getId(), HOST))
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
            assertThatThrownBy(() -> service.getWeeks(season.getId(), 999_999L, leader.getId(), HOST))
                    .as("없는 그룹도 403이라 그룹이 있는지 알려 주지 않는다")
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);

            fx.changeLeader(assignment, enroll(season, "새팀장", 27, SeasonRole.ADV));
            assertThatThrownBy(() -> service.getWeeks(season.getId(), team.getId(), leader.getId(), HOST))
                    .extracting("errorCode").isEqualTo(ErrorCode.ACCESS_DENIED);
        }

        @Test
        @DisplayName("TC-016 ADV 3주차와 4주차 사이 휴강 → 휴강 주차는 열림 false(3 < 4)·시작 false, 다음 주차가 시작이고 열림")
        void voidBeforeEntryStart() {
            ActivitySeason other = fx.season(ActivitySeason.builder()
                    .name("27-1").baseTerm(30).advTerm(29)
                    .baseStartOn(LocalDate.of(2026, 7, 9)).advStartOn(LocalDate.of(2026, 7, 9))
                    .vacationStudyStartOn(LocalDate.of(2026, 7, 20)).semesterStudyStartOn(LocalDate.of(2026, 9, 7))
                    .year(2027).half(ActivitySeason.Half.H1).status(ActivitySeason.Status.DRAFT)
                    .advLeaderEntryFromWeekNo(4).scoreRuleSetId(fx.ruleSetId()).build());
            schedule(other, 4);

            List<SeasonWeekResponse> weeks = service.getWeeks(other.getId(), null, 1L, OPERATOR);

            assertThat(weeks.get(3)).extracting(SeasonWeekResponse::isVoid, SeasonWeekResponse::isAdvLeaderEntryStart,
                    SeasonWeekResponse::isAdvLeaderEntryOpen).containsExactly(true, false, false);
            assertThat(weeks.get(4)).extracting(w -> w.activityWeekNos().adv(),
                    SeasonWeekResponse::isAdvLeaderEntryStart, SeasonWeekResponse::isAdvLeaderEntryOpen)
                    .containsExactly(4, true, true);
        }
    }
}
