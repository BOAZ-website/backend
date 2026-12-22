package com.boaz.backend.domain.recruitment.controller;

import com.boaz.backend.domain.recruitment.dto.response.*;
import com.boaz.backend.domain.recruitment.entity.Applicant;
import com.boaz.backend.domain.recruitment.service.RecruitmentService;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.UserPrincipal;
import com.boaz.backend.support.TestSecurityConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ActiveProfiles("test")
@WebMvcTest(
    value = RecruitmentController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import(TestSecurityConfig.class)
class RecruitmentControllerTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @MockitoBean RecruitmentService recruitmentService;

    private UsernamePasswordAuthenticationToken userAuth() {
        return new UsernamePasswordAuthenticationToken(
                new UserPrincipal(1L), null,
                List.of(new SimpleGrantedAuthority("ROLE_USER")));
    }

    private UsernamePasswordAuthenticationToken adminAuth() {
        return new UsernamePasswordAuthenticationToken(
                "admin", null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPER")));
    }

    // ──────────────────────────────────────────────
    // REC-01: GET /api/v1/recruitment/status
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("REC-01 GET /api/v1/recruitment/status")
    class GetStatus {

        @Test
        @DisplayName("TC-007 정상 조회 → 200 + is_active:true")
        void success() throws Exception {
            RecruitmentStatusResponse res = RecruitmentStatusResponse.of(true, 27);
            when(recruitmentService.getRecruitmentStatus()).thenReturn(res);

            mockMvc.perform(get("/api/v1/recruitment/status"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(200))
                    .andExpect(jsonPath("$.data.is_active").value(true))
                    .andExpect(jsonPath("$.data.term").value(27));
        }

        @Test
        @DisplayName("TC-008 비모집 기간 → is_active:false (term 키 생략)")
        void inactive() throws Exception {
            RecruitmentStatusResponse res = RecruitmentStatusResponse.of(false, null);
            when(recruitmentService.getRecruitmentStatus()).thenReturn(res);

            mockMvc.perform(get("/api/v1/recruitment/status"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.is_active").value(false))
                    .andExpect(jsonPath("$.data.term").doesNotExist());
        }

        @Test
        @DisplayName("TC-009 [Security] 인증 없이 접근 가능 (공개 API)")
        void publicApi() throws Exception {
            RecruitmentStatusResponse res = RecruitmentStatusResponse.of(false, null);
            when(recruitmentService.getRecruitmentStatus()).thenReturn(res);

            mockMvc.perform(get("/api/v1/recruitment/status"))
                    .andExpect(status().isOk());
        }
    }

    // ──────────────────────────────────────────────
    // REC-02: GET /api/v1/recruitment/{term}
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("REC-02 GET /api/v1/recruitment/{term}")
    class GetRecruitment {

        @Test
        @DisplayName("TC-005 정상 조회 → 200 + 공고 응답")
        void success() throws Exception {
            when(recruitmentService.getRecruitment(27)).thenReturn(mockRecruitmentResponse());

            mockMvc.perform(get("/api/v1/recruitment/27"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(200))
                    .andExpect(jsonPath("$.data.term").value(27));
        }

        @Test
        @DisplayName("TC-006 term 파라미터 타입 오류 → 400 INVALID_PARAMETER_TYPE")
        void invalidTermType() throws Exception {
            mockMvc.perform(get("/api/v1/recruitment/abc"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
        }

        @Test
        @DisplayName("TC-007 존재하지 않는 term → 404 RECRUITMENT_NOT_FOUND")
        void notFound() throws Exception {
            when(recruitmentService.getRecruitment(999))
                    .thenThrow(new CustomException(ErrorCode.RECRUITMENT_NOT_FOUND));

            mockMvc.perform(get("/api/v1/recruitment/999"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("RECRUITMENT_NOT_FOUND"));
        }
    }

    // ──────────────────────────────────────────────
    // REC-03: GET /api/v1/recruitment/questions
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("REC-03 GET /api/v1/recruitment/questions")
    class GetQuestions {

        @Test
        @DisplayName("TC-006 인증 없이 접근 가능 (공개 API)")
        void publicApi() throws Exception {
            when(recruitmentService.getQuestions(eq(1L), eq(Track.ENGINEERING)))
                    .thenReturn(Collections.emptyList());

            mockMvc.perform(get("/api/v1/recruitment/questions")
                            .param("recruitmentId", "1")
                            .param("track", "ENGINEERING"))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("TC-007 recruitmentId 누락 → 400 MISSING_PARAMETER")
        void missingParam() throws Exception {
            mockMvc.perform(get("/api/v1/recruitment/questions")
                            .param("track", "ENGINEERING"))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @DisplayName("TC-008 track=ALL → 400 INVALID_TRACK_SELECTION")
        void trackAll() throws Exception {
            when(recruitmentService.getQuestions(any(), eq(Track.ALL)))
                    .thenThrow(new CustomException(ErrorCode.INVALID_TRACK_SELECTION));

            mockMvc.perform(get("/api/v1/recruitment/questions")
                            .param("recruitmentId", "1")
                            .param("track", "ALL"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_TRACK_SELECTION"));
        }

        @Test
        @DisplayName("TC-009 모집 기간 아님 → 400 RECRUITMENT_NOT_AVAILABLE")
        void notAvailable() throws Exception {
            when(recruitmentService.getQuestions(any(), any()))
                    .thenThrow(new CustomException(ErrorCode.RECRUITMENT_NOT_AVAILABLE));

            mockMvc.perform(get("/api/v1/recruitment/questions")
                            .param("recruitmentId", "1")
                            .param("track", "ENGINEERING"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("RECRUITMENT_NOT_AVAILABLE"));
        }
    }

    // ──────────────────────────────────────────────
    // REC-04: POST /api/v1/recruitment/{id}/applications
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("REC-04 POST /api/v1/recruitment/{id}/applications")
    class SubmitApplication {

        @Test
        @DisplayName("TC-028 [Security] 미인증 요청 → 401")
        void unauthorized() throws Exception {
            mockMvc.perform(post("/api/v1/recruitment/1/applications")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error_code").value("TOKEN_NOT_FOUND"));
        }

        @Test
        @DisplayName("TC-029 정상 제출 → 201 Created")
        void success() throws Exception {
            ApplicationResponse res = ApplicationResponse.of(42L, LocalDateTime.now());
            when(recruitmentService.submitApplication(eq(1L), eq(1L), any())).thenReturn(res);

            mockMvc.perform(post("/api/v1/recruitment/1/applications")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validApplicationJson()))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.applicant_id").value(42));
        }

        @Test
        @DisplayName("TC-030 이미 SUBMITTED → 409 ALREADY_SUBMITTED")
        void alreadySubmitted() throws Exception {
            when(recruitmentService.submitApplication(any(), any(), any()))
                    .thenThrow(new CustomException(ErrorCode.ALREADY_SUBMITTED));

            mockMvc.perform(post("/api/v1/recruitment/1/applications")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validApplicationJson()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("ALREADY_SUBMITTED"));
        }

        @Test
        @DisplayName("TC-031 모집 기간 아님 → 409 RECRUITMENT_CLOSED")
        void closed() throws Exception {
            when(recruitmentService.submitApplication(any(), any(), any()))
                    .thenThrow(new CustomException(ErrorCode.RECRUITMENT_CLOSED));

            mockMvc.perform(post("/api/v1/recruitment/1/applications")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validApplicationJson()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("RECRUITMENT_CLOSED"));
        }

        @ParameterizedTest(name = "graduation_date={0}")
        @ValueSource(strings = {"2026-00", "2026-13", "-03", "2026-2", "2026-02-01"})
        @DisplayName("TC-039 졸업 예정 시점이 YYYY-MM 형식이 아님 → 400 INVALID_INPUT_VALUE (#289)")
        void invalidGraduationDate(String graduationDate) throws Exception {
            mockMvc.perform(post("/api/v1/recruitment/1/applications")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(applicationJson(graduationDate)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"))
                    .andExpect(jsonPath("$.message").value("졸업 예정 시점 형식이 올바르지 않습니다. (YYYY-MM)"));
            verifyNoInteractions(recruitmentService);
        }

        @ParameterizedTest(name = "graduation_date=[{0}]")
        @NullSource
        @ValueSource(strings = {"", " "})
        @DisplayName("TC-040 졸업 예정 시점 미입력 → 400 INVALID_INPUT_VALUE, 미입력 메시지 (#289)")
        void blankGraduationDate(String graduationDate) throws Exception {
            mockMvc.perform(post("/api/v1/recruitment/1/applications")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(applicationJson(graduationDate)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"))
                    .andExpect(jsonPath("$.message").value("졸업 예정 시점을 입력해주세요."));
            verifyNoInteractions(recruitmentService);
        }

        @Test
        @DisplayName("TC-041 answers에 null 항목 → 400 INVALID_INPUT_VALUE (#289)")
        void nullAnswerItem() throws Exception {
            mockMvc.perform(post("/api/v1/recruitment/1/applications")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validApplicationJson().replace("\"answers\":[]", "\"answers\":[null]")))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"))
                    .andExpect(jsonPath("$.message").value("answers에 null 항목을 넣을 수 없습니다."));
            verifyNoInteractions(recruitmentService);
        }
    }

    // ──────────────────────────────────────────────
    // REC-05: POST /api/v1/recruitment/subscriptions
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("REC-05 POST /api/v1/recruitment/subscriptions")
    class Subscribe {

        @Test
        @DisplayName("TC-005 정상 신청 → 201 Created")
        void success() throws Exception {
            when(recruitmentService.subscribe(any())).thenReturn(mockSubscriptionResponse());

            mockMvc.perform(post("/api/v1/recruitment/subscriptions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"test@example.com\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.email").value("test@example.com"));
        }

        @Test
        @DisplayName("TC-006 이메일 미입력(@NotBlank) → 400 INVALID_INPUT_VALUE")
        void blankEmail() throws Exception {
            mockMvc.perform(post("/api/v1/recruitment/subscriptions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }

        @Test
        @DisplayName("TC-007 중복 이메일 → 409 DUPLICATE_EMAIL")
        void duplicate() throws Exception {
            when(recruitmentService.subscribe(any()))
                    .thenThrow(new CustomException(ErrorCode.DUPLICATE_EMAIL));

            mockMvc.perform(post("/api/v1/recruitment/subscriptions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"dup@example.com\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("DUPLICATE_EMAIL"));
        }
    }

    // ──────────────────────────────────────────────
    // REC-06: GET /api/v1/recruitment/deadline
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("REC-06 GET /api/v1/recruitment/deadline")
    class GetDeadline {

        @Test
        @DisplayName("TC-003 정상 조회 → 200 + 날짜 포맷 확인")
        void success() throws Exception {
            DeadlineResponse res = mockDeadlineResponse();
            when(recruitmentService.getDeadline()).thenReturn(res);

            mockMvc.perform(get("/api/v1/recruitment/deadline"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.recruitment_id").value(1))
                    .andExpect(jsonPath("$.data.deadline").exists());
        }

        @Test
        @DisplayName("TC-004 활성 공고 없음 → 404 RECRUITMENT_NOT_FOUND")
        void notFound() throws Exception {
            when(recruitmentService.getDeadline())
                    .thenThrow(new CustomException(ErrorCode.RECRUITMENT_NOT_FOUND));

            mockMvc.perform(get("/api/v1/recruitment/deadline"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("RECRUITMENT_NOT_FOUND"));
        }
    }

    // ──────────────────────────────────────────────
    // REC-07: PUT /api/v1/recruitment/{id}/applications/draft
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("REC-07 PUT /api/v1/recruitment/{id}/applications/draft")
    class SaveDraft {

        @Test
        @DisplayName("TC-013 [Security] 미인증 요청 → 401")
        void unauthorized() throws Exception {
            mockMvc.perform(put("/api/v1/recruitment/1/applications/draft")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error_code").value("TOKEN_NOT_FOUND"));
        }

        @Test
        @DisplayName("TC-014 정상 임시저장 → 200 + applicant_id")
        void success() throws Exception {
            DraftApplicationResponse res = DraftApplicationResponse.of(42L);
            when(recruitmentService.saveDraft(eq(1L), eq(1L), any())).thenReturn(res);

            mockMvc.perform(put("/api/v1/recruitment/1/applications/draft")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"홍길동\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.applicant_id").value(42));
        }

        @Test
        @DisplayName("TC-015 SUBMITTED 지원서 존재 → 403 APPLICATION_ALREADY_SUBMITTED")
        void alreadySubmitted() throws Exception {
            when(recruitmentService.saveDraft(any(), any(), any()))
                    .thenThrow(new CustomException(ErrorCode.APPLICATION_ALREADY_SUBMITTED));

            mockMvc.perform(put("/api/v1/recruitment/1/applications/draft")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("APPLICATION_ALREADY_SUBMITTED"));
        }

        @ParameterizedTest(name = "graduation_date=[{0}]")
        @ValueSource(strings = {"", "2026-00", "2026-13", "-03", "2026-2", "2026-02-01"})
        @DisplayName("TC-019 졸업 예정 시점이 YYYY-MM 형식이 아님 → 400 INVALID_INPUT_VALUE (#289)")
        void invalidGraduationDate(String graduationDate) throws Exception {
            mockMvc.perform(put("/api/v1/recruitment/1/applications/draft")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.createObjectNode()
                                    .put("graduation_date", graduationDate).toString()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"))
                    .andExpect(jsonPath("$.message").value("졸업 예정 시점 형식이 올바르지 않습니다. (YYYY-MM)"));
            verifyNoInteractions(recruitmentService);
        }

        @ParameterizedTest(name = "graduation_date={0}")
        @NullSource
        @ValueSource(strings = {"2026-02", "2026-12"})
        @DisplayName("TC-020 졸업 예정 시점이 null이거나 YYYY-MM 형식 → 200 (#289)")
        void validGraduationDate(String graduationDate) throws Exception {
            when(recruitmentService.saveDraft(eq(1L), eq(1L), any()))
                    .thenReturn(DraftApplicationResponse.of(42L));

            mockMvc.perform(put("/api/v1/recruitment/1/applications/draft")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.createObjectNode()
                                    .put("graduation_date", graduationDate).toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.applicant_id").value(42));
        }

        @ParameterizedTest(name = "answers=[{0}]")
        @ValueSource(strings = {"{\"answer\":\"답변\"}", "{\"question_id\":1}"})
        @DisplayName("TC-021 answers의 question_id 또는 answer 누락 → 400 INVALID_INPUT_VALUE (#289)")
        void missingAnswerField(String answer) throws Exception {
            mockMvc.perform(put("/api/v1/recruitment/1/applications/draft")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"answers\":[" + answer + "]}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            verifyNoInteractions(recruitmentService);
        }

        @Test
        @DisplayName("TC-022 answers에 null 항목 → 400 INVALID_INPUT_VALUE (#289)")
        void nullAnswerItem() throws Exception {
            mockMvc.perform(put("/api/v1/recruitment/1/applications/draft")
                            .with(authentication(userAuth()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"answers\":[null]}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"))
                    .andExpect(jsonPath("$.message").value("answers에 null 항목을 넣을 수 없습니다."));
            verifyNoInteractions(recruitmentService);
        }
    }

    // ──────────────────────────────────────────────
    // REC-08: GET /api/v1/recruitment/{id}/applications/me
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("REC-08 GET /api/v1/recruitment/{id}/applications/me")
    class GetMyApplication {

        @Test
        @DisplayName("TC-006 [Security] 미인증 요청 → 401")
        void unauthorized() throws Exception {
            mockMvc.perform(get("/api/v1/recruitment/1/applications/me"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error_code").value("TOKEN_NOT_FOUND"));
        }

        @Test
        @DisplayName("TC-007 SUBMITTED 상태 접근 → 403 APPLICATION_ALREADY_SUBMITTED")
        void submittedForbidden() throws Exception {
            when(recruitmentService.getMyApplication(any(), any()))
                    .thenThrow(new CustomException(ErrorCode.APPLICATION_ALREADY_SUBMITTED));

            mockMvc.perform(get("/api/v1/recruitment/1/applications/me")
                            .with(authentication(userAuth())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("APPLICATION_ALREADY_SUBMITTED"));
        }

        @Test
        @DisplayName("TC-008 지원서 없음 → 404 APPLICATION_NOT_FOUND")
        void notFound() throws Exception {
            when(recruitmentService.getMyApplication(any(), any()))
                    .thenThrow(new CustomException(ErrorCode.APPLICATION_NOT_FOUND));

            mockMvc.perform(get("/api/v1/recruitment/1/applications/me")
                            .with(authentication(userAuth())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("APPLICATION_NOT_FOUND"));
        }
    }

    // ──────────────────────────────────────────────
    // 헬퍼
    // ──────────────────────────────────────────────

    private String validApplicationJson() {
        return applicationJson("2026-02");
    }

    private String applicationJson(String graduationDate) {
        return objectMapper.createObjectNode()
                .put("track", "ENGINEERING")
                .put("name", "홍길동")
                .put("email", "hong@example.com")
                .put("phone", "01012345678")
                .put("university", "한국대학교")
                .put("major", "컴퓨터공학")
                .put("last_semester", 6)
                .put("military_status", "COMPLETED_OR_EXEMPT")
                .put("birth_date", "2000-01-01")
                .put("graduation_date", graduationDate)
                .put("grad_school_plan", false)
                .set("answers", objectMapper.createArrayNode())
                .toString();
    }

    private SubscriptionResponse mockSubscriptionResponse() {
        com.boaz.backend.domain.recruitment.entity.Subscription sub =
                com.boaz.backend.domain.recruitment.entity.Subscription.builder()
                        .email("test@example.com").build();
        org.springframework.test.util.ReflectionTestUtils.setField(sub, "id", 1L);
        return SubscriptionResponse.from(sub);
    }

    private DeadlineResponse mockDeadlineResponse() {
        com.boaz.backend.domain.recruitment.entity.Recruitment r =
                com.boaz.backend.domain.recruitment.entity.Recruitment.create(
                        27, LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(7),
                        "[]", null);
        org.springframework.test.util.ReflectionTestUtils.setField(r, "id", 1L);
        return DeadlineResponse.from(r);
    }

    private com.boaz.backend.domain.recruitment.dto.response.RecruitmentResponse mockRecruitmentResponse() {
        com.boaz.backend.domain.recruitment.entity.Recruitment r =
                com.boaz.backend.domain.recruitment.entity.Recruitment.create(
                        27, LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1),
                        "[]", null);
        org.springframework.test.util.ReflectionTestUtils.setField(r, "id", 1L);
        return com.boaz.backend.domain.recruitment.dto.response.RecruitmentResponse.from(r, true);
    }
}
