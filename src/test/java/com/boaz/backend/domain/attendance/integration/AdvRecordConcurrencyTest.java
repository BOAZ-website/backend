package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.SeasonRequests;
import com.boaz.backend.domain.attendance.dto.request.AdvRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.AdvTrackRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentUpdateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvTrackRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.service.AdvRecordCommandService;
import com.boaz.backend.domain.attendance.service.AdvTrackRecordCommandService;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.attendance.service.GroupCommandService;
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
 * ADV 출결 직접 입력(ATT-42)·부문 출결 입력(ATT-86)과 같은 반기·주차·팀·등록을 바꾸는 요청이 겹치는 경우. 실제로 커밋하는 두 트랜잭션으로 본다. 방식은
 * {@link BaseRecordConcurrencyTest}와 같다: 먼저 시작한 요청을 잠금을 잡은 직후 멈춰 두고, 나중 요청이 그 잠금을 기다리는 것을
 * 확인한 뒤 이어 간다. TC 번호는 각 기능의 서비스·컨트롤러 테스트에 이어 매긴다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("ADV 출결 입력 동시 쓰기")
class AdvRecordConcurrencyTest extends TestcontainersBase {

    @Autowired AdvRecordCommandService advService;
    @Autowired AdvTrackRecordCommandService trackService;
    @Autowired GroupCommandService groupService;
    @Autowired RosterCommandService rosterService;
    @Autowired SeasonCommandService seasonService;
    @Autowired SeasonWeekCommandService weekService;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean MemberEnrollmentRepository enrollmentRepository;
    @MockitoSpyBean SeasonWeekRepository weekRepository;
    @MockitoSpyBean ActivityGroupRepository groupRepository;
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
        body.put("name", "32-2");
        body.put("base_term", 84);
        body.put("adv_term", 83);
        body.put("void_week_nos", new ArrayList<>());
        seasonId = seasonService.create(SeasonRequests.read(body, SeasonCreateRequest.class)).id();
        adminId = tx.execute(status -> {
            Member member = member("운영진", Track.ENGINEERING);
            Admin admin = Admin.builder()
                    .username("adv_conc_" + member.getId()).password("{noop}pw").role(Admin.Role.TEAM)
                    .name("운영").track(Track.ENGINEERING).term(83).teamName(Admin.TeamName.운영지원팀)
                    .memberId(member.getId()).build();
            em.persist(admin);
            return admin.getId();
        });
        jdbc.update("UPDATE activity_season SET status = 'ACTIVE', adv_leader_entry_from_week_no = 1 WHERE id = ?",
                seasonId);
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
    private record Outcome(Object value, CustomException error) {

        ErrorCode code() {
            return error == null ? null : error.getErrorCode();
        }

        AdvRecordsResponse response() {
            return (AdvRecordsResponse) value;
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

    /** ATT-42가 반기·그룹·등록을 잠근 채 멈추게 한다. */
    private void holdSaveLocks(CountDownLatch locked) {
        doAnswer(holdingFirstCall(enrollmentRepository, locked)).when(enrollmentRepository).lockForShareByIdIn(any());
    }

    private Member member(String name, Track track) {
        Member member = Member.builder().term(83).track(track).name(name).status(Member.Status.ACTIVE).build();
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

    /** 커밋한 엔지니어링 ADV 팀과 구성원. 그룹장은 두지 않는다. */
    private Long team(String name, Long... members) {
        return tx.execute(status -> {
            ActivityGroup team = ActivityGroup.builder().activitySeasonId(seasonId)
                    .groupType(ActivityGroup.GroupType.ADV_TEAM).name(name).track(Track.ENGINEERING).build();
            em.persist(team);
            for (Long enrollmentId : members) {
                em.persist(GroupMembership.builder().groupId(team.getId()).enrollmentId(enrollmentId)
                        .activitySeasonId(seasonId).build());
            }
            return team.getId();
        });
    }

    private Long weekId(int weekNo) {
        return jdbc.queryForObject("SELECT id FROM season_week WHERE activity_season_id = ? AND week_no = ?",
                Long.class, seasonId, weekNo);
    }

    private Callable<AdvRecordsResponse> save(int weekNo, Long groupId, Long enrollmentId, Status status) {
        return () -> {
            BaseRecordsRequest.Cell cell = new BaseRecordsRequest.Cell();
            ReflectionTestUtils.setField(cell, "enrollmentId", enrollmentId);
            ReflectionTestUtils.setField(cell, "status", JsonNullable.of(status));
            ReflectionTestUtils.setField(cell, "recordId", JsonNullable.of(null));
            ReflectionTestUtils.setField(cell, "version", JsonNullable.of(null));
            AdvRecordsRequest request = new AdvRecordsRequest();
            ReflectionTestUtils.setField(request, "weekId", weekId(weekNo));
            ReflectionTestUtils.setField(request, "groupId", groupId);
            ReflectionTestUtils.setField(request, "cells", List.of(cell));
            return advService.save(request, adminId);
        };
    }

    /** 부문 입력 한 칸. 부문은 모든 회원의 본래 부문인 분석이다. */
    private Callable<AdvTrackRecordsResponse> saveTrack(int weekNo, Long enrollmentId, Status status) {
        return () -> {
            BaseRecordsRequest.Cell cell = new BaseRecordsRequest.Cell();
            ReflectionTestUtils.setField(cell, "enrollmentId", enrollmentId);
            ReflectionTestUtils.setField(cell, "status", JsonNullable.of(status));
            ReflectionTestUtils.setField(cell, "recordId", JsonNullable.of(null));
            ReflectionTestUtils.setField(cell, "version", JsonNullable.of(null));
            AdvTrackRecordsRequest request = new AdvTrackRecordsRequest();
            ReflectionTestUtils.setField(request, "weekId", weekId(weekNo));
            ReflectionTestUtils.setField(request, "track", Track.ANALYSIS);
            ReflectionTestUtils.setField(request, "cells", List.of(cell));
            return trackService.save(request, adminId);
        };
    }

    private static Result onlyTrackResult(Outcome outcome) {
        assertThat(outcome.error()).isNull();
        List<BaseRecordsResponse.Result> results = ((AdvTrackRecordsResponse) outcome.value()).results();
        assertThat(results).hasSize(1);
        return results.get(0).result();
    }

    private void leaderEntryFrom(int advWeekNo) {
        jdbc.update("UPDATE activity_season SET adv_leader_entry_from_week_no = ? WHERE id = ?", advWeekNo, seasonId);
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

    // ── ATT-42 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-42 TC-015 휴강 변경(ATT-09)과 같은 주차 입력이 겹치면 반기 잠금 순서대로 처리하고, 어느 쪽이 먼저든 둘 다 성공한다")
    void voidWeek() throws Exception {
        Long minsu = enroll("김민수", null);
        Long teamId = team("ADV 1팀", minsu);

        CountDownLatch voidLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(weekRepository, voidLocked)).when(weekRepository).findBySeasonForUpdate(anyLong());
        List<Outcome> voidFirst = runConcurrently(() -> weekService.changeVoid(weekId(2), true, false),
                after(voidLocked, save(2, teamId, minsu, Status.PRESENT)));

        CountDownLatch saveLocked = new CountDownLatch(1);
        holdSaveLocks(saveLocked);
        List<Outcome> saveFirst = runConcurrently(save(3, teamId, minsu, Status.PRESENT),
                after(saveLocked, () -> weekService.changeVoid(weekId(3), true, false)));

        assertThat(voidFirst.get(0).error()).isNull();
        assertThat(voidFirst.get(1).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(0).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(1).error()).isNull();
        assertThat(records(minsu)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM season_week WHERE activity_season_id = ? AND is_void",
                Integer.class, seasonId)).isEqualTo(2);
    }

    @Test
    @DisplayName("ATT-42 TC-016 같은 팀·주차 첫 입력 두 건이 겹치면 그룹 잠금으로 줄 서 출석부는 하나만 생긴다. 다른 칸이면 둘 다 CREATED, 같은 "
            + "칸이면 나중 요청은 먼저 생긴 기록을 보고 CONFLICT다")
    void sameTeam() throws Exception {
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);
        Long teamId = team("ADV 1팀", minsu, jihun);

        CountDownLatch firstLocked = new CountDownLatch(1);
        holdSaveLocks(firstLocked);
        List<Outcome> otherCells = runConcurrently(save(1, teamId, minsu, Status.PRESENT),
                after(firstLocked, save(1, teamId, jihun, Status.REMOTE)));

        CountDownLatch secondLocked = new CountDownLatch(1);
        holdSaveLocks(secondLocked);
        List<Outcome> sameCell = runConcurrently(save(2, teamId, minsu, Status.PRESENT),
                after(secondLocked, save(2, teamId, minsu, Status.LATE)));

        assertThat(otherCells).extracting(Outcome::onlyResult).containsExactly(Result.CREATED, Result.CREATED);
        assertThat(otherCells.get(1).response().summary().recordedCount()).isEqualTo(2);
        assertThat(sameCell).extracting(Outcome::onlyResult).containsExactly(Result.CREATED, Result.CONFLICT);
        assertThat(sameCell.get(1).response().results().get(0).record().status()).isEqualTo(Status.PRESENT);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance_session WHERE activity_season_id = ?",
                Integer.class, seasonId)).isEqualTo(2);
    }

    @Test
    @DisplayName("ATT-42 TC-017 그룹 삭제(ATT-28)와 입력이 겹치면 그룹 잠금 순서대로 처리한다. 삭제가 먼저면 입력은 404 GROUP_NOT_FOUND, "
            + "입력이 먼저면 삭제는 기다렸다가 기록을 보고 409 GROUP_IN_USE")
    void deleteGroup() throws Exception {
        Long minsu = enroll("김민수", null);
        Long first = team("ADV 1팀", minsu);
        Long second = team("ADV 2팀", minsu);

        CountDownLatch deleteLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(groupRepository, deleteLocked)).when(groupRepository).findByIdForUpdate(anyLong());
        List<Outcome> deleteFirst = runConcurrently(delete(first),
                after(deleteLocked, save(1, first, minsu, Status.PRESENT)));

        CountDownLatch saveLocked = new CountDownLatch(1);
        holdSaveLocks(saveLocked);
        List<Outcome> saveFirst = runConcurrently(save(1, second, minsu, Status.PRESENT),
                after(saveLocked, delete(second)));

        assertThat(deleteFirst.get(0).error()).isNull();
        assertThat(deleteFirst.get(1).code()).isEqualTo(ErrorCode.GROUP_NOT_FOUND);
        assertThat(saveFirst.get(0).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(1).code()).isEqualTo(ErrorCode.GROUP_IN_USE);
        assertThat(records(minsu)).isEqualTo(1);
    }

    private Callable<?> delete(Long groupId) {
        return () -> {
            groupService.delete(groupId, 0L);
            return null;
        };
    }

    @Test
    @DisplayName("ATT-42 TC-018 명단 수정(ATT-21)의 병행 부문 삭제와 그 부문 팀 입력이 같은 등록에 오면 등록 잠금 순서대로 처리한다. 수정이 "
            + "먼저면 팀 소속이 남아 있어 입력은 CREATED, 입력이 먼저면 수정은 기다렸다가 기록을 보고 409 ENROLLMENT_IN_USE")
    void parallelTrackChange() throws Exception {
        Long first = enroll("최유진", Track.ENGINEERING);
        Long second = enroll("정하늘", Track.ENGINEERING);
        Long teamId = team("ADV 1팀", first, second);

        CountDownLatch updateLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, updateLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> updateFirst = runConcurrently(updateEnrollment(first, "parallelTrack", null),
                after(updateLocked, save(1, teamId, first, Status.PRESENT)));

        CountDownLatch saveLocked = new CountDownLatch(1);
        holdSaveLocks(saveLocked);
        List<Outcome> saveFirst = runConcurrently(save(1, teamId, second, Status.PRESENT),
                after(saveLocked, updateEnrollment(second, "parallelTrack", null)));

        assertThat(updateFirst.get(0).error()).isNull();
        assertThat(updateFirst.get(1).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(0).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(jdbc.queryForObject("SELECT parallel_track FROM member_enrollment WHERE id = ?", String.class,
                second)).isEqualTo("ENGINEERING");
    }

    @Test
    @DisplayName("ATT-42 TC-023 휴동 처리(ATT-21)와 입력이 같은 등록에 오면 등록 잠금 순서대로 처리한다. 휴동이 먼저면 입력은 기다렸다가 "
            + "INVALID, 입력이 먼저면 CREATED이고 휴동은 기다렸다가 성공하며 기록은 남는다")
    void leave() throws Exception {
        Long first = enroll("김민수", null);
        Long second = enroll("박지훈", null);
        Long teamId = team("ADV 1팀", first, second);

        CountDownLatch updateLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, updateLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> updateFirst = runConcurrently(updateEnrollment(first, "isOnLeave", true),
                after(updateLocked, save(1, teamId, first, Status.PRESENT)));

        CountDownLatch saveLocked = new CountDownLatch(1);
        holdSaveLocks(saveLocked);
        List<Outcome> saveFirst = runConcurrently(save(1, teamId, second, Status.PRESENT),
                after(saveLocked, updateEnrollment(second, "isOnLeave", true)));

        assertThat(updateFirst.get(0).error()).isNull();
        assertThat(updateFirst.get(1).onlyResult()).isEqualTo(Result.INVALID);
        assertThat(records(first)).isZero();
        assertThat(saveFirst.get(0).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(1).error()).isNull();
        assertThat(records(second)).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-42 TC-019 등록 취소(ATT-22)와 입력이 같은 등록에 오면 등록 잠금 순서대로 처리한다. 취소가 먼저면 지워진 소속을 보고 "
            + "INVALID, 입력이 먼저면 취소는 기다렸다가 기록을 보고 409 ENROLLMENT_IN_USE")
    void cancelEnrollment() throws Exception {
        Long first = enroll("김민수", null);
        Long second = enroll("박지훈", null);
        Long teamId = team("ADV 1팀", first, second);

        CountDownLatch cancelLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, cancelLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> cancelFirst = runConcurrently(cancel(first),
                after(cancelLocked, save(1, teamId, first, Status.PRESENT)));

        CountDownLatch saveLocked = new CountDownLatch(1);
        holdSaveLocks(saveLocked);
        List<Outcome> saveFirst = runConcurrently(save(1, teamId, second, Status.PRESENT),
                after(saveLocked, cancel(second)));

        assertThat(cancelFirst.get(0).error()).isNull();
        assertThat(cancelFirst.get(1).onlyResult()).isEqualTo(Result.INVALID);
        assertThat(records(first)).isZero();
        assertThat(saveFirst.get(0).onlyResult()).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        assertThat(records(second)).isEqualTo(1);
    }

    @Test
    @DisplayName("ATT-42 TC-025 휴강 변경(ATT-09)으로 팀 입력 주차가 부문 입력 주차로 바뀌는 중에 온 입력은 기다렸다가 바뀐 구간을 보고 409 "
            + "ADV_TRACK_ENTRY_WEEK다")
    void entryModeChange() throws Exception {
        leaderEntryFrom(3);
        Long minsu = enroll("김민수", null);
        Long teamId = team("ADV 1팀", minsu);

        // 2주차를 휴강으로 바꾸면 3주차의 ADV 번호가 3에서 2로 내려간다.
        CountDownLatch voidLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(weekRepository, voidLocked)).when(weekRepository).findBySeasonForUpdate(anyLong());
        List<Outcome> outcomes = runConcurrently(() -> weekService.changeVoid(weekId(2), true, false),
                after(voidLocked, save(3, teamId, minsu, Status.PRESENT)));

        assertThat(outcomes.get(0).error()).isNull();
        assertThat(outcomes.get(1).code()).isEqualTo(ErrorCode.ADV_TRACK_ENTRY_WEEK);
        assertThat(records(minsu)).isZero();
    }

    @Test
    @DisplayName("ATT-42 TC-026 [예외] 일정 수정(ATT-04)이 그 주차를 지우는 중에 온 입력은 기다렸다가 404 WEEK_NOT_FOUND다")
    void weekRemoved() throws Exception {
        Long minsu = enroll("김민수", null);
        Long teamId = team("ADV 1팀", minsu);

        List<Outcome> outcomes = removeLastWeekThen(save(22, teamId, minsu, Status.PRESENT));

        assertThat(outcomes.get(0).error()).isNull();
        assertThat(outcomes.get(1).code()).isEqualTo(ErrorCode.WEEK_NOT_FOUND);
    }

    /** 학기를 한 주 줄여 마지막 22주차를 지우는 수정이 커밋하기 전에 {@code action}을 보낸다. 일정은 준비 중인 반기만 고칠 수 있다. */
    private List<Outcome> removeLastWeekThen(Callable<?> action) throws Exception {
        jdbc.update("UPDATE activity_season SET status = 'DRAFT' WHERE id = ?", seasonId);
        SeasonUpdateRequest shorter = SeasonRequests.read(Map.of("periods",
                List.of(SeasonRequests.period("SEMESTER", "2026-08-31", "2026-12-06"))), SeasonUpdateRequest.class);
        CountDownLatch removed = new CountDownLatch(1);
        doAnswer(holdingFirstCall(weekRepository, removed)).when(weekRepository).deleteAll(any());
        return runConcurrently(() -> seasonService.update(seasonId, shorter), after(removed, action));
    }

    // ── ATT-86 ──────────────────────────────────────────────────────

    @Test
    @DisplayName("ATT-86 TC-011 같은 주차·부문의 첫 입력 두 건이 동시에 오면 출석부는 하나만 생긴다. 다른 칸이면 둘 다 CREATED, 같은 칸이면 "
            + "나중 요청은 먼저 생긴 기록을 보고 CONFLICT다. 교착 없음")
    void trackSameSession() throws Exception {
        leaderEntryFrom(4);
        Long minsu = enroll("김민수", null);
        Long jihun = enroll("박지훈", null);

        CountDownLatch firstInserted = new CountDownLatch(1);
        holdSessionInsert(firstInserted);
        List<Outcome> otherCells = runConcurrently(saveTrack(1, minsu, Status.PRESENT),
                after(firstInserted, saveTrack(1, jihun, Status.REMOTE)));

        CountDownLatch secondInserted = new CountDownLatch(1);
        holdSessionInsert(secondInserted);
        List<Outcome> sameCell = runConcurrently(saveTrack(2, minsu, Status.PRESENT),
                after(secondInserted, saveTrack(2, minsu, Status.LATE)));

        assertThat(otherCells).extracting(AdvRecordConcurrencyTest::onlyTrackResult)
                .containsExactly(Result.CREATED, Result.CREATED);
        assertThat(sameCell).extracting(AdvRecordConcurrencyTest::onlyTrackResult)
                .containsExactly(Result.CREATED, Result.CONFLICT);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance_session WHERE activity_season_id = ?"
                + " AND track = 'ANALYSIS' AND group_id IS NULL", Integer.class, seasonId)).isEqualTo(2);
    }

    private void holdSessionInsert(CountDownLatch inserted) {
        doAnswer(holdingFirstCall(sessionRepository, inserted)).when(sessionRepository)
                .insertIfAbsent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("ATT-86 TC-012 휴강 변경(ATT-09)으로 팀 입력 주차가 부문 입력 주차로 바뀌는 중에 온 입력은 기다렸다가 바뀐 구간을 보고 저장한다")
    void trackEntryModeChange() throws Exception {
        leaderEntryFrom(3);
        Long minsu = enroll("김민수", null);
        assertThat(outcomeOf(saveTrack(3, minsu, Status.PRESENT)).call().code())
                .isEqualTo(ErrorCode.ADV_TEAM_ENTRY_WEEK);

        CountDownLatch voidLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(weekRepository, voidLocked)).when(weekRepository).findBySeasonForUpdate(anyLong());
        List<Outcome> outcomes = runConcurrently(() -> weekService.changeVoid(weekId(2), true, false),
                after(voidLocked, saveTrack(3, minsu, Status.PRESENT)));

        assertThat(outcomes.get(0).error()).isNull();
        assertThat(onlyTrackResult(outcomes.get(1))).isEqualTo(Result.CREATED);
    }

    @Test
    @DisplayName("ATT-86 TC-013 휴동 처리(ATT-21)·등록 취소(ATT-22)와 입력이 같은 등록에 오면 등록 잠금 순서대로 처리한다. 휴동이 먼저면 입력은 "
            + "INVALID, 입력이 먼저면 취소는 기다렸다가 기록을 보고 409 ENROLLMENT_IN_USE")
    void trackEnrollmentChange() throws Exception {
        leaderEntryFrom(4);
        Long first = enroll("김민수", null);
        Long second = enroll("박지훈", null);

        CountDownLatch updateLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, updateLocked)).when(enrollmentRepository)
                .findByIdForUpdate(anyLong());
        List<Outcome> updateFirst = runConcurrently(updateEnrollment(first, "isOnLeave", true),
                after(updateLocked, saveTrack(1, first, Status.PRESENT)));

        CountDownLatch saveLocked = new CountDownLatch(1);
        doAnswer(holdingFirstCall(enrollmentRepository, saveLocked)).when(enrollmentRepository)
                .lockRosterForShareByIdIn(any());
        List<Outcome> saveFirst = runConcurrently(saveTrack(1, second, Status.PRESENT),
                after(saveLocked, cancel(second)));

        assertThat(updateFirst.get(0).error()).isNull();
        assertThat(onlyTrackResult(updateFirst.get(1))).isEqualTo(Result.INVALID);
        assertThat(onlyTrackResult(saveFirst.get(0))).isEqualTo(Result.CREATED);
        assertThat(saveFirst.get(1).code()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
    }

    @Test
    @DisplayName("ATT-86 TC-014 [예외] 일정 수정(ATT-04)이 그 주차를 지우는 중에 온 입력은 기다렸다가 404 WEEK_NOT_FOUND다")
    void trackWeekRemoved() throws Exception {
        Long minsu = enroll("김민수", null);

        List<Outcome> outcomes = removeLastWeekThen(saveTrack(22, minsu, Status.PRESENT));

        assertThat(outcomes.get(0).error()).isNull();
        assertThat(outcomes.get(1).code()).isEqualTo(ErrorCode.WEEK_NOT_FOUND);
    }
}
