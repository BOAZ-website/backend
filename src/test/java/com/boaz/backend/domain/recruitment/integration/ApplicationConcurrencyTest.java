package com.boaz.backend.domain.recruitment.integration;

import com.boaz.backend.domain.recruitment.dto.request.ApplicationRequest;
import com.boaz.backend.domain.recruitment.dto.request.DraftApplicationRequest;
import com.boaz.backend.domain.recruitment.dto.response.ApplicationResponse;
import com.boaz.backend.domain.recruitment.entity.Applicant;
import com.boaz.backend.domain.recruitment.entity.ApplicationQuestion;
import com.boaz.backend.domain.recruitment.entity.ApplicationQuestion.Category;
import com.boaz.backend.domain.recruitment.entity.ApplicationQuestion.Type;
import com.boaz.backend.domain.recruitment.entity.Recruitment;
import com.boaz.backend.domain.recruitment.repository.ApplicantRepository;
import com.boaz.backend.domain.recruitment.repository.ApplicationQuestionRepository;
import com.boaz.backend.domain.recruitment.repository.RecruitmentRepository;
import com.boaz.backend.domain.recruitment.service.RecruitmentService;
import com.boaz.backend.domain.user.entity.User;
import com.boaz.backend.domain.user.repository.UserRepository;
import com.boaz.backend.global.common.enums.MemberType;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.ConcurrentTestThreads;
import com.boaz.backend.support.TestcontainersBase;
import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * 같은 사용자의 임시저장(REC-07)과 제출(REC-04)이 겹치는 경우. 실제로 커밋하는 두 트랜잭션으로 본다 (#293).
 *
 * <p><b>타이밍에 기대지 않는다.</b> 먼저 시작한 요청을 지원서를 읽은 직후 멈춰 두고 나중 요청을 보낸다. 나중 요청이
 * 끝났거나 잠금을 기다리는 것을 확인한 뒤 먼저 시작한 요청을 이어 간다. 직렬화가 없으면 나중 요청이 먼저 끝나 버리므로
 * 이 테스트는 항상 실패한다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("지원서 임시저장과 제출 동시 쓰기")
class ApplicationConcurrencyTest extends TestcontainersBase {

    private static final String SUBMITTED_ANSWER = "제출한 답변";
    private static final String DRAFT_ANSWER = "임시저장 답변";

    @Autowired RecruitmentService recruitmentService;
    @Autowired RecruitmentRepository recruitmentRepository;
    @Autowired ApplicationQuestionRepository questionRepository;
    @Autowired UserRepository userRepository;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean ApplicantRepository applicantRepository;

    private final ConcurrentTestThreads threads = new ConcurrentTestThreads();
    private Long userId;
    private Long recruitmentId;
    private Long questionId;

    @BeforeEach
    void setUp() {
        LocalDateTime now = LocalDateTime.now();
        Recruitment recruitment = recruitmentRepository.save(
                Recruitment.create(93, now.minusDays(1), now.plusDays(1), "{}", null));
        recruitmentId = recruitment.getId();
        questionId = questionRepository.save(ApplicationQuestion.create(
                recruitment, "q-C1", Category.COMMON, Type.TEXT, "content", null, 500, null, 1, true)).getId();
        userId = userRepository.save(User.builder()
                .provider("kakao").providerId("application-concurrency")
                .nickname("nick").memberType(MemberType.OUTSIDER)
                .build()).getId();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        // 실패한 테스트가 멈춰 둔 요청이 잠금을 쥔 채 남지 않게, 행을 지우기 전에 스레드를 모두 끝낸다.
        threads.close();
        // 이 테스트는 커밋을 실제로 내므로 만든 행을 직접 지운다(FK 역순).
        jdbc.update("DELETE aa FROM applicant_answer aa JOIN applicants a ON a.id = aa.applicant_id"
                + " WHERE a.recruitment_id = ?", recruitmentId);
        jdbc.update("DELETE FROM applicants WHERE recruitment_id = ?", recruitmentId);
        jdbc.update("DELETE FROM application_question WHERE recruitment_id = ?", recruitmentId);
        jdbc.update("DELETE FROM recruitment WHERE id = ?", recruitmentId);
        jdbc.update("DELETE FROM users WHERE id = ?", userId);
    }

    // ── 도우미 ──────────────────────────────────────────────────────

    /** 결과: 성공이면 응답, 업무 오류면 그 예외. 그 밖의 예외(유니크 제약 위반, 교착 등)는 테스트를 실패시킨다. */
    private record Outcome(Object value, CustomException error) {

        ErrorCode code() {
            return error == null ? null : error.getErrorCode();
        }
    }

    private static Outcome call(Callable<?> action) throws Exception {
        try {
            return new Outcome(action.call(), null);
        } catch (CustomException e) {
            return new Outcome(null, e);
        }
    }

    /** 저장할 이름이 이미 저장된 값과 같으면 지원서 UPDATE가 나가지 않으므로, 초안을 다시 저장할 때는 다른 이름을 쓴다. */
    private Callable<?> draft(String name) {
        DraftApplicationRequest request = objectMapper.convertValue(
                Map.of("name", name, "answers", answers(DRAFT_ANSWER)), DraftApplicationRequest.class);
        return () -> recruitmentService.saveDraft(userId, recruitmentId, request);
    }

    private Callable<?> submit() {
        Map<String, Object> body = new HashMap<>();
        body.put("track", Track.ENGINEERING.name());
        body.put("name", "제출");
        body.put("email", "hong@example.com");
        body.put("phone", "01012345678");
        body.put("university", "한국대학교");
        body.put("major", "컴퓨터공학");
        body.put("last_semester", 4);
        body.put("military_status", "COMPLETED_OR_EXEMPT");
        body.put("birth_date", "2000-01-01");
        body.put("graduation_date", "2025-02");
        body.put("grad_school_plan", false);
        body.put("answers", answers(SUBMITTED_ANSWER));
        ApplicationRequest request = objectMapper.convertValue(body, ApplicationRequest.class);
        return () -> recruitmentService.submitApplication(userId, recruitmentId, request);
    }

    private List<Map<String, Object>> answers(String text) {
        return List.of(Map.of("question_id", questionId, "answer", text));
    }

    /** {@code first}를 지원서를 읽은 직후 멈춰 두고 {@code second}를 보낸 뒤, 둘의 결과를 순서대로 돌려준다. */
    private List<Outcome> overlap(Callable<?> first, Callable<?> second) throws Exception {
        CountDownLatch firstRead = new CountDownLatch(1);
        CountDownLatch resume = threads.gate();
        AtomicBoolean held = new AtomicBoolean();
        // 리포지토리는 JDK 프록시라 callRealMethod를 쓸 수 없다. 스파이의 기본 응답(원래 리포지토리에 위임)을 부른다.
        Answer<?> real = mockingDetails(applicantRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            Object found = real.answer(inv);
            if (held.compareAndSet(false, true)) {
                firstRead.countDown();
                assertThat(resume.await(20, TimeUnit.SECONDS)).isTrue();
            }
            return found;
        }).when(applicantRepository).findByRecruitmentIdAndUserId(anyLong(), anyLong());

        ExecutorService pool = threads.pool(2);
        Future<Outcome> firstResult = pool.submit(() -> call(first));
        assertThat(firstRead.await(10, TimeUnit.SECONDS)).isTrue();
        Future<Outcome> secondResult = pool.submit(() -> call(second));
        awaitDoneOrLockWait(secondResult);
        resume.countDown();
        return List.of(firstResult.get(20, TimeUnit.SECONDS), secondResult.get(20, TimeUnit.SECONDS));
    }

    /**
     * 나중 요청이 끝나거나 행 잠금을 기다릴 때까지 기다린다. 잠금 대기는 테스트 계정으로는 보이지 않아, 컨테이너의
     * root 계정(비밀번호는 테스트 계정과 같다)으로 따로 연결해 본다.
     */
    private static void awaitDoneOrLockWait(Future<?> request) throws Exception {
        try (Connection root = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
             Statement statement = root.createStatement()) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < deadline) {
                if (request.isDone()) {
                    return;
                }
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
        throw new AssertionError("나중 요청이 끝나지도, 잠금을 기다리지도 않았다");
    }

    /** 제출이 그대로 남았는지: 지원서는 하나이고 SUBMITTED이며, 이름·제출 시각·답변이 제출한 값이다. */
    private void assertSubmissionKept(Outcome submission) {
        assertThat(submission.code()).as("제출 결과").isNull();
        ApplicationResponse response = (ApplicationResponse) submission.value();
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT id, status, name, submitted_at FROM applicants WHERE user_id = ? AND recruitment_id = ?",
                userId, recruitmentId);
        assertThat(row.get("id")).isEqualTo(response.getApplicantId());
        assertThat(row.get("status")).isEqualTo(Applicant.ApplicantStatus.SUBMITTED.name());
        assertThat(row.get("name")).isEqualTo("제출");
        assertThat((LocalDateTime) row.get("submitted_at"))
                .isCloseTo(response.getSubmittedAt(), within(1, ChronoUnit.SECONDS));
        assertThat(jdbc.queryForList("SELECT answer_text FROM applicant_answer WHERE applicant_id = ?",
                String.class, response.getApplicantId())).containsExactly(SUBMITTED_ANSWER);
    }

    // ── 제출이 먼저 ─────────────────────────────────────────────────

    @Test
    @DisplayName("REC-07 TC-023 초안이 있을 때 제출이 처리되는 동안 온 임시저장 → 기다렸다가 APPLICATION_ALREADY_SUBMITTED, 제출 유지")
    void draftDuringSubmitWithExistingDraft() throws Exception {
        draft("초안").call();

        List<Outcome> outcomes = overlap(submit(), draft("임시저장"));

        assertSubmissionKept(outcomes.get(0));
        assertThat(outcomes.get(1).code()).isEqualTo(ErrorCode.APPLICATION_ALREADY_SUBMITTED);
    }

    @Test
    @DisplayName("REC-07 TC-024 지원서가 없을 때 첫 제출이 처리되는 동안 온 임시저장 → 기다렸다가 APPLICATION_ALREADY_SUBMITTED, 제출 유지")
    void draftDuringFirstSubmit() throws Exception {
        List<Outcome> outcomes = overlap(submit(), draft("임시저장"));

        assertSubmissionKept(outcomes.get(0));
        assertThat(outcomes.get(1).code()).isEqualTo(ErrorCode.APPLICATION_ALREADY_SUBMITTED);
    }

    // ── 임시저장이 먼저 ─────────────────────────────────────────────

    @Test
    @DisplayName("REC-04 TC-042 초안이 있을 때 임시저장이 처리되는 동안 온 제출 → 기다렸다가 제출되고, 임시저장이 덮어쓰지 않음")
    void submitDuringDraftWithExistingDraft() throws Exception {
        draft("초안").call();

        List<Outcome> outcomes = overlap(draft("임시저장"), submit());

        assertThat(outcomes.get(0).code()).isNull();
        assertSubmissionKept(outcomes.get(1));
    }

    @Test
    @DisplayName("REC-04 TC-043 지원서가 없을 때 첫 임시저장이 처리되는 동안 온 제출 → 기다렸다가 같은 지원서로 제출됨")
    void submitDuringFirstDraft() throws Exception {
        List<Outcome> outcomes = overlap(draft("임시저장"), submit());

        assertThat(outcomes.get(0).code()).isNull();
        assertSubmissionKept(outcomes.get(1));
    }
}
