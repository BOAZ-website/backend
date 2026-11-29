package com.boaz.backend.domain.recruitment.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.recruitment.dto.response.ApplicantAnswersResponse;
import com.boaz.backend.domain.recruitment.dto.response.ApplicantEvaluatorsResponse;
import com.boaz.backend.domain.recruitment.dto.response.ApplicantInterviewQuestionsResponse;
import com.boaz.backend.domain.recruitment.dto.response.MyEvaluationResponse;
import com.boaz.backend.domain.recruitment.entity.Applicant;
import com.boaz.backend.domain.recruitment.entity.ApplicantEval;
import com.boaz.backend.domain.recruitment.entity.EvaluationDecision;
import com.boaz.backend.domain.recruitment.service.RecruitmentService;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.TestSecurityConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ActiveProfiles("test")
@WebMvcTest(
        value = ApplicantEvaluationAdminController.class,
        excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import(TestSecurityConfig.class)
class ApplicantEvaluationAdminControllerTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @MockitoBean RecruitmentService recruitmentService;

    private UsernamePasswordAuthenticationToken adminAuth() {
        return AuthFixtures.adminAuth(1L, Admin.Role.SUPER, Admin.TeamName.대표진, Track.ENGINEERING);
    }

    private UsernamePasswordAuthenticationToken userAuth() {
        return AuthFixtures.userAuth(1L);
    }

    private MyEvaluationResponse myEval() {
        ApplicantEval e = mock(ApplicantEval.class);
        Applicant a = mock(Applicant.class);
        when(a.getId()).thenReturn(101L);
        when(e.getId()).thenReturn(9L);
        when(e.getApplicant()).thenReturn(a);
        when(e.getDecision()).thenReturn(EvaluationDecision.PASS);
        when(e.getScore()).thenReturn(10);
        when(e.getMemo()).thenReturn("great");
        return MyEvaluationResponse.from(e);
    }

    // ── 전체 지원서 조회 ──────────────────────────────────
    @Nested
    @DisplayName("REC-ADMIN-13 GET /{recruitmentId}/applicants")
    class GetApplicants {

        @Test
        @DisplayName("TC-007 [정상] 200 + data 배열")
        void success() throws Exception {
            given(recruitmentService.getApplicants(eq(3L), any(), any())).willReturn(List.of());

            mockMvc.perform(get("/api/v1/admin/recruitment/3/applicants").with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(200))
                    .andExpect(jsonPath("$.data").isArray());
        }

        @Test
        @DisplayName("TC-008 [Security] 미인증 → 401")
        void unauthorized() throws Exception {
            mockMvc.perform(get("/api/v1/admin/recruitment/3/applicants"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error_code").value("TOKEN_NOT_FOUND"));
        }

        @Test
        @DisplayName("TC-009 [Security] User 권한 → 403")
        void forbidden() throws Exception {
            mockMvc.perform(get("/api/v1/admin/recruitment/3/applicants").with(authentication(userAuth())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }

        @Test
        @DisplayName("TC-010 [예외] 존재하지 않는 공고 → 404")
        void notFound() throws Exception {
            given(recruitmentService.getApplicants(eq(999L), any(), any()))
                    .willThrow(new CustomException(ErrorCode.RECRUITMENT_NOT_FOUND));

            mockMvc.perform(get("/api/v1/admin/recruitment/999/applicants").with(authentication(adminAuth())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("RECRUITMENT_NOT_FOUND"));
        }
    }

    // ── 전체 지원서 및 평가 조회 ──────────────────────────
    @Nested
    @DisplayName("REC-ADMIN-14 GET /{recruitmentId}/applicants/evaluations")
    class GetApplicantEvaluations {

        @Test
        @DisplayName("TC-004 [정상] 200 + data 배열")
        void success() throws Exception {
            given(recruitmentService.getApplicantEvaluations(eq(3L), any(), any())).willReturn(List.of());

            mockMvc.perform(get("/api/v1/admin/recruitment/3/applicants/evaluations").with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").isArray());
        }
    }

    // ── 최종 평가 수정 ────────────────────────────────────
    @Nested
    @DisplayName("REC-ADMIN-18 PATCH /applicants/{applicantId}/final-decision")
    class UpdateFinalDecision {

        @Test
        @DisplayName("TC-005 [정상] 200")
        void success() throws Exception {
            given(recruitmentService.updateFinalDecision(eq(101L), any())).willReturn(null);

            mockMvc.perform(patch("/api/v1/admin/recruitment/applicants/101/final-decision")
                            .with(authentication(adminAuth()))
                            .contentType("application/json")
                            .content("{\"final_decision\":\"PASS\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(200));
        }

        @Test
        @DisplayName("TC-006 [검증] final_decision 누락 → 400")
        void missingField() throws Exception {
            mockMvc.perform(patch("/api/v1/admin/recruitment/applicants/101/final-decision")
                            .with(authentication(adminAuth()))
                            .contentType("application/json")
                            .content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }

        @Test
        @DisplayName("TC-007 [예외] 존재하지 않는 지원자(서비스 throw) → 404")
        void applicantNotFound() throws Exception {
            // 최종 합불 서비스는 더 이상 ACCESS_DENIED 를 던지지 않는다 — 인가는 2층(격자 테스트)에서 본다
            given(recruitmentService.updateFinalDecision(eq(101L), any()))
                    .willThrow(new CustomException(ErrorCode.APPLICATION_NOT_FOUND));

            mockMvc.perform(patch("/api/v1/admin/recruitment/applicants/101/final-decision")
                            .with(authentication(adminAuth()))
                            .contentType("application/json")
                            .content("{\"final_decision\":\"PASS\"}"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("APPLICATION_NOT_FOUND"));
        }
    }

    // ── 지원서별 평가 조회 ────────────────────────────────
    @Nested
    @DisplayName("REC-ADMIN-15 GET /applicants/{applicantId}/evaluations")
    class GetApplicantEvaluators {

        @Test
        @DisplayName("TC-005 [정상] 200 + applicant_id + evaluations")
        void success() throws Exception {
            given(recruitmentService.getApplicantEvaluators(eq(101L), any(), any()))
                    .willReturn(ApplicantEvaluatorsResponse.of(101L, List.of()));

            mockMvc.perform(get("/api/v1/admin/recruitment/applicants/101/evaluations").with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.applicant_id").value(101))
                    .andExpect(jsonPath("$.data.evaluations").isArray());
        }

        @Test
        @DisplayName("TC-006 [예외] 존재하지 않는 지원자 → 404")
        void notFound() throws Exception {
            given(recruitmentService.getApplicantEvaluators(eq(999L), any(), any()))
                    .willThrow(new CustomException(ErrorCode.APPLICATION_NOT_FOUND));

            mockMvc.perform(get("/api/v1/admin/recruitment/applicants/999/evaluations").with(authentication(adminAuth())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("APPLICATION_NOT_FOUND"));
        }
    }

    // ── 지원서별 면접 질문 조회 ──────────────────────────
    @Nested
    @DisplayName("REC-ADMIN-19 GET /applicants/{applicantId}/interview-questions")
    class GetApplicantInterviewQuestions {

        @Test
        @DisplayName("TC-005 [정상] 200 + applicant_id + interview_questions 배열")
        void success() throws Exception {
            given(recruitmentService.getApplicantInterviewQuestions(eq(101L), any(), any()))
                    .willReturn(ApplicantInterviewQuestionsResponse.of(101L, List.of()));

            mockMvc.perform(get("/api/v1/admin/recruitment/applicants/101/interview-questions")
                            .with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.applicant_id").value(101))
                    .andExpect(jsonPath("$.data.interview_questions").isArray());
        }

        @Test
        @DisplayName("TC-006 [예외] 존재하지 않는 지원자 → 404")
        void notFound() throws Exception {
            given(recruitmentService.getApplicantInterviewQuestions(eq(999L), any(), any()))
                    .willThrow(new CustomException(ErrorCode.APPLICATION_NOT_FOUND));

            mockMvc.perform(get("/api/v1/admin/recruitment/applicants/999/interview-questions")
                            .with(authentication(adminAuth())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("APPLICATION_NOT_FOUND"));
        }
    }

    // ── 지원서 답변 조회 ──────────────────────────────────
    @Nested
    @DisplayName("REC-ADMIN-20 GET /applicants/{applicantId}/answers")
    class GetApplicantAnswers {

        @Test
        @DisplayName("TC-008 [정상] 200 + applicant_id + answers 배열")
        void success() throws Exception {
            given(recruitmentService.getApplicantAnswers(eq(101L), any(), any()))
                    .willReturn(ApplicantAnswersResponse.of(101L, List.of()));

            mockMvc.perform(get("/api/v1/admin/recruitment/applicants/101/answers").with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.applicant_id").value(101))
                    .andExpect(jsonPath("$.data.answers").isArray());
        }

        @Test
        @DisplayName("[정상] 신규 필드 snake_case 직렬화 + null도 키가 생략되지 않고 null로 내려감")
        void newFieldsSerializedWithNulls() throws Exception {
            ObjectMapper om = new ObjectMapper();
            ApplicantAnswersResponse.AnswerDetailResponse text = ApplicantAnswersResponse.AnswerDetailResponse.builder()
                    .questionId(1L).label("공통1").content("동기")
                    .description(null).limitLength(500).metadata(null).isRequired(true)
                    .orderNum(1).answer(om.getNodeFactory().textNode("답")).build();
            ApplicantAnswersResponse.AnswerDetailResponse table = ApplicantAnswersResponse.AnswerDetailResponse.builder()
                    .questionId(2L).label("엔지1").content("표")
                    .description("보조 설명").limitLength(null)
                    .metadata(om.readTree("{\"rows\":[\"a\"]}")).isRequired(false)
                    .orderNum(2).answer(om.readTree("{\"a\":\"b\"}")).build();
            given(recruitmentService.getApplicantAnswers(eq(101L), any(), any()))
                    .willReturn(ApplicantAnswersResponse.of(101L, List.of(text, table)));

            mockMvc.perform(get("/api/v1/admin/recruitment/applicants/101/answers").with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    // TEXT: description/metadata는 키가 있고 null
                    .andExpect(jsonPath("$.data.answers[0]", org.hamcrest.Matchers.hasKey("description")))
                    .andExpect(jsonPath("$.data.answers[0].description").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$.data.answers[0]", org.hamcrest.Matchers.hasKey("metadata")))
                    .andExpect(jsonPath("$.data.answers[0].metadata").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$.data.answers[0].limit_length").value(500))
                    .andExpect(jsonPath("$.data.answers[0].is_required").value(true))
                    // TABLE: limit_length는 키가 있고 null, metadata는 객체
                    .andExpect(jsonPath("$.data.answers[1]", org.hamcrest.Matchers.hasKey("limit_length")))
                    .andExpect(jsonPath("$.data.answers[1].limit_length").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$.data.answers[1].description").value("보조 설명"))
                    .andExpect(jsonPath("$.data.answers[1].metadata.rows[0]").value("a"))
                    .andExpect(jsonPath("$.data.answers[1].is_required").value(false));
        }

        @Test
        @DisplayName("TC-009 [예외] 존재하지 않는 지원자 → 404")
        void notFound() throws Exception {
            given(recruitmentService.getApplicantAnswers(eq(999L), any(), any()))
                    .willThrow(new CustomException(ErrorCode.APPLICATION_NOT_FOUND));

            mockMvc.perform(get("/api/v1/admin/recruitment/applicants/999/answers").with(authentication(adminAuth())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("APPLICATION_NOT_FOUND"));
        }

        @Test
        @DisplayName("TC-010 [Security] 미인증 → 401")
        void unauthorized() throws Exception {
            mockMvc.perform(get("/api/v1/admin/recruitment/applicants/101/answers"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error_code").value("TOKEN_NOT_FOUND"));
        }
    }

    // ── 개인 평가 조회 ────────────────────────────────────
    @Nested
    @DisplayName("REC-ADMIN-16 GET /applicants/{applicantId}/evaluations/me")
    class GetMyEvaluation {

        @Test
        @DisplayName("TC-006 [정상] 평가 있음 → 200 + data")
        void found() throws Exception {
            MyEvaluationResponse res = myEval();
            given(recruitmentService.getMyEvaluation(eq(101L), any(), any())).willReturn(res);

            mockMvc.perform(get("/api/v1/admin/recruitment/applicants/101/evaluations/me").with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.evaluation_id").value(9))
                    .andExpect(jsonPath("$.data.decision").value("PASS"));
        }

        @Test
        @DisplayName("TC-007 [정상] 평가 없음 → 200 + data null")
        void none() throws Exception {
            given(recruitmentService.getMyEvaluation(eq(101L), any(), any())).willReturn(null);

            mockMvc.perform(get("/api/v1/admin/recruitment/applicants/101/evaluations/me").with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));
        }
    }

    // ── 개인 평가 저장 ────────────────────────────────────
    @Nested
    @DisplayName("REC-ADMIN-17 PUT /applicants/{applicantId}/evaluations/me")
    class SaveMyEvaluation {

        @Test
        @DisplayName("TC-009 [정상] 200")
        void success() throws Exception {
            MyEvaluationResponse res = myEval();
            given(recruitmentService.saveMyEvaluation(eq(101L), any(), any(), any())).willReturn(res);

            mockMvc.perform(put("/api/v1/admin/recruitment/applicants/101/evaluations/me")
                            .with(authentication(adminAuth()))
                            .contentType("application/json")
                            .content("{\"decision\":\"PASS\",\"score\":10,\"memo\":\"great\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.decision").value("PASS"));
        }

        @Test
        @DisplayName("TC-010 [검증] decision 누락 → 400")
        void missingDecision() throws Exception {
            mockMvc.perform(put("/api/v1/admin/recruitment/applicants/101/evaluations/me")
                            .with(authentication(adminAuth()))
                            .contentType("application/json")
                            .content("{\"score\":5}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }

        @Test
        @DisplayName("TC-011 [검증] score 범위 초과(11) → 400")
        void scoreOutOfRange() throws Exception {
            mockMvc.perform(put("/api/v1/admin/recruitment/applicants/101/evaluations/me")
                            .with(authentication(adminAuth()))
                            .contentType("application/json")
                            .content("{\"decision\":\"PASS\",\"score\":11}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }

        @Test
        @DisplayName("TC-012 [검증] score 범위 미달(0) → 400 (@Min(1), @Max(10)과 비대칭으로 미검증이었던 갭)")
        void scoreBelowMinimum() throws Exception {
            mockMvc.perform(put("/api/v1/admin/recruitment/applicants/101/evaluations/me")
                            .with(authentication(adminAuth()))
                            .contentType("application/json")
                            .content("{\"decision\":\"PASS\",\"score\":0}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }

        @Test
        @DisplayName("TC-013 [검증] score 음수(-1) → 400 (@Min(1))")
        void scoreNegative() throws Exception {
            mockMvc.perform(put("/api/v1/admin/recruitment/applicants/101/evaluations/me")
                            .with(authentication(adminAuth()))
                            .contentType("application/json")
                            .content("{\"decision\":\"PASS\",\"score\":-1}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }

        @Test
        @DisplayName("TC-014 [권한] 타 부문(서비스 throw) → 403")
        void trackMismatch() throws Exception {
            given(recruitmentService.saveMyEvaluation(eq(101L), any(), any(), any()))
                    .willThrow(new CustomException(ErrorCode.ACCESS_DENIED));

            mockMvc.perform(put("/api/v1/admin/recruitment/applicants/101/evaluations/me")
                            .with(authentication(adminAuth()))
                            .contentType("application/json")
                            .content("{\"decision\":\"PASS\",\"score\":10}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }
    }
}
