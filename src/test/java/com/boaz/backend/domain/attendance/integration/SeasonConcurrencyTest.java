package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.SeasonRequests;
import com.boaz.backend.domain.attendance.dto.request.SeasonCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonUpdateRequest;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.service.RequiredScoreRuleKeys;
import com.boaz.backend.domain.attendance.service.SeasonCommandService;
import com.boaz.backend.domain.attendance.service.SeasonWeekCommandService;
import com.boaz.backend.domain.attendance.service.SeasonWriteGuard;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.CommittedRuleSet;
import com.boaz.backend.support.ConcurrentTestThreads;
import com.boaz.backend.support.TestcontainersBase;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 반기 설정 동시 쓰기(ATT-03·04·05·09·83). 실제로 커밋하는 두 요청을 {@link CyclicBarrier}로 같은 지점에서 만나게 한 뒤
 * 결과와 DB 행을 본다. 이 테스트의 반기는 2033년 이후 연도와 92기 이후 기수만 써서 다른 테스트 데이터와 겹치지 않는다
 * (BASE·ADV 기수는 모두 UNIQUE라, 다른 통합 테스트가 쓰는 91기 이하와 겹치면 안 된다).
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("반기 설정 동시 쓰기")
class SeasonConcurrencyTest extends TestcontainersBase {

    private static final int FIRST_YEAR = 2033;

    @Autowired SeasonCommandService seasonService;
    @Autowired SeasonWeekCommandService weekService;
    @Autowired SeasonWriteGuard seasonWriteGuard;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean ActivitySeasonRepository seasonRepository;
    @MockitoSpyBean SeasonWeekRepository weekRepository;

    private final ConcurrentTestThreads threads = new ConcurrentTestThreads();
    private CommittedRuleSet ruleSet;
    private final List<Long> memberIds = new ArrayList<>();
    private CyclicBarrier barrier;

    @BeforeEach
    void setUp() {
        barrier = new CyclicBarrier(2);
        threads.onClose(barrier::reset);
        tx.executeWithoutResult(status -> {
            ruleSet = CommittedRuleSet.create(em, RequiredScoreRuleKeys.ALL);
            for (int term : List.of(93, 93, 95, 95)) {
                Member member = Member.builder().term(term).track(Track.ENGINEERING).name("동시" + term)
                        .status(Member.Status.ACTIVE).build();
                em.persist(member);
                memberIds.add(member.getId());
            }
        });
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        // 실패한 테스트가 멈춰 둔 요청이 잠금을 쥔 채 남지 않게, 행을 지우기 전에 스레드를 모두 끝낸다.
        threads.close();
        // 이 테스트는 커밋을 실제로 내므로 만든 행을 직접 지운다(FK 역순).
        String seasons = "SELECT id FROM activity_season WHERE year >= " + FIRST_YEAR;
        for (String table : List.of("admin_group_leader", "activity_group", "member_enrollment", "season_week",
                "season_base_weekday", "season_period")) {
            jdbc.update("DELETE FROM " + table + " WHERE activity_season_id IN (SELECT id FROM (" + seasons + ") s)");
        }
        jdbc.update("DELETE FROM activity_season WHERE year >= ?", FIRST_YEAR);
        for (Long memberId : memberIds) {
            jdbc.update("DELETE FROM member WHERE id = ?", memberId);
        }
        ruleSet.delete(jdbc);
        memberIds.clear();
    }

    // ── 도우미 ──────────────────────────────────────────────────────

    /** 결과: 성공이면 null, 업무 오류면 그 예외. 그 밖의 예외(교착 등)는 테스트를 실패시킨다. */
    private record Outcome(Object value, CustomException error) {

        ErrorCode code() {
            return error == null ? null : error.getErrorCode();
        }
    }

    private List<Outcome> runConcurrently(Callable<?> first, Callable<?> second) throws Exception {
        ExecutorService pool = threads.pool(2);
        try {
            Future<Outcome> a = pool.submit(outcomeOf(first));
            Future<Outcome> b = pool.submit(outcomeOf(second));
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private static Callable<Outcome> outcomeOf(Callable<?> action) {
        return () -> {
            try {
                return new Outcome(action.call(), null);
            } catch (CustomException e) {
                return new Outcome(null, e);
            }
        };
    }

    /** 리포지토리는 JDK 프록시라 callRealMethod를 쓸 수 없다. 스파이의 기본 응답(원래 리포지토리에 위임)을 부른다. */
    private Answer<?> meetAfter(Object spy) {
        Answer<?> real = mockingDetails(spy).getMockCreationSettings().getDefaultAnswer();
        return inv -> {
            Object result = real.answer(inv);
            barrier.await(10, TimeUnit.SECONDS);
            return result;
        };
    }

    private Answer<?> meetBefore(Object spy) {
        Answer<?> real = mockingDetails(spy).getMockCreationSettings().getDefaultAnswer();
        return inv -> {
            barrier.await(10, TimeUnit.SECONDS);
            return real.answer(inv);
        };
    }

    /** 명세 예시 일정(22주, 12주차 휴강)에 이름·반기·기수만 바꾼 확정 요청. 연도는 이름에서 파싱한다. */
    private SeasonCreateRequest createRequest(String name, int baseTerm, int advTerm) {
        Map<String, Object> body = SeasonRequests.createBody(ruleSet.ruleSetId());
        body.put("name", name);
        body.put("half", name.endsWith("1") ? "H1" : "H2");
        body.put("base_term", baseTerm);
        body.put("adv_term", advTerm);
        return SeasonRequests.read(body, SeasonCreateRequest.class);
    }

    /** 스파이를 걸기 전에 커밋해 둔 DRAFT 반기. */
    private Long draftSeason(String name, int baseTerm) {
        return seasonService.create(createRequest(name, baseTerm, baseTerm + 20)).id();
    }

    /**
     * 다른 트랜잭션의 행 잠금을 기다리는 트랜잭션이 생길 때까지 기다린다. 잠금 대기는 다른 사용자의 것이라 테스트 계정으로는
     * 보이지 않아, 컨테이너의 root 계정(비밀번호는 테스트 계정과 같다)으로 따로 연결해 본다. {@code INNODB_TRX}는 캐시라
     * 쓰지 않고, 읽을 때마다 지금의 대기를 보여 주는 {@code performance_schema.data_lock_waits}를 본다.
     */
    private static void awaitLockWait() throws SQLException, InterruptedException {
        try (Connection root = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
             Statement statement = root.createStatement()) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < deadline) {
                try (ResultSet rs = statement.executeQuery(
                        "SELECT COUNT(*) FROM performance_schema.data_lock_waits")) {
                    rs.next();
                    if (rs.getInt(1) > 0) {
                        return;
                    }
                }
                Thread.sleep(20);
            }
        }
        throw new AssertionError("나중 요청이 잠금을 기다리지 않았다");
    }

    private Callable<Object> deleteSeason(Long seasonId) {
        return () -> {
            seasonService.delete(seasonId);
            return null;
        };
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    // ── ATT-03 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-03 TC-027 같은 연도·반기를 동시에 확정하면 하나만 성공하고 다른 쪽은 DUPLICATE_ACTIVITY_SEASON. "
            + "진 쪽의 기간·주차·요일·명단은 남지 않는다")
    void sameYearHalf() throws Exception {
        doAnswer(meetAfter(seasonRepository)).when(seasonRepository).existsByBaseTerm(any());

        List<Outcome> outcomes = runConcurrently(
                () -> seasonService.create(createRequest("33-1", 93, 92)),
                () -> seasonService.create(createRequest("33-1", 95, 94)));

        assertThat(outcomes).extracting(Outcome::code)
                .containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_ACTIVITY_SEASON);
        assertThat(count("SELECT COUNT(*) FROM activity_season WHERE year = 2033 AND half = 'H1'")).isEqualTo(1);
        String ofSeasons = " WHERE activity_season_id IN (SELECT id FROM activity_season WHERE year = 2033)";
        assertThat(count("SELECT COUNT(*) FROM season_period" + ofSeasons)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM season_week" + ofSeasons)).isEqualTo(22);
        assertThat(count("SELECT COUNT(*) FROM season_base_weekday" + ofSeasons)).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM member_enrollment" + ofSeasons)).isEqualTo(2);
    }

    @Test
    @DisplayName("ATT-03 TC-028 같은 BASE 기수를 동시에 확정하면 하나만 성공하고 다른 쪽은 DUPLICATE_BASE_TERM")
    void sameBaseTerm() throws Exception {
        doAnswer(meetAfter(seasonRepository)).when(seasonRepository).existsByBaseTerm(any());

        List<Outcome> outcomes = runConcurrently(
                () -> seasonService.create(createRequest("34-1", 93, 92)),
                () -> seasonService.create(createRequest("34-2", 93, 94)));

        assertThat(outcomes).extracting(Outcome::code).containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_BASE_TERM);
        assertThat(count("SELECT COUNT(*) FROM activity_season WHERE base_term = 93")).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-03 TC-030 같은 ADV 기수를 동시에 확정하면 하나만 성공하고 다른 쪽은 DUPLICATE_ADV_TERM"
            + "(중복 검사를 둘 다 통과한 뒤 uk_activity_season_adv_term 위반을 409로 바꾼다)")
    void sameAdvTerm() throws Exception {
        doAnswer(meetAfter(seasonRepository)).when(seasonRepository).existsByAdvTerm(any());

        List<Outcome> outcomes = runConcurrently(
                () -> seasonService.create(createRequest("36-1", 93, 96)),
                () -> seasonService.create(createRequest("36-2", 95, 96)));

        assertThat(outcomes).extracting(Outcome::code).containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_ADV_TERM);
        assertThat(count("SELECT COUNT(*) FROM activity_season WHERE adv_term = 96")).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-03 TC-031 같은 ADV 기수의 반기가 이미 커밋돼 있으면 중복 검사에서 DUPLICATE_ADV_TERM이고 반기 행을 넣지 않는다")
    void advTermCheckedBeforeInsert() {
        seasonService.create(createRequest("37-1", 93, 97));
        clearInvocations(seasonRepository);

        CustomException error = catchThrowableOfType(CustomException.class,
                () -> seasonService.create(createRequest("37-2", 95, 97)));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_ADV_TERM);
        verify(seasonRepository, never()).saveAndFlush(any());
        assertThat(count("SELECT COUNT(*) FROM activity_season WHERE adv_term = 97")).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-03 TC-034 같은 BASE 기수의 반기가 이미 커밋돼 있으면 중복 검사에서 DUPLICATE_BASE_TERM이고 반기 행을 넣지 않는다")
    void baseTermCheckedBeforeInsert() {
        seasonService.create(createRequest("37-1", 93, 97));
        clearInvocations(seasonRepository);

        CustomException error = catchThrowableOfType(CustomException.class,
                () -> seasonService.create(createRequest("37-2", 93, 98)));

        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_BASE_TERM);
        verify(seasonRepository, never()).saveAndFlush(any());
        assertThat(count("SELECT COUNT(*) FROM activity_season WHERE base_term = 93")).isEqualTo(1);
    }

    // ── ATT-05 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-05 TC-006 서로 다른 반기를 동시에 활성화하면 ACTIVE는 하나이고, 다른 쪽은 ACTIVE_SEASON_EXISTS(먼저 활성화한 반기)")
    void twoSeasons() throws Exception {
        Long first = draftSeason("35-1", 93);
        Long second = draftSeason("35-2", 95);
        doAnswer(meetBefore(seasonRepository)).when(seasonRepository).findAllForUpdate();

        List<Outcome> outcomes = runConcurrently(() -> seasonService.activate(first),
                () -> seasonService.activate(second));

        assertThat(outcomes).extracting(Outcome::code)
                .containsExactlyInAnyOrder(null, ErrorCode.ACTIVE_SEASON_EXISTS);
        Long winner = outcomes.get(0).error() == null ? first : second;
        Outcome loser = outcomes.get(0).error() == null ? outcomes.get(1) : outcomes.get(0);
        assertThat(loser.error().getData()).isEqualTo(Map.of("active_season_id", winner,
                "active_season_name", winner.equals(first) ? "35-1" : "35-2"));
        assertThat(jdbc.queryForList("SELECT id FROM activity_season WHERE status = 'ACTIVE'", Long.class))
                .containsExactly(winner);
    }

    @Test
    @DisplayName("ATT-05 TC-007 같은 반기를 동시에 두 번 활성화하면 하나만 성공하고 다른 쪽은 SEASON_NOT_DRAFT")
    void sameSeasonTwice() throws Exception {
        Long seasonId = draftSeason("35-1", 93);
        doAnswer(meetBefore(seasonRepository)).when(seasonRepository).findAllForUpdate();

        List<Outcome> outcomes = runConcurrently(() -> seasonService.activate(seasonId),
                () -> seasonService.activate(seasonId));

        assertThat(outcomes).extracting(Outcome::code).containsExactlyInAnyOrder(null, ErrorCode.SEASON_NOT_DRAFT);
        assertThat(count("SELECT COUNT(*) FROM activity_season WHERE status = 'ACTIVE'")).isEqualTo(1);
    }

    // ── ATT-04 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-04 TC-011 수정과 활성화가 동시에 오면 교착 없이 순서대로 처리한다. 활성화는 성공하고, 수정은 먼저 잠갔으면 "
            + "성공, 늦었으면 SEASON_NOT_DRAFT")
    void updateWhileActivating() throws Exception {
        Long seasonId = draftSeason("36-1", 93);
        doAnswer(meetBefore(seasonRepository)).when(seasonRepository).findByIdForUpdate(anyLong());
        doAnswer(meetBefore(seasonRepository)).when(seasonRepository).findAllForUpdate();
        SeasonUpdateRequest update = SeasonRequests.read(Map.of("adv_leader_entry_from_week_no", 3),
                SeasonUpdateRequest.class);

        List<Outcome> outcomes = runConcurrently(() -> seasonService.update(seasonId, update),
                () -> seasonService.activate(seasonId));

        assertThat(outcomes.get(1).error()).isNull();
        assertThat(outcomes.get(0).code()).isIn(null, ErrorCode.SEASON_NOT_DRAFT);
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, adv_leader_entry_from_week_no FROM activity_season WHERE id = ?", seasonId);
        assertThat(row.get("status")).isEqualTo("ACTIVE");
        assertThat(((Number) row.get("adv_leader_entry_from_week_no")).intValue())
                .isEqualTo(outcomes.get(0).error() == null ? 3 : 4);
    }

    // ── ATT-09 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-09 TC-010 휴강이 1개인 반기에서 서로 다른 주차를 동시에 휴강으로 바꾸면 하나만 성공하고 다른 쪽은 "
            + "SEASON_VOID_WEEK_LIMIT_EXCEEDED. 휴강은 2개를 넘지 않는다")
    void voidLimit() throws Exception {
        Long seasonId = draftSeason("37-1", 93);
        List<Long> weekIds = jdbc.queryForList("SELECT id FROM season_week WHERE activity_season_id = ?"
                + " AND week_no IN (3, 4) ORDER BY week_no", Long.class, seasonId);
        doAnswer(meetAfter(weekRepository)).when(weekRepository).findSeasonIdById(anyLong());

        List<Outcome> outcomes = runConcurrently(() -> weekService.changeVoid(weekIds.get(0), true, false),
                () -> weekService.changeVoid(weekIds.get(1), true, false));

        assertThat(outcomes).extracting(Outcome::code)
                .containsExactlyInAnyOrder(null, ErrorCode.SEASON_VOID_WEEK_LIMIT_EXCEEDED);
        assertThat(count("SELECT COUNT(*) FROM season_week WHERE activity_season_id = ? AND is_void", seasonId))
                .isEqualTo(2);
    }

    // ── ATT-83 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-83 TC-007 [예외] 활성화가 반기를 ACTIVE로 바꾸고 커밋하기 전에 삭제가 오면, 삭제는 잠금을 기다렸다가 "
            + "SEASON_NOT_DELETABLE이다. 반기는 ACTIVE로 남고 명단도 그대로다")
    void deleteWaitsForActivation() throws Exception {
        Long seasonId = draftSeason("38-1", 93);
        int enrollments = count("SELECT COUNT(*) FROM member_enrollment WHERE activity_season_id = ?", seasonId);
        CountDownLatch activated = new CountDownLatch(1);
        CountDownLatch release = threads.gate();
        Answer<?> real = mockingDetails(seasonRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            Object result = real.answer(inv);
            activated.countDown();
            release.await(10, TimeUnit.SECONDS);
            return result;
        }).when(seasonRepository).flush();

        ExecutorService pool = threads.pool(2);
        Future<Outcome> activation = pool.submit(outcomeOf(() -> seasonService.activate(seasonId)));
        assertThat(activated.await(10, TimeUnit.SECONDS)).isTrue();
        Future<Outcome> deletion = pool.submit(outcomeOf(deleteSeason(seasonId)));
        awaitLockWait();
        release.countDown();

        assertThat(activation.get(30, TimeUnit.SECONDS).code()).isNull();
        assertThat(deletion.get(30, TimeUnit.SECONDS).code()).isEqualTo(ErrorCode.SEASON_NOT_DELETABLE);
        assertThat(jdbc.queryForObject("SELECT status FROM activity_season WHERE id = ?", String.class, seasonId))
                .isEqualTo("ACTIVE");
        assertThat(count("SELECT COUNT(*) FROM member_enrollment WHERE activity_season_id = ?", seasonId))
                .isEqualTo(enrollments);
    }

    @Test
    @DisplayName("ATT-83 TC-008 그룹·그룹장을 쓰는 요청이 반기를 공유 잠금하고 행을 넣은 채 커밋하기 전에 삭제가 오면, 삭제는 "
            + "기다렸다가 그 커밋 뒤의 행까지 모두 지운다(잠근 뒤의 읽기가 최신 커밋을 본다)")
    void deleteSeesRowsCommittedWhileWaiting() throws Exception {
        Long seasonId = draftSeason("38-1", 93);
        CountDownLatch written = new CountDownLatch(1);
        CountDownLatch release = threads.gate();

        ExecutorService pool = threads.pool(2);
        Future<Outcome> writer = pool.submit(outcomeOf(() -> tx.execute(status -> {
            seasonWriteGuard.lockForWrite(seasonId);
            MemberEnrollment enrollment = MemberEnrollment.builder().memberId(memberIds.get(2))
                    .activitySeasonId(seasonId).seasonRole(MemberEnrollment.SeasonRole.ADV).menmenJoined(true)
                    .build();
            em.persist(enrollment);
            ActivityGroup team = ActivityGroup.builder().activitySeasonId(seasonId)
                    .groupType(ActivityGroup.GroupType.ADV_TEAM).name("ADV 1팀").track(Track.ENGINEERING).build();
            em.persist(team);
            em.flush();
            em.persist(AdminGroupLeader.builder().groupId(team.getId()).enrollmentId(enrollment.getId())
                    .activitySeasonId(seasonId).assignedAt(LocalDateTime.now()).build());
            em.flush();
            written.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        })));
        assertThat(written.await(10, TimeUnit.SECONDS)).isTrue();
        Future<Outcome> deletion = pool.submit(outcomeOf(deleteSeason(seasonId)));
        awaitLockWait();
        release.countDown();

        assertThat(writer.get(30, TimeUnit.SECONDS).code()).isNull();
        assertThat(deletion.get(30, TimeUnit.SECONDS).code()).isNull();
        assertThat(count("SELECT COUNT(*) FROM activity_season WHERE id = ?", seasonId)).isZero();
        for (String table : List.of("admin_group_leader", "activity_group", "member_enrollment", "season_week",
                "season_base_weekday", "season_period")) {
            assertThat(count("SELECT COUNT(*) FROM " + table + " WHERE activity_season_id = ?", seasonId))
                    .as(table).isZero();
        }
    }

    @Test
    @DisplayName("ATT-83 TC-009 같은 반기를 동시에 두 번 지우면 하나는 성공하고, 다른 쪽은 존재 확인을 통과했어도 잠금 뒤 "
            + "SEASON_NOT_FOUND다")
    void sameSeasonDeletedTwice() throws Exception {
        Long seasonId = draftSeason("38-1", 93);
        doAnswer(meetAfter(seasonRepository)).when(seasonRepository).existsById(anyLong());

        List<Outcome> outcomes = runConcurrently(deleteSeason(seasonId), deleteSeason(seasonId));

        assertThat(outcomes).extracting(Outcome::code).containsExactlyInAnyOrder(null, ErrorCode.SEASON_NOT_FOUND);
        assertThat(count("SELECT COUNT(*) FROM activity_season WHERE id = ?", seasonId)).isZero();
    }
}
