package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.service.RequiredScoreRuleKeys;
import com.boaz.backend.domain.attendance.SeasonRequests;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentUpdateRequest;
import com.boaz.backend.domain.attendance.dto.request.PlannedSessionsUpdateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.StudyLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.request.StudyRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.SubmissionApproveRequest;
import com.boaz.backend.domain.attendance.dto.response.StudyLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyRecordsResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.service.GroupCommandService;
import com.boaz.backend.domain.attendance.service.RosterCommandService;
import com.boaz.backend.domain.attendance.service.SeasonCommandService;
import com.boaz.backend.domain.attendance.service.SeasonWeekCommandService;
import com.boaz.backend.domain.attendance.service.StudyLeaderSubmissionService;
import com.boaz.backend.domain.attendance.service.StudyRecordCommandService;
import com.boaz.backend.domain.attendance.service.SubmissionApprovalService;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.EffectivePermissions;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.util.S3Service;
import com.boaz.backend.support.CommittedRuleSet;
import com.boaz.backend.support.ConcurrentTestThreads;
import com.boaz.backend.support.TestcontainersBase;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 스터디 제출(ATT-71)·승인(ATT-46)·직접 입력(ATT-50)이 겹치는 경우. 모든 요청이 실제로 커밋한다. 겹치게 하는 방법은
 * {@link SubmissionConcurrencyTest}와 같다. ADV와 잠금이 같은 구성원 배정·해제, 그룹 변경·삭제와의
 * 순서는 거기서 보고, 여기서는 스터디 판정이 걸린 휴동·계획 회차·휴강 변경과의 순서를 본다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("스터디 제출·승인·직접 입력 동시 쓰기")
class StudySubmissionConcurrencyTest extends TestcontainersBase {

    private static final String PRESENT = "PRESENT";
    private static final String ABSENT = "ABSENT_STUDY";
    private static final String REASON = "운영진 확인 후 정정";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 0};

    @Autowired StudyLeaderSubmissionService submissionService;
    @Autowired SubmissionApprovalService approvalService;
    @Autowired StudyRecordCommandService recordService;
    @Autowired SeasonCommandService seasonService;
    @Autowired SeasonWeekCommandService weekService;
    @Autowired GroupCommandService groupService;
    @Autowired RosterCommandService rosterService;
    @Autowired EntityManager em;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired EffectivePermissions effectivePermissions;
    @MockitoBean S3Service s3Service;
    @MockitoSpyBean MemberEnrollmentRepository enrollmentRepository;

    private final ConcurrentTestThreads threads = new ConcurrentTestThreads();
    private CommittedRuleSet ruleSet;
    private Long seasonId;
    private Long studyId;
    private Long memberId;
    private Long enrollmentId;
    private Long hostId;

    /** 그룹장 한 명인 일반 스터디(방학). 반기의 모든 주차가 지났다. */
    @BeforeEach
    void setUp() {
        given(s3Service.createPresignedGetUrl(any(), any(), any(), any()))
                .willReturn(new S3Service.PresignedUrl("https://s3.example/evidence", OffsetDateTime.now()));
        tx.executeWithoutResult(status -> ruleSet = CommittedRuleSet.create(em, RequiredScoreRuleKeys.ALL));
        Map<String, Object> body = SeasonRequests.createBody(ruleSet.ruleSetId());
        body.put("name", "35-2");
        body.put("base_term", 86);
        body.put("adv_term", 85);
        seasonId = seasonService.create(SeasonRequests.read(body, SeasonCreateRequest.class)).id();
        jdbc.update("UPDATE activity_season SET status = 'ACTIVE' WHERE id = ?", seasonId);
        Long periodId = jdbc.queryForObject("SELECT id FROM season_period WHERE activity_season_id = ?"
                + " AND period_type = 'VACATION'", Long.class, seasonId);
        tx.executeWithoutResult(status -> {
            Member member = Member.builder().term(85).track(Track.ANALYSIS).name("박지훈").status(Member.Status.ACTIVE)
                    .build();
            em.persist(member);
            memberId = member.getId();
            MemberEnrollment enrollment = MemberEnrollment.builder().memberId(memberId).activitySeasonId(seasonId)
                    .seasonRole(SeasonRole.ADV).menmenJoined(false).build();
            em.persist(enrollment);
            enrollmentId = enrollment.getId();
            ActivityGroup study = ActivityGroup.builder().activitySeasonId(seasonId)
                    .groupType(ActivityGroup.GroupType.STUDY).studyKind(ActivityGroup.StudyKind.GENERAL)
                    .seasonPeriodId(periodId).name("SQL 스터디").plannedSessions(7).build();
            em.persist(study);
            studyId = study.getId();
            em.persist(GroupMembership.builder().groupId(studyId).enrollmentId(enrollmentId)
                    .activitySeasonId(seasonId).build());
            em.persist(AdminGroupLeader.builder().groupId(studyId).enrollmentId(enrollmentId)
                    .activitySeasonId(seasonId).assignedAt(LocalDateTime.now()).build());
            Admin host = Admin.builder().username("study_conc_" + memberId).password("{noop}pw").role(Admin.Role.HOST)
                    .name("박지훈").track(Track.ANALYSIS).term(85).teamName(Admin.TeamName.그룹리더).memberId(memberId)
                    .build();
            em.persist(host);
            hostId = host.getId();
        });
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        threads.close();
        // 커밋한 행을 직접 지운다(FK 역순).
        jdbc.update("DELETE h FROM attendance_record_history h JOIN attendance_session s ON s.id = h.session_id"
                + " WHERE s.activity_season_id = ?", seasonId);
        jdbc.update("DELETE r FROM attendance_record r JOIN attendance_session s ON s.id = r.session_id"
                + " WHERE s.activity_season_id = ?", seasonId);
        jdbc.update("DELETE FROM attendance_session WHERE activity_season_id = ?", seasonId);
        for (String table : List.of("submission_evidence", "submission_item")) {
            jdbc.update("DELETE x FROM " + table + " x JOIN attendance_submission s ON s.id = x.submission_id"
                    + " WHERE s.group_id = ?", studyId);
        }
        for (String table : List.of("attendance_submission", "study_round")) {
            jdbc.update("DELETE FROM " + table + " WHERE group_id = ?", studyId);
        }
        jdbc.update("DELETE FROM admin WHERE id = ?", hostId);
        for (String table : List.of("admin_group_leader", "group_membership", "activity_group", "member_enrollment",
                "season_week", "season_base_weekday", "season_period")) {
            jdbc.update("DELETE FROM " + table + " WHERE activity_season_id = ?", seasonId);
        }
        jdbc.update("DELETE FROM activity_season WHERE id = ?", seasonId);
        jdbc.update("DELETE FROM member WHERE id = ?", memberId);
        ruleSet.delete(jdbc);
    }

    // ── 도우미: 실행 ─────────────────────────────────────────────────

    /** 업무 오류의 코드. 성공이면 null이다. 그 밖의 예외(교착 등)는 테스트를 실패시킨다. */
    private Callable<ErrorCode> outcomeOf(Callable<?> action) {
        return () -> {
            OpenEntityManagerInViewInterceptor openInView = new OpenEntityManagerInViewInterceptor();
            openInView.setEntityManagerFactory(entityManagerFactory);
            WebRequest request = new ServletWebRequest(new MockHttpServletRequest());
            openInView.preHandle(request);
            try {
                action.call();
                return null;
            } catch (CustomException e) {
                return e.getErrorCode();
            } finally {
                openInView.afterCompletion(request, null);
            }
        };
    }

    /** {@code first}가 잠금을 쥔 채 멈춘 사이 {@code second}가 와서 기다리게 한다. 결과는 요청 순서대로다. */
    private List<ErrorCode> inOrder(Callable<?> first, Callable<?> second) throws Exception {
        CountDownLatch locked = threads.gate();
        Answer<?> real = mockingDetails(enrollmentRepository).getMockCreationSettings().getDefaultAnswer();
        AtomicBoolean held = new AtomicBoolean();
        doAnswer(call -> {
            Object result = real.answer(call);
            if (held.compareAndSet(false, true)) {
                locked.countDown();
                awaitLockWait();
            }
            return result;
        }).when(enrollmentRepository).lockForShareByIdIn(any());
        ExecutorService pool = threads.pool(2);
        Future<ErrorCode> a = pool.submit(outcomeOf(first));
        assertThat(locked.await(10, TimeUnit.SECONDS)).as("첫 요청이 잠금을 잡아야 한다").isTrue();
        Future<ErrorCode> b = pool.submit(outcomeOf(second));
        List<ErrorCode> outcomes = new ArrayList<>();
        outcomes.add(a.get(30, TimeUnit.SECONDS));
        outcomes.add(b.get(30, TimeUnit.SECONDS));
        return outcomes;
    }

    /** {@code first}가 할 일을 다 하고 커밋하기 전에 {@code second}가 와서 기다리게 한다. 결과는 요청 순서대로다. */
    private List<ErrorCode> beforeCommit(Callable<?> first, Callable<?> second) throws Exception {
        CountDownLatch done = threads.gate();
        TransactionTemplate readCommitted = new TransactionTemplate(tx.getTransactionManager());
        readCommitted.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        ExecutorService pool = threads.pool(2);
        Future<ErrorCode> a = pool.submit(outcomeOf(() -> readCommitted.execute(status -> {
            try {
                Object result = first.call();
                done.countDown();
                awaitLockWait();
                return result;
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        })));
        assertThat(done.await(10, TimeUnit.SECONDS)).as("첫 요청이 커밋 직전까지 가야 한다").isTrue();
        Future<ErrorCode> b = pool.submit(outcomeOf(second));
        List<ErrorCode> outcomes = new ArrayList<>();
        outcomes.add(a.get(30, TimeUnit.SECONDS));
        outcomes.add(b.get(30, TimeUnit.SECONDS));
        return outcomes;
    }

    /** 순서를 정하지 않고 한꺼번에 보낸다. 결과는 요청 순서대로다. */
    private List<ErrorCode> atOnce(List<Callable<?>> requests) throws Exception {
        CountDownLatch start = threads.gate();
        ExecutorService pool = threads.pool(requests.size());
        List<Future<ErrorCode>> futures = new ArrayList<>();
        for (Callable<?> request : requests) {
            futures.add(pool.submit(() -> {
                start.await();
                return outcomeOf(request).call();
            }));
        }
        start.countDown();
        List<ErrorCode> outcomes = new ArrayList<>();
        for (Future<ErrorCode> future : futures) {
            outcomes.add(future.get(60, TimeUnit.SECONDS));
        }
        return outcomes;
    }

    /** 두 HOST 제출이 모두 사전 검사를 마치고 업로드에 왔을 때 함께 이어 간다. */
    private List<ErrorCode> afterBothUploaded(Callable<?> first, Callable<?> second) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        threads.onClose(barrier::reset);
        doAnswer(call -> barrier.await(10, TimeUnit.SECONDS)).when(s3Service).uploadFile(any(), any(), any(), any());
        ExecutorService pool = threads.pool(2);
        Future<ErrorCode> a = pool.submit(outcomeOf(first));
        Future<ErrorCode> b = pool.submit(outcomeOf(second));
        List<ErrorCode> outcomes = new ArrayList<>();
        outcomes.add(a.get(30, TimeUnit.SECONDS));
        outcomes.add(b.get(30, TimeUnit.SECONDS));
        return outcomes;
    }

    /** 요청이 파일을 올리는 동안 {@code other}가 끝까지 처리되게 한다. */
    private void duringUpload(Callable<?> other) {
        doAnswer(call -> threads.pool(1).submit(other).get(30, TimeUnit.SECONDS))
                .when(s3Service).uploadFile(any(), any(), any(), any());
    }

    /** 행 잠금을 기다리는 트랜잭션이 생길 때까지 기다린다. root 계정으로 봐야 보인다. */
    private static void awaitLockWait() throws SQLException, InterruptedException {
        try (Connection root = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
             Statement statement = root.createStatement()) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < deadline) {
                try (ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM performance_schema.data_lock_waits")) {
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

    // ── 도우미: 요청 ─────────────────────────────────────────────────

    /** 제출하는 계정. 유효 권한은 인증 때처럼 요청마다 계산한다. */
    private Admin host() {
        return tx.execute(status -> em.find(Admin.class, hostId));
    }

    private Callable<StudyLeaderSubmissionResponse> submit(int roundNo, Long version, String heldOn, String status) {
        return () -> {
            Map<String, Object> body = new HashMap<>();
            body.put("version", version);
            body.put("held_on", heldOn);
            body.put("items", List.of(Map.of("enrollment_id", enrollmentId, "study_row", "GENERAL", "status", status)));
            Admin host = host();
            return submissionService.submit(host, effectivePermissions.of(host), studyId, roundNo,
                    SeasonRequests.read(body, StudyLeaderSubmissionRequest.class),
                    List.of(new MockMultipartFile("photo", "photo.png", "image/png", PNG)), null);
        };
    }

    private Callable<?> approve(Long submissionId, long version, boolean overwrite, String reason) {
        return () -> {
            Map<String, Object> body = new HashMap<>();
            body.put("version", version);
            body.put("overwrite", overwrite);
            body.put("reason", reason);
            return approvalService.approve(submissionId, SeasonRequests.read(body, SubmissionApproveRequest.class),
                    ruleSet.adminId(), Set.of(Permission.ATTENDANCE_STUDY_WRITE));
        };
    }

    /** 운영지원팀 직접 입력(ATT-50). 기록이 없는 칸이다. */
    private Callable<?> direct(int roundNo, String heldOn, String status) {
        return direct(roundNo, heldOn, status, null, null);
    }

    private Callable<StudyRecordsResponse> direct(int roundNo, String heldOn, String status, Long recordId,
                                                  Long version) {
        return () -> {
            Map<String, Object> cell = new HashMap<>();
            cell.put("enrollment_id", enrollmentId);
            cell.put("status", status);
            cell.put("record_id", recordId);
            cell.put("version", version);
            cell.put("reason", recordId == null ? null : REASON);
            Map<String, Object> body = new HashMap<>();
            body.put("group_id", studyId);
            body.put("round_no", roundNo);
            body.put("study_row", "GENERAL");
            body.put("held_on", heldOn);
            body.put("cells", List.of(cell));
            return recordService.save(SeasonRequests.read(body, StudyRecordsRequest.class), ruleSet.adminId());
        };
    }

    /** 명단 수정(ATT-21)으로 휴동 시작일을 넣는다. */
    private Callable<?> leave(String leaveOn) {
        return () -> {
            Map<String, Object> body = new HashMap<>();
            body.put("version", longOf("SELECT version FROM member_enrollment WHERE id = ?", enrollmentId));
            body.put("leave_on", leaveOn);
            return rosterService.updateEnrollment(enrollmentId,
                    SeasonRequests.read(body, EnrollmentUpdateRequest.class));
        };
    }

    /** 계획 회차 변경(ATT-32). */
    private Callable<?> plan(int plannedSessions) {
        return () -> {
            Map<String, Object> body = new HashMap<>();
            body.put("version", longOf("SELECT version FROM activity_group WHERE id = ?", studyId));
            body.put("planned_sessions", plannedSessions);
            return groupService.changePlannedSessions(studyId,
                    SeasonRequests.read(body, PlannedSessionsUpdateRequest.class));
        };
    }

    /** 휴강 설정(ATT-09). */
    private Callable<?> voidWeek(int weekNo) {
        Long weekId = longOf("SELECT id FROM season_week WHERE week_no = ? AND activity_season_id = " + seasonId, weekNo);
        return () -> weekService.changeVoid(weekId, true, false);
    }

    // ── 도우미: 확인 ─────────────────────────────────────────────────

    private Long longOf(String sql, Object arg) {
        return jdbc.queryForObject(sql, Long.class, arg);
    }

    /** 회차마다 "회차/진행일/상태/출처". */
    private List<String> records() {
        return jdbc.queryForList("SELECT CONCAT_WS('/', d.round_no, d.held_on, r.status, r.source) FROM study_round d"
                + " LEFT JOIN attendance_session s ON s.study_round_id = d.id"
                + " LEFT JOIN attendance_record r ON r.session_id = s.id WHERE d.group_id = ? ORDER BY d.round_no",
                String.class, studyId);
    }

    /** 제출마다 "회차/상태/version/항목 상태/현재 사진 수". */
    private List<String> submissions() {
        return jdbc.queryForList("SELECT CONCAT_WS('/', s.round_no, s.status, s.version, i.status, (SELECT COUNT(*)"
                + " FROM submission_evidence e WHERE e.submission_id = s.id AND e.replaced_at IS NULL))"
                + " FROM attendance_submission s JOIN submission_item i ON i.submission_id = s.id"
                + " WHERE s.group_id = ? ORDER BY s.round_no", String.class, studyId);
    }

    @Test
    @DisplayName("ATT-71 TC-020 같은 회차 첫 제출 두 건이 겹치면 하나만 저장하고, 나중 요청은 409 OPTIMISTIC_LOCK_CONFLICT이며 올린 파일을 "
            + "지운다")
    void firstSubmitRace() throws Exception {
        List<ErrorCode> outcomes = afterBothUploaded(submit(1, null, "2026-07-22", PRESENT),
                submit(1, null, "2026-07-22", PRESENT));

        assertThat(outcomes).containsExactlyInAnyOrder(null, ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(submissions()).containsExactly("1/PENDING/0/PRESENT/1");
        verify(s3Service, times(1)).deleteFile(any(), any());
    }

    @Test
    @DisplayName("ATT-71 TC-021 서로 다른 회차를 같은 날로 함께 제출해 같은 날 세 번이 되면 하나만 저장하고 나머지는 409 "
            + "STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED다")
    void sameDayRace() throws Exception {
        direct(1, "2026-07-22", PRESENT).call();

        List<ErrorCode> outcomes = afterBothUploaded(submit(2, null, "2026-07-22", PRESENT),
                submit(3, null, "2026-07-22", PRESENT));

        assertThat(outcomes).containsExactlyInAnyOrder(null, ErrorCode.STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED);
        assertThat(submissions()).hasSize(1);
    }

    @Test
    @DisplayName("ATT-71 TC-022 [예외] 재제출이 파일을 올리는 사이 승인이 끝나면 옛 version이라 409 OPTIMISTIC_LOCK_CONFLICT이고, 승인된 "
            + "항목·증빙·기록은 그대로다")
    void approvedWhileUploading() throws Exception {
        Long submissionId = submit(1, null, "2026-07-22", PRESENT).call().submissionId();

        duringUpload(approve(submissionId, 0, false, REASON));
        ErrorCode outcome = outcomeOf(submit(1, 0L, "2026-07-29", ABSENT)).call();

        assertThat(outcome).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(submissions()).containsExactly("1/CONFIRMED/1/PRESENT/1");
        assertThat(records()).containsExactly("1/2026-07-22/PRESENT/SUBMISSION");
    }

    @Test
    @DisplayName("ATT-71 TC-023 [예외] 파일을 올리는 사이 반기 종료가 커밋되면 403 ACCESS_DENIED이고 제출을 만들지 않는다")
    void archivedWhileUploading() throws Exception {
        duringUpload(() -> jdbc.update("UPDATE activity_season SET status = 'ARCHIVED' WHERE id = ?", seasonId));

        assertThat(outcomeOf(submit(1, null, "2026-07-22", PRESENT)).call()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(submissions()).isEmpty();
    }

    @Test
    @DisplayName("ATT-71 TC-024 직접 입력(ATT-50)과 첫 제출이 겹치면 그룹 잠금 순서대로 처리한다. 직접 입력이 먼저면 제출은 그 회차의 정정 "
            + "제출이 되고, 제출이 먼저면 직접 입력은 409 SUBMISSION_PENDING이다")
    void directAndSubmit() throws Exception {
        assertThat(inOrder(direct(1, "2026-07-22", ABSENT), submit(1, null, "2026-07-22", PRESENT)))
                .containsExactly(null, null);
        assertThat(records()).containsExactly("1/2026-07-22/ABSENT_STUDY/DIRECT");

        assertThat(inOrder(submit(2, null, "2026-07-29", PRESENT), direct(2, "2026-07-29", ABSENT)))
                .containsExactly(null, ErrorCode.SUBMISSION_PENDING);
        assertThat(records()).hasSize(1);
        assertThat(submissions()).containsExactly("1/PENDING/0/PRESENT/1", "2/PENDING/0/PRESENT/1");
    }

    @Test
    @DisplayName("ATT-46 TC-042 같은 스터디 제출의 승인 두 건이 겹치면 한 번만 반영한다. 나중 요청은 409 SUBMISSION_NOT_PENDING이고 회차·"
            + "출석부·기록은 하나다")
    void approveTwice() throws Exception {
        Long submissionId = submit(1, null, "2026-07-22", PRESENT).call().submissionId();

        assertThat(inOrder(approve(submissionId, 0, false, REASON), approve(submissionId, 0, false, REASON)))
                .containsExactly(null, ErrorCode.SUBMISSION_NOT_PENDING);
        assertThat(records()).containsExactly("1/2026-07-22/PRESENT/SUBMISSION");
        assertThat(submissions()).containsExactly("1/CONFIRMED/1/PRESENT/1");
    }

    @Test
    @DisplayName("ATT-46 TC-043 승인과 재제출이 겹치면 그룹 잠금 순서대로 처리하고, 나중 요청은 옛 version이라 409 "
            + "OPTIMISTIC_LOCK_CONFLICT다")
    void approveAndResubmit() throws Exception {
        Long first = submit(1, null, "2026-07-22", PRESENT).call().submissionId();
        assertThat(inOrder(approve(first, 0, false, REASON), submit(1, 0L, "2026-07-29", ABSENT)))
                .containsExactly(null, ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

        Long second = submit(2, null, "2026-07-29", PRESENT).call().submissionId();
        assertThat(inOrder(submit(2, 0L, "2026-07-30", ABSENT), approve(second, 0, false, REASON)))
                .containsExactly(null, ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(records()).containsExactly("1/2026-07-22/PRESENT/SUBMISSION");
        assertThat(submissions()).containsExactly("1/CONFIRMED/1/PRESENT/1", "2/PENDING/1/ABSENT_STUDY/1");
    }

    @Test
    @DisplayName("ATT-46 TC-044 [예외] 직접 입력 기록과 다른 제출의 승인을 거부하면 회차 진행일·기록·제출이 모두 그대로다. 덮어쓰면 제출 값과 "
            + "제출한 진행일로 바뀐다")
    void rollbackThenOverwrite() throws Exception {
        direct(1, "2026-07-22", ABSENT).call();
        Long submissionId = submit(1, null, "2026-07-29", PRESENT).call().submissionId();

        assertThat(outcomeOf(approve(submissionId, 0, false, null)).call())
                .isEqualTo(ErrorCode.SESSION_HAS_DIRECT_RECORDS);
        assertThat(outcomeOf(approve(submissionId, 0, true, null)).call()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(records()).containsExactly("1/2026-07-22/ABSENT_STUDY/DIRECT");
        assertThat(submissions()).containsExactly("1/PENDING/0/PRESENT/1");

        assertThat(outcomeOf(approve(submissionId, 0, true, REASON)).call()).isNull();
        assertThat(records()).containsExactly("1/2026-07-29/PRESENT/SUBMISSION");
    }

    @Test
    @DisplayName("ATT-50 TC-015 같은 화면에서 읽은 version으로 진행일 변경 두 건이 겹치면 하나만 반영하고, 나중 요청은 409 "
            + "OPTIMISTIC_LOCK_CONFLICT다. 상태가 같아도 먼저 바꾼 진행일을 덮어쓰지 않는다")
    void changeHeldOnTwice() throws Exception {
        direct(1, "2026-07-22", PRESENT).call();
        Long recordId = longOf("SELECT r.id FROM attendance_record r WHERE r.enrollment_id = ?", enrollmentId);

        assertThat(inOrder(direct(1, "2026-07-23", PRESENT, recordId, 0L),
                direct(1, "2026-07-24", PRESENT, recordId, 0L)))
                .containsExactly(null, ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(records()).containsExactly("1/2026-07-23/PRESENT/DIRECT");
        assertThat(longOf("SELECT version FROM attendance_record WHERE id = ?", recordId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("ATT-46 TC-047 스터디 승인과 그 구성원의 휴동 처리(ATT-21)가 겹치면 등록 잠금 순서대로 처리하고, 어느 쪽이 먼저든 교착 없이 "
            + "둘 다 성공한다")
    void approveAndLeave() throws Exception {
        Long first = submit(1, null, "2026-07-22", PRESENT).call().submissionId();
        assertThat(inOrder(approve(first, 0, false, REASON), leave("2026-08-10"))).containsExactly(null, null);

        Long second = submit(2, null, "2026-07-29", PRESENT).call().submissionId();
        assertThat(beforeCommit(leave("2026-08-11"), approve(second, 0, false, REASON))).containsExactly(null, null);

        assertThat(records()).containsExactly("1/2026-07-22/PRESENT/SUBMISSION", "2/2026-07-29/PRESENT/SUBMISSION");
        assertThat(jdbc.queryForObject("SELECT leave_on FROM member_enrollment WHERE id = ?", String.class,
                enrollmentId)).isEqualTo("2026-08-11");
    }

    @Test
    @DisplayName("ATT-71 TC-025 마지막 회차 첫 제출과 계획 회차를 줄이는 변경(ATT-32)이 겹치면 그룹 잠금 순서대로 처리한다. 제출이 먼저면 변경은 "
            + "409 PLANNED_SESSIONS_BELOW_ROUNDS이고, 변경이 먼저면 제출은 400 INVALID_INPUT_VALUE이며 올린 파일을 지운다")
    void submitAndShrinkPlan() throws Exception {
        plan(9).call();
        assertThat(inOrder(submit(9, null, "2026-07-22", PRESENT), plan(8)))
                .containsExactly(null, ErrorCode.PLANNED_SESSIONS_BELOW_ROUNDS);

        plan(10).call();
        assertThat(beforeCommit(plan(9), submit(10, null, "2026-07-29", PRESENT)))
                .containsExactly(null, ErrorCode.INVALID_INPUT_VALUE);
        assertThat(submissions()).containsExactly("9/PENDING/0/PRESENT/1");
        verify(s3Service, times(1)).deleteFile(any(), any());
    }

    @Test
    @DisplayName("ATT-71 TC-026 멘멘 마지막 회차 제출과 앞 주차 휴강 설정(ATT-09)이 겹치면 반기 잠금 순서대로 처리한다. 제출이 먼저면 휴강은 "
            + "409 SEASON_WEEK_IN_USE이고, 휴강이 먼저면 놓일 주차가 없어진 제출은 저장하지 않고 올린 파일을 지운다")
    void menmenSubmitAndVoidWeek() throws Exception {
        // 1주차부터 시작해 7회차가 방학 마지막 주(7주차)에 놓인다. 마지막 회차라 PDF가 없어도 된다.
        jdbc.update("UPDATE activity_season SET vacation_study_start_on = '2026-07-06' WHERE id = ?", seasonId);
        jdbc.update("UPDATE activity_group SET study_kind = 'MENMEN', track = 'ANALYSIS' WHERE id = ?", studyId);
        jdbc.update("UPDATE member_enrollment SET menmen_joined = 1 WHERE id = ?", enrollmentId);
        Callable<?> submit = () -> {
            Map<String, Object> body = new HashMap<>();
            body.put("version", null);
            body.put("items", List.of(
                    Map.of("enrollment_id", enrollmentId, "study_row", "MENMEN", "status", PRESENT),
                    Map.of("enrollment_id", enrollmentId, "study_row", "CHINBA", "status", PRESENT)));
            Admin host = host();
            return submissionService.submit(host, effectivePermissions.of(host), studyId, 7,
                    SeasonRequests.read(body, StudyLeaderSubmissionRequest.class),
                    List.of(new MockMultipartFile("photo", "photo.png", "image/png", PNG)), null);
        };

        assertThat(inOrder(submit, voidWeek(3))).containsExactly(null, ErrorCode.SEASON_WEEK_IN_USE);
        assertThat(submissions()).containsExactly("7/PENDING/0/PRESENT/1", "7/PENDING/0/PRESENT/1");

        for (String table : List.of("submission_evidence", "submission_item")) {
            jdbc.update("DELETE x FROM " + table + " x JOIN attendance_submission s ON s.id = x.submission_id"
                    + " WHERE s.group_id = ?", studyId);
        }
        jdbc.update("DELETE FROM attendance_submission WHERE group_id = ?", studyId);
        List<ErrorCode> outcomes = beforeCommit(voidWeek(3), submit);
        assertThat(outcomes.getFirst()).isNull();
        assertThat(outcomes.getLast()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(submissions()).isEmpty();
        verify(s3Service, times(1)).deleteFile(any(), any());
    }

    @Test
    @DisplayName("ATT-46 TC-048 승인·재제출·직접 입력·휴동·계획 회차 변경이 한꺼번에 몰려도 교착·500 없이 승인과 재제출 중 하나만 반영한다")
    void burst() throws Exception {
        for (int no = 1; no <= 7; no++) {
            String heldOn = LocalDate.of(2026, 7, 20).plusDays(no).toString();
            Long submissionId = submit(no, null, heldOn, PRESENT).call().submissionId();
            Callable<?> approve = approve(submissionId, 0, false, REASON);
            Callable<?> resubmit = submit(no, 0L, heldOn, ABSENT);

            List<ErrorCode> outcomes = atOnce(List.of(approve, resubmit, direct(no, heldOn, ABSENT),
                    leave("2026-08-" + (10 + no)), plan(7 + no), approve, resubmit));

            assertThat(List.of(0, 1, 5, 6).stream().filter(i -> outcomes.get(i) == null)).as("%d회차", no).hasSize(1);
            assertThat(List.of(outcomes.get(3) == null, outcomes.get(4) == null)).containsOnly(true);
            boolean approved = outcomes.get(0) == null || outcomes.get(5) == null;
            assertThat(submissions().get(no - 1)).isEqualTo(
                    no + (approved ? "/CONFIRMED/1/PRESENT/1" : "/PENDING/1/ABSENT_STUDY/1"));
            assertThat(records().contains(no + "/" + heldOn + "/PRESENT/SUBMISSION")).isEqualTo(approved);
        }
    }

    @Test
    @DisplayName("ATT-46 TC-049 진행일만 바꾸는 승인과, 승인 전 화면에서 온 진행일 정정(ATT-50)이 겹치면 정정은 기다렸다가 409 "
            + "OPTIMISTIC_LOCK_CONFLICT다. 승인한 진행일을 덮어쓰지 않고 직접 입력 기록의 출처는 그대로다")
    void approveNewHeldOnAndStaleCorrection() throws Exception {
        direct(1, "2026-07-31", PRESENT).call();
        Long recordId = longOf("SELECT r.id FROM attendance_record r WHERE r.enrollment_id = ?", enrollmentId);
        Long submissionId = submit(1, null, "2026-07-29", PRESENT).call().submissionId();

        assertThat(inOrder(approve(submissionId, 0, false, REASON),
                direct(1, "2026-07-30", PRESENT, recordId, 0L)))
                .containsExactly(null, ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(records()).containsExactly("1/2026-07-29/PRESENT/DIRECT");
        assertThat(longOf("SELECT version FROM attendance_record WHERE id = ?", recordId)).isEqualTo(1L);

        assertThat(outcomeOf(direct(1, "2026-07-30", PRESENT, recordId, 1L)).call()).isNull();
        assertThat(records()).containsExactly("1/2026-07-30/PRESENT/DIRECT");
    }
}
