package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.attendance.dto.request.EnrollmentCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentUpdateRequest;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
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
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * 반기 명단 쓰기 두 건이 <b>둘 다 잠금 없는 확인을 마친 뒤</b> 쓰도록 장벽({@link CyclicBarrier})으로 맞춰 놓고 결과를 본다.
 * 타이밍에 기대지 않는다. 교착 상태처럼 업무 오류가 아닌 예외는 {@code Future.get}에서 드러나 테스트가 실패한다.
 *
 * <p>TC 번호는 {@code RosterCommandServiceTest}의 기능별 번호에 이어 매긴다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("반기 명단 동시 쓰기")
class RosterConcurrencyTest extends TestcontainersBase {

    @Autowired RosterCommandService service;
    @Autowired EntityManager em;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean MemberEnrollmentRepository enrollmentRepository;

    private final ConcurrentTestThreads threads = new ConcurrentTestThreads();
    private Long seasonId;
    private CommittedRuleSet ruleSet;
    private final List<Long> memberIds = new ArrayList<>();
    private CyclicBarrier barrier;

    @BeforeEach
    void setUp() {
        barrier = new CyclicBarrier(2);
        threads.onClose(barrier::reset);
        // 리포지토리는 JDK 프록시라 callRealMethod를 쓸 수 없다. 스파이의 기본 응답(원래 리포지토리에 위임)을 부른다.
        Answer<?> real = mockingDetails(enrollmentRepository).getMockCreationSettings().getDefaultAnswer();
        Answer<?> thenMeet = inv -> {
            Object result = real.answer(inv);
            barrier.await(10, TimeUnit.SECONDS);
            return result;
        };
        doAnswer(thenMeet).when(enrollmentRepository).findStates(anyLong(), any());
        doAnswer(thenMeet).when(enrollmentRepository).findLiveKey(anyLong());

        tx.executeWithoutResult(status -> {
            ruleSet = CommittedRuleSet.create(em);
            LocalDate start = LocalDate.of(2032, 1, 5);
            ActivitySeason season = ActivitySeason.builder()
                    .name("32-1").baseTerm(92).advTerm(91).baseStartOn(start).advStartOn(start)
                    .vacationStudyStartOn(start).semesterStudyStartOn(start.plusMonths(2))
                    .year(2032).half(ActivitySeason.Half.H1).status(ActivitySeason.Status.ACTIVE)
                    .scoreRuleSetId(ruleSet.ruleSetId())
                    .build();
            em.persist(season);
            seasonId = season.getId();
            for (String name : List.of("동시A", "동시B")) {
                Member member = Member.builder()
                        .term(92).track(Track.ENGINEERING).name(name).status(Member.Status.ACTIVE).build();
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
        jdbc.update("DELETE FROM member_enrollment WHERE activity_season_id = ?", seasonId);
        jdbc.update("DELETE FROM member WHERE id IN (?, ?)", memberIds.get(0), memberIds.get(1));
        jdbc.update("DELETE FROM activity_season WHERE id = ?", seasonId);
        ruleSet.delete(jdbc);
        memberIds.clear();
    }

    /** 결과: 성공이면 null, 업무 오류면 그 예외. */
    private record Outcome(CustomException error) {

        ErrorCode code() {
            return error == null ? null : error.getErrorCode();
        }
    }

    private List<Outcome> runConcurrently(Runnable first, Runnable second) throws Exception {
        ExecutorService pool = threads.pool(2);
        try {
            Future<Outcome> a = pool.submit(outcomeOf(first));
            Future<Outcome> b = pool.submit(outcomeOf(second));
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private static Callable<Outcome> outcomeOf(Runnable action) {
        return () -> {
            try {
                action.run();
                return new Outcome(null);
            } catch (CustomException e) {
                return new Outcome(e);
            }
        };
    }

    private static EnrollmentCreateRequest create(Long... memberIds) {
        List<EnrollmentCreateRequest.Item> items = Arrays.stream(memberIds).map(id -> {
            EnrollmentCreateRequest.Item item = new EnrollmentCreateRequest.Item();
            ReflectionTestUtils.setField(item, "memberId", id);
            ReflectionTestUtils.setField(item, "seasonRole", SeasonRole.COMPLETED);
            return item;
        }).toList();
        EnrollmentCreateRequest request = new EnrollmentCreateRequest();
        ReflectionTestUtils.setField(request, "enrollments", items);
        return request;
    }

    private Long enroll(Long memberId) {
        return tx.execute(status -> {
            MemberEnrollment enrollment = MemberEnrollment.builder()
                    .memberId(memberId).activitySeasonId(seasonId)
                    .seasonRole(SeasonRole.BASE).menmenJoined(true).build();
            em.persist(enrollment);
            return enrollment.getId();
        });
    }

    private List<Map<String, Object>> enrollments() {
        return jdbc.queryForList("SELECT id, member_id, deleted_at, version FROM member_enrollment"
                + " WHERE activity_season_id = ? ORDER BY member_id", seasonId);
    }

    @Test
    @DisplayName("ATT-19 TC-010 같은 회원을 동시에 새로 등록하면 한쪽만 성공하고 다른 쪽은 DUPLICATE_ENROLLMENT(data.member_ids)")
    void sameNewMember() throws Exception {
        Long member = memberIds.get(0);

        List<Outcome> results = runConcurrently(
                () -> service.addEnrollments(seasonId, create(member)),
                () -> service.addEnrollments(seasonId, create(member)));

        assertThat(results).extracting(Outcome::code).containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_ENROLLMENT);
        CustomException loser = results.stream().map(Outcome::error).filter(e -> e != null).findFirst().orElseThrow();
        assertThat(loser.getData()).isEqualTo(Map.of("member_ids", List.of(member)));
        assertThat(enrollments()).hasSize(1);
    }

    @Test
    @DisplayName("ATT-19 TC-011 겹치는 회원을 서로 반대 순서로 담아 동시에 등록해도 교착 상태 없이 한쪽만 성공하고 전부 롤백된다")
    void overlappingReversedOrder() throws Exception {
        Long a = memberIds.get(0);
        Long b = memberIds.get(1);

        List<Outcome> results = runConcurrently(
                () -> service.addEnrollments(seasonId, create(a, b)),
                () -> service.addEnrollments(seasonId, create(b, a)));

        assertThat(results).extracting(Outcome::code).containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_ENROLLMENT);
        assertThat(enrollments()).extracting(row -> row.get("member_id")).containsExactly(a, b);
    }

    @Test
    @DisplayName("ATT-19 TC-012 같은 취소 행을 동시에 재참여하면 한쪽만 되살리고 다른 쪽은 DUPLICATE_ENROLLMENT")
    void sameRejoin() throws Exception {
        Long member = memberIds.get(0);
        Long enrollmentId = enroll(member);
        jdbc.update("UPDATE member_enrollment SET deleted_at = NOW(6), version = version + 1 WHERE id = ?",
                enrollmentId);

        List<Outcome> results = runConcurrently(
                () -> service.addEnrollments(seasonId, create(member)),
                () -> service.addEnrollments(seasonId, create(member)));

        assertThat(results).extracting(Outcome::code).containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_ENROLLMENT);
        assertThat(enrollments()).singleElement().satisfies(row -> {
            assertThat(row.get("id")).isEqualTo(enrollmentId);
            assertThat(row.get("deleted_at")).isNull();
            assertThat(row.get("version")).isEqualTo(2L);
        });
    }

    @Test
    @DisplayName("ATT-21 TC-009 같은 version으로 동시에 수정하면 한쪽만 성공하고 다른 쪽은 OPTIMISTIC_LOCK_CONFLICT")
    void concurrentUpdates() throws Exception {
        Long enrollmentId = enroll(memberIds.get(0));

        List<Outcome> results = runConcurrently(
                () -> service.updateEnrollment(enrollmentId, noteUpdate("첫째")),
                () -> service.updateEnrollment(enrollmentId, noteUpdate("둘째")));

        assertThat(results).extracting(Outcome::code)
                .containsExactlyInAnyOrder(null, ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(enrollments()).singleElement().satisfies(row -> assertThat(row.get("version")).isEqualTo(1L));
    }

    @Test
    @DisplayName("ATT-22 TC-008 같은 version으로 수정과 취소가 겹치면 한쪽만 반영된다. 진 쪽은 OPTIMISTIC_LOCK_CONFLICT 또는 "
            + "ENROLLMENT_NOT_FOUND")
    void updateAndCancel() throws Exception {
        Long enrollmentId = enroll(memberIds.get(0));

        List<Outcome> results = runConcurrently(
                () -> service.updateEnrollment(enrollmentId, noteUpdate("수정")),
                () -> service.cancelEnrollment(enrollmentId, 0L));

        assertThat(results).extracting(Outcome::code).containsOnlyOnce((ErrorCode) null);
        Outcome update = results.get(0);
        Outcome cancel = results.get(1);
        if (update.code() == null) {
            assertThat(cancel.code()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        } else {
            assertThat(update.code()).isEqualTo(ErrorCode.ENROLLMENT_NOT_FOUND);
        }
        assertThat(enrollments()).singleElement().satisfies(row -> assertThat(row.get("version")).isEqualTo(1L));
    }

    private static EnrollmentUpdateRequest noteUpdate(String note) {
        EnrollmentUpdateRequest request = new EnrollmentUpdateRequest();
        ReflectionTestUtils.setField(request, "version", 0L);
        ReflectionTestUtils.setField(request, "note", JsonNullable.of(note));
        return request;
    }
}
