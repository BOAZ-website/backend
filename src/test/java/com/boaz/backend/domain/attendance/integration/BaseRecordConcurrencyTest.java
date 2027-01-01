package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.SeasonRequests;
import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentUpdateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonCreateRequest;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.attendance.service.BaseRecordCommandService;
import com.boaz.backend.domain.attendance.service.RequiredScoreRuleKeys;
import com.boaz.backend.domain.attendance.service.RosterCommandService;
import com.boaz.backend.domain.attendance.service.SeasonCommandService;
import com.boaz.backend.domain.attendance.service.SeasonWeekCommandService;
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
import org.openapitools.jackson.nullable.JsonNullable;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * BASE 출결 입력(ATT-38)과 같은 반기·주차·등록을 바꾸는 요청이 겹치는 경우. 실제로 커밋하는 두 트랜잭션으로 본다.
 *
 * <p><b>타이밍에 기대지 않는다.</b> 먼저 시작한 요청을 잠금을 잡은 직후 멈춰 두고, 나중 요청이 그 잠금을 기다리는 것을
 * {@code performance_schema.data_lock_waits}로 확인한 뒤 이어 간다. 교착처럼 업무 오류가 아닌 예외는
 * {@code Future.get}에서 드러나 테스트가 실패한다. TC 번호는 ATT-38 서비스·컨트롤러 테스트에 이어 매긴다.
 *
 * <p>반기는 명세 예시 일정(26-2)에 이름·기수·연도를 바꾸고 휴강을 뺀 것이다. BASE 1주차는 1주차, 엔지니어링 활동 요일은
 * 수요일이다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("BASE 출결 입력 동시 쓰기")
class BaseRecordConcurrencyTest extends TestcontainersBase {

    @Autowired BaseRecordCommandService baseService;
    @Autowired RosterCommandService rosterService;
    @Autowired SeasonCommandService seasonService;
    @Autowired SeasonWeekCommandService weekService;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean MemberEnrollmentRepository enrollmentRepository;
    @MockitoSpyBean SeasonWeekRepository weekRepository;
    @MockitoSpyBean ActivitySeasonRepository seasonRepository;
    @MockitoSpyBean AttendanceSessionRepository sessionRepository;

    private final ConcurrentTestThreads threads = new ConcurrentTestThreads();
    private final List<Long> memberIds = new ArrayList<>();
    private CommittedRuleSet ruleSet;
    private Long seasonId;
    private Long adminId;

    @BeforeEach
    void setUp() {
        tx.executeWithoutResult(status -> ruleSet = CommittedRuleSet.create(em, RequiredScoreRuleKeys.ALL));
        Map<String, Object> body = SeasonRequests.createBody(ruleSet.ruleSetId());
        body.put("name", "31-2");
        body.put("base_term", 82);
        body.put("adv_term", 81);
        body.put("void_week_nos", new ArrayList<>());
        seasonId = seasonService.create(SeasonRequests.read(body, SeasonCreateRequest.class)).id();
        adminId = tx.execute(status -> {
            Member member = member("운영진", Track.ENGINEERING);
            Admin admin = Admin.builder()
                    .username("base_conc_" + member.getId()).password("{noop}pw").role(Admin.Role.TEAM)
                    .name("운영").track(Track.ENGINEERING).term(82).teamName(Admin.TeamName.운영지원팀)
                    .memberId(member.getId()).build();
            em.persist(admin);
            return admin.getId();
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
        for (String table : List.of("member_enrollment", "season_week", "season_base_weekday", "season_period")) {
            jdbc.update("DELETE FROM " + table + " WHERE activity_season_id = ?", seasonId);
        }
        jdbc.update("DELETE FROM activity_season WHERE id = ?", seasonId);
        for (Long memberId : memberIds) {
            jdbc.update("DELETE FROM member WHERE id = ?", memberId);
        }
        ruleSet.delete(jdbc);
        memberIds.clear();
    }

    // ── 도우미 ──────────────────────────────────────────────────────

    /** 결과: 성공이면 응답, 업무 오류면 그 예외. 그 밖의 예외(교착 등)는 테스트를 실패시킨다. */
    private record Outcome(Object value, CustomException error) {

        ErrorCode code() {
            return error == null ? null : error.getErrorCode();
        }

        BaseRecordsResponse response() {
            return (BaseRecordsResponse) value;
        }

        Result onlyResult() {
            assertThat(error).isNull();
            assertThat(response().results()).hasSize(1);
            return response().results().get(0).result();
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

    private static Callable<?> after(CountDownLatch locked, Callable<?> action) {
        return () -> {
            if (!locked.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("첫 요청이 잠금을 잡지 못했다");
            }
            return action.call();
        };
    }

    /** 첫 호출이 잠금을 잡은 채, 다른 요청이 행 잠금을 기다리기 시작할 때까지 멈추게 하는 스파이 응답. */
    private static Answer<?> holdingFirstCall(Object spy, CountDownLatch locked) {
        Answer<?> real = mockingDetails(spy).getMockCreationSettings().getDefaultAnswer();
        AtomicBoolean held = new AtomicBoolean();
        return inv -> {
            Object result = real.answer(inv);
            if (held.compareAndSet(false, true)) {
                locked.countDown();
                awaitLockWait();
            }
            return result;
        };
    }

    /** ATT-38이 셀의 등록을 공유 잠금한 채 멈추게 한다. */
    private void holdBaseRosterLock(CountDownLatch locked) {
        doAnswer(holdingFirstCall(enrollmentRepository, locked)).when(enrollmentRepository)
                .lockRosterForShareByIdIn(any());
    }

    private Member member(String name, Track track) {
        Member member = Member.builder().term(82).track(track).name(name).status(Member.Status.ACTIVE).build();
        em.persist(member);
        memberIds.add(member.getId());
        return member;
    }

    /** 커밋한 회원과 이 반기 BASE 등록. */
    private Long enroll(String name, Track track, Track parallel) {
        return tx.execute(status -> {
            MemberEnrollment enrollment = MemberEnrollment.builder().memberId(member(name, track).getId())
                    .activitySeasonId(seasonId).seasonRole(SeasonRole.BASE).menmenJoined(true)
                    .parallelTrack(parallel).build();
            em.persist(enrollment);
            return enrollment.getId();
        });
    }

    private void activate() {
        jdbc.update("UPDATE activity_season SET status = 'ACTIVE' WHERE id = ?", seasonId);
    }

    private Long weekId(int weekNo) {
        return jdbc.queryForObject("SELECT id FROM season_week WHERE activity_season_id = ? AND week_no = ?",
                Long.class, seasonId, weekNo);
    }

    private Callable<BaseRecordsResponse> save(int weekNo, Long enrollmentId, Status status) {
        return () -> {
            BaseRecordsRequest.Cell cell = new BaseRecordsRequest.Cell();
            ReflectionTestUtils.setField(cell, "enrollmentId", enrollmentId);
            ReflectionTestUtils.setField(cell, "status", JsonNullable.of(status));
            ReflectionTestUtils.setField(cell, "recordId", JsonNullable.of(null));
            ReflectionTestUtils.setField(cell, "version", JsonNullable.of(null));
            BaseRecordsRequest request = new BaseRecordsRequest();
            ReflectionTestUtils.setField(request, "weekId", weekId(weekNo));
            ReflectionTestUtils.setField(request, "track", Track.ENGINEERING);
            ReflectionTestUtils.setField(request, "cells", List.of(cell));
            return baseService.save(request, adminId);
        };
    }

    private Callable<?> updateEnrollment(Long enrollmentId, String field, Object value) {
        return () -> {
            EnrollmentUpdateRequest request = new EnrollmentUpdateRequest();
            ReflectionTestUtils.setField(request, "version", enrollmentVersion(enrollmentId));
            ReflectionTestUtils.setField(request, field, JsonNullable.of(value));
            return rosterService.updateEnrollment(enrollmentId, request);
        };
    }

    private Callable<?> cancel(Long enrollmentId) {
        return () -> {
            rosterService.cancelEnrollment(enrollmentId, enrollmentVersion(enrollmentId));
            return null;
        };
    }

    private Long enrollmentVersion(Long enrollmentId) {
        return jdbc.queryForObject("SELECT version FROM member_enrollment WHERE id = ?", Long.class, enrollmentId);
    }

    private int records(Long enrollmentId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM attendance_record WHERE enrollment_id = ?", Integer.class,
                enrollmentId);
    }

    private int sessions() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM attendance_session WHERE activity_season_id = ?",
                Integer.class, seasonId);
    }

    /**
     * 다른 트랜잭션의 행 잠금을 기다리는 트랜잭션이 생길 때까지 기다린다. 잠금 대기는 다른 사용자의 것이라 테스트 계정으로는
     * 보이지 않아, 컨테이너의 root 계정(비밀번호는 테스트 계정과 같다)으로 따로 연결해 본다.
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

    // ── ATT-38 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-38 TC-014 휴강 변경(ATT-09)과 같은 주차 입력이 겹치면 반기 잠금 순서대로 처리한다. 휴강 변경이 먼저면 입력은 "
            + "기다렸다가 주차를 잠금 읽기해 409 SEASON_WEEK_VOIDED(출석부도 만들지 않음), 입력이 먼저면 휴강 변경이 기다렸다가 진행한다")
    void voidWeek() throws Exception {
        activate();
        Long minsu = enroll("김민수", Track.ENGINEERING, null);

        CountDownLatch voidLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(weekRepository, voidLocked)).when(weekRepository).findBySeasonForUpdate(anyLong());
        List<Outcome> voidFirst = runConcurrently(() -> weekService.changeVoid(weekId(2), true, false),
                after(voidLocked, save(2, minsu, Status.PRESENT)));

        CountDownLatch saveLocked = new CountDownLatch(1);
        holdBaseRosterLock(saveLocked);
        List<Outcome> saveFirst = runConcurrently(save(3, minsu, Status.PRESENT),
                after(saveLocked, () -> weekService.changeVoid(weekId(3), true, false)));

        assertThat(voidFirst.get(0).error()).isNull();
        assertThat(voidFirst.get(1).code()).isEqualTo(ErrorCode.SEASON_WEEK_VOIDED);
        assertThat(saveFirst.get(0).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(1).error()).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM season_week WHERE activity_season_id = ? AND is_void",
                Integer.class, seasonId)).isEqualTo(2);
        assertThat(sessions()).isEqualTo(1);
        assertThat(records(minsu)).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-38 TC-015 명단 수정(ATT-21)의 병행 부문 변경과 그 부문 입력이 같은 등록에 오면 등록 잠금 순서대로 처리한다. "
            + "수정이 먼저면 입력은 잠금 읽기한 병행 부문으로 명단 밖이라 INVALID, 입력이 먼저면 수정은 기다렸다가 그 부문 기록을 보고 409 "
            + "ENROLLMENT_IN_USE")
    void parallelTrackChange() throws Exception {
        activate();
        Long first = enroll("최유진", Track.ANALYSIS, Track.ENGINEERING);
        Long second = enroll("정하늘", Track.ANALYSIS, Track.ENGINEERING);

        CountDownLatch updateLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, updateLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> updateFirst = runConcurrently(updateEnrollment(first, "parallelTrack", null),
                after(updateLocked, save(1, first, Status.PRESENT)));

        CountDownLatch saveLocked = new CountDownLatch(1);
        holdBaseRosterLock(saveLocked);
        List<Outcome> saveFirst = runConcurrently(save(1, second, Status.PRESENT),
                after(saveLocked, updateEnrollment(second, "parallelTrack", Track.VISUALIZATION)));

        assertThat(updateFirst.get(0).error()).isNull();
        assertThat(updateFirst.get(1).onlyResult()).isEqualTo(Result.INVALID);
        assertThat(records(first)).isZero();
        assertThat(saveFirst.get(0).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(records(second)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT parallel_track FROM member_enrollment WHERE id = ?", String.class,
                second)).isEqualTo("ENGINEERING");
    }

    @Test
    @DisplayName("ATT-38 TC-024 휴동 처리(ATT-21)와 입력이 같은 등록에 오면 등록 잠금 순서대로 처리한다. 휴동이 먼저면 입력은 기다렸다가 "
            + "INVALID, 입력이 먼저면 CREATED이고 휴동은 기다렸다가 성공하며 기록은 남는다")
    void leave() throws Exception {
        activate();
        Long first = enroll("김민수", Track.ENGINEERING, null);
        Long second = enroll("박지훈", Track.ENGINEERING, null);

        CountDownLatch updateLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, updateLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> updateFirst = runConcurrently(updateEnrollment(first, "isOnLeave", true),
                after(updateLocked, save(1, first, Status.PRESENT)));

        CountDownLatch saveLocked = new CountDownLatch(1);
        holdBaseRosterLock(saveLocked);
        List<Outcome> saveFirst = runConcurrently(save(1, second, Status.PRESENT),
                after(saveLocked, updateEnrollment(second, "isOnLeave", true)));

        assertThat(updateFirst.get(0).error()).isNull();
        assertThat(updateFirst.get(1).onlyResult()).isEqualTo(Result.INVALID);
        assertThat(records(first)).isZero();
        assertThat(saveFirst.get(0).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(1).error()).isNull();
        assertThat(records(second)).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-38 TC-016 명단 수정(ATT-21)의 구분 변경(BASE→ADV)과 입력이 같은 등록에 오면 등록 잠금 순서대로 처리한다. "
            + "수정이 먼저면 입력은 INVALID, 입력이 먼저면 수정은 기다렸다가 기록을 보고 409 ENROLLMENT_IN_USE")
    void roleChange() throws Exception {
        activate();
        Long first = enroll("김민수", Track.ENGINEERING, null);
        Long second = enroll("박지훈", Track.ENGINEERING, null);

        CountDownLatch updateLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, updateLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> updateFirst = runConcurrently(updateEnrollment(first, "seasonRole", SeasonRole.ADV),
                after(updateLocked, save(1, first, Status.PRESENT)));

        CountDownLatch saveLocked = new CountDownLatch(1);
        holdBaseRosterLock(saveLocked);
        List<Outcome> saveFirst = runConcurrently(save(1, second, Status.PRESENT),
                after(saveLocked, updateEnrollment(second, "seasonRole", SeasonRole.ADV)));

        assertThat(updateFirst.get(0).error()).isNull();
        assertThat(updateFirst.get(1).onlyResult()).isEqualTo(Result.INVALID);
        assertThat(saveFirst.get(0).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(jdbc.queryForObject("SELECT season_role FROM member_enrollment WHERE id = ?", String.class,
                second)).isEqualTo("BASE");
    }

    @Test
    @DisplayName("ATT-38 TC-017 등록 취소(ATT-22)와 입력이 같은 등록에 오면 등록 잠금 순서대로 처리한다. 취소가 먼저면 입력은 "
            + "INVALID, 입력이 먼저면 취소는 기다렸다가 기록을 보고 409 ENROLLMENT_IN_USE")
    void cancelEnrollment() throws Exception {
        activate();
        Long first = enroll("김민수", Track.ENGINEERING, null);
        Long second = enroll("박지훈", Track.ENGINEERING, null);

        CountDownLatch cancelLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, cancelLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> cancelFirst = runConcurrently(cancel(first), after(cancelLocked, save(1, first, Status.PRESENT)));

        CountDownLatch saveLocked = new CountDownLatch(1);
        holdBaseRosterLock(saveLocked);
        List<Outcome> saveFirst = runConcurrently(save(1, second, Status.PRESENT),
                after(saveLocked, cancel(second)));

        assertThat(cancelFirst.get(0).error()).isNull();
        assertThat(cancelFirst.get(1).onlyResult()).isEqualTo(Result.INVALID);
        assertThat(saveFirst.get(0).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(records(second)).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-38 TC-018 반기 활성화(ATT-05)가 반기를 잠근 동안 준비 반기 입력이 오면, 입력은 기다렸다가 잠금 읽기한 "
            + "ACTIVE 상태로 저장한다(SEASON_NOT_ACTIVE가 아님)")
    void activation() throws Exception {
        Long minsu = enroll("김민수", Track.ENGINEERING, null);

        CountDownLatch activateLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(seasonRepository, activateLocked)).when(seasonRepository).findAllForUpdate();
        List<Outcome> outcomes = runConcurrently(() -> seasonService.activate(seasonId),
                after(activateLocked, save(1, minsu, Status.PRESENT)));

        assertThat(outcomes.get(0).error()).isNull();
        assertThat(outcomes.get(1).onlyResult()).isEqualTo(Result.CREATED);
    }

    @Test
    @DisplayName("ATT-38 TC-019 같은 주차·부문의 첫 입력 두 건이 동시에 오면 출석부는 하나만 생긴다. 다른 칸이면 둘 다 CREATED, "
            + "같은 칸이면 나중 요청은 먼저 생긴 기록을 보고 CONFLICT다. 교착 없음")
    void sameSession() throws Exception {
        activate();
        Long minsu = enroll("김민수", Track.ENGINEERING, null);
        Long jihun = enroll("박지훈", Track.ENGINEERING, null);

        CountDownLatch firstInserted = new CountDownLatch(1);
        doAnswer(holdingFirstCall(sessionRepository, firstInserted)).when(sessionRepository)
                .insertIfAbsent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        List<Outcome> otherCells = runConcurrently(save(1, minsu, Status.PRESENT),
                after(firstInserted, save(1, jihun, Status.LATE)));

        CountDownLatch secondInserted = new CountDownLatch(1);
        doAnswer(holdingFirstCall(sessionRepository, secondInserted)).when(sessionRepository)
                .insertIfAbsent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        List<Outcome> sameCell = runConcurrently(save(2, minsu, Status.PRESENT),
                after(secondInserted, save(2, minsu, Status.LATE)));

        assertThat(otherCells).extracting(Outcome::onlyResult).containsExactly(Result.CREATED, Result.CREATED);
        assertThat(sameCell).extracting(Outcome::onlyResult).containsExactly(Result.CREATED, Result.CONFLICT);
        assertThat(sameCell.get(1).response().results().get(0).record().status()).isEqualTo(Status.PRESENT);
        assertThat(sessions()).isEqualTo(2);
        assertThat(records(minsu)).isEqualTo(2);
    }
}
