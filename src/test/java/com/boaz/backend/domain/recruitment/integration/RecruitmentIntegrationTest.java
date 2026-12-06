package com.boaz.backend.domain.recruitment.integration;

import com.boaz.backend.domain.recruitment.dto.request.ApplicationRequest;
import com.boaz.backend.domain.recruitment.dto.request.DraftApplicationRequest;
import com.boaz.backend.domain.recruitment.dto.request.QuestionItemRequest;
import com.boaz.backend.domain.recruitment.dto.request.QuestionUpdateRequest;
import com.boaz.backend.domain.recruitment.dto.request.QuestionsCreateRequest;
import com.boaz.backend.domain.recruitment.dto.request.RecruitmentCreateRequest;
import com.boaz.backend.domain.recruitment.dto.request.RecruitmentUpdateRequest;
import com.boaz.backend.domain.recruitment.dto.request.SubscriptionRequest;
import com.boaz.backend.domain.recruitment.dto.response.ApplicationResponse;
import com.boaz.backend.domain.recruitment.dto.response.DeadlineResponse;
import com.boaz.backend.domain.recruitment.dto.response.DraftApplicationResponse;
import com.boaz.backend.domain.recruitment.dto.response.MyApplicationResponse;
import com.boaz.backend.domain.recruitment.dto.response.QuestionResponse;
import com.boaz.backend.domain.recruitment.dto.response.RecruitmentResponse;
import com.boaz.backend.domain.recruitment.dto.response.RecruitmentStatusResponse;
import com.boaz.backend.domain.recruitment.dto.response.SubscriptionResponse;
import com.boaz.backend.domain.recruitment.entity.Applicant;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.recruitment.entity.ApplicantAnswer;
import com.boaz.backend.domain.recruitment.entity.ApplicantEval;
import com.boaz.backend.domain.recruitment.entity.ApplicationQuestion;
import com.boaz.backend.domain.recruitment.entity.ApplicationQuestion.Category;
import com.boaz.backend.domain.recruitment.entity.ApplicationQuestion.Type;
import com.boaz.backend.domain.recruitment.entity.DecisionFilter;
import com.boaz.backend.domain.recruitment.entity.EvaluationDecision;
import com.boaz.backend.domain.recruitment.entity.Recruitment;
import com.boaz.backend.domain.recruitment.repository.ApplicantAnswerRepository;
import com.boaz.backend.domain.recruitment.repository.ApplicantEvalRepository;
import com.boaz.backend.domain.recruitment.repository.ApplicantRepository;
import com.boaz.backend.domain.recruitment.repository.ApplicationQuestionRepository;
import com.boaz.backend.domain.recruitment.repository.RecruitmentRepository;
import com.boaz.backend.domain.recruitment.repository.SubscriptionRepository;
import com.boaz.backend.domain.recruitment.service.RecruitmentService;
import com.boaz.backend.domain.user.entity.User;
import com.boaz.backend.domain.user.repository.UserRepository;
import com.boaz.backend.global.common.enums.MemberType;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.util.S3Service;
import com.boaz.backend.support.TestcontainersBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.test.util.ReflectionTestUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@SpringBootTest
@Transactional
@ActiveProfiles("test")
class RecruitmentIntegrationTest extends TestcontainersBase {

    @Autowired RecruitmentService recruitmentService;
    @Autowired RecruitmentRepository recruitmentRepository;
    @Autowired ApplicationQuestionRepository questionRepository;
    @Autowired ApplicantRepository applicantRepository;
    @Autowired ApplicantAnswerRepository answerRepository;
    @Autowired ApplicantEvalRepository evalRepository;
    @Autowired AdminRepository adminRepository;
    @Autowired SubscriptionRepository subscriptionRepository;
    @Autowired UserRepository userRepository;
    @Autowired ObjectMapper objectMapper;

    @PersistenceContext EntityManager em;

    // S3 는 외부 연동이므로 통합 테스트에서 모킹
    @MockitoBean S3Service s3Service;

    private int userSeq = 0;

    private Recruitment saveActiveRecruitment(int term) {
        LocalDateTime now = LocalDateTime.now();
        return recruitmentRepository.save(
                Recruitment.create(term, now.minusDays(1), now.plusDays(1), "{}", null));
    }

    private Recruitment saveClosedRecruitment(int term) {
        LocalDateTime now = LocalDateTime.now();
        return recruitmentRepository.save(
                Recruitment.create(term, now.minusDays(10), now.minusDays(1), "{}", null));
    }

    private User saveUser() {
        return userRepository.save(User.builder()
                .provider("kakao").providerId("p" + (++userSeq))
                .nickname("nick").memberType(MemberType.OUTSIDER)
                .build());
    }

    // label 컬럼은 length=20 제약이 있어 짧게 생성 (예: q-C1, q-E2)
    private String shortLabel(String prefix, Category category, int orderNum) {
        return prefix + category.name().charAt(0) + orderNum;
    }

    private ApplicationQuestion saveQuestion(Recruitment r, Category category, int orderNum) {
        return questionRepository.save(ApplicationQuestion.create(
                r, shortLabel("q-", category, orderNum), category, Type.TEXT,
                "content", null, 500, null, orderNum, true));
    }

    private ApplicationQuestion saveQuestion(Recruitment r, Category category, int orderNum, String content) {
        return questionRepository.save(ApplicationQuestion.create(
                r, shortLabel("q-", category, orderNum), category, Type.TEXT,
                content, null, 500, null, orderNum, true));
    }

    private ApplicationQuestion saveTableQuestion(Recruitment r, Category category, int orderNum) {
        return questionRepository.save(ApplicationQuestion.create(
                r, shortLabel("qt-", category, orderNum), category, Type.TABLE,
                "테이블 질문", null, null, "{\"rows\":[\"A\"],\"columns\":[\"B\"]}", orderNum, true));
    }

    private ApplicationQuestion saveMultiTableQuestion(Recruitment r, Category category, int orderNum) {
        return questionRepository.save(ApplicationQuestion.create(
                r, shortLabel("qm-", category, orderNum), category, Type.TABLE,
                "복수선택 질문", null, null,
                "{\"rows\":[\"1월 4일\",\"1월 5일\"],\"columns\":[\"12:00~14:00\",\"14:00~16:00\"],\"multiple\":true}",
                orderNum, true));
    }

    // 제출 요청의 개인정보 공통 필드 (answers 제외)
    private Map<String, Object> personalFields(Track track) {
        Map<String, Object> m = new HashMap<>();
        m.put("track", track.name());
        m.put("name", "홍길동");
        m.put("email", "hong@example.com");
        m.put("phone", "01012345678");
        m.put("university", "한국대학교");
        m.put("major", "컴퓨터공학");
        m.put("last_semester", 4);
        m.put("military_status", "COMPLETED_OR_EXEMPT");
        m.put("birth_date", "2000-01-01");
        m.put("graduation_date", "2025-02");
        m.put("grad_school_plan", false);
        return m;
    }

    private DraftApplicationRequest buildDraftRequest(Map<String, Object> fields) {
        return objectMapper.convertValue(fields, DraftApplicationRequest.class);
    }

    private ApplicationRequest buildSubmitRequest(Track track, Long commonQId, Long trackQId) {
        Map<String, Object> req = Map.ofEntries(
                Map.entry("track", track.name()),
                Map.entry("name", "홍길동"),
                Map.entry("email", "hong@example.com"),
                Map.entry("phone", "01012345678"),
                Map.entry("university", "한국대학교"),
                Map.entry("major", "컴퓨터공학"),
                Map.entry("last_semester", 4),
                Map.entry("military_status", "COMPLETED_OR_EXEMPT"),
                Map.entry("birth_date", "2000-01-01"),
                Map.entry("graduation_date", "2025-02"),
                Map.entry("grad_school_plan", false),
                Map.entry("answers", List.of(
                        Map.of("question_id", commonQId, "answer", "공통 답변"),
                        Map.of("question_id", trackQId, "answer", "트랙 답변")))
        );
        return objectMapper.convertValue(req, ApplicationRequest.class);
    }

    @Nested
    @DisplayName("REC-01 모집 상태 조회")
    class Status {

        @Test
        @DisplayName("TC-010 모집 중 공고가 있으면 isActive=true, term 반환")
        void active() {
            saveActiveRecruitment(27);
            em.flush();
            em.clear();

            RecruitmentStatusResponse res = recruitmentService.getRecruitmentStatus();

            assertThat(res.getIsActive()).isTrue();
            assertThat(res.getTerm()).isEqualTo(27);
        }

        @Test
        @DisplayName("TC-011 공고가 없으면 isActive=false, term=null")
        void inactive() {
            RecruitmentStatusResponse res = recruitmentService.getRecruitmentStatus();

            assertThat(res.getIsActive()).isFalse();
            assertThat(res.getTerm()).isNull();
        }
    }

    @Nested
    @DisplayName("REC-05 사전 알림 신청")
    class Subscribe {

        @Test
        @DisplayName("TC-008 신규 이메일 신청 후 DB 저장 + 중복 신청 시 DUPLICATE_EMAIL")
        void subscribeAndDuplicate() {
            SubscriptionRequest request = objectMapper.convertValue(
                    Map.of("email", "new@example.com"), SubscriptionRequest.class);

            SubscriptionResponse res = recruitmentService.subscribe(request);
            em.flush();

            assertThat(res.getEmail()).isEqualTo("new@example.com");
            assertThat(subscriptionRepository.existsByEmail("new@example.com")).isTrue();

            assertThatThrownBy(() -> recruitmentService.subscribe(request))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.DUPLICATE_EMAIL);
        }
    }

    @Nested
    @DisplayName("REC-04 지원서 제출 end-to-end")
    class Submit {

        @Test
        @DisplayName("TC-032 신규 제출 → Applicant(SUBMITTED) + 답변이 실제 DB에 저장")
        void submitNew() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            Long commonQ = saveQuestion(r, Category.COMMON, 1).getId();
            Long trackQ = saveQuestion(r, Category.ENGINEERING, 2).getId();
            em.flush();
            em.clear();

            ApplicationResponse res = recruitmentService.submitApplication(
                    u.getId(), r.getId(), buildSubmitRequest(Track.ENGINEERING, commonQ, trackQ));
            em.flush();
            em.clear();

            Applicant saved = applicantRepository.findById(res.getApplicantId()).orElseThrow();
            assertThat(saved.getStatus()).isEqualTo(Applicant.ApplicantStatus.SUBMITTED);
            assertThat(saved.getSubmittedAt()).isNotNull();
            assertThat(answerRepository.findByApplicantIds(List.of(saved.getId()))).hasSize(2);
        }

        @Test
        @DisplayName("TC-038 이전 공고에 SUBMITTED 지원서가 남은 사용자가 새 공고에 처음 제출 → 새 지원서 저장, 이전 지원서 유지 (#278)")
        void submitWithPreviousRecruitmentApplication() {
            Recruitment previous = saveClosedRecruitment(26);
            Recruitment current = saveActiveRecruitment(27);
            User u = saveUser();
            Applicant old = applicantRepository.save(Applicant.builder()
                    .recruitment(previous).user(u).status(Applicant.ApplicantStatus.SUBMITTED)
                    .track(Track.ANALYSIS).name("홍길동").email("hong@example.com").phone("01012345678")
                    .build());
            Long commonQ = saveQuestion(current, Category.COMMON, 1).getId();
            Long trackQ = saveQuestion(current, Category.ENGINEERING, 2).getId();
            em.flush();
            em.clear();

            ApplicationResponse res = recruitmentService.submitApplication(
                    u.getId(), current.getId(), buildSubmitRequest(Track.ENGINEERING, commonQ, trackQ));
            em.flush();
            em.clear();

            Applicant saved = applicantRepository.findById(res.getApplicantId()).orElseThrow();
            assertThat(saved.getId()).isNotEqualTo(old.getId());
            assertThat(saved.getRecruitment().getId()).isEqualTo(current.getId());
            assertThat(saved.getStatus()).isEqualTo(Applicant.ApplicantStatus.SUBMITTED);
            assertThat(applicantRepository.findById(old.getId())).get()
                    .extracting(Applicant::getStatus).isEqualTo(Applicant.ApplicantStatus.SUBMITTED);
        }

        @Test
        @DisplayName("TC-033 DRAFT 존재 시 제출 → 같은 레코드가 SUBMITTED 로 전환")
        void draftToSubmitted() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            Long commonQ = saveQuestion(r, Category.COMMON, 1).getId();
            Long trackQ = saveQuestion(r, Category.ENGINEERING, 2).getId();
            Applicant draft = applicantRepository.save(Applicant.builder()
                    .recruitment(r).user(u).status(Applicant.ApplicantStatus.DRAFT)
                    .track(Track.ENGINEERING).name("임시").email("temp@example.com").phone("01000000000")
                    .build());
            Long draftId = draft.getId();
            em.flush();
            em.clear();

            ApplicationResponse res = recruitmentService.submitApplication(
                    u.getId(), r.getId(), buildSubmitRequest(Track.ENGINEERING, commonQ, trackQ));
            em.flush();

            assertThat(res.getApplicantId()).isEqualTo(draftId);
            assertThat(applicantRepository.findById(draftId).orElseThrow().getStatus())
                    .isEqualTo(Applicant.ApplicantStatus.SUBMITTED);
            assertThat(applicantRepository.count()).isEqualTo(1);
        }

        @Test
        @DisplayName("TC-034 이미 SUBMITTED 상태에서 재제출 → ALREADY_SUBMITTED")
        void alreadySubmitted() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            Long commonQ = saveQuestion(r, Category.COMMON, 1).getId();
            Long trackQ = saveQuestion(r, Category.ENGINEERING, 2).getId();
            Applicant submitted = Applicant.builder()
                    .recruitment(r).user(u).status(Applicant.ApplicantStatus.SUBMITTED)
                    .track(Track.ENGINEERING).name("홍길동").email("hong@example.com").phone("01012345678")
                    .build();
            submitted.markSubmitted();
            applicantRepository.save(submitted);
            em.flush();
            em.clear();

            assertThatThrownBy(() -> recruitmentService.submitApplication(
                    u.getId(), r.getId(), buildSubmitRequest(Track.ENGINEERING, commonQ, trackQ)))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.ALREADY_SUBMITTED);
        }

        @Test
        @DisplayName("TC-035 TABLE 답변 → JSON 컬럼에 정상 직렬화 저장")
        void submitWithTableAnswer() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            Long commonQ = saveQuestion(r, Category.COMMON, 1).getId();
            Long tableQ = saveTableQuestion(r, Category.ENGINEERING, 2).getId();
            em.flush();
            em.clear();

            Map<String, Object> fields = personalFields(Track.ENGINEERING);
            fields.put("answers", List.of(
                    Map.of("question_id", commonQ, "answer", "공통 답변"),
                    Map.of("question_id", tableQ, "answer", Map.of("키", "값"))));
            ApplicationRequest req = objectMapper.convertValue(fields, ApplicationRequest.class);

            ApplicationResponse res = recruitmentService.submitApplication(u.getId(), r.getId(), req);
            em.flush();
            em.clear();

            List<ApplicantAnswer> answers = answerRepository.findByApplicantIds(List.of(res.getApplicantId()));
            assertThat(answers).hasSize(2);
            ApplicantAnswer tableAnswer = answers.stream()
                    .filter(a -> a.getAnswerJson() != null).findFirst().orElseThrow();
            assertThat(tableAnswer.getAnswerJson()).contains("키").contains("값");
        }

        @Test
        @DisplayName("TC-036 복수선택 TABLE 답변 → answerJson에 배열로 직렬화 저장")
        void submitWithMultiTableAnswer() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            Long commonQ = saveQuestion(r, Category.COMMON, 1).getId();
            Long multiQ = saveMultiTableQuestion(r, Category.COMMON, 2).getId();
            em.flush();
            em.clear();

            Map<String, Object> fields = personalFields(Track.ENGINEERING);
            fields.put("answers", List.of(
                    Map.of("question_id", commonQ, "answer", "공통 답변"),
                    Map.of("question_id", multiQ, "answer",
                            Map.of("1월 4일", List.of("12:00~14:00", "14:00~16:00"),
                                   "1월 5일", List.of()))));
            ApplicationRequest req = objectMapper.convertValue(fields, ApplicationRequest.class);

            ApplicationResponse res = recruitmentService.submitApplication(u.getId(), r.getId(), req);
            em.flush();
            em.clear();

            List<ApplicantAnswer> answers = answerRepository.findByApplicantIds(List.of(res.getApplicantId()));
            ApplicantAnswer multiAnswer = answers.stream()
                    .filter(a -> a.getAnswerJson() != null).findFirst().orElseThrow();
            assertThat(multiAnswer.getAnswerJson()).contains("[");
            assertThat(multiAnswer.getAnswerJson()).contains("12:00~14:00");
            assertThat(multiAnswer.getAnswerJson()).contains("14:00~16:00");
        }

        @Test
        @DisplayName("TC-037 복수선택 TABLE 중복 원소 → dedupe 후 저장")
        void submitMultiTableDeduped() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            Long commonQ = saveQuestion(r, Category.COMMON, 1).getId();
            Long multiQ = saveMultiTableQuestion(r, Category.COMMON, 2).getId();
            em.flush();
            em.clear();

            Map<String, Object> fields = personalFields(Track.ENGINEERING);
            fields.put("answers", List.of(
                    Map.of("question_id", commonQ, "answer", "공통 답변"),
                    Map.of("question_id", multiQ, "answer",
                            Map.of("1월 4일", List.of("12:00~14:00", "12:00~14:00")))));
            ApplicationRequest req = objectMapper.convertValue(fields, ApplicationRequest.class);

            ApplicationResponse res = recruitmentService.submitApplication(u.getId(), r.getId(), req);
            em.flush();
            em.clear();

            ApplicantAnswer multiAnswer = answerRepository.findByApplicantIds(List.of(res.getApplicantId()))
                    .stream().filter(a -> a.getAnswerJson() != null).findFirst().orElseThrow();
            // "12:00~14:00"이 딱 한 번만 나와야 함
            assertThat(multiAnswer.getAnswerJson().split("12:00~14:00", -1).length - 1).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("REC-02 기수별 공고 조회 end-to-end")
    class GetRecruitment {

        @Test
        @DisplayName("TC-008 존재하는 term → 공고 반환 (isActive 날짜 계산)")
        void found() {
            saveActiveRecruitment(27);
            em.flush();
            em.clear();

            RecruitmentResponse res = recruitmentService.getRecruitment(27);

            assertThat(res.getTerm()).isEqualTo(27);
            assertThat(res.getIsActive()).isTrue();
        }

        @Test
        @DisplayName("TC-009 마감된 공고 → isActive=false (404 아님)")
        void closedStillReturns() {
            saveClosedRecruitment(26);
            em.flush();
            em.clear();

            RecruitmentResponse res = recruitmentService.getRecruitment(26);

            assertThat(res.getIsActive()).isFalse();
        }

        @Test
        @DisplayName("TC-010 존재하지 않는 term → RECRUITMENT_NOT_FOUND")
        void notFound() {
            assertThatThrownBy(() -> recruitmentService.getRecruitment(999))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.RECRUITMENT_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("REC-03 질문 목록 조회 end-to-end")
    class GetQuestions {

        @Test
        @DisplayName("TC-010 COMMON + 지정 트랙만 order_num 순 반환, {Track} 치환")
        void filteredAndOrdered() {
            Recruitment r = saveActiveRecruitment(27);
            saveQuestion(r, Category.COMMON, 1);
            saveQuestion(r, Category.ENGINEERING, 2, "{Track} 지원 동기");
            saveQuestion(r, Category.VISUALIZATION, 3);
            em.flush();
            em.clear();

            List<QuestionResponse> result = recruitmentService.getQuestions(r.getId(), Track.ENGINEERING);

            assertThat(result).hasSize(2);
            assertThat(result).extracting(QuestionResponse::getOrderNum).containsExactly(1, 2);
            assertThat(result).noneMatch(q -> q.getCategory().equals("VISUALIZATION"));
            assertThat(result.get(1).getContent()).contains("엔지니어링");
        }

        @Test
        @DisplayName("TC-011 모집 기간 외 → RECRUITMENT_NOT_AVAILABLE")
        void notAvailable() {
            Recruitment r = saveClosedRecruitment(26);
            em.flush();

            assertThatThrownBy(() -> recruitmentService.getQuestions(r.getId(), Track.ENGINEERING))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.RECRUITMENT_NOT_AVAILABLE);
        }

        @Test
        @DisplayName("REC-03 TC-016 기수별 {Track} 치환 — 27기 ANALYSIS '분석', 28·29기 ANALYSIS 'AI', 타 부문 기존 이름 유지")
        void trackDisplayNameByTerm() {
            Recruitment r27 = saveActiveRecruitment(27);
            saveQuestion(r27, Category.ANALYSIS, 1, "{Track} 지원 동기");
            saveQuestion(r27, Category.VISUALIZATION, 1, "{Track} 지원 동기");

            Recruitment r28 = saveActiveRecruitment(28);
            saveQuestion(r28, Category.ANALYSIS, 1, "{Track} 지원 동기");
            saveQuestion(r28, Category.VISUALIZATION, 1, "{Track} 지원 동기");
            saveQuestion(r28, Category.ENGINEERING, 1, "{Track} 지원 동기");

            Recruitment r29 = saveActiveRecruitment(29);
            saveQuestion(r29, Category.ANALYSIS, 1, "{Track} 지원 동기");
            em.flush();
            em.clear();

            assertThat(recruitmentService.getQuestions(r27.getId(), Track.ANALYSIS))
                    .singleElement().extracting(QuestionResponse::getContent).isEqualTo("분석 지원 동기");
            assertThat(recruitmentService.getQuestions(r27.getId(), Track.VISUALIZATION))
                    .singleElement().extracting(QuestionResponse::getContent).isEqualTo("시각화 지원 동기");

            assertThat(recruitmentService.getQuestions(r28.getId(), Track.ANALYSIS))
                    .singleElement().extracting(QuestionResponse::getContent).isEqualTo("AI 지원 동기");
            assertThat(recruitmentService.getQuestions(r28.getId(), Track.VISUALIZATION))
                    .singleElement().extracting(QuestionResponse::getContent).isEqualTo("시각화 지원 동기");
            assertThat(recruitmentService.getQuestions(r28.getId(), Track.ENGINEERING))
                    .singleElement().extracting(QuestionResponse::getContent).isEqualTo("엔지니어링 지원 동기");

            assertThat(recruitmentService.getQuestions(r29.getId(), Track.ANALYSIS))
                    .singleElement().extracting(QuestionResponse::getContent).isEqualTo("AI 지원 동기");
        }
    }

    @Nested
    @DisplayName("REC-06 마감 일시 조회 end-to-end")
    class GetDeadline {

        @Test
        @DisplayName("TC-005 모집 중 공고 → end_date 반환")
        void found() {
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime end = now.plusDays(1).withNano(0);
            Recruitment r = recruitmentRepository.save(
                    Recruitment.create(27, now.minusDays(1), end, "{}", null));
            em.flush();
            em.clear();

            DeadlineResponse res = recruitmentService.getDeadline();

            assertThat(res.getDeadline()).isEqualToIgnoringNanos(r.getEndDate());
        }

        @Test
        @DisplayName("TC-006 활성 공고 없음 → RECRUITMENT_NOT_FOUND")
        void notFound() {
            assertThatThrownBy(() -> recruitmentService.getDeadline())
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.RECRUITMENT_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("REC-07 임시저장 end-to-end")
    class SaveDraft {

        @Test
        @DisplayName("TC-016 신규 생성 후 부분 업데이트 → 같은 레코드 유지, name 보존 / track 갱신")
        void createThenPartialUpdate() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            em.flush();
            em.clear();

            DraftApplicationResponse first = recruitmentService.saveDraft(
                    u.getId(), r.getId(), buildDraftRequest(Map.of("name", "홍길동")));
            em.flush();
            em.clear();

            DraftApplicationResponse second = recruitmentService.saveDraft(
                    u.getId(), r.getId(), buildDraftRequest(Map.of("track", "ENGINEERING")));
            em.flush();
            em.clear();

            assertThat(second.getApplicantId()).isEqualTo(first.getApplicantId());
            assertThat(applicantRepository.count()).isEqualTo(1);
            Applicant saved = applicantRepository.findById(first.getApplicantId()).orElseThrow();
            assertThat(saved.getStatus()).isEqualTo(Applicant.ApplicantStatus.DRAFT);
            assertThat(saved.getName()).isEqualTo("홍길동");          // null 필드라 유지
            assertThat(saved.getTrack()).isEqualTo(Track.ENGINEERING); // 새로 들어온 값으로 갱신
        }

        @Test
        @DisplayName("TC-018 이전 공고에 지원서가 남은 사용자가 새 공고에 임시저장 → 새 DRAFT 생성 (#278)")
        void draftWithPreviousRecruitmentApplication() {
            Recruitment previous = saveClosedRecruitment(26);
            Recruitment current = saveActiveRecruitment(27);
            User u = saveUser();
            Applicant old = applicantRepository.save(Applicant.builder()
                    .recruitment(previous).user(u).status(Applicant.ApplicantStatus.SUBMITTED)
                    .track(Track.ANALYSIS).name("홍길동").email("hong@example.com").phone("01012345678")
                    .build());
            em.flush();
            em.clear();

            DraftApplicationResponse res = recruitmentService.saveDraft(
                    u.getId(), current.getId(), buildDraftRequest(Map.of("name", "홍길동")));
            em.flush();
            em.clear();

            assertThat(res.getApplicantId()).isNotEqualTo(old.getId());
            Applicant saved = applicantRepository.findById(res.getApplicantId()).orElseThrow();
            assertThat(saved.getRecruitment().getId()).isEqualTo(current.getId());
            assertThat(saved.getStatus()).isEqualTo(Applicant.ApplicantStatus.DRAFT);
        }

        @Test
        @DisplayName("TC-017 answers 분기: 값 교체 → null 유지 → [] 전삭제")
        void answersBranching() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            Long q1 = saveQuestion(r, Category.COMMON, 1).getId();
            em.flush();
            em.clear();

            // 1) 값 있는 answers → 1건 저장
            recruitmentService.saveDraft(u.getId(), r.getId(), buildDraftRequest(Map.of(
                    "answers", List.of(Map.of("question_id", q1, "answer", "초기 답변")))));
            em.flush();
            em.clear();
            Long applicantId = applicantRepository.findByRecruitmentIdAndUserId(r.getId(), u.getId())
                    .orElseThrow().getId();
            assertThat(answerRepository.findByApplicantIds(List.of(applicantId))).hasSize(1);

            // 2) answers 미포함(null) → 기존 답변 유지
            recruitmentService.saveDraft(u.getId(), r.getId(), buildDraftRequest(Map.of("name", "홍길동")));
            em.flush();
            em.clear();
            assertThat(answerRepository.findByApplicantIds(List.of(applicantId))).hasSize(1);

            // 3) answers=[] → 전체 삭제
            recruitmentService.saveDraft(u.getId(), r.getId(), buildDraftRequest(Map.of(
                    "answers", List.of())));
            em.flush();
            em.clear();
            assertThat(answerRepository.findByApplicantIds(List.of(applicantId))).isEmpty();
        }
    }

    @Nested
    @DisplayName("REC-08 내 지원서 조회 end-to-end")
    class GetMyApplication {

        @Test
        @DisplayName("TC-009 DRAFT + 답변 → answers 역직렬화 포함 응답 반환")
        void draftWithAnswers() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            Long q1 = saveQuestion(r, Category.COMMON, 1).getId();
            em.flush();
            em.clear();

            recruitmentService.saveDraft(u.getId(), r.getId(), buildDraftRequest(Map.of(
                    "name", "홍길동",
                    "answers", List.of(Map.of("question_id", q1, "answer", "내 답변")))));
            em.flush();
            em.clear();

            MyApplicationResponse res = recruitmentService.getMyApplication(u.getId(), r.getId());

            assertThat(res.getStatus()).isEqualTo(Applicant.ApplicantStatus.DRAFT);
            assertThat(res.getName()).isEqualTo("홍길동");
            assertThat(res.getAnswers()).hasSize(1);
            assertThat(res.getAnswers().get(0).getAnswer().asText()).isEqualTo("내 답변");
        }

        @Test
        @DisplayName("TC-010 SUBMITTED 상태 → APPLICATION_ALREADY_SUBMITTED")
        void submittedForbidden() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            applicantRepository.save(Applicant.builder()
                    .recruitment(r).user(u).status(Applicant.ApplicantStatus.SUBMITTED)
                    .track(Track.ENGINEERING).name("n").email("a@example.com").phone("01012345678")
                    .build());
            em.flush();
            em.clear();

            assertThatThrownBy(() -> recruitmentService.getMyApplication(u.getId(), r.getId()))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.APPLICATION_ALREADY_SUBMITTED);
        }
    }

    @Nested
    @DisplayName("REC-ADMIN-01 CSV 생성 end-to-end")
    class DownloadApplications {

        @Test
        @DisplayName("TC-033 부문 3개 모두 S3 업로드 호출 (빈 부문 포함)")
        void uploadsThreeTracks() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            saveQuestion(r, Category.COMMON, 1);
            Applicant a = applicantRepository.save(Applicant.builder()
                    .recruitment(r).user(u).status(Applicant.ApplicantStatus.SUBMITTED)
                    .track(Track.ENGINEERING).name("n").email("a@example.com").phone("01012345678")
                    .build());
            a.markSubmitted();
            em.flush();
            em.clear();

            recruitmentService.downloadApplications(27, DecisionFilter.ALL);

            verify(s3Service, times(3)).uploadCsv(any(), any(), any());
        }

        @Test
        @DisplayName("TC-034 decision=PASS → 합격자만 CSV에 포함, 키에 PASS 표기")
        void passFilterOnlyIncludesPass() {
            Recruitment r = saveActiveRecruitment(27);
            saveQuestion(r, Category.COMMON, 1);

            Applicant pass = applicantRepository.save(Applicant.builder()
                    .recruitment(r).user(saveUser()).status(Applicant.ApplicantStatus.SUBMITTED)
                    .track(Track.ENGINEERING).name("합격자").email("pass@example.com").phone("01011112222")
                    .build());
            pass.markSubmitted();
            pass.updateFinalDecision(EvaluationDecision.PASS);

            Applicant fail = applicantRepository.save(Applicant.builder()
                    .recruitment(r).user(saveUser()).status(Applicant.ApplicantStatus.SUBMITTED)
                    .track(Track.ENGINEERING).name("불합격자").email("fail@example.com").phone("01033334444")
                    .build());
            fail.markSubmitted();
            fail.updateFinalDecision(EvaluationDecision.FAIL);
            em.flush();
            em.clear();

            recruitmentService.downloadApplications(27, DecisionFilter.PASS);

            org.mockito.ArgumentCaptor<String> keyCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
            org.mockito.ArgumentCaptor<byte[]> csvCaptor = org.mockito.ArgumentCaptor.forClass(byte[].class);
            verify(s3Service, times(3)).uploadCsv(any(), keyCaptor.capture(), csvCaptor.capture());

            // ENGINEERING 파일만 추출해 내용 검증
            int engIdx = keyCaptor.getAllValues().indexOf(
                    keyCaptor.getAllValues().stream().filter(k -> k.contains("ENGINEERING")).findFirst().orElseThrow());
            String engCsv = new String(csvCaptor.getAllValues().get(engIdx), java.nio.charset.StandardCharsets.UTF_8);

            assertThat(keyCaptor.getAllValues()).allMatch(k -> k.contains("_PASS_"));
            assertThat(engCsv).contains("합격자").contains("합격");
            assertThat(engCsv).doesNotContain("불합격자");
        }

        @Test
        @DisplayName("TC-035 존재하지 않는 term → RECRUITMENT_NOT_FOUND")
        void notFound() {
            assertThatThrownBy(() -> recruitmentService.downloadApplications(999, DecisionFilter.ALL))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.RECRUITMENT_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("어드민 흐름")
    class Admin {

        @Test
        @DisplayName("REC-ADMIN-10 TC-009 마감된 공고의 지원서 전체 삭제 → eval/answer/applicant 모두 제거 (평가 존재 시 FK 위반 없음, #178)")
        void deleteApplicants() {
            Recruitment r = saveClosedRecruitment(26);
            User u = saveUser();
            ApplicationQuestion q = saveQuestion(r, Category.COMMON, 1);
            Applicant a = applicantRepository.save(Applicant.builder()
                    .recruitment(r).user(u).status(Applicant.ApplicantStatus.SUBMITTED)
                    .track(Track.ENGINEERING).name("n").email("a@example.com").phone("01012345678")
                    .build());
            answerRepository.save(ApplicantAnswer.builder()
                    .applicant(a).question(q).answerText("답").build());
            // 평가 데이터: applicant_eval.applicant_id FK → 삭제 순서 누락 시 여기서 FK 위반 발생
            com.boaz.backend.domain.admin.entity.Admin evaluator = adminRepository.save(
                    com.boaz.backend.domain.admin.entity.Admin.builder()
                    .username("evaluator-178").password("p")
                    .role(com.boaz.backend.domain.admin.entity.Admin.Role.TEAM).name("평가자")
                    .track(Track.ENGINEERING).term(26)
                    .teamName(com.boaz.backend.domain.admin.entity.Admin.TeamName.서비스운영팀)
                    .createdBy(null).build());
            evalRepository.save(ApplicantEval.builder()
                    .applicant(a).admin(evaluator).decision(EvaluationDecision.PASS).score(9).build());
            em.flush();
            em.clear();

            recruitmentService.deleteApplicants(r.getId());
            em.flush();
            em.clear();

            assertThat(applicantRepository.existsByRecruitmentId(r.getId())).isFalse();
            assertThat(answerRepository.findByApplicantIds(List.of(a.getId()))).isEmpty();
            assertThat(evalRepository.findByRecruitmentId(r.getId())).isEmpty();
        }

        @Test
        @DisplayName("REC-ADMIN-10 TC-010 모집 진행 중 공고의 지원서 삭제 시도 → RECRUITMENT_NOT_CLOSED")
        void deleteWhileActive() {
            Recruitment r = saveActiveRecruitment(27);
            em.flush();

            assertThatThrownBy(() -> recruitmentService.deleteApplicants(r.getId()))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.RECRUITMENT_NOT_CLOSED);
        }

        @Test
        @DisplayName("TC-001 구독 목록 최신순 조회 후 전체 삭제")
        void subscriptionsLifecycle() {
            subscriptionRepository.save(com.boaz.backend.domain.recruitment.entity.Subscription.builder()
                    .email("a@example.com").build());
            subscriptionRepository.save(com.boaz.backend.domain.recruitment.entity.Subscription.builder()
                    .email("b@example.com").build());
            em.flush();

            List<SubscriptionResponse> list = recruitmentService.getAllSubscriptions();
            assertThat(list).hasSize(2);

            recruitmentService.deleteAllSubscriptions();
            em.flush();

            assertThat(subscriptionRepository.count()).isZero();
        }
    }

    // ──────────────────────────────────────────────
    // Admin CRUD 통합 테스트 헬퍼
    // ──────────────────────────────────────────────

    private RecruitmentCreateRequest buildCreateReq(int term, LocalDateTime start, LocalDateTime end, String brochure) {
        RecruitmentCreateRequest req = new RecruitmentCreateRequest();
        ReflectionTestUtils.setField(req, "term", term);
        ReflectionTestUtils.setField(req, "startDate", start);
        ReflectionTestUtils.setField(req, "endDate", end);
        ReflectionTestUtils.setField(req, "schedule", objectMapper.createArrayNode());
        ReflectionTestUtils.setField(req, "brochureUrl", brochure);
        return req;
    }

    private QuestionItemRequest buildItem(String label, Category category, Type type,
            Integer limitLength, JsonNode metadata, int orderNum) {
        QuestionItemRequest item = new QuestionItemRequest();
        ReflectionTestUtils.setField(item, "label", label);
        ReflectionTestUtils.setField(item, "category", category);
        ReflectionTestUtils.setField(item, "type", type);
        ReflectionTestUtils.setField(item, "content", "내용 " + label);
        ReflectionTestUtils.setField(item, "limitLength", limitLength);
        ReflectionTestUtils.setField(item, "metadata", metadata);
        ReflectionTestUtils.setField(item, "orderNum", orderNum);
        ReflectionTestUtils.setField(item, "isRequired", true);
        return item;
    }

    private QuestionsCreateRequest buildQuestionsReq(Long recruitmentId, QuestionItemRequest... items) {
        QuestionsCreateRequest req = new QuestionsCreateRequest();
        ReflectionTestUtils.setField(req, "recruitmentId", recruitmentId);
        ReflectionTestUtils.setField(req, "questions", List.of(items));
        return req;
    }

    @Nested
    @DisplayName("REC-ADMIN-02~05 모집 공고 CRUD end-to-end")
    class AdminRecruitmentCrud {

        @Test
        @DisplayName("REC-ADMIN-03 TC-015 공고 등록 → 실제 DB 영속")
        void createPersists() {
            LocalDateTime now = LocalDateTime.now();
            RecruitmentCreateRequest req = buildCreateReq(28, now.plusDays(1), now.plusDays(15), "https://e.com/b.pdf");

            recruitmentService.createRecruitment(req);
            em.flush();
            em.clear();

            assertThat(recruitmentRepository.findByTerm(28)).isPresent();
        }

        @Test
        @DisplayName("REC-ADMIN-03 TC-016 동일 기수 재등록 → DUPLICATE_TERM")
        void createDuplicateTerm() {
            saveActiveRecruitment(27);
            em.flush();
            LocalDateTime now = LocalDateTime.now();
            RecruitmentCreateRequest req = buildCreateReq(27, now.plusDays(1), now.plusDays(15), null);

            assertThatThrownBy(() -> recruitmentService.createRecruitment(req))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.DUPLICATE_TERM);
        }

        @Test
        @DisplayName("REC-ADMIN-04 TC-012 start_date만 수정 → 해당 필드만 변경, 나머지 유지")
        void updatePartial() {
            Recruitment r = saveActiveRecruitment(27);
            Long id = r.getId();
            em.flush();
            em.clear();

            LocalDateTime newStart = LocalDateTime.now().minusDays(3).withNano(0);
            RecruitmentUpdateRequest req = new RecruitmentUpdateRequest();
            ReflectionTestUtils.setField(req, "startDate", newStart);

            recruitmentService.updateRecruitment(id, req);
            em.flush();
            em.clear();

            Recruitment reloaded = recruitmentRepository.findById(id).orElseThrow();
            assertThat(reloaded.getStartDate()).isEqualToIgnoringNanos(newStart);
            assertThat(reloaded.getTerm()).isEqualTo(27);
        }

        @Test
        @DisplayName("REC-ADMIN-04 TC-013 brochure_url null 명시 전송 → 삭제")
        void updateDeleteBrochure() {
            LocalDateTime now = LocalDateTime.now();
            Recruitment r = recruitmentRepository.save(
                    Recruitment.create(27, now.minusDays(1), now.plusDays(1), "{}", "https://e.com/b.pdf"));
            Long id = r.getId();
            em.flush();
            em.clear();

            RecruitmentUpdateRequest req = new RecruitmentUpdateRequest();
            ReflectionTestUtils.setField(req, "brochureUrl", JsonNullable.of(null));

            recruitmentService.updateRecruitment(id, req);
            em.flush();
            em.clear();

            assertThat(recruitmentRepository.findById(id).orElseThrow().getBrochureUrl()).isNull();
        }

        // 기간 겹침 검사 (#230). 기준 시각은 초 단위로 맞춰 경계를 정확히 비교한다.
        private Recruitment saveRecruitment(int term, LocalDateTime start, LocalDateTime end) {
            return recruitmentRepository.save(Recruitment.create(term, start, end, "{}", null));
        }

        @Test
        @DisplayName("REC-ADMIN-03 TC-018 기존 공고와 기간이 겹치는 공고 등록 → 400 RECRUITMENT_PERIOD_OVERLAP, 저장 안 함")
        void createOverlapRejected() {
            LocalDateTime base = LocalDateTime.now().plusDays(10).withNano(0);
            saveRecruitment(28, base, base.plusDays(14));
            em.flush();
            em.clear();

            RecruitmentCreateRequest req = buildCreateReq(29, base.plusDays(7), base.plusDays(21), null);

            assertThatThrownBy(() -> recruitmentService.createRecruitment(req))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.RECRUITMENT_PERIOD_OVERLAP);
            assertThat(ErrorCode.RECRUITMENT_PERIOD_OVERLAP.getHttpStatus().value()).isEqualTo(400);
            assertThat(recruitmentRepository.findByTerm(29)).isEmpty();
        }

        @Test
        @DisplayName("REC-ADMIN-03 TC-019 경계 맞닿음(새 시작 = 기존 마감) → RECRUITMENT_PERIOD_OVERLAP (그 시각에 findActiveRecruitment가 2건이 되므로)")
        void createTouchingBoundaryRejected() {
            LocalDateTime base = LocalDateTime.now().plusDays(10).withNano(0);
            LocalDateTime existingEnd = base.plusDays(14);
            saveRecruitment(28, base, existingEnd);
            em.flush();
            em.clear();

            RecruitmentCreateRequest req = buildCreateReq(29, existingEnd, existingEnd.plusDays(14), null);

            assertThatThrownBy(() -> recruitmentService.createRecruitment(req))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.RECRUITMENT_PERIOD_OVERLAP);
        }

        @Test
        @DisplayName("REC-ADMIN-03 TC-020 기존 마감 1초 뒤 시작 → 등록 성공, 두 경계 시각 모두 findActiveRecruitment 1건")
        void createOneSecondAfterAllowed() {
            LocalDateTime base = LocalDateTime.now().plusDays(10).withNano(0);
            LocalDateTime existingEnd = base.plusDays(14);
            saveRecruitment(28, base, existingEnd);
            em.flush();
            em.clear();

            LocalDateTime newStart = existingEnd.plusSeconds(1);
            recruitmentService.createRecruitment(buildCreateReq(29, newStart, newStart.plusDays(14), null));
            em.flush();
            em.clear();

            assertThat(recruitmentRepository.findByTerm(29)).isPresent();
            assertThat(recruitmentRepository.findActiveRecruitment(existingEnd))
                    .get().extracting(Recruitment::getTerm).isEqualTo(28);
            assertThat(recruitmentRepository.findActiveRecruitment(newStart))
                    .get().extracting(Recruitment::getTerm).isEqualTo(29);
        }

        @Test
        @DisplayName("REC-ADMIN-04 TC-015 자기 자신만 있는 상태에서 기간 수정 → 겹침으로 보지 않고 성공")
        void updateSelfOnlyAllowed() {
            LocalDateTime base = LocalDateTime.now().plusDays(10).withNano(0);
            Recruitment r = saveRecruitment(28, base, base.plusDays(14));
            Long id = r.getId();
            em.flush();
            em.clear();

            LocalDateTime newEnd = base.plusDays(20);
            RecruitmentUpdateRequest req = new RecruitmentUpdateRequest();
            ReflectionTestUtils.setField(req, "startDate", base.plusDays(1));
            ReflectionTestUtils.setField(req, "endDate", newEnd);

            recruitmentService.updateRecruitment(id, req);
            em.flush();
            em.clear();

            assertThat(recruitmentRepository.findById(id).orElseThrow().getEndDate()).isEqualTo(newEnd);
        }

        @Test
        @DisplayName("REC-ADMIN-04 TC-016 end_date를 다른 공고 기간까지 연장 → 400 RECRUITMENT_PERIOD_OVERLAP, DB 변경 없음")
        void updateOverlapRejected() {
            LocalDateTime base = LocalDateTime.now().plusDays(10).withNano(0);
            Recruitment first = saveRecruitment(28, base, base.plusDays(14));
            saveRecruitment(29, base.plusDays(30), base.plusDays(44));
            Long id = first.getId();
            em.flush();
            em.clear();

            RecruitmentUpdateRequest req = new RecruitmentUpdateRequest();
            ReflectionTestUtils.setField(req, "endDate", base.plusDays(30)); // 다음 공고 시작과 맞닿음

            assertThatThrownBy(() -> recruitmentService.updateRecruitment(id, req))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.RECRUITMENT_PERIOD_OVERLAP);
            em.clear();
            assertThat(recruitmentRepository.findById(id).orElseThrow().getEndDate()).isEqualTo(base.plusDays(14));
        }

        @Test
        @DisplayName("REC-ADMIN-04 TC-017 start_date만 보내도 기존 end_date와 합친 기간으로 검사 → 겹치면 RECRUITMENT_PERIOD_OVERLAP")
        void updatePartialStartOverlapRejected() {
            LocalDateTime base = LocalDateTime.now().plusDays(10).withNano(0);
            saveRecruitment(28, base, base.plusDays(14));
            Recruitment second = saveRecruitment(29, base.plusDays(30), base.plusDays(44));
            Long id = second.getId();
            em.flush();
            em.clear();

            RecruitmentUpdateRequest req = new RecruitmentUpdateRequest();
            ReflectionTestUtils.setField(req, "startDate", base.plusDays(10)); // 기존 end(base+44)와 합치면 28기와 겹침

            assertThatThrownBy(() -> recruitmentService.updateRecruitment(id, req))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.RECRUITMENT_PERIOD_OVERLAP);
        }

        @Test
        @DisplayName("REC-ADMIN-05 TC-009 연관 데이터 없는 공고 → 삭제됨")
        void deleteNoRefs() {
            Recruitment r = saveActiveRecruitment(27);
            Long id = r.getId();
            em.flush();
            em.clear();

            recruitmentService.deleteRecruitment(id);
            em.flush();
            em.clear();

            assertThat(recruitmentRepository.findById(id)).isEmpty();
        }

        @Test
        @DisplayName("REC-ADMIN-05 TC-010 연관 질문 존재 → RECRUITMENT_HAS_REFERENCES")
        void deleteWithRefs() {
            Recruitment r = saveActiveRecruitment(27);
            saveQuestion(r, Category.COMMON, 1);
            em.flush();
            em.clear();

            assertThatThrownBy(() -> recruitmentService.deleteRecruitment(r.getId()))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.RECRUITMENT_HAS_REFERENCES);
        }
    }

    @Nested
    @DisplayName("REC-ADMIN-06~09 지원서 질문 CRUD end-to-end")
    class AdminQuestionCrud {

        @Test
        @DisplayName("REC-ADMIN-06 TC-024 TEXT+TABLE 다건 등록 → limit_length/metadata 분기 영속")
        void createQuestionsPersist() throws Exception {
            Recruitment r = saveActiveRecruitment(27);
            em.flush();
            em.clear();

            JsonNode metadata = objectMapper.readTree("{\"rows\":[\"A\"],\"columns\":[\"B\"]}");
            QuestionsCreateRequest req = buildQuestionsReq(r.getId(),
                    buildItem("C1", Category.COMMON, Type.TEXT, 500, null, 1),
                    buildItem("E1", Category.ENGINEERING, Type.TABLE, null, metadata, 1));

            recruitmentService.createQuestions(req);
            em.flush();
            em.clear();

            List<ApplicationQuestion> saved = questionRepository.findByRecruitmentIdOrderByOrderNumAsc(r.getId());
            assertThat(saved).hasSize(2);
            ApplicationQuestion text = saved.stream().filter(q -> q.getType() == Type.TEXT).findFirst().orElseThrow();
            ApplicationQuestion table = saved.stream().filter(q -> q.getType() == Type.TABLE).findFirst().orElseThrow();
            assertThat(text.getLimitLength()).isEqualTo(500);
            assertThat(text.getMetadata()).isNull();
            assertThat(table.getLimitLength()).isNull();
            assertThat(table.getMetadata()).isNotNull();
        }

        @Test
        @DisplayName("REC-ADMIN-06 TC-025 DB에 동일 label 존재 → DUPLICATE_QUESTION_LABEL")
        void createDuplicateLabel() {
            Recruitment r = saveActiveRecruitment(27);
            questionRepository.save(ApplicationQuestion.create(
                    r, "C1", Category.COMMON, Type.TEXT, "기존", null, 500, null, 1, true));
            em.flush();
            em.clear();

            QuestionsCreateRequest req = buildQuestionsReq(r.getId(),
                    buildItem("C1", Category.COMMON, Type.TEXT, 500, null, 2));

            assertThatThrownBy(() -> recruitmentService.createQuestions(req))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.DUPLICATE_QUESTION_LABEL);
        }

        @Test
        @DisplayName("REC-ADMIN-06 TC-026 두 번째 항목 충돌 시 앞 항목 포함 전체 미저장 (원자성)")
        void createPartialFailureRollsBackAll() {
            Recruitment r = saveActiveRecruitment(27);
            questionRepository.save(ApplicationQuestion.create(
                    r, "EXIST", Category.COMMON, Type.TEXT, "기존", null, 500, null, 1, true));
            em.flush();
            em.clear();

            // item1(NEW1)은 유효하지만, item2(EXIST)가 DB label 과 충돌 → 전체 실패해야 함
            QuestionsCreateRequest req = buildQuestionsReq(r.getId(),
                    buildItem("NEW1", Category.COMMON, Type.TEXT, 500, null, 2),
                    buildItem("EXIST", Category.ENGINEERING, Type.TEXT, 500, null, 1));

            assertThatThrownBy(() -> recruitmentService.createQuestions(req))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.DUPLICATE_QUESTION_LABEL);
            em.flush();
            em.clear();

            // 기존 EXIST 1건만 남고 NEW1 은 저장되지 않아야 함
            List<ApplicationQuestion> saved = questionRepository.findByRecruitmentIdOrderByOrderNumAsc(r.getId());
            assertThat(saved).extracting(ApplicationQuestion::getLabel).containsExactly("EXIST");
        }

        @Test
        @DisplayName("REC-ADMIN-07 TC-010 order_num 오름차순 반환 (is_active 무관)")
        void getAdminQuestionsOrder() {
            Recruitment r = saveClosedRecruitment(26); // 마감 공고
            saveQuestion(r, Category.COMMON, 10);
            saveQuestion(r, Category.COMMON, 1);
            em.flush();
            em.clear();

            List<QuestionResponse> result = recruitmentService.getAdminQuestions(r.getId());

            assertThat(result).extracting(QuestionResponse::getOrderNum).containsExactly(1, 10);
        }

        @Test
        @DisplayName("REC-ADMIN-07 TC-011 질문 없음 → 빈 배열 (QUESTIONS_NOT_FOUND 아님)")
        void getAdminQuestionsEmpty() {
            Recruitment r = saveActiveRecruitment(27);
            em.flush();
            em.clear();

            assertThat(recruitmentService.getAdminQuestions(r.getId())).isEmpty();
        }

        @Test
        @DisplayName("REC-ADMIN-08 TC-013 TEXT→TABLE 타입 변경 → metadata 저장, limit_length 정리")
        void updateTypeChange() throws Exception {
            Recruitment r = saveActiveRecruitment(27);
            ApplicationQuestion q = saveQuestion(r, Category.COMMON, 1); // TEXT, limit 500
            Long qid = q.getId();
            em.flush();
            em.clear();

            QuestionUpdateRequest req = new QuestionUpdateRequest();
            ReflectionTestUtils.setField(req, "type", Type.TABLE);
            ReflectionTestUtils.setField(req, "metadata",
                    JsonNullable.of(objectMapper.readTree("{\"rows\":[\"A\"],\"columns\":[\"B\"]}")));

            recruitmentService.updateQuestion(qid, req);
            em.flush();
            em.clear();

            ApplicationQuestion reloaded = questionRepository.findById(qid).orElseThrow();
            assertThat(reloaded.getType()).isEqualTo(Type.TABLE);
            assertThat(reloaded.getMetadata()).isNotNull();
            assertThat(reloaded.getLimitLength()).isNull();
        }

        @Test
        @DisplayName("REC-ADMIN-08 TC-018 TABLE 질문에 type 없이 metadata null → 400 MISSING_PARAMETER, DB metadata 유지 (#230)")
        void updateTableMetadataNullRejected() {
            Recruitment r = saveActiveRecruitment(27);
            ApplicationQuestion q = saveTableQuestion(r, Category.COMMON, 1);
            Long qid = q.getId();
            em.flush();
            em.clear();
            String original = questionRepository.findById(qid).orElseThrow().getMetadata();
            em.clear();

            QuestionUpdateRequest req = new QuestionUpdateRequest();
            ReflectionTestUtils.setField(req, "metadata", JsonNullable.of(null));

            assertThatThrownBy(() -> recruitmentService.updateQuestion(qid, req))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.MISSING_PARAMETER);
            assertThat(ErrorCode.MISSING_PARAMETER.getHttpStatus().value()).isEqualTo(400);
            em.flush();
            em.clear();

            ApplicationQuestion reloaded = questionRepository.findById(qid).orElseThrow();
            assertThat(reloaded.getMetadata()).isNotNull().isEqualTo(original);
        }

        @Test
        @DisplayName("REC-ADMIN-08 TC-019 TEXT 질문에 type 없이 limit_length null → 400 MISSING_PARAMETER, DB limit_length 유지 (#230)")
        void updateTextLimitNullRejected() {
            Recruitment r = saveActiveRecruitment(27);
            ApplicationQuestion q = saveQuestion(r, Category.COMMON, 1); // TEXT, limit 500
            Long qid = q.getId();
            em.flush();
            em.clear();

            QuestionUpdateRequest req = new QuestionUpdateRequest();
            ReflectionTestUtils.setField(req, "limitLength", JsonNullable.of(null));

            assertThatThrownBy(() -> recruitmentService.updateQuestion(qid, req))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.MISSING_PARAMETER);
            em.flush();
            em.clear();

            assertThat(questionRepository.findById(qid).orElseThrow().getLimitLength()).isEqualTo(500);
        }

        @Test
        @DisplayName("REC-ADMIN-08 TC-020 TABLE 질문 label만 수정 → 성공, metadata 유지")
        void updateTableLabelOnly() {
            Recruitment r = saveActiveRecruitment(27);
            ApplicationQuestion q = saveTableQuestion(r, Category.COMMON, 1);
            Long qid = q.getId();
            em.flush();
            em.clear();

            QuestionUpdateRequest req = new QuestionUpdateRequest();
            ReflectionTestUtils.setField(req, "label", "T1");

            recruitmentService.updateQuestion(qid, req);
            em.flush();
            em.clear();

            ApplicationQuestion reloaded = questionRepository.findById(qid).orElseThrow();
            assertThat(reloaded.getLabel()).isEqualTo("T1");
            assertThat(reloaded.getMetadata()).isNotNull();
        }

        @Test
        @DisplayName("REC-ADMIN-07 TC-012 metadata null 수정 시도(거부) 후 어드민 질문 조회 → 정상 응답 (#230)")
        void getAdminQuestionsAfterRejectedUpdate() {
            Recruitment r = saveActiveRecruitment(27);
            ApplicationQuestion q = saveTableQuestion(r, Category.COMMON, 1);
            em.flush();
            em.clear();

            QuestionUpdateRequest req = new QuestionUpdateRequest();
            ReflectionTestUtils.setField(req, "metadata", JsonNullable.of(null));
            assertThatThrownBy(() -> recruitmentService.updateQuestion(q.getId(), req))
                    .isInstanceOf(CustomException.class);
            em.flush();
            em.clear();

            List<QuestionResponse> result = recruitmentService.getAdminQuestions(r.getId());

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getMetadata()).isNotNull();
        }

        @Test
        @DisplayName("REC-03 TC-017 metadata null 수정 시도(거부)와 label 수정 후 지원자 질문 조회 → 정상 응답 (#230)")
        void getQuestionsAfterUpdates() {
            Recruitment r = saveActiveRecruitment(27);
            ApplicationQuestion q = saveTableQuestion(r, Category.COMMON, 1);
            em.flush();
            em.clear();

            QuestionUpdateRequest rejected = new QuestionUpdateRequest();
            ReflectionTestUtils.setField(rejected, "metadata", JsonNullable.of(null));
            assertThatThrownBy(() -> recruitmentService.updateQuestion(q.getId(), rejected))
                    .isInstanceOf(CustomException.class);
            QuestionUpdateRequest labelOnly = new QuestionUpdateRequest();
            ReflectionTestUtils.setField(labelOnly, "label", "T1");
            recruitmentService.updateQuestion(q.getId(), labelOnly);
            em.flush();
            em.clear();

            List<QuestionResponse> result = recruitmentService.getQuestions(r.getId(), Track.ENGINEERING);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getLabel()).isEqualTo("T1");
            assertThat(result.get(0).getMetadata()).isNotNull();
        }

        @Test
        @DisplayName("REC-ADMIN-09 TC-009 답변 없는 질문 → 삭제됨")
        void deleteQuestionNoAnswers() {
            Recruitment r = saveActiveRecruitment(27);
            ApplicationQuestion q = saveQuestion(r, Category.COMMON, 1);
            Long qid = q.getId();
            em.flush();
            em.clear();

            recruitmentService.deleteQuestion(qid);
            em.flush();
            em.clear();

            assertThat(questionRepository.findById(qid)).isEmpty();
        }

        @Test
        @DisplayName("REC-ADMIN-09 TC-010 참조 답변 존재 → QUESTION_HAS_ANSWERS")
        void deleteQuestionWithAnswers() {
            Recruitment r = saveActiveRecruitment(27);
            User u = saveUser();
            ApplicationQuestion q = saveQuestion(r, Category.COMMON, 1);
            Applicant a = applicantRepository.save(Applicant.builder()
                    .recruitment(r).user(u).status(Applicant.ApplicantStatus.SUBMITTED)
                    .track(Track.ENGINEERING).name("n").email("a@example.com").phone("01012345678")
                    .build());
            answerRepository.save(ApplicantAnswer.builder()
                    .applicant(a).question(q).answerText("답").build());
            em.flush();
            em.clear();

            assertThatThrownBy(() -> recruitmentService.deleteQuestion(q.getId()))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.QUESTION_HAS_ANSWERS);
        }
    }
}
