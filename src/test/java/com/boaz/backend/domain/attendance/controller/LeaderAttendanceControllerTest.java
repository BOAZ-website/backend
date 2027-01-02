package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.AdvLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.request.StudyLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderWeekResponse;
import com.boaz.backend.domain.attendance.dto.response.LeaderGroupResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyLeaderRoundResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyRoundsResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.AdvLeaderSubmissionService;
import com.boaz.backend.domain.attendance.service.AdvLeaderWeekQueryService;
import com.boaz.backend.domain.attendance.service.LeaderGroupQueryService;
import com.boaz.backend.domain.attendance.service.StudyDisplayStatus;
import com.boaz.backend.domain.attendance.service.StudyLeaderRoundQueryService;
import com.boaz.backend.domain.attendance.service.StudyLeaderSubmissionService;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.TestSecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@WebMvcTest(
    value = LeaderAttendanceController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
@DisplayName("HOST 리더 입력 컨트롤러")
class LeaderAttendanceControllerTest {

    private static final String GROUPS = "/api/v1/admin/attendance/leader/groups";
    private static final String ADV_WEEK = "/api/v1/admin/attendance/leader/groups/20/weeks/104/submission";

    @Autowired MockMvc mockMvc;

    @MockitoBean LeaderGroupQueryService leaderGroupQueryService;
    @MockitoBean AdvLeaderWeekQueryService advLeaderWeekQueryService;
    @MockitoBean AdvLeaderSubmissionService advLeaderSubmissionService;
    @MockitoBean StudyLeaderRoundQueryService studyLeaderRoundQueryService;
    @MockitoBean StudyLeaderSubmissionService studyLeaderSubmissionService;

    /** 요청 계정(id 901)을 그대로 서비스에 넘기는지. 유효 권한은 인증 때 계산한 값을 같이 넘긴다. */
    private static Admin principal901() {
        return argThat(admin -> admin != null && Long.valueOf(901L).equals(admin.getId()));
    }

    /** {@link #host}의 유효 권한. */
    private static final Set<Permission> HOST_PERMISSIONS = Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ,
            Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ);

    /** 박지훈(HOST 901). 컨트롤러 테스트는 유효 권한 계산(리더십 파생)을 거치지 않아 담당 그룹 권한을 직접 넣는다. */
    private static UsernamePasswordAuthenticationToken host() {
        return AuthFixtures.adminAuth(AuthFixtures.admin(901L, Admin.Role.HOST, Admin.TeamName.그룹리더),
                HOST_PERMISSIONS);
    }

    @Nested
    @DisplayName("ATT-67 GET /leader/groups")
    class Groups {

        @Test
        @DisplayName("TC-008 응답은 명세의 snake_case 필드다. 요청 계정 id로 조회하고, 스터디는 추천 회차의 입력 대상과 추천 회차를 준다")
        void groups() throws Exception {
            when(leaderGroupQueryService.getGroups(901L)).thenReturn(List.of(
                    new LeaderGroupResponse(20L, "ADV 1팀", ActivityGroup.GroupType.ADV_TEAM, null, null,
                            Track.ENGINEERING, new LeaderGroupResponse.Season(1L, "26-2"), null, 2,
                            new LeaderGroupResponse.CurrentTarget(104L, 4, 4, null, false, null, true, null), null),
                    new LeaderGroupResponse(22L, "SQL 스터디", ActivityGroup.GroupType.STUDY,
                            ActivityGroup.StudyKind.GENERAL, 7, null, new LeaderGroupResponse.Season(1L, "26-2"),
                            SeasonPeriod.Type.VACATION, 1,
                            new LeaderGroupResponse.CurrentTarget(104L, 4, 2, 2, false, null, true, null), 2)));

            mockMvc.perform(get(GROUPS).with(authentication(host())))
                    .andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"status": 200, "data": [
                              {"group_id": 20, "name": "ADV 1팀", "group_type": "ADV_TEAM", "study_kind": null,
                               "planned_sessions": null, "track": "ENGINEERING",
                               "season": {"season_id": 1, "name": "26-2"}, "period_type": null, "member_count": 2,
                               "current_target": {"week_id": 104, "week_no": 4, "activity_week_no": 4, "round_no": null,
                                 "is_closed": false, "submission_status": null, "can_submit": true,
                                 "blocked_reason": null},
                               "suggested_round_no": null},
                              {"group_id": 22, "name": "SQL 스터디", "group_type": "STUDY", "study_kind": "GENERAL",
                               "planned_sessions": 7, "track": null, "season": {"season_id": 1, "name": "26-2"},
                               "period_type": "VACATION", "member_count": 1,
                               "current_target": {"week_id": 104, "week_no": 4, "activity_week_no": 2, "round_no": 2,
                                 "is_closed": false, "submission_status": null, "can_submit": true,
                                 "blocked_reason": null},
                               "suggested_round_no": 2}]}
                            """, JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("TC-009 담당 그룹이 없으면 빈 배열이다")
        void empty() throws Exception {
            when(leaderGroupQueryService.getGroups(901L)).thenReturn(List.of());

            mockMvc.perform(get(GROUPS).with(authentication(host())))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"status\": 200, \"data\": []}", JsonCompareMode.STRICT));
        }
    }

    @Nested
    @DisplayName("ATT-68 GET /leader/groups/{groupId}/weeks/{weekId}/submission")
    class AdvWeek {

        @Test
        @DisplayName("TC-011 응답은 명세의 snake_case 필드이고 submitted_at·url_expires_at은 +09:00이 붙은 문자열이다")
        void week() throws Exception {
            OffsetDateTime expiresAt = OffsetDateTime.parse("2026-08-02T09:05:00+09:00");
            when(advLeaderWeekQueryService.getWeek(principal901(), any(), eq(20L), eq(104L))).thenReturn(new AdvLeaderWeekResponse(
                    new AdvLeaderWeekResponse.Group(20L, "ADV 1팀", Track.ENGINEERING),
                    new AdvLeaderWeekResponse.Week(104L, 4, 4, SeasonPeriod.Type.VACATION, 4,
                            LocalDate.of(2026, 7, 27), LocalDate.of(2026, 8, 2), false, true, false),
                    true, null, List.of(AttendanceRecord.Status.PRESENT, AttendanceRecord.Status.REMOTE),
                    new AdvLeaderWeekResponse.Submission(701L, AttendanceSubmission.Status.PENDING, 1L,
                            OffsetDateTime.parse("2026-08-01T21:10:00+09:00"), false),
                    List.of(new AdvLeaderWeekResponse.Member(203L, 3L, "이서연", null, 27,
                                    LocalDate.of(2026, 7, 27), false, LocalDate.of(2026, 8, 5),
                                    new AdvLeaderWeekResponse.Item(AttendanceRecord.Status.PRESENT)),
                            new AdvLeaderWeekResponse.Member(204L, 4L, "박지훈", null, 27, null, true, null, null)),
                    new AdvLeaderWeekResponse.Evidences(
                            new AdvLeaderWeekResponse.Evidence(901L, "image/png", 2097152L,
                                    "https://s3.example.com/evidence/901?signature=abc", expiresAt),
                            null)));

            mockMvc.perform(get(ADV_WEEK).with(authentication(host())))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("\"submitted_at\":\"2026-08-01T21:10:00+09:00\"")))
                    .andExpect(content().string(containsString("\"url_expires_at\":\"2026-08-02T09:05:00+09:00\"")))
                    .andExpect(content().json("""
                            {"status": 200, "data": {
                              "group": {"group_id": 20, "name": "ADV 1팀", "track": "ENGINEERING"},
                              "week": {"week_id": 104, "week_no": 4, "activity_week_no": 4, "period_type": "VACATION",
                                "period_week_no": 4, "start_date": "2026-07-27", "end_date": "2026-08-02",
                                "is_void": false, "is_current": true, "is_closed": false},
                              "can_submit": true, "blocked_reason": null,
                              "allowed_statuses": ["PRESENT", "REMOTE"],
                              "submission": {"submission_id": 701, "status": "PENDING", "version": 1,
                                "submitted_at": "2026-08-01T21:10:00+09:00", "is_late": false},
                              "members": [
                                {"enrollment_id": 203, "member_id": 3, "name": "이서연", "name_suffix": null,
                                 "term": 27, "assigned_on": "2026-07-27", "is_on_leave": false,
                                 "parallel_quit_on": "2026-08-05", "item": {"status": "PRESENT"}},
                                {"enrollment_id": 204, "member_id": 4, "name": "박지훈", "name_suffix": null,
                                 "term": 27, "assigned_on": null, "is_on_leave": true, "parallel_quit_on": null,
                                 "item": null}],
                              "evidences": {
                                "photo": {"evidence_id": 901, "content_type": "image/png", "file_size": 2097152,
                                  "url": "https://s3.example.com/evidence/901?signature=abc",
                                  "url_expires_at": "2026-08-02T09:05:00+09:00"},
                                "pdf": null}}}
                            """, JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("TC-012 [예외] 서비스의 403 ACCESS_DENIED·404 WEEK_NOT_FOUND를 그대로 응답한다")
        void errors() throws Exception {
            when(advLeaderWeekQueryService.getWeek(principal901(), any(), eq(20L), eq(104L)))
                    .thenThrow(new CustomException(ErrorCode.ACCESS_DENIED));
            mockMvc.perform(get(ADV_WEEK).with(authentication(host())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));

            doThrow(new CustomException(ErrorCode.WEEK_NOT_FOUND))
                    .when(advLeaderWeekQueryService).getWeek(principal901(), any(), eq(20L), eq(104L));
            mockMvc.perform(get(ADV_WEEK).with(authentication(host())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("WEEK_NOT_FOUND"));
        }
    }

    @Nested
    @DisplayName("ATT-69 PUT /leader/groups/{groupId}/weeks/{weekId}/submission")
    class Submit {

        private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

        private static MockMultipartFile data(String json) {
            return new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE, json.getBytes());
        }

        private static MockMultipartFile photo() {
            return new MockMultipartFile("photo", "evidence.png", "image/png", PNG);
        }

        private static final String DATA = """
                {"version": null, "items": [{"enrollment_id": 203, "status": "PRESENT"},
                  {"enrollment_id": 204, "status": "REMOTE"}]}
                """;

        /** 박지훈(HOST 901). 담당 그룹 쓰기 권한도 직접 넣는다. */
        private static UsernamePasswordAuthenticationToken writer() {
            return AuthFixtures.adminAuth(AuthFixtures.admin(901L, Admin.Role.HOST, Admin.TeamName.그룹리더),
                    Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE));
        }

        @Test
        @DisplayName("TC-017 data·photo·pdf 파트를 서비스에 넘기고, 응답은 명세의 snake_case 필드다. submitted_at은 +09:00, held_on은 null")
        void submit() throws Exception {
            OffsetDateTime expiresAt = OffsetDateTime.parse("2026-07-31T21:15:00+09:00");
            when(advLeaderSubmissionService.submit(principal901(), any(), eq(20L), eq(104L), any(), any(), any()))
                    .thenReturn(new AdvLeaderSubmissionResponse(701L, AttendanceSubmission.Status.PENDING, 0L,
                            OffsetDateTime.parse("2026-07-31T21:10:00+09:00"), null, 2,
                            new AdvLeaderWeekResponse.Evidences(
                                    new AdvLeaderWeekResponse.Evidence(901L, "image/png", 2097152L,
                                            "https://s3.example.com/evidence/901?signature=abc", expiresAt),
                                    null)));
            MockMultipartFile pdf = new MockMultipartFile("pdf", "report.pdf", "application/pdf", "%PDF-".getBytes());

            mockMvc.perform(multipart(HttpMethod.PUT, ADV_WEEK).file(data(DATA)).file(photo()).file(pdf)
                            .with(authentication(writer())))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("\"submitted_at\":\"2026-07-31T21:10:00+09:00\"")))
                    .andExpect(content().json("""
                            {"status": 200, "data": {"submission_id": 701, "status": "PENDING", "version": 0,
                              "submitted_at": "2026-07-31T21:10:00+09:00", "held_on": null, "item_count": 2,
                              "evidences": {
                                "photo": {"evidence_id": 901, "content_type": "image/png", "file_size": 2097152,
                                  "url": "https://s3.example.com/evidence/901?signature=abc",
                                  "url_expires_at": "2026-07-31T21:15:00+09:00"},
                                "pdf": null}}}
                            """, JsonCompareMode.STRICT));

            ArgumentCaptor<AdvLeaderSubmissionRequest> request = ArgumentCaptor.forClass(AdvLeaderSubmissionRequest.class);
            ArgumentCaptor<List<MultipartFile>> photos = ArgumentCaptor.captor();
            ArgumentCaptor<List<MultipartFile>> pdfs = ArgumentCaptor.captor();
            verify(advLeaderSubmissionService).submit(principal901(), any(), eq(20L), eq(104L), request.capture(), photos.capture(),
                    pdfs.capture());
            assertThat(request.getValue().getVersion()).isEqualTo(JsonNullable.of(null));
            assertThat(request.getValue().getItems()).extracting(AdvLeaderSubmissionRequest.Item::getEnrollmentId,
                            AdvLeaderSubmissionRequest.Item::getStatus)
                    .containsExactly(tuple(203L, AttendanceRecord.Status.PRESENT),
                            tuple(204L, AttendanceRecord.Status.REMOTE));
            assertThat(photos.getValue()).extracting(MultipartFile::getOriginalFilename).containsExactly("evidence.png");
            assertThat(pdfs.getValue()).extracting(MultipartFile::getOriginalFilename).containsExactly("report.pdf");
        }

        @Test
        @DisplayName("TC-018 같은 종류 파트 2개도 그대로 넘겨 서비스가 거부하게 한다. 파일 파트가 없으면 null이고 version 필드를 빼면 "
                + "undefined다")
        void parts() throws Exception {
            mockMvc.perform(multipart(HttpMethod.PUT, ADV_WEEK).file(data("{\"items\": []}")).file(photo()).file(photo())
                            .with(authentication(writer())))
                    .andExpect(status().isOk());

            ArgumentCaptor<AdvLeaderSubmissionRequest> request = ArgumentCaptor.forClass(AdvLeaderSubmissionRequest.class);
            ArgumentCaptor<List<MultipartFile>> photos = ArgumentCaptor.captor();
            ArgumentCaptor<List<MultipartFile>> pdfs = ArgumentCaptor.captor();
            verify(advLeaderSubmissionService).submit(principal901(), any(), eq(20L), eq(104L), request.capture(), photos.capture(),
                    pdfs.capture());
            assertThat(request.getValue().getVersion().isPresent()).isFalse();
            assertThat(photos.getValue()).hasSize(2);
            assertThat(pdfs.getValue()).isNull();
        }

        @Test
        @DisplayName("TC-019 [예외] data 파트 없음 → 400 MISSING_PARAMETER")
        void missingData() throws Exception {
            mockMvc.perform(multipart(HttpMethod.PUT, ADV_WEEK).file(photo()).with(authentication(writer())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("MISSING_PARAMETER"));
            verifyNoInteractions(advLeaderSubmissionService);
        }

        @Test
        @DisplayName("TC-020 [예외] data의 DTO에 없는 필드(note, items[].note), items 누락·null 항목, 필수 항목 필드 누락, 문자열 숫자, "
                + "없는 상태 → 400 INVALID_INPUT_VALUE")
        void invalidData() throws Exception {
            for (String json : List.of(
                    "{\"version\": null, \"items\": [], \"note\": \"x\"}",
                    "{\"version\": null, \"items\": [{\"enrollment_id\": 203, \"status\": \"PRESENT\", \"note\": \"x\"}]}",
                    "{\"version\": null}",
                    "{\"version\": null, \"items\": [null]}",
                    "{\"version\": null, \"items\": [{\"status\": \"PRESENT\"}]}",
                    "{\"version\": null, \"items\": [{\"enrollment_id\": 203}]}",
                    "{\"version\": \"0\", \"items\": []}",
                    "{\"version\": null, \"items\": [{\"enrollment_id\": \"203\", \"status\": \"PRESENT\"}]}",
                    "{\"version\": null, \"items\": [{\"enrollment_id\": 203, \"status\": \"ABSENT\"}]}")) {
                mockMvc.perform(multipart(HttpMethod.PUT, ADV_WEEK).file(data(json)).file(photo())
                                .with(authentication(writer())))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(advLeaderSubmissionService);
        }

        @Test
        @DisplayName("TC-021 [예외] 서비스의 409·400·403 에러를 그대로 응답한다")
        void errors() throws Exception {
            when(advLeaderSubmissionService.submit(any(), any(), any(), any(), any(), any(), any()))
                    .thenThrow(new CustomException(ErrorCode.LEADER_ENTRY_NOT_OPEN));
            mockMvc.perform(multipart(HttpMethod.PUT, ADV_WEEK).file(data(DATA)).file(photo())
                            .with(authentication(writer())))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("LEADER_ENTRY_NOT_OPEN"))
                    .andExpect(jsonPath("$.message").value("이 주차는 운영지원팀이 직접 입력합니다."));

            doThrow(CustomException.withMessage(ErrorCode.SUBMISSION_EVIDENCE_REQUIRED, "사진 증빙이 필요합니다."))
                    .when(advLeaderSubmissionService).submit(any(), any(), any(), any(), any(), any(), any());
            mockMvc.perform(multipart(HttpMethod.PUT, ADV_WEEK).file(data(DATA)).with(authentication(writer())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("SUBMISSION_EVIDENCE_REQUIRED"))
                    .andExpect(jsonPath("$.message").value("사진 증빙이 필요합니다."));

            doThrow(new CustomException(ErrorCode.ACCESS_DENIED))
                    .when(advLeaderSubmissionService).submit(any(), any(), any(), any(), any(), any(), any());
            mockMvc.perform(multipart(HttpMethod.PUT, ADV_WEEK).file(data(DATA)).file(photo())
                            .with(authentication(writer())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }
    }

    @Nested
    @DisplayName("ATT-70 GET /leader/groups/{groupId}/rounds/{roundNo}/submission")
    class StudyRound {

        private static final String ROUND = GROUPS + "/22/rounds/2/submission";

        @Test
        @DisplayName("TC-007 요청 계정·유효 권한과 경로 값으로 조회하고 응답은 snake_case다")
        void round() throws Exception {
            when(studyLeaderRoundQueryService.getRound(principal901(), eq(HOST_PERMISSIONS), eq(22L), eq(2)))
                    .thenReturn(new StudyLeaderRoundResponse(
                    new StudyLeaderRoundResponse.Group(22L, "SQL 스터디", ActivityGroup.StudyKind.GENERAL, 7), 2, 3,
                    new StudyLeaderRoundResponse.Week(104L, 4, 2, 4, LocalDate.of(2026, 7, 27),
                            LocalDate.of(2026, 8, 2), false), LocalDate.of(2026, 7, 29), StudyDisplayStatus.PENDING,
                    false, true, null, List.of(AttendanceRecord.Status.PRESENT, AttendanceRecord.Status.ABSENT_STUDY),
                    false, new AdvLeaderWeekResponse.Submission(711L, AttendanceSubmission.Status.PENDING, 0L,
                    OffsetDateTime.parse("2026-07-29T21:00:00+09:00"), false),
                    List.of(new StudyLeaderRoundResponse.Member(204L, 4L, "박지훈", null, 27,
                            List.of(AttendanceSession.StudyRow.GENERAL), List.of(new StudyLeaderRoundResponse.Item(
                            AttendanceSession.StudyRow.GENERAL, AttendanceRecord.Status.PRESENT)), 5)),
                    new AdvLeaderWeekResponse.Evidences(null, null)));

            mockMvc.perform(get(ROUND).with(authentication(host())))
                    .andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"status": 200, "data": {
                              "group": {"group_id": 22, "name": "SQL 스터디", "study_kind": "GENERAL",
                                "planned_sessions": 7},
                              "round_no": 2, "suggested_round_no": 3,
                              "week": {"week_id": 104, "week_no": 4, "activity_week_no": 2, "period_week_no": 4,
                                "start_date": "2026-07-27", "end_date": "2026-08-02", "is_void": false},
                              "suggested_held_on": "2026-07-29", "display_status": "PENDING", "is_closed": false,
                              "can_submit": true, "blocked_reason": null,
                              "allowed_statuses": ["PRESENT", "ABSENT_STUDY"], "pdf_required": false,
                              "submission": {"submission_id": 711, "status": "PENDING", "version": 0,
                                "submitted_at": "2026-07-29T21:00:00+09:00", "is_late": false},
                              "members": [{"enrollment_id": 204, "member_id": 4, "name": "박지훈", "name_suffix": null,
                                "term": 27, "study_rows": ["GENERAL"],
                                "items": [{"study_row": "GENERAL", "status": "PRESENT"}], "present_count": 5}],
                              "evidences": {"photo": null, "pdf": null}}}
                            """, JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("TC-008 [예외] 숫자가 아닌 회차 400 INVALID_PARAMETER_TYPE, 담당 스터디가 아니면 403 ACCESS_DENIED")
        void rejected() throws Exception {
            when(studyLeaderRoundQueryService.getRound(principal901(), eq(HOST_PERMISSIONS), eq(22L), eq(2)))
                    .thenThrow(new CustomException(ErrorCode.ACCESS_DENIED));

            mockMvc.perform(get(GROUPS + "/22/rounds/x/submission").with(authentication(host())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            mockMvc.perform(get(ROUND).with(authentication(host())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }
    }

    @Nested
    @DisplayName("ATT-71 PUT /leader/groups/{groupId}/rounds/{roundNo}/submission")
    class SubmitStudyRound {

        private static final String ROUND = GROUPS + "/22/rounds/1/submission";
        private static final String ITEM =
                "{\"enrollment_id\": 204, \"study_row\": \"GENERAL\", \"status\": \"PRESENT\"}";

        private static final Set<Permission> WRITER_PERMISSIONS =
                Set.of(Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE);

        private static UsernamePasswordAuthenticationToken writer() {
            return AuthFixtures.adminAuth(AuthFixtures.admin(901L, Admin.Role.HOST, Admin.TeamName.그룹리더),
                    WRITER_PERMISSIONS);
        }

        private ResultActions submit(String json) throws Exception {
            return mockMvc.perform(multipart(HttpMethod.PUT, ROUND)
                    .file(new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE, json.getBytes()))
                    .file(new MockMultipartFile("photo", "evidence.png", "image/png", new byte[]{1}))
                    .with(authentication(writer())));
        }

        @Test
        @DisplayName("TC-014 요청 계정·유효 권한과 data·파일 파트를 서비스에 넘기고 응답은 snake_case다. 보내지 않은 pdf는 null이다")
        void submitted() throws Exception {
            when(studyLeaderSubmissionService.submit(principal901(), eq(WRITER_PERMISSIONS), eq(22L), eq(1), any(),
                    any(), any()))
                    .thenReturn(new StudyLeaderSubmissionResponse(704L, AttendanceSubmission.Status.PENDING, 0L, 1,
                            LocalDate.of(2026, 7, 31), new StudyRoundsResponse.RoundWeek(104L, 4, 2),
                            OffsetDateTime.parse("2026-07-31T22:00:00+09:00"), 1,
                            new AdvLeaderWeekResponse.Evidences(null, null)));

            submit("{\"version\": null, \"held_on\": \"2026-07-31\", \"items\": [" + ITEM + "]}")
                    .andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"status": 200, "data": {"submission_id": 704, "status": "PENDING", "version": 0,
                              "round_no": 1, "held_on": "2026-07-31",
                              "week": {"week_id": 104, "week_no": 4, "activity_week_no": 2},
                              "submitted_at": "2026-07-31T22:00:00+09:00", "item_count": 1,
                              "evidences": {"photo": null, "pdf": null}}}
                            """, JsonCompareMode.STRICT));

            ArgumentCaptor<StudyLeaderSubmissionRequest> captor =
                    ArgumentCaptor.forClass(StudyLeaderSubmissionRequest.class);
            verify(studyLeaderSubmissionService).submit(principal901(), eq(WRITER_PERMISSIONS), eq(22L), eq(1),
                    captor.capture(), argThat(photos -> photos.size() == 1), isNull());
            StudyLeaderSubmissionRequest request = captor.getValue();
            assertThat(request.getVersion()).isEqualTo(JsonNullable.of(null));
            assertThat(request.getHeldOn()).isEqualTo(LocalDate.of(2026, 7, 31));
            assertThat(request.getItems()).extracting(StudyLeaderSubmissionRequest.Item::getEnrollmentId,
                            StudyLeaderSubmissionRequest.Item::getStudyRow, StudyLeaderSubmissionRequest.Item::getStatus)
                    .containsExactly(tuple(204L, AttendanceSession.StudyRow.GENERAL, AttendanceRecord.Status.PRESENT));
        }

        @Test
        @DisplayName("TC-015 [예외] DTO에 없는 필드(round_no, items[].note), items·필수 항목 필드 누락, null 항목, 잘못된 형식 → 400 "
                + "INVALID_INPUT_VALUE")
        void invalidData() throws Exception {
            for (String json : List.of(
                    "{\"version\": null, \"round_no\": 1, \"items\": [" + ITEM + "]}",
                    "{\"version\": null, \"items\": [" + ITEM.replace("}", ", \"note\": \"x\"}") + "]}",
                    "{\"version\": null}",
                    "{\"version\": null, \"items\": [null]}",
                    "{\"version\": null, \"items\": [{\"study_row\": \"GENERAL\", \"status\": \"PRESENT\"}]}",
                    "{\"version\": null, \"items\": [{\"enrollment_id\": 204, \"status\": \"PRESENT\"}]}",
                    "{\"version\": null, \"items\": [{\"enrollment_id\": 204, \"study_row\": \"GENERAL\"}]}",
                    "{\"version\": \"0\", \"items\": []}",
                    "{\"version\": null, \"held_on\": \"2026-7-31\", \"items\": []}")) {
                submit(json).andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(studyLeaderSubmissionService);
        }

        @Test
        @DisplayName("TC-016 [예외] data 파트 없음 → 400 MISSING_PARAMETER, 멘멘 주 1회 초과 → 409와 제출 문구")
        void errors() throws Exception {
            mockMvc.perform(multipart(HttpMethod.PUT, ROUND).with(authentication(writer())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("MISSING_PARAMETER"));

            when(studyLeaderSubmissionService.submit(any(), any(), any(), eq(1), any(), any(), any()))
                    .thenThrow(CustomException.withMessage(ErrorCode.MENMEN_WEEKLY_ROUND_EXCEEDED,
                            "멘멘은 한 주에 한 번만 제출할 수 있습니다."));
            submit("{\"version\": null, \"items\": [" + ITEM + "]}").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("MENMEN_WEEKLY_ROUND_EXCEEDED"))
                    .andExpect(jsonPath("$.message").value("멘멘은 한 주에 한 번만 제출할 수 있습니다."));
        }
    }
}
