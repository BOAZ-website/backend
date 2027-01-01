package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.attendance.SeasonRequests;
import com.boaz.backend.domain.attendance.dto.request.AdvLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.request.AdvRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentUpdateRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupLeaderChangeRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupMembershipRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupUpdateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.SubmissionApproveRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionApproveResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.service.AdvLeaderSubmissionService;
import com.boaz.backend.domain.attendance.service.AdvRecordCommandService;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.attendance.service.GroupCommandService;
import com.boaz.backend.domain.attendance.service.GroupLeaderService;
import com.boaz.backend.domain.attendance.service.GroupMembershipService;
import com.boaz.backend.domain.attendance.service.RequiredScoreRuleKeys;
import com.boaz.backend.domain.attendance.service.RosterCommandService;
import com.boaz.backend.domain.attendance.service.SeasonCommandService;
import com.boaz.backend.domain.attendance.service.SeasonWeekCommandService;
import com.boaz.backend.domain.attendance.service.SubmissionApprovalService;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.exception.GlobalExceptionHandler;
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
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MultipartFile;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

/**
 * HOST 제출(ATT-69)과 운영진 승인(ATT-46)이 서로, 그리고 같은 팀·등록을 바꾸는 다른 쓰기와 겹치는 경우. 모든 요청이 실제로 커밋한다.
 *
 * <p>순서를 정해 겹치게 할 때는 먼저 시작한 요청을 잠금을 잡은 직후 멈춰 두고, 나중 요청이 그 잠금을 기다리는 것을
 * {@code performance_schema.data_lock_waits}로 확인한 뒤 이어 간다({@link AdvRecordConcurrencyTest}와 같은 방식). 한 테스트에서
 * 먼저 시작하는 쪽을 바꿔 두 순서를 모두 본다. 서로 기다리지 않아야 하는 요청(다른 팀)은 두 요청이 같은 지점에서 잠금을 쥔 채
 * 장벽에서 만나게 한 뒤 이어 가, 교착이 없는지 본다. 교착처럼 업무 오류가 아닌 예외는 {@code Future.get}에서 드러나 테스트가
 * 실패한다.
 *
 * <p>S3는 목으로 둔다. 업로드는 트랜잭션 밖에서 하므로, 진 요청이 올린 파일을 지우는지는 목 호출로 본다. TC 번호는 각 기능의 서비스·
 * 컨트롤러 테스트에 이어 매긴다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("리더 제출·승인 동시 쓰기")
class SubmissionConcurrencyTest extends TestcontainersBase {

    private static final String BUCKET = "test-attendance-bucket";
    private static final Set<Permission> ADV_WRITE = Set.of(Permission.ATTENDANCE_ADV_WRITE);
    private static final String REASON = "운영진 확인 후 정정";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 0};

    @Autowired AdvLeaderSubmissionService submissionService;
    @Autowired SubmissionApprovalService approvalService;
    @Autowired AdvRecordCommandService advService;
    @Autowired GroupCommandService groupService;
    @Autowired GroupMembershipService membershipService;
    @Autowired GroupLeaderService leaderService;
    @Autowired RosterCommandService rosterService;
    @Autowired SeasonCommandService seasonService;
    @Autowired SeasonWeekCommandService weekService;
    @Autowired EntityManager em;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired EffectivePermissions effectivePermissions;
    @MockitoBean S3Service s3Service;
    @MockitoSpyBean MemberEnrollmentRepository enrollmentRepository;
    @MockitoSpyBean ActivityGroupRepository groupRepository;
    @MockitoSpyBean SeasonWeekRepository weekRepository;
    @MockitoSpyBean AdminRepository adminRepository;

    private final ConcurrentTestThreads threads = new ConcurrentTestThreads();
    private final List<Long> memberIds = new ArrayList<>();
    private final List<Long> adminIds = new ArrayList<>();
    private CommittedRuleSet ruleSet;
    private CyclicBarrier barrier;
    private Long seasonId;
    private Long reviewerId;

    /** 팀과 그 그룹장(HOST 계정). */
    private record Team(Long id, Long hostId) {
    }

    /** 명세 예시 일정(26-2)에 이름·기수만 바꾼 진행 중(ACTIVE) 반기. 휴강 없음, 1주차부터 리더 입력. 모든 주차가 지났다. */
    @BeforeEach
    void setUp() {
        barrier = new CyclicBarrier(2);
        threads.onClose(barrier::reset);
        given(s3Service.createPresignedGetUrl(any(), any(), any(), any()))
                .willReturn(new S3Service.PresignedUrl("https://s3.example/evidence", OffsetDateTime.now()));
        given(s3Service.exists(any(), any())).willReturn(true);
        tx.executeWithoutResult(status -> ruleSet = CommittedRuleSet.create(em, RequiredScoreRuleKeys.ALL));
        Map<String, Object> body = SeasonRequests.createBody(ruleSet.ruleSetId());
        body.put("name", "34-2");
        body.put("base_term", 88);
        body.put("adv_term", 87);
        body.put("void_week_nos", new ArrayList<>());
        seasonId = seasonService.create(SeasonRequests.read(body, SeasonCreateRequest.class)).id();
        jdbc.update("UPDATE activity_season SET status = 'ACTIVE', adv_leader_entry_from_week_no = 1 WHERE id = ?",
                seasonId);
        reviewerId = admin(memberOf(enroll("운영진", null)), Admin.Role.TEAM, Admin.TeamName.운영지원팀);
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
        for (String table : List.of("submission_evidence", "submission_item")) {
            jdbc.update("DELETE x FROM " + table + " x JOIN attendance_submission s ON s.id = x.submission_id"
                    + " JOIN activity_group g ON g.id = s.group_id WHERE g.activity_season_id = ?", seasonId);
        }
        jdbc.update("DELETE s FROM attendance_submission s JOIN activity_group g ON g.id = s.group_id"
                + " WHERE g.activity_season_id = ?", seasonId);
        for (Long adminId : adminIds) {
            jdbc.update("DELETE FROM admin WHERE id = ?", adminId);
        }
        for (String table : List.of("admin_group_leader", "group_membership", "activity_group", "member_enrollment",
                "season_week", "season_base_weekday", "season_period")) {
            jdbc.update("DELETE FROM " + table + " WHERE activity_season_id = ?", seasonId);
        }
        jdbc.update("DELETE FROM activity_season WHERE id = ?", seasonId);
        for (Long memberId : memberIds) {
            jdbc.update("DELETE FROM member WHERE id = ?", memberId);
        }
        ruleSet.delete(jdbc);
        memberIds.clear();
        adminIds.clear();
    }

    // ── 도우미: 실행 ─────────────────────────────────────────────────

    /** 결과: 성공이면 응답, 업무 오류면 그 예외. 그 밖의 예외(교착 등)는 테스트를 실패시킨다. */
    private record Outcome(Object value, CustomException error) {

        ErrorCode code() {
            return error == null ? null : error.getErrorCode();
        }

        boolean succeeded() {
            return error == null;
        }

        <T> T value(Class<T> type) {
            assertThat(error).as("업무 오류 없이 끝나야 한다").isNull();
            return type.cast(value);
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

    /** 모든 요청이 출발선에 모인 뒤 함께 시작한다. 결과는 요청 순서대로다. */
    private List<Outcome> runAtOnce(List<Callable<?>> requests) throws Exception {
        ExecutorService pool = threads.pool(requests.size());
        CyclicBarrier start = new CyclicBarrier(requests.size());
        threads.onClose(start::reset);
        try {
            List<Future<Outcome>> futures = new ArrayList<>();
            for (Callable<?> request : requests) {
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return outcomeOf(request).call();
                }));
            }
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    private Callable<Outcome> outcomeOf(Callable<?> action) {
        return () -> {
            try {
                return new Outcome(inWebRequest(action), null);
            } catch (CustomException e) {
                return new Outcome(null, e);
            }
        };
    }

    /**
     * 실제 API 요청처럼 요청이 끝날 때까지 영속성 컨텍스트 하나를 쓴다(open-in-view). 서비스를 그냥 부르면 트랜잭션마다 컨텍스트가
     * 새로 생겨, 앞 트랜잭션에서 읽은 옛 엔티티를 잠근 뒤에 다시 받는 문제가 드러나지 않는다.
     */
    private <T> T inWebRequest(Callable<T> action) throws Exception {
        OpenEntityManagerInViewInterceptor openInView = new OpenEntityManagerInViewInterceptor();
        openInView.setEntityManagerFactory(entityManagerFactory);
        WebRequest request = new ServletWebRequest(new MockHttpServletRequest());
        openInView.preHandle(request);
        try {
            return action.call();
        } finally {
            openInView.afterCompletion(request, null);
        }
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

    /**
     * 승인·제출·직접 입력이 반기·그룹·제출(제출·승인)을 잠그고 항목의 등록을 공유 잠금한 직후 멈추게 한다. 셋 다 그룹을 배타 잠금한
     * 뒤 등록을 잠그므로, 같은 그룹을 쓰는 다른 요청은 그룹 잠금에서 기다린다.
     */
    private CountDownLatch holdAfterRosterLock() {
        CountDownLatch locked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, locked)).when(enrollmentRepository).lockForShareByIdIn(any());
        return locked;
    }

    /** 그룹을 배타 잠금하는 첫 요청이 그룹 잠금을 잡은 직후 멈추게 한다. */
    private CountDownLatch holdAfterGroupLock() {
        CountDownLatch locked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(groupRepository, locked)).when(groupRepository).findByIdForUpdate(anyLong());
        return locked;
    }

    /** 등록을 배타 잠금하는 첫 요청(명단 수정·취소)이 등록 잠금을 잡은 직후 멈추게 한다. */
    private CountDownLatch holdAfterEnrollmentLock() {
        CountDownLatch locked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, locked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        return locked;
    }

    /** 두 요청이 각자 처음 등록을 공유 잠금한 직후 장벽에서 만나게 한다. 둘 다 잠금을 쥔 채 다음 잠금으로 넘어간다. */
    private void meetAfterRosterLock() {
        Answer<?> real = mockingDetails(enrollmentRepository).getMockCreationSettings().getDefaultAnswer();
        ThreadLocal<Boolean> met = ThreadLocal.withInitial(() -> false);
        doAnswer(inv -> {
            Object result = real.answer(inv);
            if (!met.get()) {
                met.set(true);
                barrier.await(10, TimeUnit.SECONDS);
            }
            return result;
        }).when(enrollmentRepository).lockForShareByIdIn(any());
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

    /**
     * 이 요청을 InnoDB 교착의 희생자로 만든다. 다른 연결이 제출 행을 먼저 잠그고, 요청이 그룹을 잠근 채 제출 행을 기다리면 그
     * 연결이 그룹 잠금을 요청해 순환 대기를 만든다. InnoDB는 바꾼 행이 적은 쪽을 되돌리므로, 다른 연결은 주차 행을 미리 여러 개 바꿔
     * 둔다. 운영 코드는 잠금 순서를 지켜 이런 순환이 없으니 순서를 어긴 다른 트랜잭션을 흉내 낸 것이다. 바꾼 값은 모두 롤백한다.
     */
    private Throwable deadlockVictim(Team team, Long submissionId, Callable<?> request) throws Exception {
        ExecutorService pool = threads.pool(1);
        try (Connection other = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(),
                MYSQL.getPassword()); Statement statement = other.createStatement()) {
            other.setAutoCommit(false);
            statement.executeUpdate("UPDATE season_week SET is_void = NOT is_void WHERE activity_season_id = " + seasonId);
            statement.executeQuery("SELECT id FROM attendance_submission WHERE id = " + submissionId + " FOR UPDATE")
                    .close();
            Future<?> pending = pool.submit(() -> inWebRequest(request));
            awaitLockWait();
            statement.executeQuery("SELECT id FROM activity_group WHERE id = " + team.id() + " FOR UPDATE").close();
            Throwable failure = catchThrowable(() -> pending.get(30, TimeUnit.SECONDS));
            other.rollback();
            return failure == null ? null : failure.getCause();
        } finally {
            pool.shutdownNow();
        }
    }

    /** 교착으로 되돌려진 요청의 응답은 409 {@code CONCURRENT_REQUEST_CONFLICT}다. */
    private static void assertDeadlockIs409(Throwable failure) {
        assertThat(failure).isInstanceOfSatisfying(PessimisticLockingFailureException.class, e -> {
            assertThat(e.getMostSpecificCause()).isInstanceOfSatisfying(SQLException.class,
                    sql -> assertThat(sql.getErrorCode()).as("ER_LOCK_DEADLOCK").isEqualTo(1213));
            var response = new GlobalExceptionHandler().handlePessimisticLockingFailure(e);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(response.getBody().getErrorCode()).isEqualTo("CONCURRENT_REQUEST_CONFLICT");
        });
    }

    /** 요청이 사전 검사를 통과하고 파일을 올리는 동안 다른 요청이 끝까지 처리되게 한다. */
    private void duringUpload(Callable<?> other) {
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(call -> {
            if (first.getAndSet(false)) {
                ExecutorService pool = threads.pool(1);
                try {
                    pool.submit(other).get(30, TimeUnit.SECONDS);
                } finally {
                    pool.shutdownNow();
                }
            }
            return null;
        }).when(s3Service).uploadFile(any(), any(), any(), any());
    }

    /** 반기 행을 배타 잠금하고 종료(ARCHIVED)로 바꾸는 트랜잭션이 커밋하기 전에 요청이 와서 기다리게 한다. */
    private Outcome whileSeasonArchives(Callable<?> request) throws Exception {
        ExecutorService pool = threads.pool(1);
        try (Connection other = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(),
                MYSQL.getPassword()); Statement statement = other.createStatement()) {
            other.setAutoCommit(false);
            statement.executeUpdate("UPDATE activity_season SET status = 'ARCHIVED' WHERE id = " + seasonId);
            Future<Outcome> pending = pool.submit(outcomeOf(request));
            awaitLockWait();
            other.commit();
            return pending.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    // ── 도우미: 준비 ─────────────────────────────────────────────────

    private Member member(String name, Track track) {
        Member member = Member.builder().term(87).track(track).name(name).status(Member.Status.ACTIVE).build();
        em.persist(member);
        memberIds.add(member.getId());
        return member;
    }

    /** 커밋한 회원과 이 반기 ADV 등록. 본래 부문은 분석이다. */
    private Long enroll(String name, Track parallel) {
        return tx.execute(status -> {
            MemberEnrollment enrollment = MemberEnrollment.builder().memberId(member(name, Track.ANALYSIS).getId())
                    .activitySeasonId(seasonId).seasonRole(SeasonRole.ADV).menmenJoined(true)
                    .parallelTrack(parallel).build();
            em.persist(enrollment);
            return enrollment.getId();
        });
    }

    private Long memberOf(Long enrollmentId) {
        return jdbc.queryForObject("SELECT member_id FROM member_enrollment WHERE id = ?", Long.class, enrollmentId);
    }

    private Long admin(Long memberId, Admin.Role role, Admin.TeamName teamName) {
        Long id = tx.execute(status -> {
            Admin admin = Admin.builder()
                    .username("sub_conc_" + memberId).password("{noop}pw").role(role)
                    .name("계정" + memberId).track(Track.ANALYSIS).term(87).teamName(teamName)
                    .memberId(memberId).build();
            em.persist(admin);
            return admin.getId();
        });
        adminIds.add(id);
        return id;
    }

    /** 커밋한 ADV 팀. {@code leader}가 그룹장이자 구성원이고, 그 회원의 HOST 계정을 만든다. */
    private Team team(String name, Track track, Long leader, Long... members) {
        Long teamId = tx.execute(status -> {
            ActivityGroup team = ActivityGroup.builder().activitySeasonId(seasonId)
                    .groupType(ActivityGroup.GroupType.ADV_TEAM).name(name).track(track).build();
            em.persist(team);
            List<Long> all = new ArrayList<>(List.of(leader));
            all.addAll(List.of(members));
            for (Long enrollmentId : all) {
                em.persist(GroupMembership.builder().groupId(team.getId()).enrollmentId(enrollmentId)
                        .activitySeasonId(seasonId).build());
            }
            em.persist(AdminGroupLeader.builder().groupId(team.getId()).enrollmentId(leader)
                    .activitySeasonId(seasonId).assignedAt(LocalDateTime.now()).build());
            return team.getId();
        });
        return new Team(teamId, admin(memberOf(leader), Admin.Role.HOST, Admin.TeamName.그룹리더));
    }

    private Long weekId(int weekNo) {
        return jdbc.queryForObject("SELECT id FROM season_week WHERE activity_season_id = ? AND week_no = ?",
                Long.class, seasonId, weekNo);
    }

    private static Map<Long, Status> items(Object... pairs) {
        Map<Long, Status> items = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            items.put((Long) pairs[i], (Status) pairs[i + 1]);
        }
        return items;
    }

    // ── 도우미: 요청 ─────────────────────────────────────────────────

    /** HOST 제출·재제출(ATT-69). 사진 하나를 함께 올린다. */
    private Callable<AdvLeaderSubmissionResponse> submit(Team team, int weekNo, Long version, Map<Long, Status> items) {
        return () -> {
            Map<String, Object> body = new HashMap<>();
            body.put("version", version);
            List<Map<String, Object>> list = new ArrayList<>();
            items.forEach((enrollmentId, status) -> list.add(Map.of("enrollment_id", enrollmentId,
                    "status", status.name())));
            body.put("items", list);
            List<MultipartFile> photo = List.of(new MockMultipartFile("photo", "photo.png", "image/png", PNG));
            Admin host = tx.execute(status -> em.find(Admin.class, team.hostId()));
            return submissionService.submit(host, effectivePermissions.of(host), team.id(), weekId(weekNo),
                    SeasonRequests.read(body, AdvLeaderSubmissionRequest.class), photo, null);
        };
    }

    private AdvLeaderSubmissionResponse submitNow(Team team, int weekNo, Long version, Map<Long, Status> items)
            throws Exception {
        return submit(team, weekNo, version, items).call();
    }

    /** 운영진 승인(ATT-46). */
    private Callable<SubmissionApproveResponse> approve(Long submissionId, long version, boolean overwrite,
                                                        String reason) {
        return () -> {
            Map<String, Object> body = new HashMap<>();
            body.put("version", version);
            body.put("overwrite", overwrite);
            body.put("reason", reason);
            return approvalService.approve(submissionId, SeasonRequests.read(body, SubmissionApproveRequest.class),
                    reviewerId, ADV_WRITE);
        };
    }

    private Callable<SubmissionApproveResponse> approve(Long submissionId, long version) {
        return approve(submissionId, version, false, null);
    }

    /** 운영지원팀 ADV 직접 입력(ATT-42) 한 칸. {@code recordId}·{@code version}이 null이면 새 칸이다. */
    private Callable<AdvRecordsResponse> direct(Team team, int weekNo, Long enrollmentId, Status status, Long recordId,
                                                Long version, String reason) {
        return () -> {
            BaseRecordsRequest.Cell cell = new BaseRecordsRequest.Cell();
            ReflectionTestUtils.setField(cell, "enrollmentId", enrollmentId);
            ReflectionTestUtils.setField(cell, "status", JsonNullable.of(status));
            ReflectionTestUtils.setField(cell, "recordId", JsonNullable.of(recordId));
            ReflectionTestUtils.setField(cell, "version", JsonNullable.of(version));
            ReflectionTestUtils.setField(cell, "reason", reason);
            AdvRecordsRequest request = new AdvRecordsRequest();
            ReflectionTestUtils.setField(request, "weekId", weekId(weekNo));
            ReflectionTestUtils.setField(request, "groupId", team.id());
            ReflectionTestUtils.setField(request, "cells", List.of(cell));
            return advService.save(request, reviewerId);
        };
    }

    private Callable<?> assign(Long groupId, Long enrollmentId) {
        return () -> membershipService.assign(groupId, membership(groupId, enrollmentId));
    }

    private Callable<?> release(Long groupId, Long enrollmentId) {
        return () -> membershipService.release(groupId, membership(groupId, enrollmentId));
    }

    private GroupMembershipRequest membership(Long groupId, Long enrollmentId) {
        Map<String, Object> body = new HashMap<>();
        body.put("enrollment_id", enrollmentId);
        body.put("version", groupVersion(groupId));
        return SeasonRequests.read(body, GroupMembershipRequest.class);
    }

    private Callable<?> changeTrack(Long groupId, Track track) {
        return () -> {
            Map<String, Object> body = new HashMap<>();
            body.put("version", groupVersion(groupId));
            body.put("track", track.name());
            return groupService.update(groupId, SeasonRequests.read(body, GroupUpdateRequest.class));
        };
    }

    private Callable<?> dropParallelTrack(Long enrollmentId) {
        return () -> {
            EnrollmentUpdateRequest request = new EnrollmentUpdateRequest();
            ReflectionTestUtils.setField(request, "version", enrollmentVersion(enrollmentId));
            ReflectionTestUtils.setField(request, "parallelTrack", JsonNullable.of(null));
            return rosterService.updateEnrollment(enrollmentId, request);
        };
    }

    /** 휴동 여부 변경(ATT-21). */
    private Callable<?> changeLeave(Long enrollmentId, boolean onLeave) {
        return () -> {
            EnrollmentUpdateRequest request = new EnrollmentUpdateRequest();
            ReflectionTestUtils.setField(request, "version", enrollmentVersion(enrollmentId));
            ReflectionTestUtils.setField(request, "isOnLeave", JsonNullable.of(onLeave));
            return rosterService.updateEnrollment(enrollmentId, request);
        };
    }

    private Callable<?> cancel(Long enrollmentId) {
        return () -> {
            rosterService.cancelEnrollment(enrollmentId, enrollmentVersion(enrollmentId));
            return null;
        };
    }

    private Callable<?> deleteGroup(Long groupId) {
        return () -> {
            groupService.delete(groupId, groupVersion(groupId));
            return null;
        };
    }

    private Callable<?> changeLeader(Long groupId, Long enrollmentId) {
        return () -> {
            Map<String, Object> body = new HashMap<>();
            body.put("enrollment_id", enrollmentId);
            body.put("version", groupVersion(groupId));
            return leaderService.change(groupId, SeasonRequests.read(body, GroupLeaderChangeRequest.class));
        };
    }

    private Callable<?> voidWeek(int weekNo) {
        return () -> weekService.changeVoid(weekId(weekNo), true, false);
    }

    // ── 도우미: 확인 ─────────────────────────────────────────────────

    private Long groupVersion(Long groupId) {
        return jdbc.queryForObject("SELECT version FROM activity_group WHERE id = ?", Long.class, groupId);
    }

    private Long enrollmentVersion(Long enrollmentId) {
        return jdbc.queryForObject("SELECT version FROM member_enrollment WHERE id = ?", Long.class, enrollmentId);
    }

    private String submissionStatus(Long submissionId) {
        return jdbc.queryForObject("SELECT status FROM attendance_submission WHERE id = ?", String.class, submissionId);
    }

    private Long submissionVersion(Long submissionId) {
        return jdbc.queryForObject("SELECT version FROM attendance_submission WHERE id = ?", Long.class, submissionId);
    }

    /** 팀·주차 ADV 출석부의 기록. 등록 id → "상태/출처". */
    private Map<Long, String> records(Team team, int weekNo) {
        Map<Long, String> records = new HashMap<>();
        jdbc.query("SELECT r.enrollment_id, r.status, r.source FROM attendance_record r"
                        + " JOIN attendance_session s ON s.id = r.session_id"
                        + " WHERE s.group_id = ? AND s.week_id = ? AND s.activity_type = 'ADV'",
                rs -> {
                    records.put(rs.getLong(1), rs.getString(2) + "/" + rs.getString(3));
                }, team.id(), weekId(weekNo));
        return records;
    }

    private Long recordId(Team team, int weekNo, Long enrollmentId) {
        return jdbc.queryForObject("SELECT r.id FROM attendance_record r JOIN attendance_session s ON s.id = r.session_id"
                + " WHERE s.group_id = ? AND s.week_id = ? AND r.enrollment_id = ?", Long.class, team.id(),
                weekId(weekNo), enrollmentId);
    }

    private int sessions(Team team, int weekNo) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM attendance_session WHERE group_id = ? AND week_id = ?",
                Integer.class, team.id(), weekId(weekNo));
    }

    /** 팀·주차 출석부 기록의 이력 동작 목록(이력 id 순). */
    private List<String> history(Team team, int weekNo) {
        return jdbc.queryForList("SELECT h.action FROM attendance_record_history h"
                + " JOIN attendance_session s ON s.id = h.session_id WHERE s.group_id = ? AND s.week_id = ?"
                + " ORDER BY h.id", String.class, team.id(), weekId(weekNo));
    }

    /** 제출에 저장된 항목. 등록 id → 상태. */
    private Map<Long, Status> submittedItems(Long submissionId) {
        Map<Long, Status> items = new HashMap<>();
        jdbc.query("SELECT enrollment_id, status FROM submission_item WHERE submission_id = ?", rs -> {
            items.put(rs.getLong(1), Status.valueOf(rs.getString(2)));
        }, submissionId);
        return items;
    }

    private List<String> currentEvidenceKeys(Long submissionId) {
        return jdbc.queryForList("SELECT s3_key FROM submission_evidence WHERE submission_id = ? AND replaced_at IS NULL",
                String.class, submissionId);
    }

    private List<Long> membersOf(Team team) {
        return jdbc.queryForList("SELECT enrollment_id FROM group_membership WHERE group_id = ? ORDER BY enrollment_id",
                Long.class, team.id());
    }

    private int submissions(Team team) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM attendance_submission WHERE group_id = ?", Integer.class,
                team.id());
    }

    /** 이 팀에 올린 파일을 모두 지웠는지(DB에 남은 증빙이 없을 때). */
    private void verifyUploadsDeleted(Team team) {
        String prefix = "adv/" + team.id() + "/";
        List<String> uploaded = uploadedKeys().stream().filter(key -> key.startsWith(prefix)).toList();
        assertThat(uploaded).isNotEmpty();
        uploaded.forEach(key -> verify(s3Service).deleteFile(BUCKET, key));
    }

    private List<String> uploadedKeys() {
        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(s3Service, atLeastOnce()).uploadFile(eq(BUCKET), keys.capture(), any(), anyString());
        return keys.getAllValues();
    }

    // ── ATT-69 제출 ─────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-69 TC-022 같은 팀·주차 첫 제출 두 건이 사전 검사를 모두 통과한 뒤 겹치면 그룹 잠금으로 줄 서 제출은 하나만 생긴다. 나중 "
            + "요청은 먼저 생긴 제출의 version을 보고 409 OPTIMISTIC_LOCK_CONFLICT이고, 자기가 올린 파일을 지운다")
    void firstSubmitRace() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        // 두 요청이 모두 사전 검사를 마치고 업로드에 와 있을 때 함께 이어 간다.
        doAnswer(inv -> {
            barrier.await(10, TimeUnit.SECONDS);
            return null;
        }).when(s3Service).uploadFile(any(), any(), any(), any());

        List<Outcome> outcomes = runConcurrently(submit(team, 2, null, items(minsu, Status.PRESENT, jihun, Status.LATE)),
                submit(team, 2, null, items(minsu, Status.REMOTE, jihun, Status.REMOTE)));

        assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
        assertThat(outcomes).filteredOn(o -> !o.succeeded()).extracting(Outcome::code)
                .containsExactly(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        AdvLeaderSubmissionResponse winner = outcomes.stream().filter(Outcome::succeeded).findFirst().orElseThrow()
                .value(AdvLeaderSubmissionResponse.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance_submission WHERE group_id = ?", Integer.class,
                team.id())).isEqualTo(1);
        assertThat(submissionVersion(winner.submissionId())).isZero();
        List<String> uploaded = uploadedKeys();
        assertThat(uploaded).hasSize(2);
        List<String> kept = currentEvidenceKeys(winner.submissionId());
        assertThat(kept).hasSize(1);
        String lost = uploaded.stream().filter(key -> !kept.contains(key)).findFirst().orElseThrow();
        verify(s3Service).deleteFile(BUCKET, lost);
        verify(s3Service, never()).deleteFile(BUCKET, kept.get(0));
    }

    @Test
    @DisplayName("ATT-69 TC-023 같은 version으로 재제출 두 건이 겹치면 하나만 반영해 version이 1 오르고, 나중 요청은 409 "
            + "OPTIMISTIC_LOCK_CONFLICT로 항목·증빙을 바꾸지 않고 올린 파일을 지운다. 현재 사진은 이긴 요청의 파일 하나다")
    void resubmitRace() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT, jihun, Status.PRESENT))
                .submissionId();
        String firstPhoto = currentEvidenceKeys(submissionId).get(0);
        doAnswer(inv -> {
            barrier.await(10, TimeUnit.SECONDS);
            return null;
        }).when(s3Service).uploadFile(any(), any(), any(), any());

        List<Outcome> outcomes = runConcurrently(submit(team, 2, 0L, items(minsu, Status.LATE, jihun, Status.LATE)),
                submit(team, 2, 0L, items(minsu, Status.REMOTE, jihun, Status.REMOTE)));

        assertThat(outcomes).extracting(Outcome::code).containsExactlyInAnyOrder(null, ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(submissionVersion(submissionId)).isEqualTo(1L);
        List<String> statuses = jdbc.queryForList("SELECT DISTINCT status FROM submission_item WHERE submission_id = ?",
                String.class, submissionId);
        assertThat(statuses).hasSize(1).first().isIn("LATE", "REMOTE");
        List<String> current = currentEvidenceKeys(submissionId);
        assertThat(current).hasSize(1).doesNotContain(firstPhoto);
        List<String> uploaded = uploadedKeys().stream().filter(key -> !key.equals(firstPhoto)).toList();
        String lost = uploaded.stream().filter(key -> !current.contains(key)).findFirst().orElseThrow();
        verify(s3Service).deleteFile(BUCKET, lost);
        // 교체된 첫 사진은 검토 이력용으로 남긴다.
        verify(s3Service, never()).deleteFile(BUCKET, firstPhoto);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM submission_evidence WHERE submission_id = ?",
                Integer.class, submissionId)).isEqualTo(2);
    }

    // ── ATT-69 제출과 그룹·명단·주차를 바꾸는 쓰기 ───────────────────

    @Test
    @DisplayName("ATT-69 TC-024 제출과 같은 주차 휴강 변경(ATT-09)이 겹치면 반기 잠금 순서대로 처리하고, 어느 쪽이 먼저든 둘 다 성공한다"
            + "(휴강 주차는 바로 앞 ADV 활동 주차 번호로 리더 입력 구간을 본다)")
    void submitAndVoidWeek() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);

        CountDownLatch voidLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(weekRepository, voidLocked)).when(weekRepository).findBySeasonForUpdate(anyLong());
        List<Outcome> voidFirst = runConcurrently(voidWeek(2),
                after(voidLocked, submit(team, 2, null, items(minsu, Status.PRESENT))));

        CountDownLatch submitLocked = holdAfterRosterLock();
        List<Outcome> submitFirst = runConcurrently(submit(team, 3, null, items(minsu, Status.PRESENT)),
                after(submitLocked, voidWeek(3)));

        assertThat(voidFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(submitFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(submissions(team)).isEqualTo(2);
    }

    @Test
    @DisplayName("ATT-69 TC-025 제출과 그 제출에 든 회원의 해제(ATT-30)가 겹치면 그룹 잠금 순서대로 처리한다. 해제가 먼저면 제출은 "
            + "400 SUBMISSION_ITEM_NOT_MEMBER이고 올린 파일을 지운다. 제출이 먼저면 해제는 409 GROUP_HAS_PENDING_SUBMISSIONS")
    void submitAndRelease() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Long haneul = enroll("정하늘", null);
        Long seoyeon = enroll("이서연", null);
        Team first = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Team second = team("ADV 2팀", Track.ANALYSIS, haneul, seoyeon);

        CountDownLatch releaseLocked = holdAfterGroupLock();
        List<Outcome> releaseFirst = runConcurrently(release(first.id(), jihun),
                after(releaseLocked, submit(first, 2, null, items(minsu, Status.PRESENT, jihun, Status.LATE))));

        CountDownLatch submitLocked = holdAfterRosterLock();
        List<Outcome> submitFirst = runConcurrently(
                submit(second, 2, null, items(haneul, Status.PRESENT, seoyeon, Status.LATE)),
                after(submitLocked, release(second.id(), seoyeon)));

        assertThat(releaseFirst.get(0).succeeded()).isTrue();
        assertThat(releaseFirst.get(1).code()).isEqualTo(ErrorCode.SUBMISSION_ITEM_NOT_MEMBER);
        assertThat(submissions(first)).isZero();
        verifyUploadsDeleted(first);
        assertThat(submitFirst.get(0).succeeded()).isTrue();
        assertThat(submitFirst.get(1).code()).isEqualTo(ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS);
        assertThat(membersOf(second)).containsExactly(haneul, seoyeon);
    }

    @Test
    @DisplayName("ATT-69 TC-026 제출과 그룹장 교체(ATT-31)가 겹치면 그룹 잠금 순서대로 처리한다. 교체가 먼저면 이전 그룹장의 제출은 "
            + "403 ACCESS_DENIED이고 올린 파일을 지운다. 제출이 먼저면 교체는 성공하고 제출은 PENDING으로 남는다")
    void submitAndLeaderChange() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Long haneul = enroll("정하늘", null);
        Long seoyeon = enroll("이서연", null);
        Team first = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Team second = team("ADV 2팀", Track.ANALYSIS, haneul, seoyeon);

        CountDownLatch changeLocked = holdAfterGroupLock();
        List<Outcome> changeFirst = runConcurrently(changeLeader(first.id(), jihun),
                after(changeLocked, submit(first, 2, null, items(minsu, Status.PRESENT, jihun, Status.PRESENT))));

        CountDownLatch submitLocked = holdAfterRosterLock();
        List<Outcome> submitFirst = runConcurrently(
                submit(second, 2, null, items(haneul, Status.PRESENT, seoyeon, Status.PRESENT)),
                after(submitLocked, changeLeader(second.id(), seoyeon)));

        assertThat(changeFirst.get(0).succeeded()).isTrue();
        assertThat(changeFirst.get(1).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(submissions(first)).isZero();
        verifyUploadsDeleted(first);
        assertThat(submitFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(jdbc.queryForObject("SELECT status FROM attendance_submission WHERE group_id = ?", String.class,
                second.id())).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("ATT-69 TC-027 첫 제출과 그 제출에 든 병행 회원의 병행 부문 삭제(ATT-21)가 겹치면 등록 잠금 순서대로 처리한다. 명단 "
            + "수정이 먼저면 둘 다 성공한다. 제출이 먼저면 명단 수정은 그 부문 제출 항목을 보고 409 ENROLLMENT_IN_USE")
    void firstSubmitAndParallelTrackChange() throws Exception {
        Long minsu = enroll("김민수", null);
        Long parallel1 = enroll("최유진", Track.ENGINEERING);
        Long haneul = enroll("정하늘", null);
        Long parallel2 = enroll("한지민", Track.ENGINEERING);
        Team first = team("ADV 1팀", Track.ENGINEERING, minsu, parallel1);
        Team second = team("ADV 2팀", Track.ENGINEERING, haneul, parallel2);

        CountDownLatch updateLocked = holdAfterEnrollmentLock();
        List<Outcome> updateFirst = runConcurrently(dropParallelTrack(parallel1),
                after(updateLocked, submit(first, 2, null, items(minsu, Status.PRESENT, parallel1, Status.PRESENT))));

        CountDownLatch submitLocked = holdAfterRosterLock();
        List<Outcome> submitFirst = runConcurrently(
                submit(second, 2, null, items(haneul, Status.PRESENT, parallel2, Status.PRESENT)),
                after(submitLocked, dropParallelTrack(parallel2)));

        assertThat(updateFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(submitFirst.get(0).succeeded()).isTrue();
        assertThat(submitFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(jdbc.queryForObject("SELECT parallel_track FROM member_enrollment WHERE id = ?", String.class,
                parallel2)).isEqualTo("ENGINEERING");
    }

    @Test
    @DisplayName("ATT-69 TC-028 첫 제출과 그 제출에 든 회원의 등록 취소(ATT-22)가 겹치면 등록 잠금 순서대로 처리한다. 취소가 먼저면 소속이 "
            + "지워져 제출은 400 SUBMISSION_ITEM_NOT_MEMBER이고 올린 파일을 지운다. 제출이 먼저면 취소는 409 ENROLLMENT_IN_USE")
    void firstSubmitAndCancel() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Long haneul = enroll("정하늘", null);
        Long seoyeon = enroll("이서연", null);
        Team first = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Team second = team("ADV 2팀", Track.ANALYSIS, haneul, seoyeon);

        CountDownLatch cancelLocked = holdAfterEnrollmentLock();
        List<Outcome> cancelFirst = runConcurrently(cancel(jihun),
                after(cancelLocked, submit(first, 2, null, items(minsu, Status.PRESENT, jihun, Status.PRESENT))));

        CountDownLatch submitLocked = holdAfterRosterLock();
        List<Outcome> submitFirst = runConcurrently(
                submit(second, 2, null, items(haneul, Status.PRESENT, seoyeon, Status.PRESENT)),
                after(submitLocked, cancel(seoyeon)));

        assertThat(cancelFirst.get(0).succeeded()).isTrue();
        assertThat(cancelFirst.get(1).code()).isEqualTo(ErrorCode.SUBMISSION_ITEM_NOT_MEMBER);
        assertThat(submissions(first)).isZero();
        verifyUploadsDeleted(first);
        assertThat(submitFirst.get(0).succeeded()).isTrue();
        assertThat(submitFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(membersOf(second)).containsExactly(haneul, seoyeon);
    }

    @Test
    @DisplayName("ATT-69 TC-029 첫 제출과 그룹 부문 변경(ATT-27)이 겹치면 그룹 잠금 순서대로 처리한다. 부문 변경이 먼저면 둘 다 성공한다. "
            + "제출이 먼저면 부문 변경은 409 GROUP_IN_USE")
    void firstSubmitAndTrackChange() throws Exception {
        Long minsu = enroll("김민수", null);
        Long haneul = enroll("정하늘", null);
        Team first = team("ADV 1팀", Track.ENGINEERING, minsu);
        Team second = team("ADV 2팀", Track.ENGINEERING, haneul);

        CountDownLatch updateLocked = holdAfterGroupLock();
        List<Outcome> updateFirst = runConcurrently(changeTrack(first.id(), Track.ANALYSIS),
                after(updateLocked, submit(first, 2, null, items(minsu, Status.PRESENT))));

        CountDownLatch submitLocked = holdAfterRosterLock();
        List<Outcome> submitFirst = runConcurrently(submit(second, 2, null, items(haneul, Status.PRESENT)),
                after(submitLocked, changeTrack(second.id(), Track.ANALYSIS)));

        assertThat(updateFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(submitFirst.get(0).succeeded()).isTrue();
        assertThat(submitFirst.get(1).code()).isEqualTo(ErrorCode.GROUP_IN_USE);
        assertThat(jdbc.queryForList("SELECT track FROM activity_group WHERE id IN (?, ?) ORDER BY id", String.class,
                first.id(), second.id())).containsExactly("ANALYSIS", "ENGINEERING");
    }

    @Test
    @DisplayName("ATT-69 TC-030 첫 제출과 그룹 삭제(ATT-28)가 겹치면 그룹 잠금 순서대로 처리한다. 삭제가 먼저면 제출은 403 ACCESS_DENIED이고 "
            + "올린 파일을 지운다. 제출이 먼저면 삭제는 409 GROUP_HAS_PENDING_SUBMISSIONS")
    void firstSubmitAndDelete() throws Exception {
        Long minsu = enroll("김민수", null);
        Long haneul = enroll("정하늘", null);
        Team first = team("ADV 1팀", Track.ENGINEERING, minsu);
        Team second = team("ADV 2팀", Track.ANALYSIS, haneul);

        CountDownLatch deleteLocked = holdAfterGroupLock();
        List<Outcome> deleteFirst = runConcurrently(deleteGroup(first.id()),
                after(deleteLocked, submit(first, 2, null, items(minsu, Status.PRESENT))));

        CountDownLatch submitLocked = holdAfterRosterLock();
        List<Outcome> submitFirst = runConcurrently(submit(second, 2, null, items(haneul, Status.PRESENT)),
                after(submitLocked, deleteGroup(second.id())));

        assertThat(deleteFirst.get(0).succeeded()).isTrue();
        assertThat(deleteFirst.get(1).code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(submissions(first)).isZero();
        verifyUploadsDeleted(first);
        assertThat(submitFirst.get(0).succeeded()).isTrue();
        assertThat(submitFirst.get(1).code()).isEqualTo(ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS);
        assertThat(jdbc.queryForObject("SELECT deleted_at IS NULL FROM activity_group WHERE id = ?", Boolean.class,
                second.id())).isTrue();
    }

    @Test
    @DisplayName("ATT-69 TC-031 첫 제출과 같은 팀 구성원 배정(ATT-29)이 겹치면 그룹 잠금 순서대로 처리한다. 배정이 먼저면 제출은 "
            + "기다렸다가 성공한다. 오늘 배정한 팀원은 지난 주차의 대상이 아니라, 넣어서 재제출하면 400 INVALID_INPUT_VALUE다. 제출이 먼저면 "
            + "배정은 409 GROUP_HAS_PENDING_SUBMISSIONS")
    void firstSubmitAndAssign() throws Exception {
        Long minsu = enroll("김민수", null);
        Long haneul = enroll("정하늘", null);
        Long newcomer1 = enroll("이서연", null);
        Long newcomer2 = enroll("한지민", null);
        Team first = team("ADV 1팀", Track.ENGINEERING, minsu);
        Team second = team("ADV 2팀", Track.ANALYSIS, haneul);

        CountDownLatch assignLocked = holdAfterGroupLock();
        List<Outcome> assignFirst = runConcurrently(assign(first.id(), newcomer1),
                after(assignLocked, submit(first, 2, null, items(minsu, Status.PRESENT))));

        CountDownLatch submitLocked = holdAfterRosterLock();
        List<Outcome> submitFirst = runConcurrently(submit(second, 2, null, items(haneul, Status.PRESENT)),
                after(submitLocked, assign(second.id(), newcomer2)));

        assertThat(assignFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(membersOf(first)).containsExactly(minsu, newcomer1);
        assertThat(outcomeOf(submit(first, 2, 0L, items(minsu, Status.PRESENT, newcomer1, Status.PRESENT))).call()
                .code()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(submitFirst.get(0).succeeded()).isTrue();
        assertThat(submitFirst.get(1).code()).isEqualTo(ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS);
        assertThat(membersOf(second)).containsExactly(haneul);
    }

    @Test
    @DisplayName("ATT-69 TC-032 같은 병행 회원이 든 두 팀의 첫 제출과 재제출이 각각 동시에 오면, 두 요청이 등록 공유 잠금을 함께 쥔 채 항목을 "
            + "지우고 넣어도 교착 없이 둘 다 성공한다. 항목과 증빙은 팀마다 따로다")
    void parallelMemberTwoTeamsSubmit() throws Exception {
        Long minsu = enroll("김민수", null);
        Long haneul = enroll("정하늘", null);
        Long parallel = enroll("최유진", Track.ENGINEERING);
        Team engineering = team("ADV 1팀", Track.ENGINEERING, minsu, parallel);
        Team analysis = team("ADV 2팀", Track.ANALYSIS, haneul, parallel);

        meetAfterRosterLock();
        List<Outcome> firsts = runConcurrently(
                submit(engineering, 2, null, items(minsu, Status.PRESENT, parallel, Status.PRESENT)),
                submit(analysis, 2, null, items(haneul, Status.PRESENT, parallel, Status.REMOTE)));
        meetAfterRosterLock();
        List<Outcome> resubmits = runConcurrently(
                submit(engineering, 2, 0L, items(minsu, Status.LATE, parallel, Status.LATE)),
                submit(analysis, 2, 0L, items(haneul, Status.PRESENT, parallel, Status.EARLY_LEAVE)));

        assertThat(firsts).extracting(Outcome::code).containsExactly(null, null);
        assertThat(resubmits).extracting(Outcome::code).containsExactly(null, null);
        Long engineeringId = resubmits.get(0).value(AdvLeaderSubmissionResponse.class).submissionId();
        Long analysisId = resubmits.get(1).value(AdvLeaderSubmissionResponse.class).submissionId();
        assertThat(submittedItems(engineeringId)).isEqualTo(items(minsu, Status.LATE, parallel, Status.LATE));
        assertThat(submittedItems(analysisId)).isEqualTo(items(haneul, Status.PRESENT, parallel, Status.EARLY_LEAVE));
        assertThat(currentEvidenceKeys(engineeringId)).singleElement().asString()
                .startsWith("adv/" + engineering.id() + "/");
        assertThat(currentEvidenceKeys(analysisId)).singleElement().asString().startsWith("adv/" + analysis.id() + "/");
    }

    @Test
    @DisplayName("ATT-69 TC-033 재제출과 그 제출에 든 회원의 해제(ATT-30)가 겹치면, 승인 대기 제출이 이미 있어 어느 쪽이 먼저든 해제는 409 "
            + "GROUP_HAS_PENDING_SUBMISSIONS이고 재제출은 성공한다")
    void resubmitAndRelease() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT, jihun, Status.PRESENT))
                .submissionId();

        CountDownLatch releaseLocked = holdAfterGroupLock();
        List<Outcome> releaseFirst = runConcurrently(release(team.id(), jihun),
                after(releaseLocked, submit(team, 2, 0L, items(minsu, Status.PRESENT, jihun, Status.LATE))));
        CountDownLatch submitLocked = holdAfterRosterLock();
        List<Outcome> submitFirst = runConcurrently(
                submit(team, 2, 1L, items(minsu, Status.PRESENT, jihun, Status.REMOTE)),
                after(submitLocked, release(team.id(), jihun)));

        assertThat(releaseFirst).extracting(Outcome::code)
                .containsExactly(ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS, null);
        assertThat(submitFirst).extracting(Outcome::code)
                .containsExactly(null, ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS);
        assertThat(membersOf(team)).containsExactly(minsu, jihun);
        assertThat(submittedItems(submissionId)).isEqualTo(items(minsu, Status.PRESENT, jihun, Status.REMOTE));
        assertThat(submissionVersion(submissionId)).isEqualTo(2L);
    }

    @Test
    @DisplayName("ATT-69 TC-034 [예외] 사전 검사를 통과하고 파일을 올린 사이 반기가 종료되면, 반기 잠금을 기다렸다가 403 ACCESS_DENIED이고 "
            + "제출을 만들지 않으며 올린 파일을 지운다")
    void seasonArchivedWhileSubmitting() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);

        Outcome outcome = whileSeasonArchives(submit(team, 2, null, items(minsu, Status.PRESENT)));

        assertThat(outcome.code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(submissions(team)).isZero();
        verifyUploadsDeleted(team);
    }

    @Test
    @DisplayName("ATT-69 TC-035 [예외] 재제출이 교착으로 되돌려지면 409 CONCURRENT_REQUEST_CONFLICT이고 항목·증빙·version이 그대로이며 "
            + "올린 파일을 지운다. 같은 version으로 다시 보내면 성공한다")
    void resubmitDeadlockVictim() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT)).submissionId();
        List<String> firstPhoto = currentEvidenceKeys(submissionId);

        Throwable failure = deadlockVictim(team, submissionId, submit(team, 2, 0L, items(minsu, Status.LATE)));

        assertDeadlockIs409(failure);
        assertThat(submittedItems(submissionId)).isEqualTo(items(minsu, Status.PRESENT));
        assertThat(submissionVersion(submissionId)).isZero();
        assertThat(currentEvidenceKeys(submissionId)).isEqualTo(firstPhoto);
        String lost = uploadedKeys().stream().filter(key -> !firstPhoto.contains(key)).findFirst().orElseThrow();
        verify(s3Service).deleteFile(BUCKET, lost);
        verify(s3Service, never()).deleteFile(BUCKET, firstPhoto.get(0));

        submitNow(team, 2, 0L, items(minsu, Status.LATE));
        assertThat(submittedItems(submissionId)).isEqualTo(items(minsu, Status.LATE));
    }

    @Test
    @DisplayName("ATT-69 TC-038 [예외] 재제출이 파일을 올리는 사이 승인이 끝나면, 사전 검사 때 읽은 옛 상태가 아니라 잠근 뒤의 상태로 보아 "
            + "409 SUBMISSION_ALREADY_CONFIRMED다. 승인된 항목·증빙은 그대로고 올린 파일은 지운다")
    void approvedWhileUploading() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT)).submissionId();
        List<String> approvedPhoto = currentEvidenceKeys(submissionId);

        duringUpload(approve(submissionId, 0L));
        Outcome outcome = outcomeOf(submit(team, 2, 0L, items(minsu, Status.LATE))).call();

        assertThat(outcome.code()).isEqualTo(ErrorCode.SUBMISSION_ALREADY_CONFIRMED);
        assertThat(submittedItems(submissionId)).isEqualTo(items(minsu, Status.PRESENT));
        assertThat(currentEvidenceKeys(submissionId)).isEqualTo(approvedPhoto);
        assertThat(submissionStatus(submissionId)).isEqualTo("CONFIRMED");
        assertThat(submissionVersion(submissionId)).isEqualTo(1L);
        assertThat(records(team, 2)).containsOnly(Map.entry(minsu, "PRESENT/SUBMISSION"));
        String lost = uploadedKeys().stream().filter(key -> !approvedPhoto.contains(key)).findFirst().orElseThrow();
        verify(s3Service).deleteFile(BUCKET, lost);
    }

    @Test
    @DisplayName("ATT-69 TC-039 [예외] 재제출이 파일을 올리는 사이 같은 version의 다른 재제출이 끝나면 409 OPTIMISTIC_LOCK_CONFLICT이고, "
            + "먼저 끝난 재제출의 항목을 덮어쓰지 않는다")
    void resubmittedWhileUploading() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT)).submissionId();

        duringUpload(submit(team, 2, 0L, items(minsu, Status.REMOTE)));
        Outcome outcome = outcomeOf(submit(team, 2, 0L, items(minsu, Status.LATE))).call();

        assertThat(outcome.code()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(submittedItems(submissionId)).isEqualTo(items(minsu, Status.REMOTE));
        assertThat(submissionVersion(submissionId)).isEqualTo(1L);
        assertThat(currentEvidenceKeys(submissionId)).hasSize(1);
    }

    @Test
    @DisplayName("ATT-69 TC-040 [예외] 파일을 올리는 사이 반기 종료가 이미 커밋됐으면 403 ACCESS_DENIED이고 제출을 만들지 않는다")
    void seasonArchivedDuringUpload() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);

        duringUpload(() -> jdbc.update("UPDATE activity_season SET status = 'ARCHIVED' WHERE id = ?", seasonId));
        Outcome outcome = outcomeOf(submit(team, 2, null, items(minsu, Status.PRESENT))).call();

        assertThat(outcome.code()).isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(submissions(team)).isZero();
        verifyUploadsDeleted(team);
    }

    @Test
    @DisplayName("ATT-69 TC-047 첫 제출과 그 제출에 든 회원의 휴동 처리(ATT-21)가 겹치면 등록 잠금 순서대로 처리한다. 휴동이 먼저면 제출은 "
            + "기다렸다가 400 INVALID_INPUT_VALUE이고 올린 파일을 지운다. 제출이 먼저면 휴동은 기다렸다가 성공하고, 승인은 제출한 항목을 "
            + "그대로 반영한다")
    void firstSubmitAndLeave() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Long haneul = enroll("정하늘", null);
        Long seoyeon = enroll("이서연", null);
        Team first = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Team second = team("ADV 2팀", Track.ANALYSIS, haneul, seoyeon);

        CountDownLatch leaveLocked = holdAfterEnrollmentLock();
        List<Outcome> leaveFirst = runConcurrently(changeLeave(jihun, true),
                after(leaveLocked, submit(first, 2, null, items(minsu, Status.PRESENT, jihun, Status.PRESENT))));

        CountDownLatch submitLocked = holdAfterRosterLock();
        List<Outcome> submitFirst = runConcurrently(
                submit(second, 2, null, items(haneul, Status.PRESENT, seoyeon, Status.LATE)),
                after(submitLocked, changeLeave(seoyeon, true)));

        assertThat(leaveFirst.get(0).succeeded()).isTrue();
        assertThat(leaveFirst.get(1).code()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(submissions(first)).isZero();
        verifyUploadsDeleted(first);

        assertThat(submitFirst).extracting(Outcome::code).containsExactly(null, null);
        Long submissionId = submitFirst.get(0).value(AdvLeaderSubmissionResponse.class).submissionId();
        approve(submissionId, 0L).call();
        assertThat(records(second, 2)).isEqualTo(Map.of(haneul, "PRESENT/SUBMISSION", seoyeon, "LATE/SUBMISSION"));
    }

    @Test
    @DisplayName("ATT-69 TC-048 휴동 회원을 뺀 제출과 그 회원의 휴동 해제(ATT-21)가 겹치면, 항목에 없는 팀원의 등록도 잠그므로 차례로 "
            + "처리한다. 해제가 먼저면 제출은 기다렸다가 400 INVALID_INPUT_VALUE, 제출이 먼저면 해제가 기다렸다가 성공한다")
    void submitAndReturnFromLeave() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Long haneul = enroll("정하늘", null);
        Long seoyeon = enroll("이서연", null);
        Team first = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Team second = team("ADV 2팀", Track.ANALYSIS, haneul, seoyeon);
        changeLeave(jihun, true).call();
        changeLeave(seoyeon, true).call();

        CountDownLatch returnLocked = holdAfterEnrollmentLock();
        List<Outcome> returnFirst = runConcurrently(changeLeave(jihun, false),
                after(returnLocked, submit(first, 2, null, items(minsu, Status.PRESENT))));

        CountDownLatch submitLocked = holdAfterRosterLock();
        List<Outcome> submitFirst = runConcurrently(submit(second, 2, null, items(haneul, Status.PRESENT)),
                after(submitLocked, changeLeave(seoyeon, false)));

        assertThat(returnFirst.get(0).succeeded()).isTrue();
        assertThat(returnFirst.get(1).code()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(submissions(first)).isZero();
        assertThat(submitFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(submissions(second)).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-69 TC-049 [예외] 재제출이 파일을 올리는 사이 팀원의 휴동 처리가 끝나면, 사전 검사 때 읽은 값이 아니라 잠근 뒤의 값으로 "
            + "보아 400 INVALID_INPUT_VALUE다. 이미 낸 항목은 그대로고, 그 회원을 빼고 다시 내면 성공한다")
    void leaveWhileUploading() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Map<Long, Status> before = items(minsu, Status.PRESENT, jihun, Status.PRESENT);
        Long submissionId = submitNow(team, 2, null, before).submissionId();

        duringUpload(changeLeave(jihun, true));
        Outcome outcome = outcomeOf(submit(team, 2, 0L, items(minsu, Status.LATE, jihun, Status.LATE))).call();

        assertThat(outcome.code()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(submittedItems(submissionId)).isEqualTo(before);
        assertThat(submissionVersion(submissionId)).isZero();

        submitNow(team, 2, 0L, items(minsu, Status.LATE));
        assertThat(submittedItems(submissionId)).isEqualTo(items(minsu, Status.LATE));
    }

    // ── ATT-46 승인 ─────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-46 TC-019 제출 → 직접 입력 409 SUBMISSION_PENDING → 재제출 → 직접 입력 409 → 승인 → 직접 입력 정정 성공. 공식 "
            + "출석부는 하나이고 승인 값(재제출 값)이 한 번만 반영된다")
    void submitResubmitApproveFlow() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);

        Long submissionId = submitNow(team, 3, null, items(minsu, Status.PRESENT, jihun, Status.LATE)).submissionId();
        assertThatThrownBy(() -> direct(team, 3, jihun, Status.PRESENT, null, null, null).call())
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SUBMISSION_PENDING));
        submitNow(team, 3, 0L, items(minsu, Status.PRESENT, jihun, Status.REMOTE));
        assertThatThrownBy(() -> direct(team, 3, jihun, Status.PRESENT, null, null, null).call())
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SUBMISSION_PENDING));
        assertThat(records(team, 3)).isEmpty();

        SubmissionApproveResponse approved = approve(submissionId, 1L).call();

        assertThat(approved.version()).isEqualTo(2L);
        assertThat(sessions(team, 3)).isEqualTo(1);
        assertThat(records(team, 3)).containsOnly(Map.entry(minsu, "PRESENT/SUBMISSION"),
                Map.entry(jihun, "REMOTE/SUBMISSION"));
        assertThat(history(team, 3)).containsExactly("CREATE", "CREATE");

        AdvRecordsResponse corrected = direct(team, 3, jihun, Status.PRESENT, recordId(team, 3, jihun), 0L, REASON)
                .call();
        assertThat(corrected.results()).singleElement().extracting(r -> r.result()).isEqualTo(Result.UPDATED);
        assertThat(records(team, 3)).containsEntry(jihun, "PRESENT/DIRECT");
        assertThat(history(team, 3)).containsExactly("CREATE", "CREATE", "UPDATE");
    }

    @Test
    @DisplayName("ATT-46 TC-020 같은 제출을 같은 version으로 동시에 승인하면 하나만 반영하고 나중 요청은 기다렸다가 409 "
            + "SUBMISSION_NOT_PENDING이다. 기록과 이력은 한 번씩이고 version은 1만 오른다")
    void approveTwice() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT, jihun, Status.LATE)).submissionId();

        CountDownLatch locked = holdAfterRosterLock();
        List<Outcome> outcomes = runConcurrently(approve(submissionId, 0L), after(locked, approve(submissionId, 0L)));

        assertThat(outcomes.get(0).value(SubmissionApproveResponse.class).appliedRecordCount()).isEqualTo(2);
        assertThat(outcomes.get(1).code()).isEqualTo(ErrorCode.SUBMISSION_NOT_PENDING);
        assertThat(submissionVersion(submissionId)).isEqualTo(1L);
        assertThat(sessions(team, 2)).isEqualTo(1);
        assertThat(records(team, 2)).hasSize(2);
        assertThat(history(team, 2)).containsExactly("CREATE", "CREATE");
    }

    @Test
    @DisplayName("ATT-46 TC-021 승인과 재제출이 겹치면 그룹 잠금 순서대로 처리한다. 승인이 먼저면 재제출은 기다렸다가 409 "
            + "SUBMISSION_ALREADY_CONFIRMED이고 올린 파일을 지운다. 재제출이 먼저면 승인은 요청의 version(0)이 재제출로 오른 version과 달라 "
            + "409 OPTIMISTIC_LOCK_CONFLICT로 아무것도 반영하지 않고, 새 version으로 다시 승인하면 재제출 값이 반영된다")
    void approveAndResubmit() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Long week2 = submitNow(team, 2, null, items(minsu, Status.PRESENT, jihun, Status.PRESENT)).submissionId();
        Long week3 = submitNow(team, 3, null, items(minsu, Status.PRESENT, jihun, Status.PRESENT)).submissionId();
        List<String> initialKeys = uploadedKeys();

        CountDownLatch approveLocked = holdAfterRosterLock();
        List<Outcome> approveFirst = runConcurrently(approve(week2, 0L),
                after(approveLocked, submit(team, 2, 0L, items(minsu, Status.LATE, jihun, Status.LATE))));

        CountDownLatch resubmitLocked = holdAfterRosterLock();
        List<Outcome> resubmitFirst = runConcurrently(
                submit(team, 3, 0L, items(minsu, Status.REMOTE, jihun, Status.LATE)),
                after(resubmitLocked, approve(week3, 0L)));

        assertThat(approveFirst.get(0).succeeded()).isTrue();
        assertThat(approveFirst.get(1).code()).isEqualTo(ErrorCode.SUBMISSION_ALREADY_CONFIRMED);
        assertThat(records(team, 2)).containsOnly(Map.entry(minsu, "PRESENT/SUBMISSION"),
                Map.entry(jihun, "PRESENT/SUBMISSION"));
        String rejectedUpload = uploadedKeys().stream().filter(key -> !initialKeys.contains(key))
                .filter(key -> key.startsWith("adv/" + team.id() + "/" + weekId(2) + "/")).findFirst().orElseThrow();
        verify(s3Service).deleteFile(BUCKET, rejectedUpload);

        assertThat(resubmitFirst.get(0).succeeded()).isTrue();
        assertThat(resubmitFirst.get(1).code()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(submissionStatus(week3)).isEqualTo("PENDING");
        assertThat(records(team, 3)).isEmpty();
        approve(week3, 1L).call();
        assertThat(records(team, 3)).containsOnly(Map.entry(minsu, "REMOTE/SUBMISSION"),
                Map.entry(jihun, "LATE/SUBMISSION"));
    }

    @Test
    @DisplayName("ATT-46 TC-022 승인과 같은 팀·주차 직접 입력(ATT-42)이 겹치면 그룹 잠금 순서대로 처리한다. 승인이 먼저면 직접 입력은 "
            + "기다렸다가 승인된 기록을 보고 그 칸이 CONFLICT다. 직접 입력이 먼저면 승인 대기 제출이 있어 409 SUBMISSION_PENDING이고 "
            + "승인은 성공한다")
    void approveAndDirectEntry() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Long week2 = submitNow(team, 2, null, items(minsu, Status.PRESENT, jihun, Status.LATE)).submissionId();
        Long week3 = submitNow(team, 3, null, items(minsu, Status.PRESENT, jihun, Status.LATE)).submissionId();

        CountDownLatch approveLocked = holdAfterRosterLock();
        List<Outcome> approveFirst = runConcurrently(approve(week2, 0L),
                after(approveLocked, direct(team, 2, jihun, Status.PRESENT, null, null, null)));

        CountDownLatch directLocked = holdAfterGroupLock();
        List<Outcome> directFirst = runConcurrently(direct(team, 3, jihun, Status.PRESENT, null, null, null),
                after(directLocked, approve(week3, 0L)));

        assertThat(approveFirst.get(0).succeeded()).isTrue();
        assertThat(approveFirst.get(1).value(AdvRecordsResponse.class).results()).singleElement()
                .extracting(r -> r.result()).isEqualTo(Result.CONFLICT);
        assertThat(records(team, 2)).containsEntry(jihun, "LATE/SUBMISSION");
        assertThat(directFirst.get(0).code()).isEqualTo(ErrorCode.SUBMISSION_PENDING);
        assertThat(directFirst.get(1).succeeded()).isTrue();
        assertThat(records(team, 3)).containsEntry(jihun, "LATE/SUBMISSION");
    }

    @Test
    @DisplayName("ATT-46 TC-023 승인과 같은 팀 구성원 배정(ATT-29)이 겹치면 그룹 잠금 순서대로 처리한다. 승인이 먼저면 배정은 기다렸다가 "
            + "승인 대기 제출이 없어져 성공한다. 배정이 먼저면 409 GROUP_HAS_PENDING_SUBMISSIONS이고 승인은 성공한다")
    void approveAndAssignSameTeam() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Long newcomer1 = enroll("이서연", null);
        Long newcomer2 = enroll("정하늘", null);
        Team team1 = team("ADV 1팀", Track.ENGINEERING, minsu);
        Team team2 = team("ADV 2팀", Track.ANALYSIS, jihun);
        Long first = submitNow(team1, 2, null, items(minsu, Status.PRESENT)).submissionId();
        Long second = submitNow(team2, 2, null, items(jihun, Status.PRESENT)).submissionId();

        CountDownLatch approveLocked = holdAfterRosterLock();
        List<Outcome> approveFirst = runConcurrently(approve(first, 0L),
                after(approveLocked, assign(team1.id(), newcomer1)));

        CountDownLatch assignLocked = holdAfterGroupLock();
        List<Outcome> assignFirst = runConcurrently(assign(team2.id(), newcomer2),
                after(assignLocked, approve(second, 0L)));

        assertThat(approveFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(jdbc.queryForList("SELECT enrollment_id FROM group_membership WHERE group_id = ?", Long.class,
                team1.id())).containsExactlyInAnyOrder(minsu, newcomer1);
        assertThat(assignFirst.get(0).code()).isEqualTo(ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS);
        assertThat(assignFirst.get(1).succeeded()).isTrue();
        assertThat(jdbc.queryForList("SELECT enrollment_id FROM group_membership WHERE group_id = ?", Long.class,
                team2.id())).containsExactly(jihun);
    }

    @Test
    @DisplayName("ATT-46 TC-024 한 팀의 승인과, 그 제출에 든 병행 회원의 두 번째 팀 배정(ATT-29)이 겹치면 서로 다른 그룹을 잠근 채 등록에서 "
            + "줄 선다. 어느 쪽이 먼저든 교착 없이 둘 다 성공하고, 승인은 첫 팀 출석부에만 반영된다")
    void approveAndAssignOtherTeam() throws Exception {
        Long minsu = enroll("김민수", null);
        Long parallel1 = enroll("최유진", Track.ENGINEERING);
        Long parallel2 = enroll("한지민", Track.ENGINEERING);
        Long other = enroll("정하늘", null);
        Team engineering = team("ADV 1팀", Track.ENGINEERING, minsu, parallel1, parallel2);
        Team analysis = team("ADV 2팀", Track.ANALYSIS, other);
        Long week2 = submitNow(engineering, 2, null,
                items(minsu, Status.PRESENT, parallel1, Status.PRESENT, parallel2, Status.PRESENT)).submissionId();
        Long week3 = submitNow(engineering, 3, null,
                items(minsu, Status.PRESENT, parallel1, Status.PRESENT, parallel2, Status.PRESENT)).submissionId();

        CountDownLatch approveLocked = holdAfterRosterLock();
        List<Outcome> approveFirst = runConcurrently(approve(week2, 0L),
                after(approveLocked, assign(analysis.id(), parallel1)));

        CountDownLatch assignLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, assignLocked)).when(enrollmentRepository)
                .lockForUpdateByIdIn(any());
        List<Outcome> assignFirst = runConcurrently(assign(analysis.id(), parallel2),
                after(assignLocked, approve(week3, 0L)));

        assertThat(approveFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(assignFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(jdbc.queryForList("SELECT enrollment_id FROM group_membership WHERE group_id = ?", Long.class,
                analysis.id())).containsExactlyInAnyOrder(other, parallel1, parallel2);
        assertThat(records(engineering, 2)).hasSize(3);
        assertThat(records(engineering, 3)).hasSize(3);
        assertThat(records(analysis, 2)).isEmpty();
        assertThat(records(analysis, 3)).isEmpty();
    }

    @Test
    @DisplayName("ATT-46 TC-025 승인과 그 제출에 든 회원의 해제(ATT-30)가 겹치면 그룹 잠금 순서대로 처리한다. 해제가 먼저면 409 "
            + "GROUP_HAS_PENDING_SUBMISSIONS이고 승인은 성공한다. 승인이 먼저면 해제는 기다렸다가 승인된 제출을 보고 성공하며, 승인한 "
            + "기록은 남는다")
    void approveAndRelease() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Long week2 = submitNow(team, 2, null, items(minsu, Status.PRESENT, jihun, Status.LATE)).submissionId();

        CountDownLatch releaseLocked = holdAfterGroupLock();
        List<Outcome> releaseFirst = runConcurrently(release(team.id(), jihun),
                after(releaseLocked, approve(week2, 0L)));
        Long week3 = submitNow(team, 3, null, items(minsu, Status.PRESENT, jihun, Status.REMOTE)).submissionId();

        CountDownLatch approveLocked = holdAfterRosterLock();
        List<Outcome> approveFirst = runConcurrently(approve(week3, 0L),
                after(approveLocked, release(team.id(), jihun)));

        assertThat(releaseFirst.get(0).code()).isEqualTo(ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS);
        assertThat(releaseFirst.get(1).succeeded()).isTrue();
        assertThat(approveFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(jdbc.queryForList("SELECT enrollment_id FROM group_membership WHERE group_id = ?", Long.class,
                team.id())).containsExactly(minsu);
        assertThat(records(team, 2)).containsEntry(jihun, "LATE/SUBMISSION");
        assertThat(records(team, 3)).containsEntry(jihun, "REMOTE/SUBMISSION");
    }

    @Test
    @DisplayName("ATT-46 TC-026 승인과 그 제출에 든 병행 회원의 병행 부문 삭제(ATT-21)가 겹치면 등록 잠금 순서대로 처리한다. 어느 쪽이 "
            + "먼저든 명단 수정은 제출 항목·기록을 보고 409 ENROLLMENT_IN_USE이고 승인은 성공한다")
    void approveAndParallelTrackChange() throws Exception {
        Long minsu = enroll("김민수", null);
        Long parallel1 = enroll("최유진", Track.ENGINEERING);
        Long parallel2 = enroll("한지민", Track.ENGINEERING);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, parallel1, parallel2);
        Long week2 = submitNow(team, 2, null,
                items(minsu, Status.PRESENT, parallel1, Status.PRESENT, parallel2, Status.PRESENT)).submissionId();
        Long week3 = submitNow(team, 3, null,
                items(minsu, Status.PRESENT, parallel1, Status.PRESENT, parallel2, Status.PRESENT)).submissionId();

        CountDownLatch approveLocked = holdAfterRosterLock();
        List<Outcome> approveFirst = runConcurrently(approve(week2, 0L),
                after(approveLocked, dropParallelTrack(parallel1)));

        CountDownLatch updateLocked = holdAfterEnrollmentLock();
        List<Outcome> updateFirst = runConcurrently(dropParallelTrack(parallel2),
                after(updateLocked, approve(week3, 0L)));

        assertThat(approveFirst.get(0).succeeded()).isTrue();
        assertThat(approveFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(updateFirst.get(0).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(updateFirst.get(1).succeeded()).isTrue();
        assertThat(jdbc.queryForList("SELECT parallel_track FROM member_enrollment WHERE id IN (?, ?)", String.class,
                parallel1, parallel2)).containsOnly("ENGINEERING");
        assertThat(records(team, 2)).hasSize(3);
        assertThat(records(team, 3)).hasSize(3);
    }

    @Test
    @DisplayName("ATT-46 TC-027 승인과 그룹 부문 변경(ATT-27)이 겹치면 그룹 잠금 순서대로 처리한다. 제출이 이미 있어 어느 쪽이 먼저든 부문 "
            + "변경은 409 GROUP_IN_USE이고 승인은 성공한다")
    void approveAndTrackChange() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);
        Long week2 = submitNow(team, 2, null, items(minsu, Status.PRESENT)).submissionId();
        Long week3 = submitNow(team, 3, null, items(minsu, Status.PRESENT)).submissionId();

        CountDownLatch approveLocked = holdAfterRosterLock();
        List<Outcome> approveFirst = runConcurrently(approve(week2, 0L),
                after(approveLocked, changeTrack(team.id(), Track.ANALYSIS)));

        CountDownLatch updateLocked = holdAfterGroupLock();
        List<Outcome> updateFirst = runConcurrently(changeTrack(team.id(), Track.ANALYSIS),
                after(updateLocked, approve(week3, 0L)));

        assertThat(approveFirst.get(0).succeeded()).isTrue();
        assertThat(approveFirst.get(1).code()).isEqualTo(ErrorCode.GROUP_IN_USE);
        assertThat(updateFirst.get(0).code()).isEqualTo(ErrorCode.GROUP_IN_USE);
        assertThat(updateFirst.get(1).succeeded()).isTrue();
        assertThat(jdbc.queryForObject("SELECT track FROM activity_group WHERE id = ?", String.class, team.id()))
                .isEqualTo("ENGINEERING");
    }

    @Test
    @DisplayName("ATT-46 TC-028 승인과 그 제출에 든 회원의 등록 취소(ATT-22)가 겹치면 등록 잠금 순서대로 처리한다. 어느 쪽이 먼저든 취소는 "
            + "409 ENROLLMENT_IN_USE이고 승인은 성공한다. 소속과 등록은 그대로다")
    void approveAndCancel() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Long seoyeon = enroll("이서연", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun, seoyeon);
        Long week2 = submitNow(team, 2, null,
                items(minsu, Status.PRESENT, jihun, Status.PRESENT, seoyeon, Status.PRESENT)).submissionId();
        Long week3 = submitNow(team, 3, null,
                items(minsu, Status.PRESENT, jihun, Status.PRESENT, seoyeon, Status.PRESENT)).submissionId();

        CountDownLatch approveLocked = holdAfterRosterLock();
        List<Outcome> approveFirst = runConcurrently(approve(week2, 0L), after(approveLocked, cancel(jihun)));

        CountDownLatch cancelLocked = holdAfterEnrollmentLock();
        List<Outcome> cancelFirst = runConcurrently(cancel(seoyeon), after(cancelLocked, approve(week3, 0L)));

        assertThat(approveFirst.get(0).succeeded()).isTrue();
        assertThat(approveFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(cancelFirst.get(0).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(cancelFirst.get(1).succeeded()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM member_enrollment WHERE id IN (?, ?)"
                + " AND deleted_at IS NULL", Integer.class, jihun, seoyeon)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM group_membership WHERE group_id = ?", Integer.class,
                team.id())).isEqualTo(3);
    }

    @Test
    @DisplayName("ATT-46 TC-029 같은 병행 회원이 든 두 팀의 제출을 동시에 승인하면, 두 요청이 등록 공유 잠금을 함께 쥔 채 진행해도 교착 없이 "
            + "둘 다 성공한다. 기록은 팀마다 따로 생기고, 먼저 한 팀만 승인했을 때 다른 팀의 제출·출석부는 그대로다")
    void parallelMemberTwoTeams() throws Exception {
        Long minsu = enroll("김민수", null);
        Long haneul = enroll("정하늘", null);
        Long parallel = enroll("최유진", Track.ENGINEERING);
        Team engineering = team("ADV 1팀", Track.ENGINEERING, minsu, parallel);
        Team analysis = team("ADV 2팀", Track.ANALYSIS, haneul, parallel);
        Long eng2 = submitNow(engineering, 2, null, items(minsu, Status.PRESENT, parallel, Status.PRESENT))
                .submissionId();
        Long ana2 = submitNow(analysis, 2, null, items(haneul, Status.PRESENT, parallel, Status.REMOTE))
                .submissionId();
        Long eng3 = submitNow(engineering, 3, null, items(minsu, Status.PRESENT, parallel, Status.LATE))
                .submissionId();
        Long ana3 = submitNow(analysis, 3, null, items(haneul, Status.PRESENT, parallel, Status.EARLY_LEAVE))
                .submissionId();

        approve(eng2, 0L).call();
        assertThat(submissionStatus(ana2)).isEqualTo("PENDING");
        assertThat(sessions(analysis, 2)).isZero();
        approve(ana2, 0L).call();

        meetAfterRosterLock();
        List<Outcome> outcomes = runConcurrently(approve(eng3, 0L), approve(ana3, 0L));

        assertThat(outcomes).extracting(Outcome::code).containsExactly(null, null);
        assertThat(records(engineering, 2)).containsEntry(parallel, "PRESENT/SUBMISSION");
        assertThat(records(analysis, 2)).containsEntry(parallel, "REMOTE/SUBMISSION");
        assertThat(records(engineering, 3)).containsEntry(parallel, "LATE/SUBMISSION");
        assertThat(records(analysis, 3)).containsEntry(parallel, "EARLY_LEAVE/SUBMISSION");
    }

    @Test
    @DisplayName("ATT-46 TC-030 한 팀의 승인과 다른 팀의 직접 입력(ATT-42)이 같은 병행 회원에 동시에 와도, 둘이 등록 공유 잠금을 함께 쥔 채 "
            + "진행해 교착 없이 둘 다 성공한다")
    void approveAndDirectEntryOtherTeam() throws Exception {
        Long minsu = enroll("김민수", null);
        Long haneul = enroll("정하늘", null);
        Long parallel = enroll("최유진", Track.ENGINEERING);
        Team engineering = team("ADV 1팀", Track.ENGINEERING, minsu, parallel);
        Team analysis = team("ADV 2팀", Track.ANALYSIS, haneul, parallel);
        Long submissionId = submitNow(engineering, 2, null, items(minsu, Status.PRESENT, parallel, Status.PRESENT))
                .submissionId();

        meetAfterRosterLock();
        List<Outcome> outcomes = runConcurrently(approve(submissionId, 0L),
                direct(analysis, 2, parallel, Status.UNEXCUSED_ABSENCE, null, null, null));

        assertThat(outcomes.get(0).succeeded()).isTrue();
        assertThat(outcomes.get(1).value(AdvRecordsResponse.class).results()).singleElement()
                .extracting(r -> r.result()).isEqualTo(Result.CREATED);
        assertThat(records(engineering, 2)).containsEntry(parallel, "PRESENT/SUBMISSION");
        assertThat(records(analysis, 2)).containsOnly(Map.entry(parallel, "UNEXCUSED_ABSENCE/DIRECT"));
    }

    @Test
    @DisplayName("ATT-46 TC-031 승인과 같은 주차 휴강 변경(ATT-09)이 겹치면 반기 잠금 순서대로 처리하고, 어느 쪽이 먼저든 둘 다 성공한다. "
            + "휴강 주차 제출도 승인한다")
    void approveAndVoidWeek() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);
        Long week2 = submitNow(team, 2, null, items(minsu, Status.PRESENT)).submissionId();
        Long week3 = submitNow(team, 3, null, items(minsu, Status.PRESENT)).submissionId();

        CountDownLatch voidLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(weekRepository, voidLocked)).when(weekRepository).findBySeasonForUpdate(anyLong());
        List<Outcome> voidFirst = runConcurrently(() -> weekService.changeVoid(weekId(2), true, false),
                after(voidLocked, approve(week2, 0L)));

        CountDownLatch approveLocked = holdAfterRosterLock();
        List<Outcome> approveFirst = runConcurrently(approve(week3, 0L),
                after(approveLocked, () -> weekService.changeVoid(weekId(3), true, false)));

        assertThat(voidFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(approveFirst).extracting(Outcome::code).containsExactly(null, null);
        assertThat(records(team, 2)).containsOnly(Map.entry(minsu, "PRESENT/SUBMISSION"));
        assertThat(records(team, 3)).containsOnly(Map.entry(minsu, "PRESENT/SUBMISSION"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM season_week WHERE activity_season_id = ? AND is_void",
                Integer.class, seasonId)).isEqualTo(2);
    }

    @Test
    @DisplayName("ATT-46 TC-032 [예외] 다른 트랜잭션이 그룹을 오래 잠가 승인의 잠금 대기가 시간 초과되면 PessimisticLockingFailureException"
            + "(응답 409 CONCURRENT_REQUEST_CONFLICT)이고 아무것도 반영하지 않는다. 잠금이 풀린 뒤 다시 승인하면 성공한다")
    void lockWaitTimeout() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT)).submissionId();

        try (Connection holder = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(),
                MYSQL.getPassword()); Statement statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            statement.executeQuery("SELECT id FROM activity_group WHERE id = " + team.id() + " FOR UPDATE").close();

            assertThatThrownBy(() -> tx.execute(status -> {
                // 이 트랜잭션의 연결만 잠금 대기 시간을 1초로 줄이고, 연결을 풀에 돌려주기 전에 되돌린다.
                jdbc.execute("SET SESSION innodb_lock_wait_timeout = 1");
                try {
                    return approve(submissionId, 0L).call();
                } catch (Exception e) {
                    throw e instanceof RuntimeException runtime ? runtime : new IllegalStateException(e);
                } finally {
                    jdbc.execute("SET SESSION innodb_lock_wait_timeout = DEFAULT");
                }
            })).isInstanceOfSatisfying(PessimisticLockingFailureException.class, e -> {
                var response = new GlobalExceptionHandler().handlePessimisticLockingFailure(e);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(response.getBody().getErrorCode()).isEqualTo("CONCURRENT_REQUEST_CONFLICT");
            });
            assertThat(submissionStatus(submissionId)).isEqualTo("PENDING");
            assertThat(sessions(team, 2)).isZero();
            holder.rollback();
        }

        assertThat(approve(submissionId, 0L).call().status().name()).isEqualTo("CONFIRMED");
        assertThat(records(team, 2)).containsOnly(Map.entry(minsu, "PRESENT/SUBMISSION"));
    }

    @Test
    @DisplayName("ATT-46 TC-033 [예외] 기록을 반영한 뒤 실패하면 출석부·기록·이력·제출 상태를 모두 롤백하고 제출은 PENDING·같은 version으로 "
            + "남는다. 다시 승인하면 한 번만 반영된다")
    void rollbackOnFailure() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT, jihun, Status.LATE)).submissionId();
        doThrow(new IllegalStateException("승인 계정 조회 실패")).when(adminRepository).findById(reviewerId);

        assertThatThrownBy(() -> approve(submissionId, 0L).call()).isInstanceOf(IllegalStateException.class);

        assertThat(submissionStatus(submissionId)).isEqualTo("PENDING");
        assertThat(submissionVersion(submissionId)).isZero();
        assertThat(sessions(team, 2)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance_record WHERE enrollment_id IN (?, ?)",
                Integer.class, minsu, jihun)).isZero();

        reset(adminRepository);
        approve(submissionId, 0L).call();
        assertThat(records(team, 2)).hasSize(2);
        assertThat(history(team, 2)).containsExactly("CREATE", "CREATE");
    }

    @Test
    @DisplayName("ATT-46 TC-034 직접 입력 기록을 덮어쓰는 승인 두 건이 겹치면 하나만 덮어쓰고 이력도 한 번만 남는다. 나중 요청은 409 "
            + "SUBMISSION_NOT_PENDING이다")
    void overwriteTwice() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);
        direct(team, 2, minsu, Status.UNEXCUSED_ABSENCE, null, null, null).call();
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT)).submissionId();

        CountDownLatch locked = holdAfterRosterLock();
        List<Outcome> outcomes = runConcurrently(approve(submissionId, 0L, true, REASON),
                after(locked, approve(submissionId, 0L, true, REASON)));

        assertThat(outcomes.get(0).value(SubmissionApproveResponse.class).overwrittenRecordCount()).isEqualTo(1);
        assertThat(outcomes.get(1).code()).isEqualTo(ErrorCode.SUBMISSION_NOT_PENDING);
        assertThat(records(team, 2)).containsOnly(Map.entry(minsu, "PRESENT/SUBMISSION"));
        assertThat(history(team, 2)).containsExactly("CREATE", "UPDATE");
    }

    @Test
    @DisplayName("ATT-46 TC-035 승인이 직접 입력 기록을 덮어쓰는 사이 옛 기록 version으로 정정(ATT-42)이 오면, 정정은 기다렸다가 그 칸이 "
            + "CONFLICT다. 승인 값을 잃지 않는다")
    void staleCorrectionAfterOverwrite() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);
        direct(team, 2, minsu, Status.UNEXCUSED_ABSENCE, null, null, null).call();
        Long recordId = recordId(team, 2, minsu);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT)).submissionId();

        CountDownLatch locked = holdAfterRosterLock();
        List<Outcome> outcomes = runConcurrently(approve(submissionId, 0L, true, REASON),
                after(locked, direct(team, 2, minsu, Status.LATE, recordId, 0L, REASON)));

        assertThat(outcomes.get(0).succeeded()).isTrue();
        assertThat(outcomes.get(1).value(AdvRecordsResponse.class).results()).singleElement()
                .extracting(r -> r.result()).isEqualTo(Result.CONFLICT);
        assertThat(records(team, 2)).containsOnly(Map.entry(minsu, "PRESENT/SUBMISSION"));
        assertThat(history(team, 2)).containsExactly("CREATE", "UPDATE");
    }

    @Test
    @DisplayName("ATT-46 TC-036 [예외] 반기를 종료하는 트랜잭션이 커밋하기 전에 승인이 오면, 반기 잠금을 기다렸다가 409 SEASON_ARCHIVED이고 "
            + "아무것도 반영하지 않는다")
    void seasonArchivedWhileApproving() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT)).submissionId();

        Outcome outcome = whileSeasonArchives(approve(submissionId, 0L));

        assertThat(outcome.code()).isEqualTo(ErrorCode.SEASON_ARCHIVED);
        assertThat(submissionStatus(submissionId)).isEqualTo("PENDING");
        assertThat(sessions(team, 2)).isZero();
    }

    @Test
    @DisplayName("ATT-46 TC-037 [예외] 승인이 교착으로 되돌려지면 409 CONCURRENT_REQUEST_CONFLICT이고 아무것도 반영하지 않는다. 같은 "
            + "version으로 다시 승인하면 한 번만 반영된다")
    void approveDeadlockVictim() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT)).submissionId();

        Throwable failure = deadlockVictim(team, submissionId, approve(submissionId, 0L));

        assertDeadlockIs409(failure);
        assertThat(submissionStatus(submissionId)).isEqualTo("PENDING");
        assertThat(submissionVersion(submissionId)).isZero();
        assertThat(sessions(team, 2)).isZero();

        approve(submissionId, 0L).call();
        assertThat(records(team, 2)).containsOnly(Map.entry(minsu, "PRESENT/SUBMISSION"));
        assertThat(history(team, 2)).containsExactly("CREATE");
    }

    @Test
    @DisplayName("ATT-46 TC-041 재제출이 커밋하기 전에 그 재제출의 version으로 승인이 오면, 승인은 기다렸다가 새로 커밋된 항목을 읽어 재제출 "
            + "값을 반영한다(기다리기 전에 본 옛 항목을 반영하지 않는다)")
    void approveReadsItemsCommittedWhileWaiting() throws Exception {
        Long minsu = enroll("김민수", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu);
        Long submissionId = submitNow(team, 2, null, items(minsu, Status.PRESENT)).submissionId();

        CountDownLatch locked = holdAfterRosterLock();
        List<Outcome> outcomes = runConcurrently(submit(team, 2, 0L, items(minsu, Status.LATE)),
                after(locked, approve(submissionId, 1L)));

        assertThat(outcomes).extracting(Outcome::code).containsExactly(null, null);
        assertThat(records(team, 2)).containsOnly(Map.entry(minsu, "LATE/SUBMISSION"));
        assertThat(submissionVersion(submissionId)).isEqualTo(2L);
    }

    @Test
    @DisplayName("ATT-46 TC-038 같은 version의 승인 3건·재제출 3건과 직접 입력 2건이 한꺼번에 몰려도 승인·재제출 중 정확히 하나만 반영된다. "
            + "순서와 관계없이 교착·500이 없고, 출석부는 비어 있거나 승인한 제출 값과 같다")
    void burst() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Team team = team("ADV 1팀", Track.ENGINEERING, minsu, jihun);
        Map<Long, Status> before = items(minsu, Status.PRESENT, jihun, Status.LATE);
        Map<Long, Status> after = items(minsu, Status.REMOTE, jihun, Status.REMOTE);

        // 순서가 정해지지 않은 겹침이라 주차를 바꿔 가며 되풀이하고, 어떤 순서로 끝나도 지켜야 할 것만 본다.
        for (int weekNo = 2; weekNo <= 9; weekNo++) {
            Long submissionId = submitNow(team, weekNo, null, before).submissionId();
            Callable<?> approve = approve(submissionId, 0L);
            Callable<?> resubmit = submit(team, weekNo, 0L, after);
            Callable<?> direct = direct(team, weekNo, jihun, Status.UNEXCUSED_ABSENCE, null, null, null);
            List<Callable<?>> requests = List.of(approve, resubmit, direct, approve, resubmit, direct, approve, resubmit);

            List<Outcome> outcomes = runAtOnce(requests);

            List<Outcome> approvals = List.of(outcomes.get(0), outcomes.get(3), outcomes.get(6));
            List<Outcome> resubmits = List.of(outcomes.get(1), outcomes.get(4), outcomes.get(7));
            long approved = approvals.stream().filter(Outcome::succeeded).count();
            long resubmitted = resubmits.stream().filter(Outcome::succeeded).count();
            assertThat(approved + resubmitted).as("%d주차에 반영된 승인·재제출", weekNo).isEqualTo(1);
            assertThat(approvals).extracting(Outcome::code).isSubsetOf(null, ErrorCode.SUBMISSION_NOT_PENDING,
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            assertThat(resubmits).extracting(Outcome::code).isSubsetOf(null, ErrorCode.SUBMISSION_ALREADY_CONFIRMED,
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            for (Outcome entry : List.of(outcomes.get(2), outcomes.get(5))) {
                if (entry.succeeded()) {
                    assertThat(entry.value(AdvRecordsResponse.class).results()).singleElement()
                            .extracting(r -> r.result()).isEqualTo(Result.CONFLICT);
                } else {
                    assertThat(entry.code()).isEqualTo(ErrorCode.SUBMISSION_PENDING);
                }
            }
            assertThat(submissionVersion(submissionId)).isEqualTo(1L);
            assertThat(submittedItems(submissionId)).isEqualTo(approved == 1 ? before : after);
            assertThat(currentEvidenceKeys(submissionId)).hasSize(1);
            if (approved == 1) {
                assertThat(submissionStatus(submissionId)).isEqualTo("CONFIRMED");
                assertThat(sessions(team, weekNo)).isEqualTo(1);
                assertThat(records(team, weekNo)).containsOnly(Map.entry(minsu, "PRESENT/SUBMISSION"),
                        Map.entry(jihun, "LATE/SUBMISSION"));
                assertThat(history(team, weekNo)).containsExactly("CREATE", "CREATE");
            } else {
                assertThat(submissionStatus(submissionId)).isEqualTo("PENDING");
                assertThat(records(team, weekNo)).isEmpty();
            }
        }
    }
}
