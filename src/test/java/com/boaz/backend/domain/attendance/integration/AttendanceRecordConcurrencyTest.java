package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Cell;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.WriteContext;
import com.boaz.backend.domain.attendance.service.AttendanceSessionService;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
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

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * 출결-02(#280) 같은 칸·같은 출석부를 동시에 쓰는 경우. 실제로 커밋하는 두 트랜잭션으로 본다.
 *
 * <p><b>타이밍에 기대지 않는다.</b> 먼저 시작한 요청을 판정용 조회 직후 멈춰 두고 다른 요청을 커밋시킨 뒤 이어 간다.
 * TC 번호는 {@code AttendanceRecordSchemaTest}에 이어 매긴다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("출결 기록·출석부 동시 쓰기")
class AttendanceRecordConcurrencyTest extends TestcontainersBase {

    @Autowired AttendanceRecordService recordService;
    @Autowired AttendanceSessionService sessionService;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean AttendanceRecordRepository recordRepository;
    @MockitoSpyBean AttendanceSessionRepository sessionRepository;

    private Long seasonId;
    private Long memberId;
    private Long enrollmentId;
    private Long adminId;

    @BeforeEach
    void setUp() {
        tx.executeWithoutResult(status -> {
            LocalDate start = LocalDate.of(2031, 7, 7);
            ActivitySeason season = ActivitySeason.builder()
                    .name("31-2").baseTerm(90).advTerm(89).baseStartOn(start).advStartOn(start)
                    .vacationStudyStartOn(start).semesterStudyStartOn(start.plusMonths(2))
                    .year(2031).half(ActivitySeason.Half.H2).status(ActivitySeason.Status.ACTIVE)
                    .build();
            em.persist(season);
            Member member = Member.builder()
                    .term(90).track(Track.ENGINEERING).name("동시성").status(Member.Status.ACTIVE).build();
            em.persist(member);
            MemberEnrollment enrollment = MemberEnrollment.builder()
                    .memberId(member.getId()).activitySeasonId(season.getId())
                    .seasonRole(MemberEnrollment.SeasonRole.BASE).menmenJoined(true).build();
            em.persist(enrollment);
            Admin admin = Admin.builder()
                    .username("att_conc_" + member.getId()).password("{noop}pw").role(Admin.Role.TEAM)
                    .name("운영").track(Track.ENGINEERING).term(90).teamName(Admin.TeamName.운영지원팀)
                    .memberId(member.getId()).build();
            em.persist(admin);
            seasonId = season.getId();
            memberId = member.getId();
            enrollmentId = enrollment.getId();
            adminId = admin.getId();
        });
    }

    @AfterEach
    void tearDown() {
        // 이 테스트는 커밋을 실제로 내므로 만든 행을 직접 지운다(FK 역순).
        jdbc.update("DELETE h FROM attendance_record_history h JOIN attendance_session s ON s.id = h.session_id"
                + " WHERE s.activity_season_id = ?", seasonId);
        jdbc.update("DELETE r FROM attendance_record r JOIN attendance_session s ON s.id = r.session_id"
                + " WHERE s.activity_season_id = ?", seasonId);
        jdbc.update("DELETE FROM attendance_session WHERE activity_season_id = ?", seasonId);
        jdbc.update("DELETE FROM admin WHERE id = ?", adminId);
        jdbc.update("DELETE FROM member_enrollment WHERE id = ?", enrollmentId);
        jdbc.update("DELETE FROM member WHERE id = ?", memberId);
        jdbc.update("DELETE FROM activity_season WHERE id = ?", seasonId);
    }

    private AttendanceSession baseSession(int weekId) {
        return sessionService.getOrCreate(
                AttendanceSession.base(seasonId, (long) weekId, Track.ENGINEERING, LocalDate.of(2031, 7, 12)));
    }

    private Result writeCell(AttendanceSession session, Status status, Long version, String reason) {
        return recordService.write(session, WriteContext.direct(adminId),
                List.of(Cell.ofEnrollment(enrollmentId, status, version, reason))).get(0).result();
    }

    /** 첫 호출만 {@code reached}를 알리고 {@code proceed}까지 멈춘다. 스파이의 기본 응답(실제 리포지토리)을 부른다. */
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

    @Test
    @DisplayName("TC-027 [예외] 같은 칸을 같은 version으로 동시에 정정 → 나중 요청은 409 OPTIMISTIC_LOCK_CONFLICT로 전체 롤백, 먼저 커밋한 값만 남음")
    void concurrentCorrection() throws Exception {
        AttendanceSession session = baseSession(1);
        assertThat(writeCell(session, Status.LATE, null, null)).isEqualTo(Result.CREATED);

        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        doAnswer(pauseFirstCall(recordRepository, reached, proceed))
                .when(recordRepository).findBySessionIdAndEnrollmentId(anyLong(), anyLong());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Result> slow = pool.submit(() -> writeCell(session, Status.PRESENT, 0L, "먼저 시작한 정정"));
            assertThat(reached.await(10, TimeUnit.SECONDS)).isTrue();

            assertThat(writeCell(session, Status.UNEXCUSED_LATE, 0L, "나중에 시작한 정정"))
                    .isEqualTo(Result.UPDATED);
            proceed.countDown();

            assertThatThrownBy(() -> slow.get(20, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(CustomException.class)
                    .cause().extracting("errorCode").isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc.queryForObject("SELECT status FROM attendance_record WHERE session_id = ?",
                String.class, session.getId())).isEqualTo("UNEXCUSED_LATE");
        assertThat(jdbc.queryForList("SELECT reason FROM attendance_record_history WHERE session_id = ?"
                + " AND action = 'UPDATE'", String.class, session.getId()))
                .as("진 요청의 이력은 함께 롤백된다").containsExactly("나중에 시작한 정정");
    }

    @Test
    @DisplayName("TC-028 같은 출석부를 동시에 만듦 → 중복 키 예외 없이 한 행만 남고 두 요청이 같은 출석부를 받는다")
    void concurrentSessionCreate() throws Exception {
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        doAnswer(pauseFirstCall(sessionRepository, reached, proceed))
                .when(sessionRepository).findBySessionKey(any());

        ExecutorService pool = Executors.newSingleThreadExecutor();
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
}
