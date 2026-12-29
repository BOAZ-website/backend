package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.SeasonRequests;
import com.boaz.backend.domain.attendance.dto.request.SeasonCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonPreviewRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.ActivityWeekNosResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterCountResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonActivateResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonCreateResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonPreviewResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.ScoreRule;
import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.service.RequiredScoreRuleKeys.RuleKey;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.boaz.backend.domain.attendance.SeasonRequests.period;
import static com.boaz.backend.domain.attendance.SeasonRequests.weekday;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 반기 설정 미리보기·확정·수정·활성화(ATT-82·03·04·05). 실제 MySQL에 저장해 확인한다.
 * 동시 요청은 {@code SeasonConcurrencyTest}가 본다. TC 번호는 기능마다 앞 테스트에 이어 매긴다
 * (ATT-82는 {@code SeasonScheduleTest} TC-009, ATT-03은 {@code ScoreRuleSetValidatorTest} TC-018 다음부터).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, SeasonCommandService.class, SeasonQueryService.class, SeasonWriteGuard.class,
        ScoreRuleSetValidator.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("반기 설정 쓰기")
class SeasonCommandServiceTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired SeasonCommandService service;

    private AttendanceFixtures fx;
    /** 필수 점수 키를 모두 가진 버전. */
    private Long completeRuleSetId;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        completeRuleSetId = fx.scoreRuleSet("Version 3", RequiredScoreRuleKeys.ALL).getId();
    }

    // ── 도우미 ──────────────────────────────────────────────────────

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private static SeasonPreviewRequest preview(Map<String, Object> body) {
        return SeasonRequests.read(body, SeasonPreviewRequest.class);
    }

    private static SeasonPreviewRequest preview(Consumer<Map<String, Object>> change) {
        Map<String, Object> body = SeasonRequests.previewBody();
        change.accept(body);
        return preview(body);
    }

    private SeasonCreateRequest create(Consumer<Map<String, Object>> change) {
        Map<String, Object> body = SeasonRequests.createBody(completeRuleSetId);
        change.accept(body);
        return SeasonRequests.read(body, SeasonCreateRequest.class);
    }

    private SeasonCreateRequest create() {
        return create(body -> { });
    }

    private static SeasonUpdateRequest update(Map<String, Object> body) {
        return SeasonRequests.read(body, SeasonUpdateRequest.class);
    }

    private static Map<String, Object> body(Object... keyValues) {
        Map<String, Object> body = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            body.put((String) keyValues[i], keyValues[i + 1]);
        }
        return body;
    }

    private <T> List<T> rowsOf(Class<T> type, String seasonColumn, Long seasonId) {
        em.flush();
        em.clear();
        return em.getEntityManager()
                .createQuery("SELECT x FROM " + type.getSimpleName() + " x WHERE x." + seasonColumn + " = :s", type)
                .setParameter("s", seasonId).getResultList();
    }

    private List<SeasonWeek> weeksOf(Long seasonId) {
        return rowsOf(SeasonWeek.class, "activitySeasonId", seasonId).stream()
                .sorted((a, b) -> a.getWeekNo() - b.getWeekNo()).toList();
    }

    private long countSeasons() {
        em.flush();
        return em.getEntityManager().createQuery("SELECT COUNT(s) FROM ActivitySeason s", Long.class)
                .getSingleResult();
    }

    private ActivitySeason reload(Long seasonId) {
        em.flush();
        em.clear();
        return em.find(ActivitySeason.class, seasonId);
    }

    /** 다른 연도의 반기. 명단 대상이 되지 않게 기수를 크게 둔다. */
    private ActivitySeason otherSeason(String name, int year, ActivitySeason.Half half, int baseTerm,
                                       ActivitySeason.Status status) {
        return otherSeason(name, year, half, baseTerm, baseTerm + 50, status);
    }

    private ActivitySeason otherSeason(String name, int year, ActivitySeason.Half half, int baseTerm, int advTerm,
                                       ActivitySeason.Status status) {
        LocalDate start = LocalDate.of(year, 1, 5);
        return fx.season(ActivitySeason.builder()
                .name(name).baseTerm(baseTerm).advTerm(advTerm)
                .baseStartOn(start).advStartOn(start).vacationStudyStartOn(start).semesterStudyStartOn(start)
                .year(year).half(half).status(status).scoreRuleSetId(fx.ruleSetId())
                .build());
    }

    /** 명세 예시 명단: 28기(BASE) 2명, 27기(ADV) 3명과 대상이 아닌 회원들. */
    private void rosterMembers() {
        fx.member("정하늘", null, 28, Track.ENGINEERING, Member.Status.ACTIVE);
        fx.member("김민수", null, 28, Track.ANALYSIS, Member.Status.ACTIVE);
        fx.member("최유진", null, 27, Track.ENGINEERING, Member.Status.ACTIVE);
        fx.member("박지훈", "B", 27, Track.VISUALIZATION, Member.Status.ACTIVE);
        fx.member("박지훈", null, 27, Track.ANALYSIS, Member.Status.ACTIVE);
        // 대상 아님: 수료·탈퇴 회원, 삭제한 회원, 다른 기수
        fx.member("수료자", null, 27, Track.ENGINEERING, Member.Status.COMPLETED);
        fx.member("탈퇴자", null, 28, Track.ENGINEERING, Member.Status.WITHDRAWN);
        Member deleted = fx.member("삭제자", null, 28, Track.ENGINEERING, Member.Status.ACTIVE);
        em.find(Member.class, deleted.getId()).softDelete();
        fx.member("26기", null, 26, Track.ENGINEERING, Member.Status.ACTIVE);
        em.flush();
    }

    // ── ATT-82 ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("ATT-82 반기 설정 미리보기")
    class Preview {

        @Test
        @DisplayName("TC-010 명세 예시 → 22주, 12주차 휴강, 활동별 1주차·활동 주차 번호, 리더 입력 시작 4. DB는 바꾸지 않는다")
        void calculates() {
            long seasons = countSeasons();

            SeasonPreviewResponse result = service.preview(preview(SeasonRequests.previewBody()));

            assertThat(result.year()).isEqualTo(2026);
            assertThat(result.half()).isEqualTo(ActivitySeason.Half.H2);
            assertThat(result.totalWeekCount()).isEqualTo(22);
            assertThat(result.weeks()).hasSize(22);
            assertThat(result.weeks().get(0)).isEqualTo(new SeasonPreviewResponse.Week(1, SeasonPeriod.Type.VACATION,
                    1, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 7, 12), false,
                    new ActivityWeekNosResponse(1, 1, null, null)));
            assertThat(result.weeks().get(11)).isEqualTo(new SeasonPreviewResponse.Week(12, SeasonPeriod.Type.SEMESTER,
                    5, LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 4), true,
                    new ActivityWeekNosResponse(null, null, null, null)));
            assertThat(result.weeks().get(12).activityWeekNos()).isEqualTo(new ActivityWeekNosResponse(12, 12, null, 4));
            assertThat(result.firstWeeks()).isEqualTo(new SeasonPreviewResponse.FirstWeeks(
                    new SeasonPreviewResponse.WeekNoRef(1), new SeasonPreviewResponse.WeekNoRef(1),
                    new SeasonPreviewResponse.WeekNoRef(3), new SeasonPreviewResponse.WeekNoRef(9)));
            assertThat(result.advLeaderEntryFromWeekNo()).isEqualTo(4);
            assertThat(result.conflicts()).isEqualTo(new SeasonPreviewResponse.Conflicts(false, false));
            assertThat(countSeasons()).isEqualTo(seasons);
        }

        @Test
        @DisplayName("TC-011 명단은 base_term·adv_term 기수의 ACTIVE 회원. 구분 → 기수 내림차순 → 이름 → 동명이인 표시(없음 먼저) 순")
        void roster() {
            rosterMembers();

            SeasonPreviewResponse result = service.preview(preview(SeasonRequests.previewBody()));

            assertThat(result.rosterMembers())
                    .extracting(SeasonPreviewResponse.RosterMember::name, SeasonPreviewResponse.RosterMember::nameSuffix,
                            SeasonPreviewResponse.RosterMember::term, SeasonPreviewResponse.RosterMember::seasonRole)
                    .containsExactly(
                            tuple("김민수", null, 28, SeasonRole.BASE),
                            tuple("정하늘", null, 28, SeasonRole.BASE),
                            tuple("박지훈", null, 27, SeasonRole.ADV),
                            tuple("박지훈", "B", 27, SeasonRole.ADV),
                            tuple("최유진", null, 27, SeasonRole.ADV));
            assertThat(result.rosterSummary()).containsExactly(
                    new RosterCountResponse(28, SeasonRole.BASE, 2),
                    new RosterCountResponse(27, SeasonRole.ADV, 3));
        }

        @Test
        @DisplayName("TC-012 같은 연도·반기, 같은 BASE 기수 반기가 있어도 거부하지 않고 conflicts에 true로 알린다")
        void conflicts() {
            otherSeason("26-2", 2026, ActivitySeason.Half.H2, 90, ActivitySeason.Status.ARCHIVED);
            otherSeason("30-1", 2030, ActivitySeason.Half.H1, 28, ActivitySeason.Status.DRAFT);

            SeasonPreviewResponse result = service.preview(preview(SeasonRequests.previewBody()));

            assertThat(result.conflicts()).isEqualTo(new SeasonPreviewResponse.Conflicts(true, true));
        }

        @Test
        @DisplayName("TC-013 [예외] 이름이 YY-N이 아님, N과 half가 다름, base_term = adv_term → INVALID_INPUT_VALUE")
        void invalidNameOrTerms() {
            assertError(() -> service.preview(preview(b -> b.put("name", "2026-2"))), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.preview(preview(b -> b.put("name", "26-3"))), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.preview(preview(b -> b.put("half", "H1"))), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.preview(preview(b -> b.put("adv_term", 28))), ErrorCode.INVALID_INPUT_VALUE);
        }

        @Test
        @DisplayName("TC-014 [예외] BASE 요일이 세 부문 한 번씩이 아님(2개, 부문 중복, 전부문, null 항목·요일) → INVALID_INPUT_VALUE")
        void invalidWeekdays() {
            List<List<Object>> cases = new ArrayList<>();
            cases.add(List.of(weekday("ANALYSIS", "MONDAY"), weekday("ENGINEERING", "MONDAY")));
            cases.add(List.of(weekday("ANALYSIS", "MONDAY"), weekday("ANALYSIS", "TUESDAY"),
                    weekday("ENGINEERING", "MONDAY")));
            cases.add(List.of(weekday("ALL", "MONDAY"), weekday("ANALYSIS", "TUESDAY"),
                    weekday("ENGINEERING", "MONDAY")));
            List<Object> nullItem = new ArrayList<>(List.of(weekday("ANALYSIS", "TUESDAY"),
                    weekday("ENGINEERING", "MONDAY")));
            nullItem.add(null);
            cases.add(nullItem);
            Map<String, Object> nullDay = weekday("VISUALIZATION", "MONDAY");
            nullDay.put("day_of_week", null);
            cases.add(List.of(nullDay, weekday("ANALYSIS", "TUESDAY"), weekday("ENGINEERING", "MONDAY")));

            for (List<Object> weekdays : cases) {
                assertError(() -> service.preview(preview(b -> b.put("base_weekdays", weekdays))),
                        ErrorCode.INVALID_INPUT_VALUE);
            }
        }

        @Test
        @DisplayName("TC-015 [예외] 기간 겹침 → SEASON_PERIOD_OVERLAP, 휴강 3개 → SEASON_VOID_WEEK_LIMIT_EXCEEDED, "
                + "없는 휴강 주차·학기에 있는 방학 스터디 시작일 → INVALID_INPUT_VALUE")
        void invalidSchedule() {
            assertError(() -> service.preview(preview(b -> b.put("periods", List.of(
                            period("VACATION", "2026-07-06", "2026-08-30"),
                            period("SEMESTER", "2026-08-24", "2026-12-13"))))),
                    ErrorCode.SEASON_PERIOD_OVERLAP);
            assertError(() -> service.preview(preview(b -> b.put("void_week_nos", List.of(2, 3, 4)))),
                    ErrorCode.SEASON_VOID_WEEK_LIMIT_EXCEEDED);
            assertError(() -> service.preview(preview(b -> b.put("void_week_nos", List.of(23)))),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.preview(preview(b -> b.put("vacation_study_start_on", "2026-09-07"))),
                    ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    // ── ATT-03 ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("ATT-03 반기 확정")
    class Create {

        @Test
        @DisplayName("TC-019 반기(DRAFT)·기간 2개·주차 22개(12주차 휴강)·BASE 요일 3개·명단을 저장하고 결과 요약을 돌려준다")
        void creates() {
            rosterMembers();

            SeasonCreateResponse result = service.create(create());

            ActivitySeason season = reload(result.id());
            assertThat(season.getStatus()).isEqualTo(ActivitySeason.Status.DRAFT);
            assertThat(season.getYear()).isEqualTo(2026);
            assertThat(season.getHalf()).isEqualTo(ActivitySeason.Half.H2);
            assertThat(season.getBaseTerm()).isEqualTo(28);
            assertThat(season.getAdvTerm()).isEqualTo(27);
            assertThat(season.getAdvLeaderEntryFromWeekNo()).isEqualTo(4);
            assertThat(season.getScoreRuleSetId()).isEqualTo(completeRuleSetId);
            assertThat(season.getVacationStudyStartOn()).isEqualTo(LocalDate.of(2026, 7, 20));

            assertThat(rowsOf(SeasonPeriod.class, "activitySeasonId", season.getId()))
                    .extracting(SeasonPeriod::getPeriodType, SeasonPeriod::getStartDate, SeasonPeriod::getEndDate)
                    .containsExactlyInAnyOrder(
                            tuple(SeasonPeriod.Type.VACATION, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23)),
                            tuple(SeasonPeriod.Type.SEMESTER, LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13)));
            List<SeasonWeek> weeks = weeksOf(season.getId());
            assertThat(weeks).hasSize(22);
            assertThat(weeks).filteredOn(SeasonWeek::isVoided).extracting(SeasonWeek::getWeekNo).containsExactly(12);
            assertThat(weeks.get(7).getStartDate()).isEqualTo(LocalDate.of(2026, 8, 31));
            assertThat(rowsOf(SeasonBaseWeekday.class, "activitySeasonId", season.getId()))
                    .extracting(SeasonBaseWeekday::getTrack, SeasonBaseWeekday::getDayOfWeek)
                    .containsExactlyInAnyOrder(tuple(Track.VISUALIZATION, DayOfWeek.MONDAY),
                            tuple(Track.ENGINEERING, DayOfWeek.WEDNESDAY), tuple(Track.ANALYSIS, DayOfWeek.THURSDAY));
            List<MemberEnrollment> enrollments = rowsOf(MemberEnrollment.class, "activitySeasonId", season.getId());
            assertThat(enrollments).hasSize(5).allMatch(e -> !e.getMenmenJoined() && e.getDeletedAt() == null);
            assertThat(enrollments).extracting(MemberEnrollment::getSeasonRole)
                    .containsExactlyInAnyOrder(SeasonRole.BASE, SeasonRole.BASE, SeasonRole.ADV, SeasonRole.ADV,
                            SeasonRole.ADV);

            assertThat(result.status()).isEqualTo(ActivitySeason.Status.DRAFT);
            assertThat(result.totalWeekCount()).isEqualTo(22);
            assertThat(result.voidWeeks()).containsExactly(new SeasonDetailResponse.VoidWeek(weeks.get(11).getId(), 12,
                    SeasonPeriod.Type.SEMESTER, 5, LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 4)));
            assertThat(result.firstWeeks()).isEqualTo(new SeasonDetailResponse.FirstWeeks(
                    new SeasonDetailResponse.WeekRef(weeks.get(0).getId(), 1),
                    new SeasonDetailResponse.WeekRef(weeks.get(0).getId(), 1),
                    new SeasonDetailResponse.WeekRef(weeks.get(2).getId(), 3),
                    new SeasonDetailResponse.WeekRef(weeks.get(8).getId(), 9)));
            assertThat(result.advLeaderEntryFromWeekNo()).isEqualTo(4);
            assertThat(result.advLeaderEntryFromWeek()).isEqualTo(new SeasonDetailResponse.EntryWeek(
                    weeks.get(3).getId(), 4, LocalDate.of(2026, 7, 27), LocalDate.of(2026, 8, 2)));
            assertThat(result.rosterSummary()).containsExactly(
                    new RosterCountResponse(28, SeasonRole.BASE, 2),
                    new RosterCountResponse(27, SeasonRole.ADV, 3));
        }

        @Test
        @DisplayName("TC-020 ADV 4주차가 반기에 없으면 리더 입력 시작 주차는 null. 대상 회원이 없으면 명단 인원은 빈 배열")
        void noAdvFourthWeek() {
            // 학기 마지막 3주(20~22주차)만 ADV 주차다.
            SeasonCreateResponse result = service.create(create(b -> b.put("adv_start_on", "2026-11-23")));

            assertThat(result.advLeaderEntryFromWeekNo()).isNull();
            assertThat(result.advLeaderEntryFromWeek()).isNull();
            assertThat(reload(result.id()).getAdvLeaderEntryFromWeekNo()).isNull();
            assertThat(result.rosterSummary()).isEmpty();
        }

        @Test
        @DisplayName("TC-021 [예외] 없는 점수 규칙 버전 → 404 SCORE_RULE_SET_NOT_FOUND, 필수 키가 빠진 버전 → 409 "
                + "SCORE_RULE_SET_INCOMPLETE(data.missing_rule_keys). 아무것도 저장하지 않는다")
        void invalidScoreRuleSet() {
            long seasons = countSeasons();
            List<RuleKey> rules = new ArrayList<>(RequiredScoreRuleKeys.ALL);
            rules.remove(new RuleKey(ScoreRule.Scope.STUDY, "STUDY_LEADER"));
            Long incomplete = fx.scoreRuleSet("빠진 버전", rules).getId();

            assertError(() -> service.create(create(b -> b.put("score_rule_set_id", completeRuleSetId + 1000))),
                    ErrorCode.SCORE_RULE_SET_NOT_FOUND);
            assertThatThrownBy(() -> service.create(create(b -> b.put("score_rule_set_id", incomplete))))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SCORE_RULE_SET_INCOMPLETE);
                        assertThat(e.getData()).isEqualTo(Map.of("missing_rule_keys",
                                List.of(Map.of("scope", ScoreRule.Scope.STUDY, "rule_key", "STUDY_LEADER"))));
                    });
            assertThat(countSeasons()).isEqualTo(seasons);
        }

        @Test
        @DisplayName("TC-022 [예외] 같은 연도·반기 → DUPLICATE_ACTIVITY_SEASON, 같은 BASE 기수 → DUPLICATE_BASE_TERM. "
                + "다른 반기가 ACTIVE여도 확정은 된다")
        void duplicates() {
            ActivitySeason sameHalf = otherSeason("26-2", 2026, ActivitySeason.Half.H2, 90,
                    ActivitySeason.Status.ARCHIVED);
            assertError(() -> service.create(create()), ErrorCode.DUPLICATE_ACTIVITY_SEASON);

            em.remove(em.find(ActivitySeason.class, sameHalf.getId()));
            otherSeason("30-1", 2030, ActivitySeason.Half.H1, 28, ActivitySeason.Status.DRAFT);
            assertError(() -> service.create(create()), ErrorCode.DUPLICATE_BASE_TERM);

            otherSeason("26-1", 2026, ActivitySeason.Half.H1, 91, ActivitySeason.Status.ACTIVE);
            SeasonCreateResponse result = service.create(create(b -> b.put("base_term", 29)));
            assertThat(result.status()).isEqualTo(ActivitySeason.Status.DRAFT);
        }

        @Test
        @DisplayName("TC-023 [예외] 미리보기와 같은 검사를 다시 한다: 이름·반기 불일치, 기간 겹침, 휴강 3개 → 400. 아무것도 저장하지 않는다")
        void revalidates() {
            long seasons = countSeasons();

            assertError(() -> service.create(create(b -> b.put("half", "H1"))), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.create(create(b -> b.put("periods", List.of(
                            period("VACATION", "2026-07-06", "2026-08-30"),
                            period("SEMESTER", "2026-08-24", "2026-12-13"))))),
                    ErrorCode.SEASON_PERIOD_OVERLAP);
            assertError(() -> service.create(create(b -> b.put("void_week_nos", List.of(2, 3, 4)))),
                    ErrorCode.SEASON_VOID_WEEK_LIMIT_EXCEEDED);
            assertThat(countSeasons()).isEqualTo(seasons);
        }

        @Test
        @DisplayName("TC-029 [예외] 같은 ADV 기수의 반기가 있음 → DUPLICATE_ADV_TERM(이미 다른 반기의 ADV 기수입니다.), "
                + "아무것도 저장하지 않는다. 연도·반기나 BASE 기수도 겹치면 DUPLICATE_ACTIVITY_SEASON → DUPLICATE_BASE_TERM 순서로 먼저")
        void duplicateAdvTerm() {
            otherSeason("30-1", 2030, ActivitySeason.Half.H1, 80, 27, ActivitySeason.Status.ARCHIVED);
            long seasons = countSeasons();
            assertThatThrownBy(() -> service.create(create()))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_ADV_TERM);
                        assertThat(e.getMessage()).isEqualTo("이미 다른 반기의 ADV 기수입니다.");
                    });

            otherSeason("31-1", 2031, ActivitySeason.Half.H1, 28, 70, ActivitySeason.Status.DRAFT);
            assertError(() -> service.create(create()), ErrorCode.DUPLICATE_BASE_TERM);
            otherSeason("26-2", 2026, ActivitySeason.Half.H2, 81, 71, ActivitySeason.Status.ACTIVE);
            assertError(() -> service.create(create()), ErrorCode.DUPLICATE_ACTIVITY_SEASON);
            assertThat(countSeasons()).isEqualTo(seasons + 2);
        }
    }

    // ── ATT-04 ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("ATT-04 반기 수정")
    class Update {

        private Long seasonId;

        @BeforeEach
        void createSeason() {
            seasonId = service.create(create()).id();
            em.flush();
            em.clear();
        }

        @Test
        @DisplayName("TC-001 보낸 필드만 바꾼다: 이름·반기(연도 다시 파싱)·시작일·BASE 요일·리더 입력 시작·점수 규칙 버전. "
                + "응답은 반기 상세와 같다")
        void updatesFields() {
            Long nextRuleSet = fx.scoreRuleSet("Version 4", RequiredScoreRuleKeys.ALL).getId();

            SeasonDetailResponse result = service.update(seasonId, update(body(
                    "name", "27-1", "half", "H1",
                    "adv_start_on", "2026-07-13",
                    "semester_study_start_on", "2026-09-14",
                    "base_weekdays", List.of(weekday("VISUALIZATION", "TUESDAY"), weekday("ENGINEERING", "WEDNESDAY"),
                            weekday("ANALYSIS", "FRIDAY")),
                    "adv_leader_entry_from_week_no", 3,
                    "score_rule_set_id", nextRuleSet)));

            assertThat(result.name()).isEqualTo("27-1");
            assertThat(result.year()).isEqualTo(2027);
            assertThat(result.half()).isEqualTo(ActivitySeason.Half.H1);
            assertThat(result.baseStartOn()).isEqualTo(LocalDate.of(2026, 7, 9));
            assertThat(result.firstWeeks().adv().weekNo()).isEqualTo(2);
            assertThat(result.firstWeeks().semesterStudy().weekNo()).isEqualTo(10);
            assertThat(result.advLeaderEntryFromWeekNo()).isEqualTo(3);
            assertThat(result.advLeaderEntryFromWeek().weekNo()).isEqualTo(4);
            assertThat(result.scoreRuleSet()).isEqualTo(new SeasonDetailResponse.ScoreRuleSet(nextRuleSet, "Version 4"));
            assertThat(result.baseWeekdays()).extracting(SeasonDetailResponse.BaseWeekday::track,
                            SeasonDetailResponse.BaseWeekday::dayOfWeek)
                    .containsExactly(tuple(Track.VISUALIZATION, DayOfWeek.TUESDAY),
                            tuple(Track.ENGINEERING, DayOfWeek.WEDNESDAY), tuple(Track.ANALYSIS, DayOfWeek.FRIDAY));
            assertThat(result.totalWeekCount()).isEqualTo(22);

            ActivitySeason season = reload(seasonId);
            assertThat(season.getYear()).isEqualTo(2027);
            assertThat(season.getBaseTerm()).isEqualTo(28);
            assertThat(season.getScoreRuleSetId()).isEqualTo(nextRuleSet);
        }

        @Test
        @DisplayName("TC-002 기간을 바꾸면 같은 기간의 같은 달력 주는 id·휴강을 유지하고 번호만 바뀐다. 빠진 주는 지우고 새 주는 휴강 없이 넣는다")
        void reconcilesWeeks() {
            List<SeasonWeek> before = weeksOf(seasonId);
            SeasonWeek voided = before.get(11);
            SeasonWeek removed = before.get(7);

            // 학기를 한 주 늦게 시작해 한 주 늦게 끝낸다.
            SeasonDetailResponse result = service.update(seasonId, update(body("periods",
                    List.of(period("SEMESTER", "2026-09-07", "2026-12-20")))));

            List<SeasonWeek> after = weeksOf(seasonId);
            assertThat(after).hasSize(22);
            assertThat(after).extracting(SeasonWeek::getWeekNo)
                    .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, 22).boxed().toList());
            assertThat(after).extracting(SeasonWeek::getId).doesNotContain(removed.getId());
            SeasonWeek keptVoid = after.stream().filter(w -> w.getId().equals(voided.getId())).findFirst().orElseThrow();
            assertThat(keptVoid.getWeekNo()).isEqualTo(11);
            assertThat(keptVoid.isVoided()).isTrue();
            assertThat(after.get(0).getId()).isEqualTo(before.get(0).getId());
            SeasonWeek added = after.get(21);
            assertThat(added.getStartDate()).isEqualTo(LocalDate.of(2026, 12, 14));
            assertThat(added.isVoided()).isFalse();
            assertThat(after).filteredOn(SeasonWeek::isVoided).hasSize(1);

            assertThat(result.periods()).extracting(SeasonDetailResponse.Period::periodType,
                            SeasonDetailResponse.Period::startDate, SeasonDetailResponse.Period::weekCount)
                    .containsExactly(tuple(SeasonPeriod.Type.VACATION, LocalDate.of(2026, 7, 6), 7),
                            tuple(SeasonPeriod.Type.SEMESTER, LocalDate.of(2026, 9, 7), 15));
            assertThat(result.voidWeeks()).extracting(SeasonDetailResponse.VoidWeek::weekId,
                    SeasonDetailResponse.VoidWeek::weekNo, SeasonDetailResponse.VoidWeek::periodWeekNo)
                    .containsExactly(tuple(voided.getId(), 11, 4));
        }

        @Test
        @DisplayName("TC-003 리더 입력 시작: null이면 해제. [예외] 0, ADV 활동 주차 수(21)보다 큼, 기간을 줄여 저장된 번호가 "
                + "넘침 → INVALID_INPUT_VALUE. 같은 요청에 null을 보내면 통과")
        void advLeaderEntry() {
            assertThat(service.update(seasonId, update(body("adv_leader_entry_from_week_no", 21)))
                    .advLeaderEntryFromWeekNo()).isEqualTo(21);
            assertError(() -> service.update(seasonId, update(body("adv_leader_entry_from_week_no", 0))),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.update(seasonId, update(body("adv_leader_entry_from_week_no", 22))),
                    ErrorCode.INVALID_INPUT_VALUE);
            Map<String, Object> shorten = body("periods", List.of(period("SEMESTER", "2026-08-31", "2026-12-06")));
            assertError(() -> service.update(seasonId, update(shorten)), ErrorCode.INVALID_INPUT_VALUE);

            shorten.put("adv_leader_entry_from_week_no", null);
            SeasonDetailResponse result = service.update(seasonId, update(shorten));
            assertThat(result.advLeaderEntryFromWeekNo()).isNull();
            assertThat(result.advLeaderEntryFromWeek()).isNull();
            assertThat(result.totalWeekCount()).isEqualTo(21);
        }

        @Test
        @DisplayName("TC-004 [예외] ACTIVE·ARCHIVED 반기 → SEASON_NOT_DRAFT(예정 상태의 반기만 수정할 수 있습니다.), 없는 반기 → SEASON_NOT_FOUND")
        void notDraft() {
            for (ActivitySeason.Status status : List.of(ActivitySeason.Status.ACTIVE, ActivitySeason.Status.ARCHIVED)) {
                Long id = otherSeason("2" + status.ordinal() + "-1", 2020 + status.ordinal(), ActivitySeason.Half.H1,
                        80 + status.ordinal(), status).getId();
                assertThatThrownBy(() -> service.update(id, update(body("name", "29-1", "half", "H1"))))
                        .isInstanceOfSatisfying(CustomException.class, e -> {
                            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SEASON_NOT_DRAFT);
                            assertThat(e.getMessage()).isEqualTo("예정 상태의 반기만 수정할 수 있습니다.");
                        });
            }
            assertError(() -> service.update(seasonId + 1000, update(body())), ErrorCode.SEASON_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-005 [예외] 필수 항목에 null, 수정 뒤 이름과 반기 불일치, 같은 기간 종류 두 번, 기간을 바꿔 시작일이 "
                + "범위 밖 → INVALID_INPUT_VALUE. 아무것도 바뀌지 않는다")
        void invalidInput() {
            for (String field : List.of("name", "half", "base_start_on", "adv_start_on", "vacation_study_start_on",
                    "semester_study_start_on", "base_weekdays", "score_rule_set_id", "periods")) {
                assertError(() -> service.update(seasonId, update(body(field, null))), ErrorCode.INVALID_INPUT_VALUE);
            }
            assertError(() -> service.update(seasonId, update(body("half", "H1"))), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.update(seasonId, update(body("periods", List.of(
                            period("SEMESTER", "2026-08-31", "2026-12-13"),
                            period("SEMESTER", "2026-08-31", "2026-12-20"))))),
                    ErrorCode.INVALID_INPUT_VALUE);
            // 방학을 07-13부터로 줄이면 BASE 시작일(07-09)이 반기 밖이 된다.
            assertError(() -> service.update(seasonId, update(body("periods", List.of(
                            period("VACATION", "2026-07-13", "2026-08-23"))))),
                    ErrorCode.INVALID_INPUT_VALUE);

            assertThat(reload(seasonId).getName()).isEqualTo("26-2");
            assertThat(weeksOf(seasonId)).hasSize(22);
        }

        @Test
        @DisplayName("TC-006 [예외] 바꾼 연도·반기가 다른 반기와 겹침 → DUPLICATE_ACTIVITY_SEASON. 연도·반기를 그대로 두면 검사하지 않는다")
        void duplicateYearHalf() {
            otherSeason("27-1", 2027, ActivitySeason.Half.H1, 90, ActivitySeason.Status.ARCHIVED);

            assertError(() -> service.update(seasonId, update(body("name", "27-1", "half", "H1"))),
                    ErrorCode.DUPLICATE_ACTIVITY_SEASON);
            assertThat(service.update(seasonId, update(body("name", "26-2"))).name()).isEqualTo("26-2");
        }

        @Test
        @DisplayName("TC-007 [예외] 없어지는 주차를 출석부가 가리킴 → SEASON_WEEK_IN_USE. 기간·주차는 그대로다")
        void weekInUse() {
            SeasonWeek first = weeksOf(seasonId).get(0);
            em.persistAndFlush(AttendanceSession.base(seasonId, first.getId(), Track.ANALYSIS, first.getStartDate()));

            assertError(() -> service.update(seasonId, update(body("periods", List.of(
                            period("VACATION", "2026-07-13", "2026-08-23")),
                            "base_start_on", "2026-07-16", "adv_start_on", "2026-07-16"))),
                    ErrorCode.SEASON_WEEK_IN_USE);
            assertThat(weeksOf(seasonId)).hasSize(22).first().extracting(SeasonWeek::getId).isEqualTo(first.getId());
            assertThat(rowsOf(SeasonPeriod.class, "activitySeasonId", seasonId))
                    .extracting(SeasonPeriod::getStartDate).contains(LocalDate.of(2026, 7, 6));
        }

        @Test
        @DisplayName("TC-008 점수 규칙 버전은 지금 값과 다를 때만 검사한다: 같은 값이면 필수 키가 빠진 버전도 통과, "
                + "[예외] 다른 빠진 버전 → SCORE_RULE_SET_INCOMPLETE, 없는 버전 → SCORE_RULE_SET_NOT_FOUND")
        void scoreRuleSet() {
            // 반기가 이미 필수 키가 빠진 버전을 가리키는 경우(필수 키 상수가 나중에 늘어난 경우 등)
            Long current = fx.scoreRuleSet("지금 버전").getId();
            Long other = fx.scoreRuleSet("다른 빠진 버전").getId();
            em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.scoreRuleSetId = :r WHERE s.id = :id")
                    .setParameter("r", current).setParameter("id", seasonId).executeUpdate();
            em.clear();

            SeasonDetailResponse same = service.update(seasonId, update(body("score_rule_set_id", current)));
            assertThat(same.scoreRuleSet().id()).isEqualTo(current);

            assertError(() -> service.update(seasonId, update(body("score_rule_set_id", other))),
                    ErrorCode.SCORE_RULE_SET_INCOMPLETE);
            assertError(() -> service.update(seasonId, update(body("score_rule_set_id", other + 1000))),
                    ErrorCode.SCORE_RULE_SET_NOT_FOUND);
            assertThat(reload(seasonId).getScoreRuleSetId()).isEqualTo(current);
        }

        @Test
        @DisplayName("TC-015 ADV 방학 의무·병행 키가 없던 때 만든 점수 규칙 버전을 쓰는 반기도 그대로 수정한다: 버전을 생략하거나 같은 값을 "
                + "보내면 검사하지 않는다. 새 버전으로 바꾸는 것도 된다")
        void seasonWithOlderScoreRuleSet() {
            Long older = fx.scoreRuleSet("이전 버전", RequiredScoreRuleKeys.ALL.stream()
                    .filter(key -> !key.ruleKey().startsWith("PARALLEL_") && !key.ruleKey().equals("ADV_DUTY_UNMET"))
                    .toList()).getId();
            em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.scoreRuleSetId = :r WHERE s.id = :id")
                    .setParameter("r", older).setParameter("id", seasonId).executeUpdate();
            em.clear();

            SeasonDetailResponse omitted = service.update(seasonId, update(body("adv_leader_entry_from_week_no", 3)));
            assertThat(omitted.advLeaderEntryFromWeekNo()).isEqualTo(3);
            assertThat(omitted.scoreRuleSet().id()).isEqualTo(older);

            SeasonDetailResponse same = service.update(seasonId,
                    update(body("adv_leader_entry_from_week_no", 5, "score_rule_set_id", older)));
            assertThat(same.advLeaderEntryFromWeekNo()).isEqualTo(5);

            assertThat(service.update(seasonId, update(body("score_rule_set_id", completeRuleSetId)))
                    .scoreRuleSet().id()).isEqualTo(completeRuleSetId);
        }

        @Test
        @DisplayName("TC-012 [예외] 없어지는 주차를 출석부 없이 제출만 가리켜도 SEASON_WEEK_IN_USE. 주차는 그대로다")
        void weekInUseBySubmission() {
            SeasonWeek first = weeksOf(seasonId).get(0);
            ActivityGroup team = fx.advTeam(em.find(ActivitySeason.class, seasonId), "ADV 1팀");
            fx.advSubmission(team, first, AttendanceSubmission.Status.CONFIRMED);

            assertError(() -> service.update(seasonId, update(body("periods", List.of(
                            period("VACATION", "2026-07-13", "2026-08-23")),
                            "base_start_on", "2026-07-16", "adv_start_on", "2026-07-16"))),
                    ErrorCode.SEASON_WEEK_IN_USE);
            assertThat(weeksOf(seasonId)).hasSize(22);
        }

        @Test
        @DisplayName("TC-013 [예외] 승인 대기 제출의 진행일이 새 학기 기간을 벗어나면 SEASON_SCHEDULE_OUT_OF_RANGE. 새 종료일 당일이면 "
                + "된다. 승인한 제출은 이 검사로 막지 않는다")
        void pendingHeldOnOutOfRange() {
            ActivityGroup study = fx.generalStudy(periodOf(SeasonPeriod.Type.SEMESTER), "학기 스터디");
            SeasonWeek week = weeksOf(seasonId).get(7);
            MemberEnrollment member = fx.enroll(fx.member("김민수"), em.find(ActivitySeason.class, seasonId));
            fx.studySubmission(study, week, 1, LocalDate.of(2026, 12, 10), AttendanceSubmission.Status.CONFIRMED,
                    member);
            fx.studySubmission(study, week, 2, LocalDate.of(2026, 12, 6), AttendanceSubmission.Status.PENDING, member);
            Map<String, Object> shorten = body("periods", List.of(period("SEMESTER", "2026-08-31", "2026-12-06")));

            service.update(seasonId, update(shorten));
            em.flush();
            em.clear();
            assertThat(weeksOf(seasonId)).hasSize(21);

            assertError(() -> service.update(seasonId,
                            update(body("periods", List.of(period("SEMESTER", "2026-08-31", "2026-11-29"))))),
                    ErrorCode.SEASON_SCHEDULE_OUT_OF_RANGE);
            assertThat(weeksOf(seasonId)).hasSize(21);
        }

        @Test
        @DisplayName("TC-014 [예외] 방학 스터디 진행일은 학기 스터디 시작 전날까지만 된다. 학기 첫 주는 되고, 진행일이 공통 주차 안이어도 "
                + "학기 스터디 시작일 이후면 SEASON_SCHEDULE_OUT_OF_RANGE")
        void pendingHeldOnOutOfGroupPeriod() {
            ActivityGroup study = fx.generalStudy(periodOf(SeasonPeriod.Type.VACATION), "방학 스터디");
            MemberEnrollment member = fx.enroll(fx.member("김민수"), em.find(ActivitySeason.class, seasonId));
            fx.studySubmission(study, weeksOf(seasonId).get(7), 1, LocalDate.of(2026, 9, 2),
                    AttendanceSubmission.Status.PENDING, member);
            Map<String, Object> shorten = body("periods", List.of(period("SEMESTER", "2026-08-31", "2026-12-06")));
            service.update(seasonId, update(shorten));

            assertError(() -> service.update(seasonId, update(body("semester_study_start_on", "2026-09-02"))),
                    ErrorCode.SEASON_SCHEDULE_OUT_OF_RANGE);
            service.update(seasonId, update(body("semester_study_start_on", "2026-09-03")));
        }

        @Test
        @DisplayName("TC-024 [예외] 스터디 회차의 진행일도 새 기간을 벗어나면 SEASON_SCHEDULE_OUT_OF_RANGE")
        void studyRoundOutOfRange() {
            ActivityGroup study = fx.generalStudy(periodOf(SeasonPeriod.Type.SEMESTER), "학기 스터디");
            fx.studyRound(study, 1, LocalDate.of(2026, 12, 6));

            service.update(seasonId, update(body("periods", List.of(period("SEMESTER", "2026-08-31", "2026-12-06")))));
            assertError(() -> service.update(seasonId,
                            update(body("periods", List.of(period("SEMESTER", "2026-08-31", "2026-11-29"))))),
                    ErrorCode.SEASON_SCHEDULE_OUT_OF_RANGE);
        }

        private SeasonPeriod periodOf(SeasonPeriod.Type type) {
            return rowsOf(SeasonPeriod.class, "activitySeasonId", seasonId).stream()
                    .filter(p -> p.getPeriodType() == type).findFirst().orElseThrow();
        }
    }

    // ── ATT-05 ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("ATT-05 반기 활성화")
    class Activate {

        @Test
        @DisplayName("TC-001 DRAFT 반기를 ACTIVE로 바꾼다. 다른 반기가 DRAFT·ARCHIVED면 막지 않는다")
        void activates() {
            ActivitySeason target = otherSeason("26-2", 2026, ActivitySeason.Half.H2, 80, ActivitySeason.Status.DRAFT);
            otherSeason("27-1", 2027, ActivitySeason.Half.H1, 81, ActivitySeason.Status.DRAFT);
            otherSeason("26-1", 2026, ActivitySeason.Half.H1, 79, ActivitySeason.Status.ARCHIVED);

            SeasonActivateResponse result = service.activate(target.getId());

            assertThat(result).isEqualTo(new SeasonActivateResponse(target.getId(), "26-2", 2026,
                    ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE, false));
            assertThat(reload(target.getId()).getStatus()).isEqualTo(ActivitySeason.Status.ACTIVE);
        }

        @Test
        @DisplayName("TC-002 [예외] 다른 반기가 ACTIVE → ACTIVE_SEASON_EXISTS, data에 활성 반기 id·이름. 대상은 DRAFT 그대로")
        void anotherActive() {
            ActivitySeason active = otherSeason("26-1", 2026, ActivitySeason.Half.H1, 79, ActivitySeason.Status.ACTIVE);
            ActivitySeason target = otherSeason("26-2", 2026, ActivitySeason.Half.H2, 80, ActivitySeason.Status.DRAFT);

            assertThatThrownBy(() -> service.activate(target.getId()))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ACTIVE_SEASON_EXISTS);
                        assertThat(e.getData()).isEqualTo(Map.of("active_season_id", active.getId(),
                                "active_season_name", "26-1"));
                    });
            assertThat(reload(target.getId()).getStatus()).isEqualTo(ActivitySeason.Status.DRAFT);
        }

        @Test
        @DisplayName("TC-003 [예외] 대상이 ACTIVE·ARCHIVED → SEASON_NOT_DRAFT(예정 상태의 반기만 활성화할 수 있습니다.), "
                + "없는 반기 → SEASON_NOT_FOUND")
        void notDraft() {
            // 이미 ACTIVE인 반기를 다시 활성화: 대상이 DRAFT가 아니므로 SEASON_NOT_DRAFT다(대상 상태를 먼저 본다).
            ActivitySeason active = otherSeason("26-1", 2026, ActivitySeason.Half.H1, 79, ActivitySeason.Status.ACTIVE);
            assertThatThrownBy(() -> service.activate(active.getId()))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SEASON_NOT_DRAFT);
                        assertThat(e.getMessage()).isEqualTo("예정 상태의 반기만 활성화할 수 있습니다.");
                    });

            ActivitySeason archived = otherSeason("25-2", 2025, ActivitySeason.Half.H2, 78,
                    ActivitySeason.Status.ARCHIVED);
            em.getEntityManager().createQuery("DELETE FROM ActivitySeason s WHERE s.id = :id")
                    .setParameter("id", active.getId()).executeUpdate();
            em.clear();
            assertError(() -> service.activate(archived.getId()), ErrorCode.SEASON_NOT_DRAFT);
            assertError(() -> service.activate(archived.getId() + 1000), ErrorCode.SEASON_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-008 [예외] 대상이 ARCHIVED이고 다른 반기가 ACTIVE → ACTIVE_SEASON_EXISTS가 아니라 SEASON_NOT_DRAFT. "
                + "다른 반기를 종료해도 대상은 활성화할 수 없으므로 대상 상태를 먼저 본다. 두 반기 상태는 그대로")
        void archivedTargetWhileAnotherActive() {
            ActivitySeason archived = otherSeason("26-1", 2026, ActivitySeason.Half.H1, 79,
                    ActivitySeason.Status.ARCHIVED);
            ActivitySeason active = otherSeason("26-2", 2026, ActivitySeason.Half.H2, 80, ActivitySeason.Status.ACTIVE);

            assertThatThrownBy(() -> service.activate(archived.getId()))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SEASON_NOT_DRAFT);
                        assertThat(e.getMessage()).isEqualTo("예정 상태의 반기만 활성화할 수 있습니다.");
                        assertThat(e.getData()).isNull();
                    });
            em.clear();
            assertThat(reload(archived.getId()).getStatus()).isEqualTo(ActivitySeason.Status.ARCHIVED);
            assertThat(reload(active.getId()).getStatus()).isEqualTo(ActivitySeason.Status.ACTIVE);
        }
    }

    // ── ATT-83 ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("ATT-83 반기 삭제")
    class Delete {

        private static final List<String> CHILD_TABLES = List.of("season_period", "season_week",
                "season_base_weekday", "member_enrollment", "activity_group", "admin_group_leader");

        /** 반기 행과 딸린 표의 행 수. 키는 표 이름. */
        private Map<String, Long> rowCounts(Long seasonId) {
            em.flush();
            Map<String, Long> counts = new LinkedHashMap<>();
            counts.put("activity_season", count("SELECT COUNT(*) FROM activity_season WHERE id = ?1", seasonId));
            for (String table : CHILD_TABLES) {
                counts.put(table, count("SELECT COUNT(*) FROM " + table + " WHERE activity_season_id = ?1", seasonId));
            }
            return counts;
        }

        private long count(String sql, Long seasonId) {
            return ((Number) em.getEntityManager().createNativeQuery(sql).setParameter(1, seasonId)
                    .getSingleResult()).longValue();
        }

        /**
         * 확정(ATT-03)으로 만든 DRAFT 반기(기간·주차·BASE 요일·명단 5명)에 취소 등록, 기간을 가리키는 스터디와 ADV 팀,
         * 해임된 그룹장과 현재 그룹장을 더한다. FK 순서나 삭제 조건이 틀리면 이 행들이 남거나 FK 위반이 난다.
         */
        private Long draftWithChildren() {
            rosterMembers();
            Long seasonId = service.create(create()).id();
            List<MemberEnrollment> enrollments = rowsOf(MemberEnrollment.class, "activitySeasonId", seasonId);
            SeasonPeriod vacation = rowsOf(SeasonPeriod.class, "activitySeasonId", seasonId).stream()
                    .filter(p -> p.getPeriodType() == SeasonPeriod.Type.VACATION).findFirst().orElseThrow();
            ActivitySeason season = em.find(ActivitySeason.class, seasonId);
            ActivityGroup team = fx.advTeam(season, "ADV 1팀");
            ActivityGroup study = fx.generalStudy(vacation, "방학 스터디");
            AdminGroupLeader first = fx.assignLeader(team, enrollments.get(2));
            fx.changeLeader(first, enrollments.get(3));
            fx.assignLeader(study, enrollments.get(0));
            fx.cancel(enrollments.get(4));
            return seasonId;
        }

        /** 다른 연도의 DRAFT 반기와 딸린 표마다 행 하나 이상(기간·주차·BASE 요일·등록·스터디·그룹장). */
        private Long otherDraftWithChildren() {
            ActivitySeason other = otherSeason("30-1", 2030, ActivitySeason.Half.H1, 80,
                    ActivitySeason.Status.DRAFT);
            SeasonPeriod period = fx.period(other, SeasonPeriod.Type.VACATION);
            fx.week(period, 1);
            em.persist(SeasonBaseWeekday.builder().activitySeasonId(other.getId()).track(Track.ANALYSIS)
                    .dayOfWeek(DayOfWeek.MONDAY).build());
            MemberEnrollment enrollment = fx.enroll(fx.member("다른 반기"), other);
            fx.assignLeader(fx.generalStudy(period, "다른 반기 스터디"), enrollment);
            return other.getId();
        }

        @Test
        @DisplayName("TC-001 DRAFT 반기를 지우면 반기·기간·주차·BASE 요일·명단(취소 포함)·그룹·그룹장 이력(해임 포함) "
                + "행이 0개다. 다른 반기 행은 그대로다")
        void deletesDraftAndChildren() {
            Long seasonId = draftWithChildren();
            Long otherId = otherDraftWithChildren();
            Map<String, Long> before = rowCounts(seasonId);
            Map<String, Long> otherBefore = rowCounts(otherId);
            assertThat(otherBefore).allSatisfy((table, rows) -> assertThat(rows).as(table).isPositive());
            assertThat(before).allSatisfy((table, rows) -> assertThat(rows).as(table).isPositive());
            assertThat(before).containsEntry("member_enrollment", 5L).containsEntry("activity_group", 2L)
                    .containsEntry("admin_group_leader", 3L);

            service.delete(seasonId);

            assertThat(rowCounts(seasonId)).allSatisfy((table, rows) -> assertThat(rows).as(table).isZero());
            assertThat(rowCounts(otherId)).isEqualTo(otherBefore);
        }

        @Test
        @DisplayName("TC-002 [예외] ACTIVE·ARCHIVED 반기 → 409 SEASON_NOT_DELETABLE(예정 상태의 반기만 삭제할 수 "
                + "있습니다.), 행 그대로")
        void notDraft() {
            for (ActivitySeason.Status status : List.of(ActivitySeason.Status.ACTIVE, ActivitySeason.Status.ARCHIVED)) {
                ActivitySeason season = fx.season(status == ActivitySeason.Status.ACTIVE ? 2030 : 2031,
                        ActivitySeason.Half.H1, status);
                fx.week(fx.period(season, SeasonPeriod.Type.VACATION), 1);
                fx.enroll(fx.member("등록" + status), season);
                Map<String, Long> before = rowCounts(season.getId());

                assertThatThrownBy(() -> service.delete(season.getId()))
                        .as(status.name())
                        .isInstanceOfSatisfying(CustomException.class, e -> {
                            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SEASON_NOT_DELETABLE);
                            assertThat(e.getMessage()).isEqualTo("예정 상태의 반기만 삭제할 수 있습니다.");
                        });
                assertThat(rowCounts(season.getId())).as(status.name()).isEqualTo(before);
            }
        }

        @Test
        @DisplayName("TC-003 [예외] 없는 반기, 이미 지운 반기 → 404 SEASON_NOT_FOUND")
        void notFound() {
            Long seasonId = otherDraftWithChildren();
            assertError(() -> service.delete(seasonId + 1000), ErrorCode.SEASON_NOT_FOUND);

            service.delete(seasonId);
            assertError(() -> service.delete(seasonId), ErrorCode.SEASON_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-004 [예외] DRAFT라도 출석부만 있거나 출결 기록이 있으면 409 SEASON_NOT_DELETABLE, 행 그대로")
        void inUse() {
            ActivitySeason withSession = fx.season(2030, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            SeasonWeek week = fx.week(fx.period(withSession, SeasonPeriod.Type.VACATION), 1);
            em.persistFlushFind(AttendanceSession.base(withSession.getId(), week.getId(), Track.ANALYSIS,
                    week.getStartDate()));
            ActivitySeason withRecord = fx.season(2031, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            fx.record(withRecord, fx.enroll(fx.member("기록"), withRecord));

            for (ActivitySeason season : List.of(withSession, withRecord)) {
                // 그룹은 출석부·기록이 막는 표보다 먼저 지우므로, 검사 없이 지우기 시작하면 이 행이 먼저 사라진다.
                fx.advTeam(season, "ADV 1팀");
                Map<String, Long> before = rowCounts(season.getId());
                assertError(() -> service.delete(season.getId()), ErrorCode.SEASON_NOT_DELETABLE);
                assertThat(rowCounts(season.getId())).as(season.getName()).isEqualTo(before);
            }
        }

        @Test
        @DisplayName("TC-005 지운 뒤 같은 연도·반기·BASE 기수·ADV 기수로 다시 확정(ATT-03)할 수 있다")
        void recreateAfterDelete() {
            rosterMembers();
            SeasonCreateResponse first = service.create(create());
            service.delete(first.id());

            SeasonCreateResponse second = service.create(create());

            assertThat(second.id()).isNotEqualTo(first.id());
            assertThat(second.status()).isEqualTo(ActivitySeason.Status.DRAFT);
            ActivitySeason season = reload(second.id());
            assertThat(season.getYear()).isEqualTo(2026);
            assertThat(season.getHalf()).isEqualTo(ActivitySeason.Half.H2);
            assertThat(season.getBaseTerm()).isEqualTo(28);
            assertThat(season.getAdvTerm()).isEqualTo(27);
            assertThat(rowsOf(MemberEnrollment.class, "activitySeasonId", second.id())).hasSize(5);
        }

        @Test
        @DisplayName("TC-011 그룹 구성원이 있는 DRAFT 반기를 지우면 구성원(삭제 표시한 그룹 것 포함)·그룹·그룹장까지 모두 지운다. "
                + "다른 반기 구성원은 그대로다")
        void deletesMemberships() {
            Long seasonId = draftWithChildren();
            ActivitySeason season = em.find(ActivitySeason.class, seasonId);
            List<MemberEnrollment> enrollments = rowsOf(MemberEnrollment.class, "activitySeasonId", seasonId);
            for (ActivityGroup group : rowsOf(ActivityGroup.class, "activitySeasonId", seasonId)) {
                fx.addMember(group, enrollments.get(1));
            }
            ActivityGroup deleted = fx.advTeam(season, "ADV 2팀");
            fx.addMember(deleted, enrollments.get(0));
            em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = NOW() WHERE id = ?1")
                    .setParameter(1, deleted.getId()).executeUpdate();
            Long otherId = otherDraftWithChildren();
            ActivitySeason other = em.find(ActivitySeason.class, otherId);
            fx.addMember(fx.advTeam(other, "다른 반기 ADV"), rowsOf(MemberEnrollment.class, "activitySeasonId", otherId)
                    .get(0));
            String memberships = "SELECT COUNT(*) FROM group_membership WHERE activity_season_id = ?1";
            assertThat(count(memberships, seasonId)).isEqualTo(3L);

            service.delete(seasonId);

            assertThat(count(memberships, seasonId)).isZero();
            assertThat(rowCounts(seasonId)).allSatisfy((table, rows) -> assertThat(rows).as(table).isZero());
            assertThat(count(memberships, otherId)).isEqualTo(1L);
        }

        @Test
        @DisplayName("TC-015 [예외] 출석부 없이 리더 제출만 있는 DRAFT 반기 → SEASON_NOT_DELETABLE. 반기와 딸린 행은 그대로다")
        void submissionExists() {
            Long seasonId = draftWithChildren();
            ActivityGroup team = rowsOf(ActivityGroup.class, "activitySeasonId", seasonId).stream()
                    .filter(g -> g.getGroupType() == ActivityGroup.GroupType.ADV_TEAM).findFirst().orElseThrow();
            fx.advSubmission(team, weeksOf(seasonId).get(0), AttendanceSubmission.Status.PENDING);
            Map<String, Long> before = rowCounts(seasonId);

            assertError(() -> service.delete(seasonId), ErrorCode.SEASON_NOT_DELETABLE);

            assertThat(rowCounts(seasonId)).isEqualTo(before);
        }
    }
}
