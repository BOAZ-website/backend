package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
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

import java.lang.reflect.RecordComponent;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * BASE 출석부 조회(ATT-37). 실제 MySQL에 반기·주차·명단·출석부를 저장해 확인한다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), BASE 시작 07-15(2주차), 휴강 1·4주차,
 * 엔지니어링 활동 요일 수요일. 오늘은 2026-07-29(4주차).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, BaseSheetQueryService.class, SeasonQueryService.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("BASE 출석부 조회")
class BaseSheetQueryServiceTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired BaseSheetQueryService service;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        clock.setToday(LocalDate.of(2026, 7, 29));
        season = season(ActivitySeason.Status.ACTIVE);
        s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 1, 4);
        em.persistFlushFind(SeasonBaseWeekday.builder()
                .activitySeasonId(season.getId()).track(Track.ENGINEERING).dayOfWeek(DayOfWeek.WEDNESDAY).build());
    }

    private ActivitySeason season(ActivitySeason.Status status) {
        return fx.season(ActivitySeason.builder()
                .name("26-2").baseTerm(28).advTerm(27)
                .baseStartOn(LocalDate.of(2026, 7, 15)).advStartOn(LocalDate.of(2026, 7, 9))
                .vacationStudyStartOn(LocalDate.of(2026, 7, 20)).semesterStudyStartOn(LocalDate.of(2026, 9, 7))
                .year(2026).half(ActivitySeason.Half.H2).status(status)
                .scoreRuleSetId(fx.ruleSetId())
                .build());
    }

    private MemberEnrollment enroll(String name, String suffix, int term, Track track, SeasonRole role,
                                    Track parallel) {
        return fx.enroll(fx.member(name, suffix, term, track, Member.Status.ACTIVE), season, role, parallel);
    }

    private AttendanceSession session(SeasonWeek week, LocalDate heldOn) {
        return em.persistFlushFind(AttendanceSession.base(season.getId(), week.getId(), Track.ENGINEERING, heldOn));
    }

    private AttendanceRecord record(AttendanceSession session, MemberEnrollment enrollment,
                                    AttendanceRecord.Status status) {
        return em.persistFlushFind(AttendanceRecord.builder()
                .sessionId(session.getId()).enrollmentId(enrollment.getId())
                .status(status).source(AttendanceRecord.Source.DIRECT)
                .build());
    }

    private BaseSheetResponse sheet(Long weekId) {
        return service.getSheet(weekId == null ? season.getId() : null, weekId, Track.ENGINEERING);
    }

    private static BaseSheetResponse.Week week(BaseSheetResponse sheet, int weekNo) {
        return sheet.weeks().stream().filter(w -> w.weekNo() == weekNo).findFirst().orElseThrow();
    }

    private static ErrorCode errorOf(Runnable call) {
        try {
            call.run();
            return null;
        } catch (CustomException e) {
            return e.getErrorCode();
        }
    }

    @Nested
    @DisplayName("ATT-37 BASE 출석부 조회")
    class Sheet {

        private MemberEnrollment minsu;
        private MemberEnrollment haneul;

        @BeforeEach
        void enrolled() {
            minsu = enroll("김민수", null, 28, Track.ENGINEERING, SeasonRole.BASE, null);
            haneul = enroll("정하늘", null, 28, Track.ENGINEERING, SeasonRole.BASE, null);
        }

        @Test
        @DisplayName("TC-001 주차 하나를 고르면 weeks 1개, 칸 1개. 기록은 record_id·status·source·version만 주고 note는 없다")
        void oneWeek() {
            AttendanceSession session = session(s.week(3), LocalDate.of(2026, 7, 22));
            AttendanceRecord late = record(session, minsu, AttendanceRecord.Status.LATE);

            BaseSheetResponse sheet = sheet(s.week(3).getId());

            assertThat(sheet.season()).isEqualTo(new BaseSheetResponse.Season(season.getId(),
                    ActivitySeason.Status.ACTIVE));
            assertThat(sheet.track()).isEqualTo(Track.ENGINEERING);
            assertThat(sheet.weeks()).singleElement().isEqualTo(new BaseSheetResponse.Week(s.week(3).getId(), 3, 2,
                    SeasonPeriod.Type.VACATION, 3, LocalDate.of(2026, 7, 20), LocalDate.of(2026, 7, 26), false,
                    false, true, new BaseSheetResponse.Session(session.getId(), LocalDate.of(2026, 7, 22)), true,
                    null, new BaseSheetResponse.Summary(2, 1, 1,
                    List.of(new BaseSheetResponse.StatusCount(AttendanceRecord.Status.LATE, 1)))));
            assertThat(sheet.rows()).extracting(BaseSheetResponse.Row::enrollmentId)
                    .containsExactly(minsu.getId(), haneul.getId());
            assertThat(sheet.rows().get(0)).isEqualTo(new BaseSheetResponse.Row(minsu.getId(), minsu.getMemberId(),
                    "김민수", null, 28, false, false, null, List.of(new BaseSheetResponse.Cell(s.week(3).getId(),
                    new BaseSheetResponse.Record(late.getId(), AttendanceRecord.Status.LATE,
                            AttendanceRecord.Source.DIRECT, 0L)))));
            assertThat(sheet.rows().get(1).cells()).containsExactly(new BaseSheetResponse.Cell(s.week(3).getId(),
                    null));
            assertThat(BaseSheetResponse.Record.class.getRecordComponents()).extracting(RecordComponent::getName)
                    .containsExactly("recordId", "status", "source", "version");
        }

        @Test
        @DisplayName("TC-002 week_id를 생략하면 반기 전체 주차를 week_no 순으로, 무효 주차도 넣는다. 칸은 weeks와 같은 순서·길이")
        void allWeeks() {
            BaseSheetResponse sheet = sheet(null);

            assertThat(sheet.weeks()).hasSize(22);
            assertThat(sheet.weeks()).extracting(BaseSheetResponse.Week::weekNo).isSorted();
            assertThat(sheet.weeks()).filteredOn(BaseSheetResponse.Week::isVoid)
                    .extracting(BaseSheetResponse.Week::weekNo).containsExactly(1, 4);
            List<Long> weekIds = sheet.weeks().stream().map(BaseSheetResponse.Week::weekId).toList();
            assertThat(weekIds).isEqualTo(s.weeks().stream().map(SeasonWeek::getId).toList());
            assertThat(sheet.rows()).allSatisfy(row -> assertThat(row.cells())
                    .extracting(BaseSheetResponse.Cell::weekId).isEqualTo(weekIds));
        }

        @Test
        @DisplayName("TC-003 출석부가 있으면 held_on은 계산값이 아니라 저장값이다. 출석부를 만든 뒤 휴강이 된 주차도 저장값을 준다")
        void storedHeldOn() {
            AttendanceSession session = session(s.week(3), LocalDate.of(2026, 7, 23));
            AttendanceSession voided = session(s.week(4), LocalDate.of(2026, 7, 29));

            BaseSheetResponse sheet = sheet(null);

            assertThat(week(sheet, 3).session())
                    .isEqualTo(new BaseSheetResponse.Session(session.getId(), LocalDate.of(2026, 7, 23)));
            assertThat(week(sheet, 4)).extracting(BaseSheetResponse.Week::isVoid, BaseSheetResponse.Week::session)
                    .containsExactly(true, new BaseSheetResponse.Session(voided.getId(), LocalDate.of(2026, 7, 29)));
        }

        @Test
        @DisplayName("TC-004 출석부가 없으면 session_id는 null이고 held_on은 그 주차의 부문 활동 요일 날짜다")
        void computedHeldOn() {
            BaseSheetResponse sheet = sheet(null);

            assertThat(week(sheet, 2).session()).isEqualTo(new BaseSheetResponse.Session(null,
                    LocalDate.of(2026, 7, 15)));
            assertThat(week(sheet, 8).session()).isEqualTo(new BaseSheetResponse.Session(null,
                    LocalDate.of(2026, 9, 2)));
        }

        @Test
        @DisplayName("TC-005 명단은 취소하지 않은 BASE 등록 중 회원 부문 또는 병행 부문이 같은 행. 병행(parallel_track = track, "
                + "회원 부문을 나중에 고쳐 같아진 행 포함)은 is_parallel=true로 맨 뒤, 다른 부문을 병행하는 이 부문 회원은 일반 행. "
                + "나머지는 기수 내림차순 → 이름 → 동명이인 표시 순")
        void roster() {
            MemberEnrollment suffixed = enroll("김민수", "98", 28, Track.ENGINEERING, SeasonRole.BASE, null);
            MemberEnrollment jihun = enroll("박지훈", null, 27, Track.ENGINEERING, SeasonRole.BASE,
                    Track.VISUALIZATION);
            MemberEnrollment parallel = enroll("이서연", null, 28, Track.VISUALIZATION, SeasonRole.BASE,
                    Track.ENGINEERING);
            MemberEnrollment corrected = enroll("가나다", null, 29, Track.ENGINEERING, SeasonRole.BASE,
                    Track.ENGINEERING);
            enroll("최유진", null, 27, Track.ENGINEERING, SeasonRole.ADV, null);
            enroll("한지우", null, 26, Track.ENGINEERING, SeasonRole.COMPLETED, null);
            enroll("윤가람", null, 28, Track.ANALYSIS, SeasonRole.BASE, Track.VISUALIZATION);
            fx.cancel(enroll("강다온", null, 28, Track.ENGINEERING, SeasonRole.BASE, null));
            ActivitySeason other = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            fx.enroll(fx.member("오세린", null, 28, Track.ENGINEERING, Member.Status.ACTIVE), other,
                    SeasonRole.BASE, null);

            BaseSheetResponse sheet = sheet(s.week(3).getId());

            assertThat(sheet.rows()).extracting(BaseSheetResponse.Row::enrollmentId, BaseSheetResponse.Row::name,
                            BaseSheetResponse.Row::nameSuffix, BaseSheetResponse.Row::isParallel)
                    .containsExactly(tuple(minsu.getId(), "김민수", null, false),
                            tuple(suffixed.getId(), "김민수", "98", false),
                            tuple(haneul.getId(), "정하늘", null, false),
                            tuple(jihun.getId(), "박지훈", null, false),
                            tuple(corrected.getId(), "가나다", null, true),
                            tuple(parallel.getId(), "이서연", null, true));
        }

        @Test
        @DisplayName("TC-021 휴동·포기한 회원도 명단과 집계에 남기고 이미 있는 기록을 준다. 포기일은 병행으로 들어온 행에만 주고, 본래 "
                + "부문 명단에서는 null이다")
        void inactiveMembers() {
            MemberEnrollment parallel = enroll("이서연", null, 28, Track.VISUALIZATION, SeasonRole.BASE,
                    Track.ENGINEERING);
            fx.quitParallel(parallel, LocalDate.of(2026, 7, 22), MemberEnrollment.ParallelQuitType.GIVE_UP);
            record(session(s.week(3), LocalDate.of(2026, 7, 22)), minsu, AttendanceRecord.Status.LATE);
            fx.setOnLeave(minsu, true);

            BaseSheetResponse sheet = sheet(s.week(3).getId());

            assertThat(sheet.rows()).extracting(BaseSheetResponse.Row::enrollmentId, BaseSheetResponse.Row::isOnLeave,
                            BaseSheetResponse.Row::parallelQuitOn)
                    .containsExactly(tuple(minsu.getId(), true, null), tuple(haneul.getId(), false, null),
                            tuple(parallel.getId(), false, LocalDate.of(2026, 7, 22)));
            assertThat(sheet.rows().get(0).cells().get(0).record().status()).isEqualTo(AttendanceRecord.Status.LATE);
            assertThat(sheet.weeks().get(0).summary().totalCount()).isEqualTo(3);
            assertThat(sheet.weeks().get(0).summary().recordedCount()).isEqualTo(1);

            BaseSheetResponse own = service.getSheet(null, s.week(3).getId(), Track.VISUALIZATION);
            assertThat(own.rows()).singleElement().satisfies(row -> {
                assertThat(row.enrollmentId()).isEqualTo(parallel.getId());
                assertThat(row.parallelQuitOn()).isNull();
            });
        }

        @Test
        @DisplayName("TC-006 activity_week_no는 BASE 1주차부터 휴강을 건너뛴 번호. BASE 1주차 전·휴강 주차는 null")
        void activityWeekNo() {
            assertThat(sheet(null).weeks()).extracting(BaseSheetResponse.Week::activityWeekNo)
                    .startsWith(null, 1, 2, null, 3, 4, 5, 6);
        }

        @Test
        @DisplayName("TC-007 allowed_statuses는 BASE 7종. summary는 명단 기준으로 세고 상태는 allowed_statuses 순서, 0명은 뺀다. "
                + "명단 밖 등록(취소)의 기록은 세지 않는다")
        void allowedStatusesAndSummary() {
            MemberEnrollment cancelled = enroll("강다온", null, 28, Track.ENGINEERING, SeasonRole.BASE, null);
            AttendanceSession session = session(s.week(3), LocalDate.of(2026, 7, 22));
            record(session, minsu, AttendanceRecord.Status.UNEXCUSED_ABSENCE);
            record(session, haneul, AttendanceRecord.Status.LATE);
            record(session, cancelled, AttendanceRecord.Status.PRESENT);
            fx.cancel(cancelled);

            BaseSheetResponse sheet = sheet(null);

            assertThat(sheet.allowedStatuses()).containsExactly(AttendanceRecord.Status.PRESENT,
                    AttendanceRecord.Status.LATE, AttendanceRecord.Status.EARLY_LEAVE,
                    AttendanceRecord.Status.EXCUSED_ABSENCE, AttendanceRecord.Status.APPROVED_ABSENCE,
                    AttendanceRecord.Status.UNEXCUSED_LATE, AttendanceRecord.Status.UNEXCUSED_ABSENCE);
            assertThat(week(sheet, 3).summary()).isEqualTo(new BaseSheetResponse.Summary(2, 2, 0, List.of(
                    new BaseSheetResponse.StatusCount(AttendanceRecord.Status.LATE, 1),
                    new BaseSheetResponse.StatusCount(AttendanceRecord.Status.UNEXCUSED_ABSENCE, 1))));
            assertThat(week(sheet, 2).summary()).isEqualTo(new BaseSheetResponse.Summary(2, 0, 2, List.of()));
        }

        @Test
        @DisplayName("TC-008 [예외] week_id·season_id가 둘 다 없으면 400 INVALID_PARAMETER. track=ALL이면 그보다 먼저 "
                + "400 INVALID_TRACK_SELECTION")
        void missingWeekAndSeason() {
            assertThat(errorOf(() -> service.getSheet(null, null, Track.ENGINEERING)))
                    .isEqualTo(ErrorCode.INVALID_PARAMETER);
            assertThat(errorOf(() -> service.getSheet(null, null, Track.ALL)))
                    .isEqualTo(ErrorCode.INVALID_TRACK_SELECTION);
            assertThat(errorOf(() -> service.getSheet(season.getId(), null, Track.ALL)))
                    .isEqualTo(ErrorCode.INVALID_TRACK_SELECTION);
        }

        @Test
        @DisplayName("TC-009 [예외] week_id의 반기가 season_id와 다르면 400 INVALID_PARAMETER(주차를 읽은 뒤 판정, 없는 반기 "
                + "id여도 400). 같으면 그 주차를 준다")
        void seasonMismatch() {
            Long weekId = s.week(3).getId();

            assertThat(errorOf(() -> service.getSheet(season.getId() + 1000, weekId, Track.ENGINEERING)))
                    .isEqualTo(ErrorCode.INVALID_PARAMETER);
            assertThat(service.getSheet(season.getId(), weekId, Track.ENGINEERING).weeks())
                    .extracting(BaseSheetResponse.Week::weekId).containsExactly(weekId);
        }

        @Test
        @DisplayName("TC-010 can_edit은 ACTIVE 반기의 BASE 1주차 이후 정상 주차만 true. DRAFT는 SEASON_NOT_ACTIVE, ARCHIVED는 "
                + "SEASON_ARCHIVED(휴강 주차도 반기 이유가 먼저)")
        void canEditBySeasonStatus() {
            assertThat(week(sheet(null), 3)).extracting(BaseSheetResponse.Week::canEdit,
                    BaseSheetResponse.Week::editBlockedReason).containsExactly(true, null);

            for (ActivitySeason.Status status : List.of(ActivitySeason.Status.DRAFT,
                    ActivitySeason.Status.ARCHIVED)) {
                em.getEntityManager().createNativeQuery("UPDATE activity_season SET status = :status WHERE id = :id")
                        .setParameter("status", status.name()).setParameter("id", season.getId()).executeUpdate();
                em.clear();
                String reason = status == ActivitySeason.Status.DRAFT ? "SEASON_NOT_ACTIVE" : "SEASON_ARCHIVED";
                assertThat(sheet(null).weeks()).allSatisfy(w -> assertThat(w)
                        .extracting(BaseSheetResponse.Week::canEdit, BaseSheetResponse.Week::editBlockedReason)
                        .containsExactly(false, reason));
            }
        }

        @Test
        @DisplayName("TC-011 막는 이유는 BASE 1주차 전 → 휴강 순. 휴강이면서 BASE 1주차 전인 주차는 BASE_NOT_STARTED")
        void blockedReasonOrder() {
            BaseSheetResponse sheet = sheet(null);

            assertThat(week(sheet, 1)).extracting(BaseSheetResponse.Week::isVoid, BaseSheetResponse.Week::canEdit,
                    BaseSheetResponse.Week::editBlockedReason).containsExactly(true, false, "BASE_NOT_STARTED");
            assertThat(week(sheet, 4)).extracting(BaseSheetResponse.Week::canEdit,
                    BaseSheetResponse.Week::editBlockedReason).containsExactly(false, "SEASON_WEEK_VOIDED");
            assertThat(week(sheet, 2)).extracting(BaseSheetResponse.Week::canEdit,
                    BaseSheetResponse.Week::editBlockedReason).containsExactly(true, null);
        }

        @Test
        @DisplayName("TC-012 미래 주차와 마감한 주차도 날짜로는 막지 않는다")
        void futureAndClosedWeeks() {
            BaseSheetResponse sheet = sheet(null);

            assertThat(week(sheet, 22)).extracting(BaseSheetResponse.Week::isClosed, BaseSheetResponse.Week::canEdit)
                    .containsExactly(false, true);
            assertThat(week(sheet, 2)).extracting(BaseSheetResponse.Week::isClosed, BaseSheetResponse.Week::canEdit)
                    .containsExactly(true, true);
        }

        @Test
        @DisplayName("TC-013 [예외] week_id의 주차가 없으면 404 WEEK_NOT_FOUND")
        void weekNotFound() {
            assertThat(errorOf(() -> service.getSheet(null, 999_999L, Track.ENGINEERING)))
                    .isEqualTo(ErrorCode.WEEK_NOT_FOUND);
            assertThat(errorOf(() -> service.getSheet(season.getId(), 999_999L, Track.ENGINEERING)))
                    .isEqualTo(ErrorCode.WEEK_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-014 [예외] week_id를 생략했는데 season_id의 반기가 없으면 404 SEASON_NOT_FOUND")
        void seasonNotFound() {
            assertThat(errorOf(() -> service.getSheet(999_999L, null, Track.ENGINEERING)))
                    .isEqualTo(ErrorCode.SEASON_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-015 BASE 1주차 전 주차와 휴강 주차는 활동 날짜가 없어 held_on이 null. 부문 요일이 없는 부문도 null")
        void heldOnNull() {
            BaseSheetResponse sheet = sheet(null);

            assertThat(week(sheet, 1).session()).isEqualTo(new BaseSheetResponse.Session(null, null));
            assertThat(week(sheet, 4).session()).isEqualTo(new BaseSheetResponse.Session(null, null));
            assertThat(service.getSheet(season.getId(), null, Track.ANALYSIS).weeks())
                    .extracting(w -> w.session().heldOn()).containsOnlyNulls();
        }

        @Test
        @DisplayName("TC-016 is_current·is_closed(Asia/Seoul)·period_week_no는 주차 목록(ATT-08)과 같은 계산")
        void dateFlags() {
            BaseSheetResponse sheet = sheet(null);

            assertThat(sheet.weeks()).filteredOn(BaseSheetResponse.Week::isCurrent)
                    .extracting(BaseSheetResponse.Week::weekNo).containsExactly(4);
            assertThat(sheet.weeks()).filteredOn(BaseSheetResponse.Week::isClosed)
                    .extracting(BaseSheetResponse.Week::weekNo).containsExactly(1, 2, 3);
            assertThat(week(sheet, 8)).extracting(BaseSheetResponse.Week::periodType,
                    BaseSheetResponse.Week::periodWeekNo).containsExactly(SeasonPeriod.Type.SEMESTER, 1);

            clock.setNow(LocalDate.of(2026, 8, 2).atTime(23, 59, 59));
            assertThat(week(sheet(null), 4).isClosed()).isFalse();
            clock.setNow(LocalDate.of(2026, 8, 3).atStartOfDay());
            assertThat(week(sheet(null), 4).isClosed()).isTrue();
        }

        @Test
        @DisplayName("TC-017 조회만으로 출석부나 기록을 만들지 않는다")
        void readOnly() {
            sheet(null);
            sheet(s.week(3).getId());

            assertThat(em.getEntityManager()
                    .createQuery("SELECT COUNT(x) FROM AttendanceSession x WHERE x.activitySeasonId = :id", Long.class)
                    .setParameter("id", season.getId()).getSingleResult()).isZero();
            assertThat(em.getEntityManager().createQuery("SELECT COUNT(r) FROM AttendanceRecord r", Long.class)
                    .getSingleResult()).isZero();
        }
    }
}
