package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentCreateRequest;
import com.boaz.backend.domain.attendance.dto.response.EnrollmentCreateResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Cell;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.CellResult;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.WriteContext;
import com.boaz.backend.domain.attendance.service.AttendanceSessionService;
import com.boaz.backend.domain.attendance.service.RosterCommandService;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * 출결-02(#280) 같은 칸·같은 출석부를 동시에 쓰는 경우. 실제로 커밋하는 두 트랜잭션으로 본다.
 *
 * <p><b>타이밍에 기대지 않는다.</b> 먼저 시작한 요청을 칸을 잠근 직후 멈춰 두고, 나중 요청이 그 잠금을 기다리는 것을
 * 확인한 뒤 이어 간다. TC 번호는 {@code AttendanceRecordSchemaTest}에 이어 매긴다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("출결 기록·출석부 동시 쓰기")
class AttendanceRecordConcurrencyTest extends TestcontainersBase {

    @Autowired AttendanceRecordService recordService;
    @Autowired AttendanceSessionService sessionService;
    @Autowired RosterCommandService rosterService;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean AttendanceRecordRepository recordRepository;
    @MockitoSpyBean AttendanceSessionRepository sessionRepository;
    @MockitoSpyBean MemberEnrollmentRepository enrollmentRepository;

    private final ConcurrentTestThreads threads = new ConcurrentTestThreads();
    private Long seasonId;
    private CommittedRuleSet ruleSet;
    private Long memberId;
    private Long enrollmentId;
    private Long otherMemberId;
    private Long otherEnrollmentId;
    private Long thirdMemberId;
    private Long thirdEnrollmentId;
    private Long adminId;
    /** {@code baseSession(n)}의 n번째 주차 id. 출석부 {@code week_id}는 FK라 실제 주차를 만든다. */
    private final List<Long> weekIds = new java.util.ArrayList<>();

    @BeforeEach
    void setUp() {
        tx.executeWithoutResult(status -> {
            ruleSet = CommittedRuleSet.create(em);
            LocalDate start = LocalDate.of(2031, 7, 7);
            ActivitySeason season = ActivitySeason.builder()
                    .name("31-2").baseTerm(90).advTerm(89).baseStartOn(start).advStartOn(start)
                    .vacationStudyStartOn(start).semesterStudyStartOn(start.plusMonths(2))
                    .year(2031).half(ActivitySeason.Half.H2).status(ActivitySeason.Status.ACTIVE)
                    .scoreRuleSetId(ruleSet.ruleSetId())
                    .build();
            em.persist(season);
            SeasonPeriod period = SeasonPeriod.builder()
                    .activitySeasonId(season.getId()).periodType(SeasonPeriod.Type.VACATION)
                    .startDate(start).endDate(start.plusWeeks(2).minusDays(1)).build();
            em.persist(period);
            for (int weekNo = 1; weekNo <= 2; weekNo++) {
                SeasonWeek week = SeasonWeek.builder().activitySeasonId(season.getId()).periodId(period.getId())
                        .weekNo(weekNo).startDate(start.plusWeeks(weekNo - 1L)).build();
                em.persist(week);
                weekIds.add(week.getId());
            }
            Member member = Member.builder()
                    .term(90).track(Track.ENGINEERING).name("동시성").status(Member.Status.ACTIVE).build();
            em.persist(member);
            MemberEnrollment enrollment = MemberEnrollment.builder()
                    .memberId(member.getId()).activitySeasonId(season.getId())
                    .seasonRole(MemberEnrollment.SeasonRole.BASE).menmenJoined(true).build();
            em.persist(enrollment);
            Member otherMember = Member.builder()
                    .term(90).track(Track.ENGINEERING).name("다른칸").status(Member.Status.ACTIVE).build();
            em.persist(otherMember);
            MemberEnrollment otherEnrollment = MemberEnrollment.builder()
                    .memberId(otherMember.getId()).activitySeasonId(season.getId())
                    .seasonRole(MemberEnrollment.SeasonRole.BASE).menmenJoined(true).build();
            em.persist(otherEnrollment);
            Member thirdMember = Member.builder()
                    .term(90).track(Track.ENGINEERING).name("세번째칸").status(Member.Status.ACTIVE).build();
            em.persist(thirdMember);
            MemberEnrollment thirdEnrollment = MemberEnrollment.builder()
                    .memberId(thirdMember.getId()).activitySeasonId(season.getId())
                    .seasonRole(MemberEnrollment.SeasonRole.BASE).menmenJoined(true).build();
            em.persist(thirdEnrollment);
            Admin admin = Admin.builder()
                    .username("att_conc_" + member.getId()).password("{noop}pw").role(Admin.Role.TEAM)
                    .name("운영").track(Track.ENGINEERING).term(90).teamName(Admin.TeamName.운영지원팀)
                    .memberId(member.getId()).build();
            em.persist(admin);
            seasonId = season.getId();
            memberId = member.getId();
            enrollmentId = enrollment.getId();
            otherMemberId = otherMember.getId();
            otherEnrollmentId = otherEnrollment.getId();
            thirdMemberId = thirdMember.getId();
            thirdEnrollmentId = thirdEnrollment.getId();
            adminId = admin.getId();
        });
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        // 실패한 테스트가 멈춰 둔 요청이 잠금을 쥔 채 남지 않게, 행을 지우기 전에 스레드를 모두 끝낸다.
        threads.close();
        // 이 테스트는 커밋을 실제로 내므로 만든 행을 직접 지운다(FK 역순).
        jdbc.update("DELETE h FROM attendance_record_history h JOIN attendance_session s ON s.id = h.session_id"
                + " WHERE s.activity_season_id = ?", seasonId);
        jdbc.update("DELETE r FROM attendance_record r JOIN attendance_session s ON s.id = r.session_id"
                + " WHERE s.activity_season_id = ?", seasonId);
        jdbc.update("DELETE FROM attendance_session WHERE activity_season_id = ?", seasonId);
        jdbc.update("DELETE FROM admin WHERE id = ?", adminId);
        jdbc.update("DELETE FROM member_enrollment WHERE id IN (?, ?, ?)",
                enrollmentId, otherEnrollmentId, thirdEnrollmentId);
        jdbc.update("DELETE FROM member WHERE id IN (?, ?, ?)", memberId, otherMemberId, thirdMemberId);
        jdbc.update("DELETE FROM season_week WHERE activity_season_id = ?", seasonId);
        jdbc.update("DELETE FROM season_period WHERE activity_season_id = ?", seasonId);
        jdbc.update("DELETE FROM activity_season WHERE id = ?", seasonId);
        ruleSet.delete(jdbc);
    }

    private AttendanceSession baseSession(int weekNo) {
        return sessionService.getOrCreate(
                AttendanceSession.base(seasonId, weekIds.get(weekNo - 1), Track.ENGINEERING, LocalDate.of(2031, 7, 12)));
    }

    private CellResult writeOne(AttendanceSession session, Status status, Long version, String reason) {
        return recordService.write(session, WriteContext.direct(adminId),
                List.of(Cell.ofEnrollment(enrollmentId, status, recordIdOf(session, enrollmentId, version), version,
                        reason))).get(0);
    }

    /** 조회 때 받은 {@code record_id}. 화면이 version을 보낼 때는 그 칸에 지금 저장된 기록의 id를 같이 보낸다. */
    private Long recordIdOf(AttendanceSession session, Long enrollment, Long version) {
        if (version == null) {
            return null;
        }
        return jdbc.queryForObject("SELECT id FROM attendance_record WHERE session_id = ? AND enrollment_id = ?",
                Long.class, session.getId(), enrollment);
    }

    private Result writeCell(AttendanceSession session, Status status, Long version, String reason) {
        return writeOne(session, status, version, reason).result();
    }

    private String storedStatus(AttendanceSession session, Long enrollment) {
        return jdbc.queryForObject("SELECT status FROM attendance_record WHERE session_id = ? AND enrollment_id = ?",
                String.class, session.getId(), enrollment);
    }

    /** 첫 호출만 실제 메서드를 부른 뒤 {@code reached}를 알리고 {@code proceed}까지 멈춘다. 잠금은 쥔 채로 멈춘다. */
    private static Answer<?> pauseFirstCall(Object spy, CountDownLatch reached, CountDownLatch proceed) {
        Answer<?> real = mockingDetails(spy).getMockCreationSettings().getDefaultAnswer();
        AtomicBoolean first = new AtomicBoolean(true);
        return inv -> {
            Object value = real.answer(inv);
            if (first.compareAndSet(true, false)) {
                reached.countDown();
                assertThat(proceed.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return value;
        };
    }

    /** 첫 호출만 실제 메서드를 부르기 전에 {@code reached}를 알리고 {@code proceed}까지 멈춘다. */
    private static Answer<?> pauseBeforeFirstCall(Object spy, CountDownLatch reached, CountDownLatch proceed) {
        Answer<?> real = mockingDetails(spy).getMockCreationSettings().getDefaultAnswer();
        AtomicBoolean first = new AtomicBoolean(true);
        return inv -> {
            if (first.compareAndSet(true, false)) {
                reached.countDown();
                assertThat(proceed.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return real.answer(inv);
        };
    }

    /**
     * 다른 트랜잭션의 행 잠금을 기다리는 트랜잭션이 생길 때까지 기다린다. 잠금 대기는 다른 사용자의 것이라 테스트 계정으로는
     * 보이지 않아, 컨테이너의 root 계정(비밀번호는 테스트 계정과 같다)으로 따로 연결해 본다.
     *
     * <p>{@code information_schema.INNODB_TRX}는 쓰지 않는다. 그 표는 캐시라 마지막으로 읽은 지 0.1초가 지나야
     * 새로 채워지므로, 이렇게 짧은 간격으로 계속 읽으면 처음 읽은 내용에 머물러 대기를 놓친다.
     * {@code performance_schema.data_lock_waits}는 읽을 때마다 지금의 잠금 대기를 보여 준다.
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

    @Test
    @DisplayName("TC-027 [예외] 같은 트랜잭션에서 기록을 먼저 읽어 둔 사이 다른 요청이 그 칸을 고침 → 그 칸만 CONFLICT와 최신 기록, 다른 칸은 저장")
    void conflictOnlyOnChangedCell() {
        AttendanceSession session = baseSession(1);
        assertThat(writeCell(session, Status.LATE, null, null)).isEqualTo(Result.CREATED);

        ExecutorService pool = threads.pool(1);
        List<CellResult> results;
        try {
            results = tx.execute(status -> {
                // 호출하는 쪽이 화면을 그리려고 기록을 먼저 읽었다. 이 읽기로 트랜잭션 스냅숏이 생기고 엔티티가 남는다.
                AttendanceRecord read = recordRepository.findBySessionIdAndEnrollmentId(session.getId(), enrollmentId)
                        .orElseThrow();
                assertThat(read.getVersion()).isZero();
                try {
                    // 그사이 다른 운영진이 같은 칸을 고치고 커밋한다.
                    assertThat(pool.submit(() -> writeCell(session, Status.UNEXCUSED_LATE, 0L, "다른 운영진의 정정"))
                            .get(20, TimeUnit.SECONDS)).isEqualTo(Result.UPDATED);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return recordService.write(session, WriteContext.direct(adminId), List.of(
                        Cell.ofEnrollment(enrollmentId, Status.PRESENT, recordIdOf(session, enrollmentId, 0L), 0L,
                                "먼저 화면을 연 운영진의 정정"),
                        Cell.ofEnrollment(otherEnrollmentId, Status.PRESENT, null, null, null)));
            });
        } finally {
            pool.shutdownNow();
        }

        CellResult changed = results.get(0);
        assertThat(changed.result()).isEqualTo(Result.CONFLICT);
        assertThat(changed.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(changed.record().getStatus()).as("최신 기록").isEqualTo(Status.UNEXCUSED_LATE);
        assertThat(changed.record().getVersion()).isEqualTo(1L);
        assertThat(results.get(1).result()).as("다른 칸은 저장").isEqualTo(Result.CREATED);

        assertThat(storedStatus(session, enrollmentId)).isEqualTo("UNEXCUSED_LATE");
        assertThat(storedStatus(session, otherEnrollmentId)).isEqualTo("PRESENT");
        assertThat(jdbc.queryForList("SELECT action FROM attendance_record_history WHERE session_id = ?"
                + " AND enrollment_id = ? ORDER BY id", String.class, session.getId(), otherEnrollmentId))
                .as("저장한 칸의 이력도 커밋된다").containsExactly("CREATE");
        assertThat(jdbc.queryForList("SELECT reason FROM attendance_record_history WHERE session_id = ?"
                + " AND enrollment_id = ? AND action = 'UPDATE'", String.class, session.getId(), enrollmentId))
                .as("충돌한 칸은 이력을 남기지 않는다").containsExactly("다른 운영진의 정정");
    }

    @Test
    @DisplayName("TC-028 같은 출석부를 동시에 만듦 → 중복 키 예외 없이 한 행만 남고 두 요청이 같은 출석부를 받는다")
    void concurrentSessionCreate() throws Exception {
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch proceed = threads.gate();
        doAnswer(pauseFirstCall(sessionRepository, reached, proceed))
                .when(sessionRepository).findBySessionKey(any());

        ExecutorService pool = threads.pool(1);
        try {
            Future<AttendanceSession> slow = pool.submit(() -> baseSession(2));
            assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();

            AttendanceSession fast = baseSession(2);
            proceed.countDown();

            assertThat(slow.get(20, TimeUnit.SECONDS).getId()).isEqualTo(fast.getId());
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance_session WHERE activity_season_id = ?",
                Long.class, seasonId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("TC-029 [예외] 같은 칸을 같은 version으로 동시에 정정 → 나중 요청은 먼저 요청을 기다렸다가 CONFLICT와 최신 기록, 409로 실패하지 않음")
    void concurrentCorrection() throws Exception {
        AttendanceSession session = baseSession(1);
        assertThat(writeCell(session, Status.LATE, null, null)).isEqualTo(Result.CREATED);

        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch proceed = threads.gate();
        doAnswer(pauseFirstCall(recordRepository, reached, proceed))
                .when(recordRepository).lockForUpdateByEnrollment(anyLong(), anyLong());

        ExecutorService pool = threads.pool(2);
        try {
            Future<CellResult> first = pool.submit(() -> writeOne(session, Status.PRESENT, 0L, "먼저 시작한 정정"));
            assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();
            Future<CellResult> second = pool.submit(
                    () -> writeOne(session, Status.UNEXCUSED_LATE, 0L, "나중에 시작한 정정"));
            awaitLockWait();
            proceed.countDown();

            assertThat(first.get(20, TimeUnit.SECONDS).result()).isEqualTo(Result.UPDATED);
            CellResult late = second.get(20, TimeUnit.SECONDS);
            assertThat(late.result()).isEqualTo(Result.CONFLICT);
            assertThat(late.record().getStatus()).isEqualTo(Status.PRESENT);
            assertThat(late.record().getVersion()).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }

        assertThat(storedStatus(session, enrollmentId)).isEqualTo("PRESENT");
        assertThat(jdbc.queryForList("SELECT reason FROM attendance_record_history WHERE session_id = ?"
                + " AND action = 'UPDATE'", String.class, session.getId()))
                .containsExactly("먼저 시작한 정정");
    }

    @Test
    @DisplayName("TC-030 [예외] 기록이 없던 같은 칸을 동시에 최초 입력 → 나중 요청은 기다렸다가 CONFLICT와 먼저 들어간 기록, 행은 하나")
    void concurrentFirstInput() throws Exception {
        AttendanceSession session = baseSession(1);

        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch proceed = threads.gate();
        doAnswer(pauseFirstCall(recordRepository, reached, proceed))
                .when(recordRepository).insertIfAbsent(any(), any(), any(), any(), any(), any(), any(), any());

        ExecutorService pool = threads.pool(2);
        try {
            Future<CellResult> first = pool.submit(() -> writeOne(session, Status.PRESENT, null, null));
            assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();
            Future<CellResult> second = pool.submit(() -> writeOne(session, Status.LATE, null, null));
            awaitLockWait();
            proceed.countDown();

            assertThat(first.get(20, TimeUnit.SECONDS).result()).isEqualTo(Result.CREATED);
            CellResult late = second.get(20, TimeUnit.SECONDS);
            assertThat(late.result()).isEqualTo(Result.CONFLICT);
            assertThat(late.record().getStatus()).isEqualTo(Status.PRESENT);
            assertThat(late.record().getVersion()).isZero();
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance_record WHERE session_id = ?",
                Long.class, session.getId())).isEqualTo(1L);
        assertThat(jdbc.queryForList("SELECT action FROM attendance_record_history WHERE session_id = ?",
                String.class, session.getId())).containsExactly("CREATE");
    }

    @Test
    @DisplayName("TC-033 [예외] 같은 트랜잭션에서 빈 칸을 먼저 읽어 둔 사이 다른 요청이 그 칸에 최초 입력 → CONFLICT와 그 요청의 기록")
    void conflictOnFirstInputAfterStaleRead() {
        AttendanceSession session = baseSession(1);

        ExecutorService pool = threads.pool(1);
        CellResult result;
        try {
            result = tx.execute(status -> {
                // 빈 칸을 먼저 읽어 트랜잭션 스냅숏이 생겼다. 이 스냅숏에는 뒤에 들어올 기록이 없다.
                assertThat(recordRepository.findBySessionIdAndEnrollmentId(session.getId(), enrollmentId)).isEmpty();
                try {
                    assertThat(pool.submit(() -> writeCell(session, Status.LATE, null, null))
                            .get(20, TimeUnit.SECONDS)).isEqualTo(Result.CREATED);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return writeOne(session, Status.PRESENT, null, null);
            });
        } finally {
            pool.shutdownNow();
        }

        assertThat(result.result()).isEqualTo(Result.CONFLICT);
        assertThat(result.record().getStatus()).isEqualTo(Status.LATE);
        assertThat(result.record().getVersion()).isZero();
        assertThat(storedStatus(session, enrollmentId)).isEqualTo("LATE");
    }

    @Test
    @DisplayName("TC-034 [예외] 빈 칸 미기록과 새 칸 입력이 섞인 저장 둘이 같은 출석부에 동시에 옴 → 교착 상태 없이 둘 다 저장")
    void concurrentGridSavesWithEmptyCells() throws Exception {
        AttendanceSession session = baseSession(1);
        // 화면 전체를 저장하는 요청처럼, 비어 있는 칸(미기록 그대로)과 새로 입력한 칸을 함께 보낸다.
        List<Cell> first = List.of(
                Cell.ofEnrollment(enrollmentId, null, null, null, null),
                Cell.ofEnrollment(otherEnrollmentId, Status.PRESENT, null, null, null));
        List<Cell> second = List.of(
                Cell.ofEnrollment(enrollmentId, null, null, null, null),
                Cell.ofEnrollment(thirdEnrollmentId, Status.LATE, null, null, null));

        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch proceed = threads.gate();
        // 먼저 시작한 요청을 새 칸을 넣기 직전에 멈춘다. 빈 칸은 쓰는 칸을 다 처리한 뒤에 확인한다.
        doAnswer(pauseBeforeFirstCall(recordRepository, reached, proceed))
                .when(recordRepository).insertIfAbsent(any(), any(), any(), any(), any(), any(), any(), any());

        ExecutorService pool = threads.pool(2);
        try {
            Future<List<CellResult>> slow = pool.submit(
                    () -> recordService.write(session, WriteContext.direct(adminId), first));
            assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();
            Future<List<CellResult>> fast = pool.submit(
                    () -> recordService.write(session, WriteContext.direct(adminId), second));

            assertThat(fast.get(10, TimeUnit.SECONDS)).extracting(CellResult::result)
                    .as("먼저 시작한 요청을 기다리지 않는다").containsExactly(Result.UNCHANGED, Result.CREATED);
            proceed.countDown();
            assertThat(slow.get(20, TimeUnit.SECONDS)).extracting(CellResult::result)
                    .containsExactly(Result.UNCHANGED, Result.CREATED);
        } finally {
            proceed.countDown();
            pool.shutdownNow();
        }

        assertThat(storedStatus(session, otherEnrollmentId)).isEqualTo("PRESENT");
        assertThat(storedStatus(session, thirdEnrollmentId)).isEqualTo("LATE");
    }

    @Test
    @DisplayName("TC-037 [예외] 같은 트랜잭션에서 빈 칸을 먼저 읽어 둔 사이 다른 요청이 그 칸에 입력, 이쪽은 미기록 그대로(version·status 모두 null) → CONFLICT와 최신 기록")
    void conflictOnEmptyCellAfterStaleRead() {
        AttendanceSession session = baseSession(1);

        ExecutorService pool = threads.pool(1);
        List<CellResult> results;
        try {
            results = tx.execute(status -> {
                // 빈 칸을 먼저 읽어 트랜잭션 스냅숏이 생겼다. 이 스냅숏에는 뒤에 들어올 기록이 없다.
                assertThat(recordRepository.findBySessionIdAndEnrollmentId(session.getId(), enrollmentId)).isEmpty();
                try {
                    assertThat(pool.submit(() -> writeCell(session, Status.LATE, null, null))
                            .get(20, TimeUnit.SECONDS)).isEqualTo(Result.CREATED);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return recordService.write(session, WriteContext.direct(adminId), List.of(
                        Cell.ofEnrollment(enrollmentId, null, null, null, null),
                        Cell.ofEnrollment(otherEnrollmentId, Status.PRESENT, null, null, null)));
            });
        } finally {
            pool.shutdownNow();
        }

        CellResult empty = results.get(0);
        assertThat(empty.result()).isEqualTo(Result.CONFLICT);
        assertThat(empty.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(empty.record().getStatus()).as("최신 기록").isEqualTo(Status.LATE);
        assertThat(empty.record().getVersion()).isZero();
        assertThat(results.get(1).result()).as("다른 칸은 저장").isEqualTo(Result.CREATED);
        assertThat(storedStatus(session, otherEnrollmentId)).isEqualTo("PRESENT");
    }

    private int recordCountOf(AttendanceSession session, Long enrollment) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM attendance_record WHERE session_id = ? AND enrollment_id = ?",
                Integer.class, session.getId(), enrollment);
    }

    private int historyCountOf(Long enrollment) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM attendance_record_history WHERE enrollment_id = ?",
                Integer.class, enrollment);
    }

    private Object deletedAtOf(Long enrollment) {
        return jdbc.queryForObject("SELECT deleted_at FROM member_enrollment WHERE id = ?", Object.class, enrollment);
    }

    @Test
    @DisplayName("TC-038 [예외] 등록 취소(ATT-22)가 등록을 잠근 사이 그 회원 칸을 저장 → 저장은 등록 잠금을 기다리고, 취소가 "
            + "커밋되면 그 셀은 INVALID. 저장 쪽이 미리 일반 읽기로 명단을 봤어도 기록은 남지 않는다")
    void cancelCommitsFirst() throws Exception {
        AttendanceSession session = baseSession(1);
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch proceed = threads.gate();
        // 취소는 등록을 FOR UPDATE로 잠근 뒤 기록 유무를 본다. 그 직후(등록 잠금을 쥔 채) 멈춘다.
        doAnswer(pauseFirstCall(recordRepository, reached, proceed))
                .when(recordRepository).lockAnyByEnrollmentForShare(anyLong());

        ExecutorService pool = threads.pool(2);
        try {
            Future<?> cancel = pool.submit(() -> rosterService.cancelEnrollment(enrollmentId, 0L));
            assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();
            Future<List<CellResult>> save = pool.submit(() -> tx.execute(status -> {
                // 호출하는 쪽이 명단을 잠금 없이 확인한 상황. 취소는 아직 커밋 전이라 살아 있는 등록으로 보이고,
                // 이 트랜잭션의 스냅숏도 여기서 생긴다.
                assertThat(em.createNativeQuery("SELECT deleted_at FROM member_enrollment WHERE id = ?")
                        .setParameter(1, enrollmentId).getSingleResult()).isNull();
                return recordService.write(session, WriteContext.direct(adminId), List.of(
                        Cell.ofEnrollment(enrollmentId, Status.PRESENT, null, null, null),
                        Cell.ofEnrollment(otherEnrollmentId, Status.PRESENT, null, null, null)));
            }));
            awaitLockWait();
            proceed.countDown();

            cancel.get(20, TimeUnit.SECONDS);
            List<CellResult> results = save.get(20, TimeUnit.SECONDS);
            assertThat(results).extracting(CellResult::result).containsExactly(Result.INVALID, Result.CREATED);
            assertThat(results.get(0).errorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        } finally {
            pool.shutdownNow();
        }

        assertThat(deletedAtOf(enrollmentId)).as("취소는 반영").isNotNull();
        assertThat(recordCountOf(session, enrollmentId)).as("취소된 등록의 기록").isZero();
        assertThat(historyCountOf(enrollmentId)).isZero();
        assertThat(recordCountOf(session, otherEnrollmentId)).as("다른 칸은 저장").isEqualTo(1);
    }

    @Test
    @DisplayName("TC-039 [예외] 저장이 등록을 잠근 뒤 기록을 넣기 전에 그 등록을 취소(ATT-22) → 취소는 저장을 기다렸다가 "
            + "409 ENROLLMENT_IN_USE, 등록은 취소되지 않고 기록은 남는다")
    void saveCommitsFirst() throws Exception {
        AttendanceSession session = baseSession(1);
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch proceed = threads.gate();
        // 저장은 반기·등록을 잠근 뒤 기록을 넣는다. 넣기 직전에 멈춘다. 넣은 뒤에 멈추면 기록 INSERT의 FK 검사가
        // 등록에 거는 공유 잠금만으로도 취소가 기다리므로, 등록 잠금이 없어도 통과하는 테스트가 된다.
        doAnswer(pauseBeforeFirstCall(recordRepository, reached, proceed))
                .when(recordRepository).insertIfAbsent(any(), any(), any(), any(), any(), any(), any(), any());

        ExecutorService pool = threads.pool(2);
        try {
            Future<CellResult> save = pool.submit(() -> writeOne(session, Status.PRESENT, null, null));
            assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();
            Future<?> cancel = pool.submit(() -> rosterService.cancelEnrollment(enrollmentId, 0L));
            awaitLockWait();
            proceed.countDown();

            assertThat(save.get(20, TimeUnit.SECONDS).result()).isEqualTo(Result.CREATED);
            ExecutionException failure = catchThrowableOfType(ExecutionException.class,
                    () -> cancel.get(20, TimeUnit.SECONDS));
            assertThat(failure).as("취소는 실패해야 한다").isNotNull();
            assertThat(failure.getCause()).isInstanceOfSatisfying(CustomException.class,
                    e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE));
        } finally {
            pool.shutdownNow();
        }

        assertThat(deletedAtOf(enrollmentId)).as("등록은 살아 있음").isNull();
        assertThat(recordCountOf(session, enrollmentId)).isEqualTo(1);
    }

    /** 저장이 기록을 넣기 직전에 멈춘 동안 {@code member_enrollment}에 걸린 행 잠금(인덱스, 모드, 잠근 값). */
    private static List<String> enrollmentRowLocks() throws SQLException {
        try (Connection root = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
             Statement statement = root.createStatement();
             ResultSet rs = statement.executeQuery("SELECT INDEX_NAME, LOCK_MODE, LOCK_DATA"
                     + " FROM performance_schema.data_locks WHERE OBJECT_SCHEMA = DATABASE()"
                     + " AND OBJECT_NAME = 'member_enrollment' AND LOCK_TYPE = 'RECORD'")) {
            List<String> locks = new java.util.ArrayList<>();
            while (rs.next()) {
                locks.add(rs.getString(1) + " " + rs.getString(2) + " " + rs.getString(3));
            }
            return locks;
        }
    }

    @Test
    @DisplayName("TC-045 저장이 등록을 잠근 범위: 있는 등록만 PK 공유 레코드 잠금(S,REC_NOT_GAP)이고, 없는 등록 id에는 "
            + "갭 잠금을 걸지 않는다(그 셀은 INVALID)")
    void locksOnlyExistingEnrollmentsForShare() throws Exception {
        AttendanceSession session = baseSession(1);
        Long missingId = jdbc.queryForObject("SELECT MAX(id) FROM member_enrollment", Long.class) + 1000;
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch proceed = threads.gate();
        // 등록을 잠근 뒤, 기록을 넣기 직전에 멈춘다. 이때 이 저장이 쥔 등록 잠금만 남아 있다.
        doAnswer(pauseBeforeFirstCall(recordRepository, reached, proceed))
                .when(recordRepository).insertIfAbsent(any(), any(), any(), any(), any(), any(), any(), any());

        ExecutorService pool = threads.pool(1);
        List<String> locks;
        try {
            Future<List<CellResult>> save = pool.submit(() -> recordService.write(session,
                    WriteContext.direct(adminId), List.of(
                            Cell.ofEnrollment(missingId, Status.PRESENT, null, null, null),
                            Cell.ofEnrollment(enrollmentId, Status.PRESENT, null, null, null))));
            assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();
            locks = enrollmentRowLocks();
            proceed.countDown();

            assertThat(save.get(20, TimeUnit.SECONDS)).extracting(CellResult::result)
                    .containsExactly(Result.INVALID, Result.CREATED);
        } finally {
            pool.shutdownNow();
        }

        // 없는 id를 잠그면 최대 id 뒤의 갭(supremum)이 잠겨 그동안 명단 추가(ATT-19)의 INSERT가 막힌다.
        // FOR UPDATE였다면 X 모드라 같은 등록의 다른 출석부 저장끼리도 막힌다.
        assertThat(locks).containsExactly("PRIMARY S,REC_NOT_GAP " + enrollmentId);
    }

    /** 이 반기에 취소된 등록을 새로 만든다. 만든 순서대로 PK가 커진다. */
    private Long cancelledEnrollment(Long member) {
        Long id = tx.execute(status -> {
            MemberEnrollment enrollment = MemberEnrollment.builder()
                    .memberId(member).activitySeasonId(seasonId)
                    .seasonRole(MemberEnrollment.SeasonRole.BASE).menmenJoined(true).build();
            em.persist(enrollment);
            return enrollment.getId();
        });
        jdbc.update("UPDATE member_enrollment SET deleted_at = NOW() WHERE id = ?", id);
        return id;
    }

    private static EnrollmentCreateRequest rejoinRequest(Long... members) {
        List<EnrollmentCreateRequest.Item> items = java.util.Arrays.stream(members).map(id -> {
            EnrollmentCreateRequest.Item item = new EnrollmentCreateRequest.Item();
            ReflectionTestUtils.setField(item, "memberId", id);
            ReflectionTestUtils.setField(item, "seasonRole", MemberEnrollment.SeasonRole.BASE);
            return item;
        }).toList();
        EnrollmentCreateRequest request = new EnrollmentCreateRequest();
        ReflectionTestUtils.setField(request, "enrollments", items);
        return request;
    }

    @Test
    @DisplayName("TC-047 회원 id 순서와 등록 PK 순서가 반대인 취소된 등록 둘을 재참여(ATT-19)가 하나 잠근 사이 두 칸을 저장 → "
            + "재참여도 등록을 PK 오름차순으로 잠가 교착 없이 둘 다 성공하고, 저장은 되살린 등록에 기록을 남긴다")
    void rejoinLocksEnrollmentsInPrimaryKeyOrder() throws Exception {
        // 회원 id가 작은 회원의 등록이 PK가 더 크게 다시 만든다(둘 다 취소 상태).
        jdbc.update("DELETE FROM member_enrollment WHERE id IN (?, ?)", enrollmentId, otherEnrollmentId);
        otherEnrollmentId = cancelledEnrollment(otherMemberId);
        enrollmentId = cancelledEnrollment(memberId);
        assertThat(memberId).isLessThan(otherMemberId);
        assertThat(enrollmentId).isGreaterThan(otherEnrollmentId);
        AttendanceSession session = baseSession(1);
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch proceed = threads.gate();
        // 재참여가 첫 등록을 FOR UPDATE로 잠근 직후(그 잠금을 쥔 채) 멈춘다.
        doAnswer(pauseFirstCall(enrollmentRepository, reached, proceed))
                .when(enrollmentRepository).findByIdForUpdate(anyLong());

        ExecutorService pool = threads.pool(2);
        try {
            Future<EnrollmentCreateResponse> rejoin = pool.submit(() ->
                    rosterService.addEnrollments(seasonId, rejoinRequest(memberId, otherMemberId)));
            assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();
            // 저장은 등록을 PK 오름차순 FOR SHARE로 잠근다. 재참여가 회원 id 순서로 잠그면 저장은 작은 PK를 쥔 채
            // 큰 PK를 기다리고, 재참여는 그 작은 PK를 기다려 교착 상태가 된다.
            Future<List<CellResult>> save = pool.submit(() -> recordService.write(session,
                    WriteContext.direct(adminId), List.of(
                            Cell.ofEnrollment(enrollmentId, Status.PRESENT, null, null, null),
                            Cell.ofEnrollment(otherEnrollmentId, Status.PRESENT, null, null, null))));
            awaitLockWait();
            proceed.countDown();

            assertThat(rejoin.get(20, TimeUnit.SECONDS).enrollments()).hasSize(2);
            assertThat(save.get(20, TimeUnit.SECONDS)).extracting(CellResult::result)
                    .containsExactly(Result.CREATED, Result.CREATED);
        } finally {
            pool.shutdownNow();
        }

        assertThat(deletedAtOf(enrollmentId)).as("재참여 반영").isNull();
        assertThat(deletedAtOf(otherEnrollmentId)).as("재참여 반영").isNull();
        assertThat(recordCountOf(session, enrollmentId)).isEqualTo(1);
        assertThat(recordCountOf(session, otherEnrollmentId)).isEqualTo(1);
    }
}
