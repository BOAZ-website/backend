package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.SubmissionApproveRequest;
import com.boaz.backend.domain.attendance.dto.response.EvidenceUrlResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionApproveResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.service.SubmissionApprovalService;
import com.boaz.backend.domain.attendance.service.SubmissionQueryService;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.TestSecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@WebMvcTest(
    value = SubmissionController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
@DisplayName("제출 확인 컨트롤러")
class SubmissionControllerTest {

    private static final String DETAIL = "/api/v1/admin/attendance/submissions/701";
    private static final String EVIDENCE_URL = "/api/v1/admin/attendance/submissions/701/evidences/902/url";
    private static final Set<Permission> PERMISSIONS = Set.of(Permission.ATTENDANCE_ADV_READ);
    private static final OffsetDateTime SUBMITTED_AT = OffsetDateTime.parse("2026-08-01T21:10:00+09:00");
    private static final OffsetDateTime EXPIRES_AT = OffsetDateTime.parse("2026-08-02T09:05:00+09:00");

    @Autowired MockMvc mockMvc;

    @MockitoBean SubmissionQueryService submissionQueryService;
    @MockitoBean SubmissionApprovalService submissionApprovalService;

    private static UsernamePasswordAuthenticationToken staff() {
        return AuthFixtures.adminAuth(AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.운영지원팀), PERMISSIONS);
    }

    @Test
    @DisplayName("TC-010 ATT-44 응답은 명세의 snake_case 필드이고 일시는 +09:00이 붙은 문자열이다. 요청 계정의 권한으로 조회한다")
    void detail() throws Exception {
        when(submissionQueryService.getDetail(701L, PERMISSIONS)).thenReturn(new SubmissionDetailResponse(
                701L, AttendanceSubmission.Status.PENDING, true, 0L,
                new SubmissionDetailResponse.Group(20L, "ADV 1팀", ActivityGroup.GroupType.ADV_TEAM, null),
                new SubmissionDetailResponse.Week(104L, 4, 4, LocalDate.of(2026, 7, 27), LocalDate.of(2026, 8, 2)),
                null, null, new SubmissionDetailResponse.Account(901L, "박지훈"), SUBMITTED_AT, false, null, null, 1,
                List.of(new SubmissionDetailResponse.Item(802L, "ADV", null, 204L, 4L, "박지훈", null,
                        AttendanceRecord.Status.REMOTE, new SubmissionDetailResponse.ExistingRecord(622L,
                        AttendanceRecord.Status.PRESENT, AttendanceRecord.Source.DIRECT, 0L), true)),
                new SubmissionDetailResponse.Evidences(
                        new SubmissionDetailResponse.Evidence(901L, "image/png", 2_097_152L, SUBMITTED_AT,
                                "https://s3.example.com/901", EXPIRES_AT, false),
                        new SubmissionDetailResponse.Evidence(902L, "application/pdf", 524_288L, SUBMITTED_AT, null,
                                null, true))));

        mockMvc.perform(get(DETAIL).with(authentication(staff())))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"status": 200, "data": {
                          "submission_id": 701, "status": "PENDING", "is_reviewable": true, "version": 0,
                          "group": {"group_id": 20, "name": "ADV 1팀", "group_type": "ADV_TEAM", "study_kind": null},
                          "week": {"week_id": 104, "week_no": 4, "activity_week_no": 4, "start_date": "2026-07-27",
                                   "end_date": "2026-08-02"},
                          "round_no": null, "held_on": null,
                          "submitted_by": {"admin_id": 901, "name": "박지훈"},
                          "submitted_at": "2026-08-01T21:10:00+09:00", "is_late": false,
                          "reviewed_by": null, "reviewed_at": null, "direct_conflict_count": 1,
                          "items": [{"item_id": 802, "slot_key": "ADV", "study_row": null, "enrollment_id": 204,
                                     "member_id": 4, "name": "박지훈", "name_suffix": null, "status": "REMOTE",
                                     "existing_record": {"record_id": 622, "status": "PRESENT", "source": "DIRECT",
                                                         "version": 0},
                                     "has_direct_conflict": true}],
                          "evidences": {
                            "photo": {"evidence_id": 901, "content_type": "image/png", "file_size": 2097152,
                                      "uploaded_at": "2026-08-01T21:10:00+09:00", "url": "https://s3.example.com/901",
                                      "url_expires_at": "2026-08-02T09:05:00+09:00", "is_expired": false},
                            "pdf": {"evidence_id": 902, "content_type": "application/pdf", "file_size": 524288,
                                    "uploaded_at": "2026-08-01T21:10:00+09:00", "url": null, "url_expires_at": null,
                                    "is_expired": true}}}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("TC-011 ATT-45 응답은 명세의 snake_case 필드이고 url_expires_at은 +09:00이 붙은 문자열이다")
    void evidenceUrl() throws Exception {
        when(submissionQueryService.getEvidenceUrl(701L, 902L, PERMISSIONS)).thenReturn(new EvidenceUrlResponse(
                902L, 701L, SubmissionEvidence.EvidenceType.PDF, "application/pdf", 524_288L, false,
                "https://s3.example.com/902", EXPIRES_AT));

        mockMvc.perform(get(EVIDENCE_URL).with(authentication(staff())))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"status": 200, "data": {
                          "evidence_id": 902, "submission_id": 701, "evidence_type": "PDF",
                          "content_type": "application/pdf", "file_size": 524288, "is_current": false,
                          "url": "https://s3.example.com/902", "url_expires_at": "2026-08-02T09:05:00+09:00"}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("TC-012 [예외] 서비스 에러는 그 상태와 에러 코드로 응답한다: 404 SUBMISSION_NOT_FOUND, 404 EVIDENCE_NOT_FOUND, "
            + "410 EVIDENCE_EXPIRED")
    void errors() throws Exception {
        when(submissionQueryService.getDetail(701L, PERMISSIONS))
                .thenThrow(new CustomException(ErrorCode.SUBMISSION_NOT_FOUND));
        mockMvc.perform(get(DETAIL).with(authentication(staff())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error_code").value("SUBMISSION_NOT_FOUND"));

        when(submissionQueryService.getEvidenceUrl(701L, 902L, PERMISSIONS))
                .thenThrow(new CustomException(ErrorCode.EVIDENCE_NOT_FOUND))
                .thenThrow(new CustomException(ErrorCode.EVIDENCE_EXPIRED));
        mockMvc.perform(get(EVIDENCE_URL).with(authentication(staff())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error_code").value("EVIDENCE_NOT_FOUND"));
        mockMvc.perform(get(EVIDENCE_URL).with(authentication(staff())))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error_code").value("EVIDENCE_EXPIRED"))
                .andExpect(jsonPath("$.message").value("보관 기간이 지나 파일을 볼 수 없습니다."));
    }

    private static final String APPROVE = "/api/v1/admin/attendance/submissions/701/approve";

    @Test
    @DisplayName("TC-015 ATT-46 요청 version·overwrite·reason을 받고, 응답은 명세의 snake_case 필드이며 reviewed_at은 +09:00이 붙은 "
            + "문자열이다. 요청 계정 id와 권한으로 승인한다")
    void approve() throws Exception {
        ArgumentCaptor<SubmissionApproveRequest> captor = ArgumentCaptor.forClass(SubmissionApproveRequest.class);
        when(submissionApprovalService.approve(eq(701L), captor.capture(), eq(1L), eq(PERMISSIONS))).thenReturn(
                new SubmissionApproveResponse(701L, AttendanceSubmission.Status.CONFIRMED, 1L,
                        new SubmissionDetailResponse.Account(1L, "운영진"),
                        OffsetDateTime.parse("2026-08-02T10:00:00+09:00"), null,
                        List.of(new SubmissionApproveResponse.Session(532L, null)), 2, 1));

        mockMvc.perform(patch(APPROVE).with(authentication(staff())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\": 0, \"overwrite\": true, \"reason\": \"진행 사진으로 출석 확인\"}"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"status": 200, "data": {
                          "submission_id": 701, "status": "CONFIRMED", "version": 1,
                          "reviewed_by": {"admin_id": 1, "name": "운영진"}, "reviewed_at": "2026-08-02T10:00:00+09:00",
                          "study_round": null, "sessions": [{"session_id": 532, "study_row": null}],
                          "applied_record_count": 2, "overwritten_record_count": 1}}
                        """, JsonCompareMode.STRICT));
        assertThat(captor.getValue()).satisfies(request -> {
            assertThat(request.getVersion()).isZero();
            assertThat(request.isOverwrite()).isTrue();
            assertThat(request.getReason()).isEqualTo("진행 사진으로 출석 확인");
        });

        mockMvc.perform(patch(APPROVE).with(authentication(staff())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\": 0}"))
                .andExpect(status().isOk());
        assertThat(captor.getValue().isOverwrite()).isFalse();
        assertThat(captor.getValue().getReason()).isNull();
    }

    @Test
    @DisplayName("TC-016 [예외] ATT-46 version이 없거나 문자열이면, overwrite가 문자열이면 400 INVALID_INPUT_VALUE이고 서비스를 "
            + "부르지 않는다")
    void approveInvalidBody() throws Exception {
        for (String body : List.of("{}", "{\"version\": null}", "{\"version\": \"0\"}",
                "{\"version\": 0, \"overwrite\": \"true\"}")) {
            mockMvc.perform(patch(APPROVE).with(authentication(staff())).contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }
        verifyNoInteractions(submissionApprovalService);
    }

    @Test
    @DisplayName("TC-017 [예외] ATT-46 서비스 에러는 그 상태와 에러 코드로 응답한다: 409 SESSION_HAS_DIRECT_RECORDS")
    void approveConflict() throws Exception {
        when(submissionApprovalService.approve(eq(701L), any(), eq(1L), eq(PERMISSIONS)))
                .thenThrow(new CustomException(ErrorCode.SESSION_HAS_DIRECT_RECORDS));

        mockMvc.perform(patch(APPROVE).with(authentication(staff())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\": 0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error_code").value("SESSION_HAS_DIRECT_RECORDS"))
                .andExpect(jsonPath("$.message").value("직접 입력한 기록이 있습니다. 덮어쓸까요?"));
        verify(submissionApprovalService).approve(eq(701L), any(), eq(1L), eq(PERMISSIONS));
    }
}
