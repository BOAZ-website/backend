package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.attendance.SeasonRequests;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentUpdateRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupLeaderChangeRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupMembershipRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupUpdateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService;
import com.boaz.backend.domain.attendance.service.GroupCommandService;
import com.boaz.backend.domain.attendance.service.GroupLeaderService;
import com.boaz.backend.domain.attendance.service.GroupMembershipService;
import com.boaz.backend.domain.attendance.service.RequiredScoreRuleKeys;
import com.boaz.backend.domain.attendance.service.RosterCommandService;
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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;

/**
 * 커밋을 실제로 내야 확인되는 그룹 쓰기: 동시 쓰기 두 건과, 도중 실패 때 전부 롤백되는지(ATT-28 TC-010), 첫 읽기 뒤 커밋된 출결을 보는지(ATT-27 TC-013, ATT-28 TC-012).
 *
 * <p>동시 쓰기는 두 건을 실제로 커밋하며 동시에 실행한다. 두 요청이 <b>잠그기 전 읽기를 모두 마친 뒤</b> 잠그도록 장벽으로 맞추거나,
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
    @Autowired GroupMembershipService membershipService;
    @Autowired GroupLeaderService leaderService;
    @Autowired RosterCommandService rosterService;
    @Autowired AttendanceRecordService recordService;
    @Autowired SeasonCommandService seasonService;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean MemberEnrollmentRepository enrollmentRepository;
    @MockitoSpyBean ActivityGroupRepository groupRepository;
    @MockitoSpyBean AdminGroupLeaderRepository leaderRepository;
    @MockitoSpyBean GroupMembershipRepository membershipRepository;
    @Autowired AttendanceSessionRepository sessionRepository;
    @Autowired AttendanceRecordRepository recordRepository;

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
        jdbc.update("DELETE r FROM attendance_record r JOIN attendance_session s ON s.id = r.session_id"
                + " WHERE s.activity_season_id = ?", seasonId);
        jdbc.update("DELETE FROM attendance_session WHERE activity_season_id = ?", seasonId);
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

    /** 두 요청이 잠그기 전 그룹의 반기 읽기를 마친 뒤 만나게 한다. */
    private void meetAfterGroupSeasonRead() {
        Answer<?> real = mockingDetails(groupRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            Object result = real.answer(inv);
            barrier.await(10, TimeUnit.SECONDS);
            return result;
        }).when(groupRepository).findLiveSeasonIdById(anyLong());
    }

    /**
     * 첫 요청이 그룹 행을 배타 잠금한 채, 두 번째 요청이 같은 그룹 잠금을 기다리기 시작할 때까지 멈추게 한다. 두 번째 요청은
     * {@code locked}가 열린 뒤 시작한다.
     */
    private void holdFirstGroupLock(CountDownLatch locked) {
        doAnswer(holdingFirstCall(groupRepository, locked)).when(groupRepository).findByIdForUpdate(anyLong());
    }

    private static Callable<GroupDetailResponse> after(CountDownLatch locked, Callable<GroupDetailResponse> action) {
        return () -> {
            if (!locked.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("첫 요청이 잠금을 잡지 못했다");
            }
            return action.call();
        };
    }

    private Callable<GroupDetailResponse> deleteGroup(Long groupId) {
        return () -> {
            groupService.delete(groupId, 0L);
            return null;
        };
    }

    /** 요청이 그룹의 반기 읽기(첫 일반 읽기)를 마친 직후, 다른 트랜잭션에서 그룹 출석부와 공식 출결을 커밋한다. */
    private void commitRecordAfterFirstRead(Long groupId, Long enrollmentId) {
        Long weekId = jdbc.queryForObject("SELECT id FROM season_week WHERE activity_season_id = ? ORDER BY week_no"
                + " LIMIT 1", Long.class, seasonId);
        Answer<?> real = mockingDetails(groupRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            Object result = real.answer(inv);
            threads.pool(1).submit(() -> tx.executeWithoutResult(status -> {
                AttendanceSession session = sessionRepository.saveAndFlush(
                        AttendanceSession.adv(seasonId, weekId, groupId));
                recordRepository.saveAndFlush(AttendanceRecord.builder()
                        .sessionId(session.getId()).enrollmentId(enrollmentId)
                        .status(AttendanceRecord.Status.PRESENT).source(AttendanceRecord.Source.DIRECT)
                        .build());
            })).get(10, TimeUnit.SECONDS);
            return result;
        }).when(groupRepository).findLiveSeasonIdById(anyLong());
    }

    /** 두 요청이 그룹과 등록을 모두 배타 잠금한 뒤, 소속을 확인하기 전에 만나게 한다. */
    private void meetAfterEnrollmentLock() {
        Answer<?> real = mockingDetails(enrollmentRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            Object result = real.answer(inv);
            barrier.await(10, TimeUnit.SECONDS);
            return result;
        }).when(enrollmentRepository).lockForUpdateByIdIn(any());
    }

    private Callable<GroupDetailResponse> assign(Long groupId, Long enrollmentId) {
        return () -> {
            membershipService.assign(groupId, membership(enrollmentId, versionOf(groupId)));
            return null;
        };
    }

    private static GroupMembershipRequest membership(Long enrollmentId, Long version) {
        GroupMembershipRequest request = new GroupMembershipRequest();
        ReflectionTestUtils.setField(request, "enrollmentId", enrollmentId);
        ReflectionTestUtils.setField(request, "version", version);
        return request;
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

    private Callable<GroupDetailResponse> changeLeader(Long groupId, Long enrollmentId) {
        return () -> {
            GroupLeaderChangeRequest request = new GroupLeaderChangeRequest();
            ReflectionTestUtils.setField(request, "enrollmentId", enrollmentId);
            ReflectionTestUtils.setField(request, "version", versionOf(groupId));
            leaderService.change(groupId, request);
            return null;
        };
    }

    private Callable<GroupDetailResponse> cancel(Long enrollmentId) {
        return () -> {
            rosterService.cancelEnrollment(enrollmentId, jdbc.queryForObject(
                    "SELECT version FROM member_enrollment WHERE id = ?", Long.class, enrollmentId));
            return null;
        };
    }

    private Long enrollmentVersion(Long enrollmentId) {
        return jdbc.queryForObject("SELECT version FROM member_enrollment WHERE id = ?", Long.class, enrollmentId);
    }

    private Callable<GroupDetailResponse> updateEnrollment(Long enrollmentId, String field, Object value) {
        return () -> {
            EnrollmentUpdateRequest request = new EnrollmentUpdateRequest();
            ReflectionTestUtils.setField(request, "version", enrollmentVersion(enrollmentId));
            ReflectionTestUtils.setField(request, field, JsonNullable.of(value));
            rosterService.updateEnrollment(enrollmentId, request);
            return null;
        };
    }

    private Callable<GroupDetailResponse> release(Long groupId, Long enrollmentId) {
        return () -> {
            membershipService.release(groupId, membership(enrollmentId, versionOf(groupId)));
            return null;
        };
    }

    /** 방학 기간의 엔지니어링 멘멘(구성원은 {@link #enroll}로 만든 엔지니어링 회원). */
    private GroupCreateRequest menmen(String name, Long leader, Long... members) {
        GroupCreateRequest request = advTeam(name, leader, members);
        ReflectionTestUtils.setField(request, "groupType", ActivityGroup.GroupType.STUDY);
        ReflectionTestUtils.setField(request, "studyKind", ActivityGroup.StudyKind.MENMEN);
        ReflectionTestUtils.setField(request, "seasonPeriodId", vacationId);
        ReflectionTestUtils.setField(request, "plannedSessions", 7);
        return request;
    }

    private List<Long> currentLeadersOf(Long groupId) {
        return jdbc.queryForList("SELECT enrollment_id FROM admin_group_leader WHERE group_id = ? AND revoked_at IS NULL",
                Long.class, groupId);
    }

    private boolean isCancelled(Long enrollmentId) {
        return count("SELECT COUNT(*) FROM member_enrollment WHERE id = ? AND deleted_at IS NOT NULL", enrollmentId) == 1;
    }

    private Long versionOf(Long groupId) {
        return jdbc.queryForObject("SELECT version FROM activity_group WHERE id = ?", Long.class, groupId);
    }

    private List<Long> membersOf(Long groupId) {
        return jdbc.queryForList("SELECT enrollment_id FROM group_membership WHERE group_id = ? ORDER BY enrollment_id",
                Long.class, groupId);
    }

    private static GroupUpdateRequest rename(String name) {
        GroupUpdateRequest request = new GroupUpdateRequest();
        ReflectionTestUtils.setField(request, "version", 0L);
        ReflectionTestUtils.setField(request, "name", JsonNullable.of(name));
        return request;
    }

    private Callable<GroupDetailResponse> changeTrack(Long groupId, Track track) {
        return () -> {
            GroupUpdateRequest request = new GroupUpdateRequest();
            ReflectionTestUtils.setField(request, "version", versionOf(groupId));
            ReflectionTestUtils.setField(request, "track", JsonNullable.of(track));
            return groupService.update(groupId, request);
        };
    }

    private Map<String, Object> groupRow(Long groupId) {
        return jdbc.queryForMap("SELECT name, version, deleted_at FROM activity_group WHERE id = ?", groupId);
    }

    /** 커밋한 회원과 이 반기 등록. */
    private Long enroll(String name) {
        return enroll(name, null);
    }

    private Long enroll(String name, Track parallelTrack) {
        return tx.execute(status -> {
            Member member = Member.builder().term(80).track(Track.ENGINEERING).name(name)
                    .status(Member.Status.ACTIVE).build();
            em.persist(member);
            memberIds.add(member.getId());
            MemberEnrollment enrollment = MemberEnrollment.builder().memberId(member.getId())
                    .activitySeasonId(seasonId).seasonRole(SeasonRole.ADV).menmenJoined(true)
                    .parallelTrack(parallelTrack).build();
            em.persist(enrollment);
            return enrollment.getId();
        });
    }

    /** 그룹장은 구성원 중에서 고르므로(ATT-26, 출결 담당 결정 2026-12-19) 구성원 목록 맨 앞에 그룹장을 넣는다. */
    private static GroupCreateRequest advTeam(String name, Long leader, Long... members) {
        GroupCreateRequest request = new GroupCreateRequest();
        ReflectionTestUtils.setField(request, "groupType", ActivityGroup.GroupType.ADV_TEAM);
        ReflectionTestUtils.setField(request, "track", Track.ENGINEERING);
        ReflectionTestUtils.setField(request, "name", name);
        ReflectionTestUtils.setField(request, "leaderEnrollmentId", leader);
        ReflectionTestUtils.setField(request, "memberEnrollmentIds", withLeader(leader, members));
        return request;
    }

    private static GroupCreateRequest advTeam(Track track, String name, Long leader, Long... members) {
        GroupCreateRequest request = advTeam(name, leader, members);
        ReflectionTestUtils.setField(request, "track", track);
        return request;
    }

    private List<Long> groupsOf(Long enrollmentId) {
        return jdbc.queryForList("SELECT group_id FROM group_membership WHERE enrollment_id = ? ORDER BY group_id",
                Long.class, enrollmentId);
    }

    /** 배정이 등록을 배타 잠금한 채, 다른 요청이 그 등록을 기다리게 한다. */
    private List<Outcome> assignFirst(Callable<GroupDetailResponse> assign, Callable<GroupDetailResponse> other)
            throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, locked)).when(enrollmentRepository).lockForUpdateByIdIn(any());
        return runConcurrently(assign, after(locked, other));
    }

    private static List<Long> withLeader(Long leader, Long... members) {
        Set<Long> ids = new LinkedHashSet<>(List.of(leader));
        ids.addAll(Arrays.asList(members));
        return List.copyOf(ids);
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
                .isEqualTo(4);
    }

    // ── ATT-27 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-27 TC-012 같은 그룹을 같은 version으로 동시에 수정하면 하나만 성공하고 다른 쪽은 OPTIMISTIC_LOCK_CONFLICT")
    void concurrentUpdates() throws Exception {
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", enroll("그룹장A"))).id();
        meetAfterGroupSeasonRead();

        List<Outcome> outcomes = runConcurrently(() -> groupService.update(groupId, rename("첫째")),
                () -> groupService.update(groupId, rename("둘째")));

        assertThat(outcomes).extracting(Outcome::code)
                .containsExactlyInAnyOrder(null, ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        String winner = outcomes.stream().map(Outcome::value).filter(v -> v != null).findFirst().orElseThrow().name();
        assertThat(groupRow(groupId)).containsEntry("name", winner).containsEntry("version", 1L);
    }

    @Test
    @DisplayName("ATT-27 TC-013 [예외] 수정이 그룹의 반기를 읽은 뒤 다른 요청이 그룹 출석부와 공식 출결을 커밋하면, 그 출결을 보고 "
            + "부문 변경은 409 GROUP_IN_USE")
    void trackChangeSeesRecordCommittedAfterFirstRead() {
        Long leader = enroll("그룹장A");
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", leader)).id();
        commitRecordAfterFirstRead(groupId, leader);
        GroupUpdateRequest request = new GroupUpdateRequest();
        ReflectionTestUtils.setField(request, "version", 0L);
        ReflectionTestUtils.setField(request, "track", JsonNullable.of(Track.ANALYSIS));

        assertThatThrownBy(() -> groupService.update(groupId, request))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.GROUP_IN_USE));
        assertThat(groupRow(groupId)).containsEntry("version", 0L);
    }

    @Test
    @DisplayName("ATT-27 TC-021 부문 변경이 구성원 목록을 읽은 뒤 등록을 잠그기 전에 등록 취소(ATT-22)가 커밋되면, 취소된 등록은 "
            + "구성원으로 보지 않는다. 병행을 포기한 회원이 취소돼 있으면 그 병행 부문으로 바꾸는 첫 요청이 성공한다")
    void trackChangeAfterCancelCommitted() throws Exception {
        Long quit = enroll("포기회원", Track.ANALYSIS);
        jdbc.update("UPDATE member_enrollment SET parallel_quit_on = ?, parallel_quit_type = 'GIVE_UP',"
                + " parallel_quit_reason = '개인 사정' WHERE id = ?", LocalDate.of(2026, 7, 20), quit);
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", enroll("그룹장A"), quit)).id();
        // 응답을 만들 때 구성원 목록을 다시 읽으므로 첫 읽기 뒤에만 취소를 커밋한다.
        Answer<?> real = mockingDetails(membershipRepository).getMockCreationSettings().getDefaultAnswer();
        AtomicBoolean cancelled = new AtomicBoolean();
        doAnswer(inv -> {
            Object result = real.answer(inv);
            if (cancelled.compareAndSet(false, true)) {
                threads.pool(1).submit(() -> cancel(quit).call()).get(10, TimeUnit.SECONDS);
            }
            return result;
        }).when(membershipRepository).findMembers(anyLong());

        GroupDetailResponse response = changeTrack(groupId, Track.ANALYSIS).call();

        assertThat(response.track()).isEqualTo(Track.ANALYSIS);
        assertThat(isCancelled(quit)).isTrue();
        assertThat(groupsOf(quit)).isEmpty();
    }

    @Test
    @DisplayName("ATT-27 TC-020 병행 회원의 두 번째 팀 배정과 첫 팀의 부문 변경이 같이 오면 등록 잠금 순서대로 처리한다. 배정이 "
            + "먼저면 부문 변경은 두 팀 소속을 보고, 부문 변경이 먼저면 배정은 바뀐 부문을 보고 409 DUPLICATE_GROUP_MEMBERSHIP. "
            + "병행 부문 팀이 둘인 소속은 남지 않는다")
    void secondTeamAssignAndTrackChange() throws Exception {
        Long first = enroll("구성원1", Track.ANALYSIS);
        Long second = enroll("구성원2", Track.ANALYSIS);
        Long ownA = groupService.create(seasonId, advTeam("ADV A", enroll("그룹장A"), first)).id();
        Long ownB = groupService.create(seasonId, advTeam("ADV B", enroll("그룹장B"), second)).id();
        Long parallel = groupService.create(seasonId, advTeam(Track.ANALYSIS, "ADV 병행", enroll("그룹장C"))).id();

        List<Outcome> assignFirst = assignFirst(assign(parallel, first), changeTrack(ownA, Track.ANALYSIS));
        List<Outcome> changeFirst = assignFirst(changeTrack(ownB, Track.ANALYSIS), assign(parallel, second));

        assertThat(assignFirst.get(0).error()).isNull();
        assertThat(assignFirst.get(1).code()).isEqualTo(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
        assertThat(changeFirst.get(0).error()).isNull();
        assertThat(changeFirst.get(1).code()).isEqualTo(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
        assertThat(groupsOf(first)).containsExactly(ownA, parallel);
        assertThat(groupsOf(second)).containsExactly(ownB);
        assertThat(jdbc.queryForList("SELECT track FROM activity_group WHERE id IN (?, ?) ORDER BY id", String.class,
                ownA, ownB)).containsExactly("ENGINEERING", "ANALYSIS");
    }

    // ── ATT-28 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-28 TC-010 삭제 표시와 그룹장 해임을 DB에 보낸 뒤 실패하면 둘 다 롤백된다")
    void rollsBackOnFailure() {
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", enroll("그룹장A"))).id();
        Answer<?> real = mockingDetails(groupRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            real.answer(inv);
            throw new IllegalStateException("flush 뒤 실패");
        }).when(groupRepository).flush();

        assertThatThrownBy(() -> groupService.delete(groupId, 0L)).isInstanceOf(IllegalStateException.class);

        assertThat(groupRow(groupId)).containsEntry("version", 0L).containsEntry("deleted_at", null);
        assertThat(count("SELECT COUNT(*) FROM admin_group_leader WHERE group_id = ? AND revoked_at IS NULL",
                groupId)).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-28 TC-011 삭제와 수정이 같은 그룹에 오면 그룹 잠금 순서대로 처리한다. 삭제가 먼저면 수정은 GROUP_NOT_FOUND, "
            + "수정이 먼저면 삭제는 OPTIMISTIC_LOCK_CONFLICT")
    void deleteAndUpdateInLockOrder() throws Exception {
        Long first = groupService.create(seasonId, advTeam("ADV 1팀", enroll("그룹장A"))).id();
        Long second = groupService.create(seasonId, advTeam("ADV 2팀", enroll("그룹장B"))).id();

        CountDownLatch deleteLocked = new CountDownLatch(1);
        holdFirstGroupLock(deleteLocked);
        List<Outcome> deleteFirst = runConcurrently(deleteGroup(first),
                after(deleteLocked, () -> groupService.update(first, rename("새 이름"))));

        CountDownLatch updateLocked = new CountDownLatch(1);
        holdFirstGroupLock(updateLocked);
        List<Outcome> updateFirst = runConcurrently(() -> groupService.update(second, rename("새 이름")),
                after(updateLocked, deleteGroup(second)));

        assertThat(deleteFirst.get(0).error()).isNull();
        assertThat(deleteFirst.get(1).code()).isEqualTo(ErrorCode.GROUP_NOT_FOUND);
        assertThat(groupRow(first).get("deleted_at")).isNotNull();
        assertThat(groupRow(first)).containsEntry("name", "ADV 1팀");
        assertThat(updateFirst.get(0).error()).isNull();
        assertThat(updateFirst.get(1).code()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(groupRow(second)).containsEntry("name", "새 이름").containsEntry("deleted_at", null);
    }

    @Test
    @DisplayName("ATT-28 TC-012 [예외] 삭제가 그룹의 반기를 읽은 뒤 다른 요청이 그룹 출석부와 공식 출결을 커밋하면, 그 출결을 보고 "
            + "409 GROUP_IN_USE")
    void seesRecordCommittedAfterFirstRead() {
        Long leader = enroll("그룹장A");
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", leader)).id();
        commitRecordAfterFirstRead(groupId, leader);

        assertThatThrownBy(() -> groupService.delete(groupId, 0L))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.GROUP_IN_USE));
        assertThat(groupRow(groupId)).containsEntry("deleted_at", null);
    }

    // ── ATT-29 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-29 TC-013 같은 그룹에 같은 version으로 두 명을 동시에 배정하면 하나만 성공하고 다른 쪽은 "
            + "OPTIMISTIC_LOCK_CONFLICT")
    void concurrentAssignsToSameGroup() throws Exception {
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", enroll("그룹장A"))).id();
        Long first = enroll("구성원1");
        Long second = enroll("구성원2");
        meetAfterGroupSeasonRead();

        List<Outcome> outcomes = runConcurrently(
                () -> {
                    membershipService.assign(groupId, membership(first, 0L));
                    return null;
                },
                () -> {
                    membershipService.assign(groupId, membership(second, 0L));
                    return null;
                });

        assertThat(outcomes).extracting(Outcome::code)
                .containsExactlyInAnyOrder(null, ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(membersOf(groupId)).hasSize(2);
        assertThat(versionOf(groupId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("ATT-29 TC-014 같은 회원을 다른 ADV 팀 두 곳에 동시에 넣으면(배정 × 배정, 생성 × 배정) 하나만 성공하고 다른 "
            + "쪽은 DUPLICATE_GROUP_MEMBERSHIP")
    void sameMemberToTwoTeams() throws Exception {
        Long teamA = groupService.create(seasonId, advTeam("ADV 1팀", enroll("그룹장A"))).id();
        Long teamB = groupService.create(seasonId, advTeam("ADV 2팀", enroll("그룹장B"))).id();
        Long leaderC = enroll("그룹장C");
        Long first = enroll("구성원1");
        Long second = enroll("구성원2");
        meetAfterKeyRead();

        List<Outcome> assignAssign = runConcurrently(assign(teamA, first), assign(teamB, first));
        List<Outcome> createAssign = runConcurrently(
                () -> groupService.create(seasonId, advTeam("ADV 3팀", leaderC, second)), assign(teamA, second));

        assertThat(assignAssign).extracting(Outcome::code)
                .containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
        assertThat(createAssign).extracting(Outcome::code)
                .containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
        assertThat(count("SELECT COUNT(*) FROM group_membership WHERE enrollment_id = ?", first)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM group_membership WHERE enrollment_id = ?", second)).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-29 TC-015 배정이 등록을 배타 잠금한 동안 같은 회원의 BASE 출결 저장은 기다렸다가 진행하고, 둘 다 성공한다")
    void assignAndBaseSave() throws Exception {
        Long leader = enroll("그룹장A");
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", leader)).id();
        Long member = enroll("구성원1");
        AttendanceSession base = tx.execute(status -> {
            Map<String, Object> week = jdbc.queryForMap("SELECT id, start_date FROM season_week"
                    + " WHERE activity_season_id = ? ORDER BY week_no LIMIT 1", seasonId);
            return sessionRepository.saveAndFlush(AttendanceSession.base(seasonId, ((Number) week.get("id")).longValue(),
                    Track.ENGINEERING, ((java.sql.Date) week.get("start_date")).toLocalDate()));
        });
        CountDownLatch locked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, locked)).when(enrollmentRepository).lockForUpdateByIdIn(any());
        List<AttendanceRecordService.CellResult> saved = new ArrayList<>();

        List<Outcome> outcomes = runConcurrently(assign(groupId, member), after(locked, () -> {
            saved.addAll(recordService.write(base, AttendanceRecordService.WriteContext.direct(null),
                    List.of(AttendanceRecordService.Cell.ofEnrollment(member, AttendanceRecord.Status.PRESENT, null,
                            null, null))));
            return null;
        }));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(saved).singleElement().extracting(AttendanceRecordService.CellResult::result)
                .isEqualTo(AttendanceRecordService.Result.CREATED);
        assertThat(membersOf(groupId)).containsExactly(leader, member);
    }

    @Test
    @DisplayName("ATT-29 TC-016 맞바꾸기 배정 두 건(A{f}·B{e}에 e→A, f→B)이 동시에 와도 교착 없이 둘 다 "
            + "DUPLICATE_GROUP_MEMBERSHIP으로 끝난다")
    void swapAssignsWithoutDeadlock() throws Exception {
        Long e = enroll("구성원E");
        Long f = enroll("구성원F");
        Long leaderA = enroll("그룹장A");
        Long leaderB = enroll("그룹장B");
        Long teamA = groupService.create(seasonId, advTeam("ADV 1팀", leaderA, f)).id();
        Long teamB = groupService.create(seasonId, advTeam("ADV 2팀", leaderB, e)).id();
        meetAfterEnrollmentLock();

        List<Outcome> outcomes = runConcurrently(assign(teamA, e), assign(teamB, f));

        assertThat(outcomes).extracting(Outcome::code)
                .containsExactly(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP, ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
        assertThat(outcomes.get(0).error().getMessage()).isEqualTo("구성원E 회원은 이미 같은 종류의 다른 그룹에 속해 있습니다.");
        assertThat(membersOf(teamA)).containsExactly(f, leaderA);
        assertThat(membersOf(teamB)).containsExactly(e, leaderB);
    }

    @Test
    @DisplayName("ATT-29 TC-017 그룹 삭제(ATT-28)와 배정이 같은 그룹에 오면 그룹 잠금 순서대로 처리한다. 삭제가 먼저면 배정은 "
            + "GROUP_NOT_FOUND, 배정이 먼저면 삭제는 OPTIMISTIC_LOCK_CONFLICT")
    void deleteAndAssignInLockOrder() throws Exception {
        Long leaderA = enroll("그룹장A");
        Long leaderB = enroll("그룹장B");
        Long first = groupService.create(seasonId, advTeam("ADV 1팀", leaderA)).id();
        Long second = groupService.create(seasonId, advTeam("ADV 2팀", leaderB)).id();
        Long member = enroll("구성원1");
        Long other = enroll("구성원2");

        CountDownLatch deleteLocked = new CountDownLatch(1);
        holdFirstGroupLock(deleteLocked);
        List<Outcome> deleteFirst = runConcurrently(deleteGroup(first), after(deleteLocked, () -> {
            membershipService.assign(first, membership(member, 0L));
            return null;
        }));

        CountDownLatch assignLocked = new CountDownLatch(1);
        holdFirstGroupLock(assignLocked);
        List<Outcome> assignFirst = runConcurrently(() -> {
            membershipService.assign(second, membership(other, 0L));
            return null;
        }, after(assignLocked, deleteGroup(second)));

        assertThat(deleteFirst.get(0).error()).isNull();
        assertThat(deleteFirst.get(1).code()).isEqualTo(ErrorCode.GROUP_NOT_FOUND);
        assertThat(membersOf(first)).containsExactly(leaderA);
        assertThat(assignFirst.get(0).error()).isNull();
        assertThat(assignFirst.get(1).code()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(membersOf(second)).containsExactly(leaderB, other);
        assertThat(groupRow(second)).containsEntry("deleted_at", null).containsEntry("version", 1L);
    }

    @Test
    @DisplayName("ATT-29 TC-018 겹치지 않는 등록으로 ADV 팀 생성(ATT-26)과 다른 팀 배정이 동시에 오면 교착 없이 둘 다 성공한다"
            + "(소속 표의 같은 인덱스 범위에 동시에 넣기)")
    void createAndAssignDisjoint() throws Exception {
        Long leaderA = enroll("그룹장A");
        Long teamA = groupService.create(seasonId, advTeam("ADV 1팀", leaderA)).id();
        Long leaderB = enroll("그룹장B");
        Long first = enroll("구성원1");
        Long second = enroll("구성원2");
        meetAfterKeyRead();

        List<Outcome> outcomes = runConcurrently(
                () -> groupService.create(seasonId, advTeam("ADV 2팀", leaderB, first)), assign(teamA, second));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(membersOf(teamA)).containsExactly(leaderA, second);
        assertThat(count("SELECT COUNT(*) FROM group_membership WHERE enrollment_id = ?", first)).isEqualTo(1);
    }

    // ── ATT-31 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-31 TC-014 교체와 새 그룹장 등록 취소(ATT-22)가 동시에 오면 등록 잠금 순서대로 처리한다. 교체가 먼저면 취소는 "
            + "ENROLLMENT_IN_USE, 취소가 먼저면 교체는 ENROLLMENT_NOT_FOUND")
    void changeAndCancelNewLeader() throws Exception {
        Long nextA = enroll("새그룹장A");
        Long nextB = enroll("새그룹장B");
        // 새 그룹장은 그룹 구성원 중에서 고른다.
        Long first = groupService.create(seasonId, advTeam("ADV 1팀", enroll("그룹장A"), nextA)).id();
        Long second = groupService.create(seasonId, advTeam("ADV 2팀", enroll("그룹장B"), nextB)).id();

        CountDownLatch changeLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, changeLocked)).when(enrollmentRepository)
                .lockForShareByIdIn(any());
        List<Outcome> changeFirst = runConcurrently(changeLeader(first, nextA), after(changeLocked, cancel(nextA)));

        CountDownLatch cancelLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, cancelLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> cancelFirst = runConcurrently(cancel(nextB), after(cancelLocked, changeLeader(second, nextB)));

        assertThat(changeFirst.get(0).error()).isNull();
        assertThat(changeFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(currentLeadersOf(first)).containsExactly(nextA);
        assertThat(isCancelled(nextA)).isFalse();
        assertThat(cancelFirst.get(0).error()).isNull();
        assertThat(cancelFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_NOT_FOUND);
        assertThat(isCancelled(nextB)).isTrue();
        assertThat(currentLeadersOf(second)).hasSize(1).doesNotContain(nextB);
        assertThat(versionOf(second)).isZero();
    }

    @Test
    @DisplayName("ATT-31 TC-015 같은 그룹을 같은 version으로 동시에 교체하면 하나만 성공하고 다른 쪽은 OPTIMISTIC_LOCK_CONFLICT. "
            + "현재 그룹장은 하나다")
    void concurrentChanges() throws Exception {
        Long nextA = enroll("새그룹장A");
        Long nextB = enroll("새그룹장B");
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", enroll("그룹장A"), nextA, nextB)).id();
        meetAfterGroupSeasonRead();

        List<Outcome> outcomes = runConcurrently(changeLeader(groupId, nextA), changeLeader(groupId, nextB));

        assertThat(outcomes).extracting(Outcome::code).containsExactlyInAnyOrder(null,
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        Long winner = outcomes.get(0).error() == null ? nextA : nextB;
        assertThat(currentLeadersOf(groupId)).containsExactly(winner);
        assertThat(versionOf(groupId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("ATT-31 TC-016 교체와 이전 그룹장 등록 취소(ATT-22)가 동시에 와도 교착 없이 교체는 성공하고 취소는 "
            + "ENROLLMENT_IN_USE다(어느 쪽이 먼저 등록을 잠가도 같다)")
    void changeAndCancelPreviousLeader() throws Exception {
        Long leaderA = enroll("그룹장A");
        Long leaderB = enroll("그룹장B");
        Long nextA = enroll("새그룹장A");
        Long nextB = enroll("새그룹장B");
        Long first = groupService.create(seasonId, advTeam("ADV 1팀", leaderA, nextA)).id();
        Long second = groupService.create(seasonId, advTeam("ADV 2팀", leaderB, nextB)).id();

        CountDownLatch changeLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, changeLocked)).when(enrollmentRepository)
                .lockForShareByIdIn(any());
        List<Outcome> changeFirst = runConcurrently(changeLeader(first, nextA), after(changeLocked, cancel(leaderA)));

        CountDownLatch cancelLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, cancelLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> cancelFirst = runConcurrently(cancel(leaderB), after(cancelLocked, changeLeader(second, nextB)));

        assertThat(changeFirst.get(0).error()).isNull();
        assertThat(changeFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(cancelFirst.get(0).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(cancelFirst.get(1).error()).isNull();
        assertThat(currentLeadersOf(first)).containsExactly(nextA);
        assertThat(currentLeadersOf(second)).containsExactly(nextB);
        assertThat(isCancelled(leaderA)).isFalse();
        assertThat(isCancelled(leaderB)).isFalse();
    }

    @Test
    @DisplayName("ATT-31 TC-017 해임·새 그룹장을 DB에 보낸 뒤 version을 올리다 실패하면 모두 롤백된다")
    void changeRollsBackOnFailure() {
        Long leader = enroll("그룹장A");
        Long next = enroll("새그룹장A");
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", leader, next)).id();
        Answer<?> real = mockingDetails(groupRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            real.answer(inv);
            throw new IllegalStateException("version 올린 뒤 실패");
        }).when(groupRepository).incrementVersion(anyLong());

        assertThatThrownBy(() -> changeLeader(groupId, next).call()).isInstanceOf(IllegalStateException.class);

        assertThat(currentLeadersOf(groupId)).containsExactly(leader);
        assertThat(count("SELECT COUNT(*) FROM admin_group_leader WHERE group_id = ?", groupId)).isEqualTo(1);
        assertThat(versionOf(groupId)).isZero();
    }

    @Test
    @DisplayName("ATT-31 TC-022 같은 회원 X에 대해 해제(ATT-30)와 X로의 그룹장 교체가 같은 version으로 오면 그룹 잠금 순서대로 "
            + "처리하고 나중 요청은 OPTIMISTIC_LOCK_CONFLICT다. 어느 쪽이 먼저여도 현재 그룹장은 구성원이다")
    void releaseAndChangeToSameMember() throws Exception {
        Long leaderA = enroll("그룹장A");
        Long leaderB = enroll("그룹장B");
        Long x = enroll("구성원X");
        Long y = enroll("구성원Y");
        Long first = groupService.create(seasonId, advTeam("ADV 1팀", leaderA, x)).id();
        Long second = groupService.create(seasonId, advTeam("ADV 2팀", leaderB, y)).id();

        CountDownLatch releaseLocked = new CountDownLatch(1);
        holdFirstGroupLock(releaseLocked);
        List<Outcome> releaseFirst = runConcurrently(release(first, x), after(releaseLocked, changeLeader(first, x)));

        CountDownLatch changeLocked = new CountDownLatch(1);
        holdFirstGroupLock(changeLocked);
        List<Outcome> changeFirst = runConcurrently(changeLeader(second, y), after(changeLocked, release(second, y)));

        assertThat(releaseFirst.get(0).error()).isNull();
        assertThat(releaseFirst.get(1).code()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(currentLeadersOf(first)).containsExactly(leaderA);
        assertThat(membersOf(first)).containsExactly(leaderA);
        assertThat(changeFirst.get(0).error()).isNull();
        assertThat(changeFirst.get(1).code()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(currentLeadersOf(second)).containsExactly(y);
        assertThat(membersOf(second)).containsExactly(leaderB, y);
        assertThat(versionOf(first)).isEqualTo(1L);
        assertThat(versionOf(second)).isEqualTo(1L);
    }

    // ── ATT-21·22·30·83 소속 ─────────────────────────────────────────

    @Test
    @DisplayName("ATT-21 TC-015 멘멘 배정과 menmen_joined=false 수정이 같은 등록에 오면 등록 잠금 순서대로 처리한다. 배정이 먼저면 "
            + "수정은 소속을 보고 ENROLLMENT_IN_USE, 수정이 먼저면 배정은 바뀐 값을 보고 400 INVALID_INPUT_VALUE")
    void menmenAssignAndLeave() throws Exception {
        Long groupId = groupService.create(seasonId, menmen("멘멘 A", enroll("그룹장A"), enroll("구성원0"))).id();
        Long first = enroll("구성원1");
        Long second = enroll("구성원2");

        CountDownLatch assignLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, assignLocked)).when(enrollmentRepository)
                .lockForUpdateByIdIn(any());
        List<Outcome> assignFirst = runConcurrently(assign(groupId, first),
                after(assignLocked, updateEnrollment(first, "menmenJoined", false)));

        CountDownLatch updateLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, updateLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> updateFirst = runConcurrently(updateEnrollment(second, "menmenJoined", false),
                after(updateLocked, assign(groupId, second)));

        assertThat(assignFirst.get(0).error()).isNull();
        assertThat(assignFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(updateFirst.get(0).error()).isNull();
        assertThat(updateFirst.get(1).code()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(membersOf(groupId)).contains(first).doesNotContain(second);
        assertThat(count("SELECT COUNT(*) FROM member_enrollment WHERE id = ? AND menmen_joined = FALSE", second))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-21 TC-016 ADV 팀 배정과 구분 변경(ADV→BASE)이 같은 등록에 오면 등록 잠금 순서대로 처리한다. 배정이 먼저면 "
            + "수정은 ENROLLMENT_IN_USE, 수정이 먼저면 배정은 바뀐 값을 보고 400 INVALID_INPUT_VALUE")
    void advAssignAndRoleChange() throws Exception {
        Long leader = enroll("그룹장A");
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", leader)).id();
        Long first = enroll("구성원1");
        Long second = enroll("구성원2");

        CountDownLatch assignLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, assignLocked)).when(enrollmentRepository)
                .lockForUpdateByIdIn(any());
        List<Outcome> assignFirst = runConcurrently(assign(groupId, first),
                after(assignLocked, updateEnrollment(first, "seasonRole", SeasonRole.BASE)));

        CountDownLatch updateLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, updateLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> updateFirst = runConcurrently(updateEnrollment(second, "seasonRole", SeasonRole.BASE),
                after(updateLocked, assign(groupId, second)));

        assertThat(assignFirst.get(0).error()).isNull();
        assertThat(assignFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(updateFirst.get(0).error()).isNull();
        assertThat(updateFirst.get(1).code()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(membersOf(groupId)).containsExactly(leader, first);
    }

    @Test
    @DisplayName("ATT-21 TC-017 새 ADV 팀 생성(구성원 e)과 e의 구분 변경이 동시에 오면 등록 잠금 순서대로 처리한다. 생성이 먼저 "
            + "커밋하면 수정은 새 팀 소속을 보고 ENROLLMENT_IN_USE, 수정이 먼저면 생성은 바뀐 값을 보고 400 INVALID_INPUT_VALUE")
    void createAndRoleChange() throws Exception {
        Long first = enroll("구성원1");
        Long second = enroll("구성원2");
        Long leaderA = enroll("그룹장A");
        Long leaderB = enroll("그룹장B");

        CountDownLatch createLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, createLocked)).when(enrollmentRepository)
                .lockForUpdateByIdIn(any());
        List<Outcome> createFirst = runConcurrently(() -> groupService.create(seasonId, advTeam("ADV 1팀", leaderA,
                first)), after(createLocked, updateEnrollment(first, "seasonRole", SeasonRole.BASE)));

        CountDownLatch updateLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, updateLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> updateFirst = runConcurrently(updateEnrollment(second, "seasonRole", SeasonRole.BASE),
                after(updateLocked, () -> groupService.create(seasonId, advTeam("ADV 2팀", leaderB, second))));

        assertThat(createFirst.get(0).error()).isNull();
        assertThat(createFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(updateFirst.get(0).error()).isNull();
        assertThat(updateFirst.get(1).code()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(count("SELECT COUNT(*) FROM group_membership WHERE enrollment_id IN (?, ?)", first, second))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM activity_group WHERE name = ?", "ADV 2팀")).isZero();
    }

    @Test
    @DisplayName("ATT-21 TC-026 병행 회원의 두 번째 ADV 팀 배정과 병행 부문 변경·삭제가 같은 등록에 오면 등록 잠금 순서대로 처리한다. "
            + "배정이 먼저면 수정은 두 팀 소속을 보고 ENROLLMENT_IN_USE, 수정이 먼저면 배정은 바뀐 병행 부문을 보고 "
            + "DUPLICATE_GROUP_MEMBERSHIP")
    void secondTeamAssignAndParallelTrackChange() throws Exception {
        for (Track target : Arrays.asList(null, Track.VISUALIZATION)) {
            String suffix = target == null ? "삭제" : "변경";
            Long first = enroll("구성원1" + suffix, Track.ANALYSIS);
            Long second = enroll("구성원2" + suffix, Track.ANALYSIS);
            Long own = groupService.create(seasonId, advTeam("ADV " + suffix, enroll("그룹장A"), first, second)).id();
            Long parallel = groupService.create(seasonId,
                    advTeam(Track.ANALYSIS, "ADV " + suffix, enroll("그룹장B"))).id();

            List<Outcome> assignFirst = assignFirst(assign(parallel, first),
                    updateEnrollment(first, "parallelTrack", target));

            CountDownLatch updateLocked = new CountDownLatch(1);
            doAnswer(holdingFirstCall(enrollmentRepository, updateLocked)).when(enrollmentRepository)
                    .findByIdForUpdate(anyLong());
            List<Outcome> updateFirst = runConcurrently(updateEnrollment(second, "parallelTrack", target),
                    after(updateLocked, assign(parallel, second)));

            assertThat(assignFirst.get(0).error()).isNull();
            assertThat(assignFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
            assertThat(updateFirst.get(0).error()).isNull();
            assertThat(updateFirst.get(1).code()).isEqualTo(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
            assertThat(groupsOf(first)).containsExactly(own, parallel);
            assertThat(groupsOf(second)).containsExactly(own);
        }
    }

    @Test
    @DisplayName("ATT-22 TC-014 배정과 같은 등록 취소가 동시에 오면 등록 잠금 순서대로 처리한다. 배정이 먼저면 취소는 기다렸다가 "
            + "소속을 지우고 성공, 취소가 먼저면 배정은 ENROLLMENT_NOT_FOUND")
    void assignAndCancel() throws Exception {
        Long leader = enroll("그룹장A");
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", leader)).id();
        Long first = enroll("구성원1");
        Long second = enroll("구성원2");

        CountDownLatch assignLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, assignLocked)).when(enrollmentRepository)
                .lockForUpdateByIdIn(any());
        List<Outcome> assignFirst = runConcurrently(assign(groupId, first), after(assignLocked, cancel(first)));

        CountDownLatch cancelLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, cancelLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> cancelFirst = runConcurrently(cancel(second), after(cancelLocked, assign(groupId, second)));

        assertThat(assignFirst).extracting(Outcome::error).containsOnlyNulls();
        assertThat(cancelFirst.get(0).error()).isNull();
        assertThat(cancelFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_NOT_FOUND);
        assertThat(isCancelled(first)).isTrue();
        assertThat(isCancelled(second)).isTrue();
        assertThat(membersOf(groupId)).containsExactly(leader);
    }

    @Test
    @DisplayName("ATT-22 TC-015 서로 다른 등록의 취소(e1)와 그룹 생성(그룹장 e2, 구성원 e3)이 겹쳐도 교착 없이 둘 다 성공한다"
            + "(스모크 확인): 생성이 소속을 넣고 그룹장을 넣기 전에 멈춘 동안, 취소가 기다림 없이 소속 DELETE와 그룹장 이력 "
            + "확인을 마친다")
    void cancelAndCreateDisjoint() throws Exception {
        Long cancelled = enroll("취소할회원");
        Long leader = enroll("그룹장A");
        Long member = enroll("구성원1");
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch checked = new CountDownLatch(1);
        AtomicBoolean cancelRanWhileCreateHeld = new AtomicBoolean();
        Answer<?> realMembership = mockingDetails(membershipRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            Object result = realMembership.answer(inv);
            inserted.countDown();
            cancelRanWhileCreateHeld.set(checked.await(10, TimeUnit.SECONDS));
            return result;
        }).when(membershipRepository).saveAllAndFlush(any());
        Answer<?> realLeader = mockingDetails(leaderRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            Object result = realLeader.answer(inv);
            checked.countDown();
            return result;
        }).when(leaderRepository).lockAnyByEnrollmentForShare(anyLong());

        List<Outcome> outcomes = runConcurrently(
                () -> groupService.create(seasonId, advTeam("ADV 1팀", leader, member)),
                after(inserted, cancel(cancelled)));

        assertThat(cancelRanWhileCreateHeld).isTrue();
        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(isCancelled(cancelled)).isTrue();
        assertThat(count("SELECT COUNT(*) FROM group_membership WHERE enrollment_id = ?", member)).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-22 TC-016 [예외] 그룹장 이력 때문에 409로 끝난 취소는 먼저 지운 소속도 롤백한다")
    void cancelRollsBackMembershipDelete() {
        // 그룹장은 구성원 중에서 고르므로, 이 등록은 ADV 1팀의 그룹장이자 구성원이다.
        Long enrollment = enroll("그룹장A");
        groupService.create(seasonId, advTeam("ADV 1팀", enrollment));

        assertThatThrownBy(() -> cancel(enrollment).call()).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE));
        verify(membershipRepository).deleteByEnrollmentId(enrollment);

        assertThat(count("SELECT COUNT(*) FROM group_membership WHERE enrollment_id = ?", enrollment)).isEqualTo(1);
        assertThat(isCancelled(enrollment)).isFalse();
    }

    @Test
    @DisplayName("ATT-30 TC-009 해제와 같은 등록 취소(ATT-22)가 동시에 와도 교착 없이 등록 잠금 순서대로 처리한다. 해제가 먼저면 "
            + "둘 다 성공, 취소가 먼저면 해제는 소속이 없어 INVALID_INPUT_VALUE")
    void releaseAndCancel() throws Exception {
        Long first = enroll("구성원1");
        Long second = enroll("구성원2");
        Long leader = enroll("그룹장A");
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", leader, first, second)).id();

        CountDownLatch releaseLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, releaseLocked)).when(enrollmentRepository)
                .lockForShareByIdIn(any());
        List<Outcome> releaseFirst = runConcurrently(release(groupId, first), after(releaseLocked, cancel(first)));

        CountDownLatch cancelLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, cancelLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> cancelFirst = runConcurrently(cancel(second), after(cancelLocked, release(groupId, second)));

        assertThat(releaseFirst).extracting(Outcome::error).containsOnlyNulls();
        assertThat(cancelFirst.get(0).error()).isNull();
        assertThat(cancelFirst.get(1).code()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(membersOf(groupId)).containsExactly(leader);
        assertThat(versionOf(groupId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("ATT-30 TC-016 두 번째 ADV 팀 배정과 다른 팀 해제가 같은 등록에 오면 서로 다른 그룹을 잠근 채 등록에서 줄 서고 교착이 "
            + "없다. 본래 부문 팀 해제와 병행 부문 팀 배정은 어느 순서든 둘 다 성공한다. 병행 부문 팀을 옮길 때는 배정이 먼저면 "
            + "DUPLICATE_GROUP_MEMBERSHIP, 해제가 먼저면 둘 다 성공한다")
    void secondTeamAssignAndRelease() throws Exception {
        Long first = enroll("구성원1", Track.ANALYSIS);
        Long second = enroll("구성원2", Track.ANALYSIS);
        Long own = groupService.create(seasonId, advTeam("ADV 1팀", enroll("그룹장A"), first, second)).id();
        Long parallel = groupService.create(seasonId, advTeam(Track.ANALYSIS, "ADV 1팀", enroll("그룹장B"))).id();
        Long next = groupService.create(seasonId, advTeam(Track.ANALYSIS, "ADV 2팀", enroll("그룹장C"))).id();

        List<Outcome> assignFirst = assignFirst(assign(parallel, first), release(own, first));
        List<Outcome> releaseFirst = releaseFirst(release(own, second), assign(parallel, second));

        assertThat(assignFirst).extracting(Outcome::error).containsOnlyNulls();
        assertThat(releaseFirst).extracting(Outcome::error).containsOnlyNulls();
        assertThat(groupsOf(first)).containsExactly(parallel);
        assertThat(groupsOf(second)).containsExactly(parallel);

        List<Outcome> moveAssignFirst = assignFirst(assign(next, first), release(parallel, first));
        List<Outcome> moveReleaseFirst = releaseFirst(release(parallel, second), assign(next, second));

        assertThat(moveAssignFirst.get(0).code()).isEqualTo(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
        assertThat(moveAssignFirst.get(1).error()).isNull();
        assertThat(moveReleaseFirst).extracting(Outcome::error).containsOnlyNulls();
        assertThat(groupsOf(first)).isEmpty();
        assertThat(groupsOf(second)).containsExactly(next);
    }

    private List<Outcome> releaseFirst(Callable<GroupDetailResponse> release, Callable<GroupDetailResponse> assign)
            throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, locked)).when(enrollmentRepository).lockForShareByIdIn(any());
        return runConcurrently(release, after(locked, assign));
    }

    @Test
    @DisplayName("ATT-83 TC-013 소속을 넣는 배정이 커밋하기 전에 반기 삭제가 오면, 삭제는 기다렸다가 새 소속까지 모두 지운다")
    void deleteWaitsForAssign() throws Exception {
        Long groupId = groupService.create(seasonId, advTeam("ADV 1팀", enroll("그룹장A"))).id();
        Long member = enroll("구성원1");
        CountDownLatch inserted = new CountDownLatch(1);
        doAnswer(holdingFirstCall(membershipRepository, inserted)).when(membershipRepository).saveAndFlush(any());

        List<Outcome> outcomes = runConcurrently(assign(groupId, member), after(inserted, () -> {
            seasonService.delete(seasonId);
            return null;
        }));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(count("SELECT COUNT(*) FROM group_membership WHERE activity_season_id = ?", seasonId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM activity_group WHERE activity_season_id = ?", seasonId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM activity_season WHERE id = ?", seasonId)).isZero();
    }
}
