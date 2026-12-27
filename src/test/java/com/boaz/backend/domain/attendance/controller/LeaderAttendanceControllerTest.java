package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderWeekResponse;
import com.boaz.backend.domain.attendance.dto.response.LeaderGroupResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.AdvLeaderWeekQueryService;
import com.boaz.backend.domain.attendance.service.LeaderGroupQueryService;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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

    /** 박지훈(HOST 901). 담당 그룹 권한은 #285 전까지 파생되지 않아 직접 넣는다. */
    private static UsernamePasswordAuthenticationToken host() {
        return AuthFixtures.adminAuth(AuthFixtures.admin(901L, Admin.Role.HOST, Admin.TeamName.그룹리더),
                Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ));
    }

    @Nested
    @DisplayName("ATT-67 GET /leader/groups")
    class Groups {

        @Test
        @DisplayName("TC-008 응답은 명세의 snake_case 필드다. 요청 계정 id로 조회하고, 스터디의 current_target과 추천 회차는 null이다")
        void groups() throws Exception {
            when(leaderGroupQueryService.getGroups(901L)).thenReturn(List.of(
                    new LeaderGroupResponse(20L, "ADV 1팀", ActivityGroup.GroupType.ADV_TEAM, null, null,
                            Track.ENGINEERING, new LeaderGroupResponse.Season(1L, "26-2"), null, 2,
                            new LeaderGroupResponse.CurrentTarget(104L, 4, 4, null, false, null, true, null), null),
                    new LeaderGroupResponse(22L, "SQL 스터디", ActivityGroup.GroupType.STUDY,
                            ActivityGroup.StudyKind.GENERAL, 7, null, new LeaderGroupResponse.Season(1L, "26-2"),
                            SeasonPeriod.Type.VACATION, 1, null, null)));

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
                               "period_type": "VACATION", "member_count": 1, "current_target": null,
                               "suggested_round_no": null}]}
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
            when(advLeaderWeekQueryService.getWeek(901L, 20L, 104L)).thenReturn(new AdvLeaderWeekResponse(
                    new AdvLeaderWeekResponse.Group(20L, "ADV 1팀", Track.ENGINEERING),
                    new AdvLeaderWeekResponse.Week(104L, 4, 4, SeasonPeriod.Type.VACATION, 4,
                            LocalDate.of(2026, 7, 27), LocalDate.of(2026, 8, 2), false, true, false),
                    true, null, List.of(AttendanceRecord.Status.PRESENT, AttendanceRecord.Status.REMOTE),
                    new AdvLeaderWeekResponse.Submission(701L, AttendanceSubmission.Status.PENDING, 1L,
                            OffsetDateTime.parse("2026-08-01T21:10:00+09:00"), false),
                    List.of(new AdvLeaderWeekResponse.Member(203L, 3L, "이서연", null, 27,
                                    new AdvLeaderWeekResponse.Item(AttendanceRecord.Status.PRESENT)),
                            new AdvLeaderWeekResponse.Member(204L, 4L, "박지훈", null, 27, null)),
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
                                 "term": 27, "item": {"status": "PRESENT"}},
                                {"enrollment_id": 204, "member_id": 4, "name": "박지훈", "name_suffix": null,
                                 "term": 27, "item": null}],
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
            when(advLeaderWeekQueryService.getWeek(901L, 20L, 104L))
                    .thenThrow(new CustomException(ErrorCode.ACCESS_DENIED));
            mockMvc.perform(get(ADV_WEEK).with(authentication(host())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));

            doThrow(new CustomException(ErrorCode.WEEK_NOT_FOUND))
                    .when(advLeaderWeekQueryService).getWeek(901L, 20L, 104L);
            mockMvc.perform(get(ADV_WEEK).with(authentication(host())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("WEEK_NOT_FOUND"));
        }
    }
}
