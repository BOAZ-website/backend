package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.attendance.SeasonRequests;
import com.boaz.backend.domain.attendance.dto.request.GroupCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.service.GroupCommandService;
import com.boaz.backend.domain.attendance.service.RequiredScoreRuleKeys;
import com.boaz.backend.domain.attendance.service.SeasonCommandService;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * 그룹 쓰기 두 건을 실제로 커밋하며 동시에 실행한다. 두 요청이 <b>잠그기 전 읽기를 모두 마친 뒤</b> 잠그도록 장벽으로 맞추거나,
 * 한쪽이 잠금을 쥔 동안 다른 쪽이 그 잠금을 기다리는 것을 {@code performance_schema.data_lock_waits}로 확인한다.
 * 교착처럼 업무 오류가 아닌 예외는 {@code Future.get}에서 드러나 테스트가 실패한다.
 *
 * <p>TC 번호는 서비스·컨트롤러 테스트의 기능별 번호에 이어 매긴다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("그룹 동시 쓰기")
class GroupConcurrencyTest extends TestcontainersBase {

    @Autowired GroupCommandService groupService;
    @Autowired SeasonCommandService seasonService;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean MemberEnrollmentRepository enrollmentRepository;

    private final ConcurrentTestThreads threads = new ConcurrentTestThreads();
    private final List<Long> memberIds = new ArrayList<>();
    private CommittedRuleSet ruleSet;
    private CyclicBarrier barrier;
    private Long seasonId;
    private Long vacationId;

    /** 명세 예시 일정(26-2)에 이름·기수만 바꾼 준비(DRAFT) 반기. 방학 스터디 1주차는 3주차(2026-07-20)다. */
    @BeforeEach
    void setUp() {
        barrier = new CyclicBarrier(2);
        threads.onClose(barrier::reset);
        tx.executeWithoutResult(status -> ruleSet = CommittedRuleSet.create(em, RequiredScoreRuleKeys.ALL));
        Map<String, Object> body = SeasonRequests.createBody(ruleSet.ruleSetId());
        body.put("name", "30-1");
        body.put("half", "H1");
        body.put("base_term", 80);
        body.put("adv_term", 79);
        seasonId = seasonService.create(SeasonRequests.read(body, SeasonCreateRequest.class)).id();
        vacationId = jdbc.queryForObject("SELECT id FROM season_period WHERE activity_season_id = ?"
                + " AND period_type = 'VACATION'", Long.class, seasonId);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        // 실패한 테스트가 멈춰 둔 요청이 잠금을 쥔 채 남지 않게, 행을 지우기 전에 스레드를 모두 끝낸다.
        threads.close();
        // 이 테스트는 커밋을 실제로 내므로 만든 행을 직접 지운다(FK 역순).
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
    }

    // ── 도우미 ──────────────────────────────────────────────────────

    /** 결과: 성공이면 응답, 업무 오류면 그 예외. 그 밖의 예외(교착 등)는 테스트를 실패시킨다. */
    private record Outcome(GroupDetailResponse value, CustomException error) {

        ErrorCode code() {
            return error == null ? null : error.getErrorCode();
        }
    }

    private List<Outcome> runConcurrently(Callable<GroupDetailResponse> first, Callable<GroupDetailResponse> second)
            throws Exception {
        ExecutorService pool = threads.pool(2);
        try {
            Future<Outcome> a = pool.submit(outcomeOf(first));
            Future<Outcome> b = pool.submit(outcomeOf(second));
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private static Callable<Outcome> outcomeOf(Callable<GroupDetailResponse> action) {
        return () -> {
            try {
                return new Outcome(action.call(), null);
            } catch (CustomException e) {
                return new Outcome(null, e);
            }
        };
    }

    /** 두 요청이 잠그기 전 등록 읽기를 마친 뒤 만나게 한다. 리포지토리는 JDK 프록시라 스파이의 기본 응답을 부른다. */
    private void meetAfterKeyRead() {
        Answer<?> real = mockingDetails(enrollmentRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            Object result = real.answer(inv);
            barrier.await(10, TimeUnit.SECONDS);
            return result;
        }).when(enrollmentRepository).findKeysByIdIn(any());
    }

    /** 커밋한 회원과 이 반기 등록. */
    private Long enroll(String name) {
        return tx.execute(status -> {
            Member member = Member.builder().term(80).track(Track.ENGINEERING).name(name)
                    .status(Member.Status.ACTIVE).build();
            em.persist(member);
            memberIds.add(member.getId());
            MemberEnrollment enrollment = MemberEnrollment.builder().memberId(member.getId())
                    .activitySeasonId(seasonId).seasonRole(SeasonRole.ADV).menmenJoined(true).build();
            em.persist(enrollment);
            return enrollment.getId();
        });
    }

    private static GroupCreateRequest advTeam(String name, Long leader, Long... members) {
        GroupCreateRequest request = new GroupCreateRequest();
        ReflectionTestUtils.setField(request, "groupType", ActivityGroup.GroupType.ADV_TEAM);
        ReflectionTestUtils.setField(request, "track", Track.ENGINEERING);
        ReflectionTestUtils.setField(request, "name", name);
        ReflectionTestUtils.setField(request, "leaderEnrollmentId", leader);
        ReflectionTestUtils.setField(request, "memberEnrollmentIds", Arrays.asList(members));
        return request;
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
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

    // ── ATT-26 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-26 TC-020 같은 이름의 ADV 팀을 동시에 만들면 하나만 성공하고 다른 쪽은 DUPLICATE_GROUP_NAME")
    void sameName() throws Exception {
        Long leaderA = enroll("그룹장A");
        Long leaderB = enroll("그룹장B");
        meetAfterKeyRead();

        List<Outcome> outcomes = runConcurrently(() -> groupService.create(seasonId, advTeam("ADV 1팀", leaderA)),
                () -> groupService.create(seasonId, advTeam("ADV 1팀", leaderB)));

        assertThat(outcomes).extracting(Outcome::code).containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_GROUP_NAME);
        assertThat(count("SELECT COUNT(*) FROM activity_group WHERE activity_season_id = ?", seasonId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM admin_group_leader WHERE activity_season_id = ?", seasonId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-26 TC-021 겹치는 회원을 반대 순서로 담은 ADV 팀 두 개를 동시에 만들면 교착·500 없이 하나만 성공하고 "
            + "다른 쪽은 DUPLICATE_GROUP_MEMBERSHIP")
    void overlappingMembersReversed() throws Exception {
        Long leaderA = enroll("그룹장A");
        Long leaderB = enroll("그룹장B");
        Long first = enroll("구성원1");
        Long second = enroll("구성원2");
        meetAfterKeyRead();

        List<Outcome> outcomes = runConcurrently(
                () -> groupService.create(seasonId, advTeam("ADV 1팀", leaderA, first, second)),
                () -> groupService.create(seasonId, advTeam("ADV 2팀", leaderB, second, first)));

        assertThat(outcomes).extracting(Outcome::code)
                .containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
        CustomException loser = outcomes.stream().map(Outcome::error).filter(e -> e != null).findFirst().orElseThrow();
        assertThat(loser.getMessage()).isEqualTo("구성원1 회원은 이미 같은 종류의 다른 그룹에 속해 있습니다.");
        assertThat(count("SELECT COUNT(*) FROM activity_group WHERE activity_season_id = ?", seasonId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM group_membership WHERE enrollment_id IN (?, ?)", first, second))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("ATT-26 TC-022 반기 수정(ATT-04)이 반기를 잠근 동안 온 생성은 기다렸다가 진행하고, 응답의 활동 1주차가 바뀐 "
            + "설정을 반영한다: 방학 스터디 1주차가 3주차에서 4주차로")
    void createWaitsForSeasonUpdate() throws Exception {
        Long leader = enroll("그룹장A");
        Long member = enroll("구성원1");
        SeasonUpdateRequest update = SeasonRequests.read(Map.of("vacation_study_start_on", "2026-07-27"),
                SeasonUpdateRequest.class);
        GroupCreateRequest study = advTeam("방학 스터디", leader, member);
        ReflectionTestUtils.setField(study, "groupType", ActivityGroup.GroupType.STUDY);
        ReflectionTestUtils.setField(study, "studyKind", ActivityGroup.StudyKind.GENERAL);
        ReflectionTestUtils.setField(study, "seasonPeriodId", vacationId);
        ReflectionTestUtils.setField(study, "track", null);
        ReflectionTestUtils.setField(study, "plannedSessions", 7);
        CountDownLatch locked = new CountDownLatch(1);

        List<Outcome> outcomes = runConcurrently(() -> tx.execute(status -> {
            seasonService.update(seasonId, update);
            locked.countDown();
            try {
                awaitLockWait();
            } catch (SQLException | InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return null;
        }), () -> {
            if (!locked.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("반기 수정이 반기를 잠그지 못했다");
            }
            return groupService.create(seasonId, study);
        });

        assertThat(outcomes.get(0).error()).isNull();
        GroupDetailResponse created = outcomes.get(1).value();
        assertThat(created.activityFirstWeek().weekNo()).isEqualTo(4);
        assertThat(created.activityFirstWeek().weekId()).isEqualTo(jdbc.queryForObject(
                "SELECT id FROM season_week WHERE activity_season_id = ? AND week_no = 4", Long.class, seasonId));
    }

    @Test
    @DisplayName("ATT-26 TC-023 겹치지 않는 새 등록으로 ADV 팀 두 개를 동시에 만들면 교착 없이 둘 다 성공한다(소속 표의 같은 "
            + "인덱스 범위에 동시에 넣기)")
    void disjointMembers() throws Exception {
        Long leaderA = enroll("그룹장A");
        Long leaderB = enroll("그룹장B");
        Long first = enroll("구성원1");
        Long second = enroll("구성원2");
        meetAfterKeyRead();

        List<Outcome> outcomes = runConcurrently(
                () -> groupService.create(seasonId, advTeam("ADV 1팀", leaderA, first)),
                () -> groupService.create(seasonId, advTeam("ADV 2팀", leaderB, second)));

        assertThat(outcomes).extracting(Outcome::code).containsExactly(null, null);
        assertThat(count("SELECT COUNT(*) FROM group_membership WHERE activity_season_id = ?", seasonId))
                .isEqualTo(2);
    }
}
