package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.request.GroupLeaderChangeRequest;
import com.boaz.backend.domain.attendance.dto.request.HostAccountIssueRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupLeaderChangeResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.service.GroupCommandService;
import com.boaz.backend.domain.attendance.service.GroupLeaderService;
import com.boaz.backend.domain.attendance.service.HostAccountIssueService;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.ConcurrentTestThreads;
import com.boaz.backend.support.TestcontainersBase;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * 커밋을 실제로 내야 확인되는 HOST 계정 발급·정리의 동시 요청(#285). 두 요청을 실제로 커밋하며 동시에 실행한다.
 * 교착처럼 업무 오류가 아닌 예외는 {@code Future.get}에서 드러나 테스트가 실패한다.
 *
 * <p>TC 번호는 서비스·컨트롤러 테스트의 기능별 번호에 이어 매긴다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("HOST 계정 발급·정리 동시 요청")
class HostAccountConcurrencyTest extends TestcontainersBase {

    private static final String PASSWORD = "Boaz!2026host";

    @Autowired HostAccountIssueService issueService;
    @Autowired GroupLeaderService leaderService;
    @Autowired GroupCommandService groupService;
    @Autowired EntityManagerFactory emf;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean AdminRepository adminRepository;

    private final ConcurrentTestThreads threads = new ConcurrentTestThreads();
    private final List<Long> memberIds = new ArrayList<>();
    private AttendanceFixtures fx;
    private TestEntityManager em;
    private Long seasonId;
    private Long requesterId;
    private Long ruleSetId;
    private Long ruleCreatorId;

    @BeforeEach
    void setUp() {
        em = new TestEntityManager(emf);
        fx = new AttendanceFixtures(em);
        tx.executeWithoutResult(status -> {
            seasonId = fx.season(2031, ActivitySeason.Half.H1, ActivitySeason.Status.ACTIVE).getId();
            ruleSetId = fx.ruleSetId();
            ruleCreatorId = fx.ruleCreatorId();
            requesterId = ruleCreatorId;
        });
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        // 멈춰 둔 요청이 잠금을 쥔 채 남지 않게, 행을 지우기 전에 스레드를 모두 끝낸다.
        threads.close();
        for (String table : List.of("admin_group_leader", "group_membership", "activity_group", "member_enrollment")) {
            jdbc.update("DELETE FROM " + table + " WHERE activity_season_id = ?", seasonId);
        }
        jdbc.update("DELETE FROM activity_season WHERE id = ?", seasonId);
        for (Long memberId : memberIds) {
            jdbc.update("DELETE t FROM refresh_token t JOIN admin a ON a.id = t.account_id"
                    + " WHERE t.account_type = 'ADMIN' AND a.member_id = ?", memberId);
            jdbc.update("DELETE FROM admin WHERE member_id = ?", memberId);
            jdbc.update("DELETE FROM member WHERE id = ?", memberId);
        }
        jdbc.update("DELETE FROM score_rule WHERE rule_set_id = ?", ruleSetId);
        jdbc.update("DELETE FROM score_rule_set WHERE id = ?", ruleSetId);
        jdbc.update("DELETE FROM admin WHERE id = ?", ruleCreatorId);
        memberIds.clear();
    }

    // ── 도우미 ──────────────────────────────────────────────────────

    private <T> T committed(Supplier<T> action) {
        return tx.execute(status -> action.get());
    }

    private Member member(String name) {
        Member member = fx.member(name);
        memberIds.add(member.getId());
        return member;
    }

    private ActivitySeason season() {
        return em.find(ActivitySeason.class, seasonId);
    }

    /** 결과: 성공이면 응답, 업무 오류면 그 예외. 그 밖의 예외(교착 등)는 테스트를 실패시킨다. */
    private record Outcome<T>(T value, CustomException error) {

        ErrorCode code() {
            return error == null ? null : error.getErrorCode();
        }
    }

    private <T> List<Outcome<T>> runConcurrently(Callable<T> first, Callable<T> second) throws Exception {
        ExecutorService pool = threads.pool(2);
        Future<Outcome<T>> a = pool.submit(outcomeOf(first));
        Future<Outcome<T>> b = pool.submit(outcomeOf(second));
        return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
    }

    private static <T> Callable<Outcome<T>> outcomeOf(Callable<T> action) {
        return () -> {
            try {
                return new Outcome<>(action.call(), null);
            } catch (CustomException e) {
                return new Outcome<>(null, e);
            }
        };
    }

    /** 스파이한 리포지토리 프록시의 원래 동작. 인터페이스 메서드라 {@code callRealMethod}를 쓸 수 없다. */
    private Answer<?> real() {
        return mockingDetails(adminRepository).getMockCreationSettings().getDefaultAnswer();
    }

    private Admin requester() {
        return tx.execute(status -> em.find(Admin.class, requesterId));
    }

    private static HostAccountIssueRequest issueRequest(Long enrollmentId, String username) {
        HostAccountIssueRequest request = new HostAccountIssueRequest();
        ReflectionTestUtils.setField(request, "enrollmentId", enrollmentId);
        ReflectionTestUtils.setField(request, "username", username);
        ReflectionTestUtils.setField(request, "password", PASSWORD);
        return request;
    }

    private static GroupLeaderChangeRequest changeRequest(Long enrollmentId, Long version) {
        GroupLeaderChangeRequest request = new GroupLeaderChangeRequest();
        ReflectionTestUtils.setField(request, "enrollmentId", enrollmentId);
        ReflectionTestUtils.setField(request, "version", version);
        return request;
    }

    private int liveAccounts(Long memberId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM admin WHERE member_id = ? AND deleted_at IS NULL",
                Integer.class, memberId);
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

    // ── ATT-81 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-81 TC-016 같은 회원에게 두 계정 발급이 동시에 오면 하나만 성공하고 다른 쪽은 DUPLICATE_MEMBER_ACCOUNT. "
            + "활성 계정 검사를 둘 다 통과한 뒤 uk_admin_live_member가 막는다")
    void sameMemberIssue() throws Exception {
        record Setup(Long groupId, Long enrollmentId, Long memberId) {
        }
        Setup setup = committed(() -> {
            Member minsu = member("김민수");
            MemberEnrollment enrollment = fx.enroll(minsu, season());
            ActivityGroup team = fx.advTeam(season(), "ADV 1팀");
            fx.assignLeader(team, enrollment);
            return new Setup(team.getId(), enrollment.getId(), minsu.getId());
        });
        CyclicBarrier barrier = new CyclicBarrier(2);
        threads.onClose(barrier::reset);
        // 두 요청이 활성 계정 검사를 마친 뒤 username 검사에서 만나게 한다.
        doAnswer(inv -> {
            barrier.await(10, TimeUnit.SECONDS);
            return real().answer(inv);
        }).when(adminRepository).existsByUsernameAndDeletedAtIsNull(anyString());
        Admin requester = requester();

        List<Outcome<Object>> outcomes = runConcurrently(
                () -> issueService.issue(setup.groupId(), issueRequest(setup.enrollmentId(), "minsu_a"), requester),
                () -> issueService.issue(setup.groupId(), issueRequest(setup.enrollmentId(), "minsu_b"), requester));

        assertThat(outcomes).extracting(Outcome::code)
                .containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_MEMBER_ACCOUNT);
        assertThat(liveAccounts(setup.memberId())).isOne();
    }

    @Test
    @DisplayName("ATT-81 TC-017 발급이 그룹을 공유 잠금한 동안 같은 그룹의 그룹장 교체(ATT-31)는 그룹 잠금에서 기다린다. 발급이 "
            + "커밋된 뒤 교체가 이어서 방금 만든 이전 그룹장의 HOST 계정을 정리한다")
    void issueThenChange() throws Exception {
        record Setup(Long groupId, Long leaderEnrollmentId, Long nextEnrollmentId, Long leaderMemberId) {
        }
        Setup setup = committed(() -> {
            Member minsu = member("김민수");
            Member jihoon = member("박지훈");
            MemberEnrollment leader = fx.enroll(minsu, season());
            MemberEnrollment next = fx.enroll(jihoon, season());
            ActivityGroup team = fx.advTeam(season(), "ADV 1팀");
            fx.assignLeader(team, leader);
            fx.addMember(team, leader);
            fx.addMember(team, next);
            return new Setup(team.getId(), leader.getId(), next.getId(), minsu.getId());
        });
        CountDownLatch paused = new CountDownLatch(1);
        CountDownLatch gate = threads.gate();
        AtomicBoolean first = new AtomicBoolean(true);
        // 발급이 그룹 공유 잠금과 회원 잠금을 쥔 채 활성 계정 검사 직전에 멈춘다. 교체의 계정 정리 호출은 멈추지 않는다.
        doAnswer(inv -> {
            if (first.getAndSet(false)) {
                paused.countDown();
                gate.await(10, TimeUnit.SECONDS);
            }
            return real().answer(inv);
        }).when(adminRepository).findLiveIdByMemberId(anyLong());
        Admin requester = requester();
        ExecutorService pool = threads.pool(2);

        Future<Outcome<Object>> issue = pool.submit(outcomeOf(() -> issueService.issue(setup.groupId(),
                issueRequest(setup.leaderEnrollmentId(), "minsu_kim"), requester)));
        assertThat(paused.await(10, TimeUnit.SECONDS)).isTrue();
        Future<Outcome<GroupLeaderChangeResponse>> change = pool.submit(outcomeOf(() ->
                leaderService.change(setup.groupId(), changeRequest(setup.nextEnrollmentId(), 0L))));
        awaitLockWait();
        gate.countDown();

        assertThat(issue.get(30, TimeUnit.SECONDS).code()).isNull();
        Outcome<GroupLeaderChangeResponse> changed = change.get(30, TimeUnit.SECONDS);
        assertThat(changed.code()).isNull();
        assertThat(changed.value().previousLeaderAccountRemoved()).isTrue();
        assertThat(liveAccounts(setup.leaderMemberId())).isZero();
    }

    // ── ATT-28 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-28 TC-018 HOST 한 명이 그룹장인 두 그룹을 동시에 삭제하면 계정 행 잠금으로 줄 서서, 나중 삭제가 남은 그룹이 "
            + "없는 것을 보고 계정을 정리한다(둘 다 상대 그룹을 보고 계정을 남기는 쓰기 스큐가 없다)")
    void twoRevocationsOfSameHost() throws Exception {
        record Setup(Long team1, Long team2, Long hostMemberId) {
        }
        Setup setup = committed(() -> {
            Member host = member("최유진");
            fx.admin(host);
            MemberEnrollment hostEnrollment = fx.enroll(host, season());
            ActivityGroup team1 = fx.advTeam(season(), "ADV 1팀");
            ActivityGroup team2 = fx.advTeam(season(), "ADV 2팀");
            fx.assignLeader(team1, hostEnrollment);
            fx.assignLeader(team2, hostEnrollment);
            return new Setup(team1.getId(), team2.getId(), host.getId());
        });
        CyclicBarrier barrier = new CyclicBarrier(2);
        threads.onClose(barrier::reset);
        // 두 삭제가 각자 그룹장 해임을 DB에 보낸 뒤, 계정 행을 잠그기 직전에 만난다. 둘 다 상대 그룹의 그룹장 행을 아직 현재
        // 그룹장으로 본다.
        doAnswer(inv -> {
            barrier.await(10, TimeUnit.SECONDS);
            return real().answer(inv);
        }).when(adminRepository).findLiveIdByMemberId(anyLong());

        List<Outcome<Object>> outcomes = runConcurrently(
                () -> {
                    groupService.delete(setup.team1(), 0L);
                    return null;
                },
                () -> {
                    groupService.delete(setup.team2(), 0L);
                    return null;
                });

        assertThat(outcomes).extracting(Outcome::code).containsOnlyNulls();
        assertThat(liveAccounts(setup.hostMemberId())).isZero();
    }
}
