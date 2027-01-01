package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.GroupCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupLeaderChangeRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupMembershipRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupLeaderChangeResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupMembershipResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.dto.response.PlannedSessionsResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.StudyKind;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.GroupCommandService;
import com.boaz.backend.domain.attendance.service.GroupLeaderService;
import com.boaz.backend.domain.attendance.service.GroupMembershipService;
import com.boaz.backend.domain.attendance.service.GroupQueryService;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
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
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 요청 바인딩과 응답 필드 이름(snake_case)을 본다. 권한은 권한 격자 테스트가 본다. */
@ActiveProfiles("test")
@WebMvcTest(
    value = GroupController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
@DisplayName("그룹 컨트롤러")
class GroupControllerTest {

    private static final GroupResponse.Leader LEADER = new GroupResponse.Leader(204L, 4L, "박지훈", null);
    private static final GroupResponse.FirstWeek FIRST_WEEK = new GroupResponse.FirstWeek(101L, 1);

    @Autowired MockMvc mockMvc;

    @MockitoBean GroupQueryService groupQueryService;
    @MockitoBean GroupCommandService groupCommandService;
    @MockitoBean GroupMembershipService groupMembershipService;
    @MockitoBean GroupLeaderService groupLeaderService;

    private static UsernamePasswordAuthenticationToken auth() {
        return AuthFixtures.adminAuth(7L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
    }

    @Nested
    @DisplayName("ATT-24 GET /seasons/{seasonId}/groups")
    class GroupList {

        private static final String GROUPS = "/api/v1/admin/attendance/seasons/1/groups";

        @Test
        @DisplayName("TC-008 필터는 반복·쉼표를 모두 받아 서비스에 넘기고, 응답은 snake_case 배열. [예외] enum·숫자가 아니면 400 INVALID_PARAMETER_TYPE")
        void bindingAndInvalidParameters() throws Exception {
            when(groupQueryService.getGroups(eq(1L), any())).thenReturn(List.of(new GroupResponse(20L, "ADV 1팀",
                    GroupType.ADV_TEAM, null, Track.ENGINEERING, null, null, null, FIRST_WEEK, 2, LEADER, 1L)));

            mockMvc.perform(get(GROUPS).param("group_type", "ADV_TEAM,STUDY").param("study_kind", "MENMEN")
                            .param("study_kind", "GENERAL").param("season_period_id", "11,12")
                            .with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].group_id").value(20))
                    .andExpect(jsonPath("$.data[0].group_type").value("ADV_TEAM"))
                    .andExpect(jsonPath("$.data[0].study_kind").value(nullValue()))
                    .andExpect(jsonPath("$.data[0].season_period_id").value(nullValue()))
                    .andExpect(jsonPath("$.data[0].period_type").value(nullValue()))
                    .andExpect(jsonPath("$.data[0].planned_sessions").value(nullValue()))
                    .andExpect(jsonPath("$.data[0].activity_first_week.week_id").value(101))
                    .andExpect(jsonPath("$.data[0].activity_first_week.week_no").value(1))
                    .andExpect(jsonPath("$.data[0].member_count").value(2))
                    .andExpect(jsonPath("$.data[0].leader.enrollment_id").value(204))
                    .andExpect(jsonPath("$.data[0].leader.member_id").value(4))
                    .andExpect(jsonPath("$.data[0].leader.name_suffix").value(nullValue()))
                    .andExpect(jsonPath("$.data[0].version").value(1));

            ArgumentCaptor<GroupQueryService.Filter> filter = ArgumentCaptor.forClass(GroupQueryService.Filter.class);
            verify(groupQueryService).getGroups(eq(1L), filter.capture());
            assertThat(filter.getValue()).isEqualTo(new GroupQueryService.Filter(Set.of(GroupType.ADV_TEAM,
                    GroupType.STUDY), Set.of(StudyKind.MENMEN, StudyKind.GENERAL), Set.of(11L, 12L)));

            mockMvc.perform(get(GROUPS).param("group_type", "TEAM").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            mockMvc.perform(get(GROUPS).param("study_kind", "ADV").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            mockMvc.perform(get(GROUPS).param("season_period_id", "11,x").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
        }
    }

    @Nested
    @DisplayName("ATT-26 POST /seasons/{seasonId}/groups")
    class Create {

        private static final String GROUPS = "/api/v1/admin/attendance/seasons/1/groups";
        private static final String VALID = """
                {"group_type": "STUDY", "study_kind": "GENERAL", "season_period_id": 11, "name": "SQL 심화 스터디",
                 "planned_sessions": 12, "leader_enrollment_id": 204, "member_enrollment_ids": [203, 204]}
                """;

        private void expectBadRequest(String body) throws Exception {
            mockMvc.perform(post(GROUPS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }

        @Test
        @DisplayName("TC-016 [예외] leader_enrollment_id 누락·null → 400 INVALID_INPUT_VALUE")
        void leaderMissing() throws Exception {
            expectBadRequest(VALID.replace("\"leader_enrollment_id\": 204, ", ""));
            expectBadRequest(VALID.replace("\"leader_enrollment_id\": 204", "\"leader_enrollment_id\": null"));
            verifyNoInteractions(groupCommandService);
        }

        @Test
        @DisplayName("TC-028 [예외] member_enrollment_ids 누락·null → 400 INVALID_INPUT_VALUE. ADV 팀도 그룹장을 넣은 구성원 목록이 "
                + "필수다")
        void membersRequired() throws Exception {
            String ids = ", \"member_enrollment_ids\": [203, 204]";
            String adv = """
                    {"group_type": "ADV_TEAM", "track": "ENGINEERING", "name": "ADV 1팀", "leader_enrollment_id": 204}
                    """;
            expectBadRequest(VALID.replace(ids, ""));
            expectBadRequest(VALID.replace(ids, ", \"member_enrollment_ids\": null"));
            expectBadRequest(adv);
            expectBadRequest(adv.replace("204}", "204, \"member_enrollment_ids\": null}"));
            verifyNoInteractions(groupCommandService);
        }

        @Test
        @DisplayName("TC-017 [예외] 이름 누락·빈 값·공백·51자, 모르는 필드 → 400 INVALID_INPUT_VALUE. 50자는 통과")
        void nameAndUnknownField() throws Exception {
            String name = "\"name\": \"SQL 심화 스터디\"";
            expectBadRequest(VALID.replace(name + ",", ""));
            expectBadRequest(VALID.replace(name, "\"name\": \"\""));
            expectBadRequest(VALID.replace(name, "\"name\": \"  \""));
            expectBadRequest(VALID.replace(name, "\"name\": \"" + "가".repeat(51) + "\""));
            expectBadRequest(VALID.replace(name, name + ", \"schedule\": []"));
            verifyNoInteractions(groupCommandService);

            mockMvc.perform(post(GROUPS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content(VALID.replace(name, "\"name\": \"" + "가".repeat(50) + "\"")))
                    .andExpect(status().isCreated());
        }

        @Test
        @DisplayName("TC-018 201 Created와 만든 그룹의 상세. 요청 필드는 snake_case로 받는다")
        void created() throws Exception {
            when(groupCommandService.create(eq(1L), any())).thenReturn(new GroupDetailResponse(29L, 1L,
                    "SQL 심화 스터디", GroupType.STUDY, StudyKind.GENERAL, null, 11L, SeasonPeriod.Type.VACATION, 12,
                    new GroupResponse.FirstWeek(103L, 3), 2, 7, LEADER, List.of(), 0L));

            mockMvc.perform(post(GROUPS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content(VALID))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value(201))
                    .andExpect(jsonPath("$.data.id").value(29))
                    .andExpect(jsonPath("$.data.season_id").value(1))
                    .andExpect(jsonPath("$.data.activity_first_week.week_no").value(3))
                    .andExpect(jsonPath("$.data.member_count").value(2))
                    .andExpect(jsonPath("$.data.version").value(0));

            ArgumentCaptor<GroupCreateRequest> request = ArgumentCaptor.forClass(GroupCreateRequest.class);
            verify(groupCommandService).create(eq(1L), request.capture());
            GroupCreateRequest value = request.getValue();
            assertThat(value.getGroupType()).isEqualTo(GroupType.STUDY);
            assertThat(value.getStudyKind()).isEqualTo(StudyKind.GENERAL);
            assertThat(value.getSeasonPeriodId()).isEqualTo(11L);
            assertThat(value.getTrack()).isNull();
            assertThat(value.getName()).isEqualTo("SQL 심화 스터디");
            assertThat(value.getPlannedSessions()).isEqualTo(12);
            assertThat(value.getLeaderEnrollmentId()).isEqualTo(204L);
            assertThat(value.getMemberEnrollmentIds()).containsExactly(203L, 204L);
        }

        @Test
        @DisplayName("TC-019 [예외] member_enrollment_ids 중복·null 항목, planned_sessions 7.5·\"12\", enum이 아닌 group_type "
                + "→ 400 INVALID_INPUT_VALUE")
        void invalidValues() throws Exception {
            String ids = "\"member_enrollment_ids\": [203, 204]";
            String planned = "\"planned_sessions\": 12";
            expectBadRequest(VALID.replace(ids, "\"member_enrollment_ids\": [203, 203]"));
            expectBadRequest(VALID.replace(ids, "\"member_enrollment_ids\": [203, null]"));
            expectBadRequest(VALID.replace(planned, "\"planned_sessions\": 7.5"));
            expectBadRequest(VALID.replace(planned, "\"planned_sessions\": \"12\""));
            expectBadRequest(VALID.replace("\"STUDY\"", "\"TEAM\""));
            verifyNoInteractions(groupCommandService);
        }

        @Test
        @DisplayName("TC-024 [예외] group_type 누락·null, enum이 아니거나 숫자 순번인 group_type·study_kind·track, 문자열 숫자 "
                + "leader_enrollment_id·season_period_id·member_enrollment_ids 항목 → 400 INVALID_INPUT_VALUE")
        void typeAndEnumValues() throws Exception {
            String type = "\"group_type\": \"STUDY\"";
            String menmen = VALID.replace("\"GENERAL\"", "\"MENMEN\"");
            expectBadRequest(VALID.replace(type + ", ", ""));
            expectBadRequest(VALID.replace(type, "\"group_type\": null"));
            expectBadRequest(VALID.replace(type, "\"group_type\": 1"));
            expectBadRequest(VALID.replace("\"GENERAL\"", "\"BOOK\""));
            expectBadRequest(VALID.replace("\"GENERAL\"", "1"));
            expectBadRequest(menmen.replace(type, type + ", \"track\": \"DESIGN\""));
            expectBadRequest(menmen.replace(type, type + ", \"track\": 0"));
            expectBadRequest(VALID.replace("\"leader_enrollment_id\": 204", "\"leader_enrollment_id\": \"204\""));
            expectBadRequest(VALID.replace("\"season_period_id\": 11", "\"season_period_id\": \"11\""));
            expectBadRequest(VALID.replace("[203, 204]", "[\"203\", 204]"));
            verifyNoInteractions(groupCommandService);
        }
    }

    @Nested
    @DisplayName("ATT-27 PATCH /groups/{groupId}")
    class Update {

        private static final String GROUP = "/api/v1/admin/attendance/groups/21";

        private void expectBadRequest(String body) throws Exception {
            mockMvc.perform(patch(GROUP).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }

        @Test
        @DisplayName("TC-010 [예외] 빈 문자열·공백·51자 name, 모르는 track 값, version 누락·null → 400. name·track에 보낸 null은 "
                + "서비스로 넘겨 거기서 400")
        void invalidBody() throws Exception {
            expectBadRequest("{\"version\": 0, \"name\": \"\"}");
            expectBadRequest("{\"version\": 0, \"name\": \" \"}");
            expectBadRequest("{\"version\": 0, \"name\": \"" + "가".repeat(51) + "\"}");
            expectBadRequest("{\"version\": 0, \"track\": \"X\"}");
            expectBadRequest("{\"version\": 0, \"track\": 0}");
            expectBadRequest("{\"name\": \"새 이름\"}");
            expectBadRequest("{\"version\": null, \"name\": \"새 이름\"}");
            expectBadRequest("{\"version\": \"0\", \"name\": \"새 이름\"}");
            verifyNoInteractions(groupCommandService);

            when(groupCommandService.update(eq(21L), any())).thenThrow(new CustomException(ErrorCode.INVALID_INPUT_VALUE));
            expectBadRequest("{\"version\": 0, \"name\": null}");
            ArgumentCaptor<GroupUpdateRequest> request = ArgumentCaptor.forClass(GroupUpdateRequest.class);
            verify(groupCommandService).update(eq(21L), request.capture());
            assertThat(request.getValue().getName()).isEqualTo(JsonNullable.of(null));
            assertThat(request.getValue().getTrack()).isEqualTo(JsonNullable.undefined());

            mockMvc.perform(patch(GROUP).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"version\": 0, \"track\": null, \"name\": \"" + "가".repeat(50) + "\"}"))
                    .andExpect(status().isBadRequest());
            verify(groupCommandService, times(2)).update(eq(21L), request.capture());
            assertThat(request.getValue().getTrack()).isEqualTo(JsonNullable.of(null));
            assertThat(request.getValue().getName()).isEqualTo(JsonNullable.of("가".repeat(50)));
        }

        @Test
        @DisplayName("TC-011 [예외] 모르는 필드·바꿀 수 없는 필드(group_type·study_kind·season_period_id·planned_sessions) → 400")
        void unknownField() throws Exception {
            expectBadRequest("{\"version\": 0, \"color\": \"red\"}");
            expectBadRequest("{\"version\": 0, \"group_type\": \"STUDY\"}");
            expectBadRequest("{\"version\": 0, \"study_kind\": \"GENERAL\"}");
            expectBadRequest("{\"version\": 0, \"season_period_id\": 11}");
            expectBadRequest("{\"version\": 0, \"planned_sessions\": 8}");
            verifyNoInteractions(groupCommandService);
        }
    }

    @Nested
    @DisplayName("ATT-32 PATCH /groups/{groupId}/planned-sessions")
    class ChangePlannedSessions {

        private static final String URL = "/api/v1/admin/attendance/groups/22/planned-sessions";

        @Test
        @DisplayName("TC-001 200과 snake_case 응답")
        void ok() throws Exception {
            when(groupCommandService.changePlannedSessions(eq(22L), any())).thenReturn(new PlannedSessionsResponse(22L, 8,
                    SeasonPeriod.Type.VACATION, 7, 3, 7, 1L));

            mockMvc.perform(patch(URL).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"planned_sessions\": 8, \"version\": 0}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.group_id").value(22))
                    .andExpect(jsonPath("$.data.planned_sessions").value(8))
                    .andExpect(jsonPath("$.data.period_type").value("VACATION"))
                    .andExpect(jsonPath("$.data.period_min_sessions").value(7))
                    .andExpect(jsonPath("$.data.max_used_round_no").value(3))
                    .andExpect(jsonPath("$.data.min_allowed").value(7))
                    .andExpect(jsonPath("$.data.version").value(1));
        }

        @Test
        @DisplayName("TC-002 [예외] planned_sessions·version 누락, null, 문자열, 소수, 모르는 필드 → 400")
        void invalidBody() throws Exception {
            for (String body : List.of("{\"version\": 0}", "{\"planned_sessions\": 8}",
                    "{\"planned_sessions\": null, \"version\": 0}", "{\"planned_sessions\": \"8\", \"version\": 0}",
                    "{\"planned_sessions\": 8.5, \"version\": 0}",
                    "{\"planned_sessions\": 8, \"version\": 0, \"reason\": \"정정\"}")) {
                mockMvc.perform(patch(URL).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(groupCommandService);
        }
    }

    @Nested
    @DisplayName("ATT-28 DELETE /groups/{groupId}")
    class Delete {

        @Test
        @DisplayName("TC-009 [예외] 본문 없음·version 누락·문자열 숫자 version·모르는 필드 → 400. 올바른 본문이면 200과 data null")
        void bodyRequired() throws Exception {
            for (String body : List.of("", "{}", "{\"version\": \"3\"}", "{\"version\": 3, \"name\": \"A\"}")) {
                mockMvc.perform(delete("/api/v1/admin/attendance/groups/21").with(authentication(auth()))
                                .contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(groupCommandService);

            mockMvc.perform(delete("/api/v1/admin/attendance/groups/21").with(authentication(auth()))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"version\": 3}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").value(nullValue()));
            verify(groupCommandService).delete(21L, 3L);
        }
    }

    @Nested
    @DisplayName("ATT-29 POST /groups/{groupId}/memberships")
    class Assign {

        private static final String MEMBERSHIPS = "/api/v1/admin/attendance/groups/20/memberships";

        private void expectBadRequest(String body) throws Exception {
            mockMvc.perform(post(MEMBERSHIPS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }

        @Test
        @DisplayName("TC-012 본문 없음·필드 누락·모르는 필드·문자열 숫자 version → 400. 올바른 본문은 서비스로 넘기고 201과 "
                + "구성원·version을 돌려준다")
        void body() throws Exception {
            mockMvc.perform(post(MEMBERSHIPS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            expectBadRequest("{\"version\": 1}");
            expectBadRequest("{\"enrollment_id\": 203}");
            expectBadRequest("{\"enrollment_id\": 203, \"version\": 1, \"enrollment_ids\": [204]}");
            expectBadRequest("{\"enrollment_id\": 203, \"version\": \"1\"}");
            verifyNoInteractions(groupMembershipService);

            when(groupMembershipService.assign(eq(20L), any())).thenReturn(new GroupMembershipResponse(20L, 1,
                    List.of(new GroupDetailResponse.Member(51L, 203L, 3L, "이서연", null, 27,
                            SeasonRole.ADV)), 2L));
            mockMvc.perform(post(MEMBERSHIPS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enrollment_id\": 203, \"version\": 1}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.group_id").value(20))
                    .andExpect(jsonPath("$.data.member_count").value(1))
                    .andExpect(jsonPath("$.data.members[0].membership_id").value(51))
                    .andExpect(jsonPath("$.data.members[0].season_role").value("ADV"))
                    .andExpect(jsonPath("$.data.version").value(2));
            ArgumentCaptor<GroupMembershipRequest> request = ArgumentCaptor.forClass(GroupMembershipRequest.class);
            verify(groupMembershipService).assign(eq(20L), request.capture());
            assertThat(request.getValue().getEnrollmentId()).isEqualTo(203L);
            assertThat(request.getValue().getVersion()).isEqualTo(1L);
        }
    }

    @Nested
    @DisplayName("ATT-30 DELETE /groups/{groupId}/memberships")
    class Release {

        private static final String MEMBERSHIPS = "/api/v1/admin/attendance/groups/20/memberships";

        @Test
        @DisplayName("TC-007 [예외] 본문 없음·enrollment_id 누락·version 누락·문자열 숫자 enrollment_id·version·모르는 필드 → 400")
        void bodyRequired() throws Exception {
            for (String body : List.of("", "{\"version\": 2}", "{\"enrollment_id\": 203}",
                    "{\"enrollment_id\": \"203\", \"version\": 2}", "{\"enrollment_id\": 203, \"version\": \"2\"}",
                    "{\"enrollment_id\": 203, \"version\": 2, \"enrollment_ids\": [204]}")) {
                mockMvc.perform(delete(MEMBERSHIPS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(groupMembershipService);
        }

        @Test
        @DisplayName("TC-013 [예외] 해제 대상이 현재 그룹장이면 409 GROUP_LEADER_NOT_REMOVABLE과 명세 문구")
        void currentLeaderConflict() throws Exception {
            when(groupMembershipService.release(eq(20L), any()))
                    .thenThrow(new CustomException(ErrorCode.GROUP_LEADER_NOT_REMOVABLE));

            mockMvc.perform(delete(MEMBERSHIPS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enrollment_id\": 205, \"version\": 2}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("GROUP_LEADER_NOT_REMOVABLE"))
                    .andExpect(jsonPath("$.message").value("그룹장은 구성원에서 뺄 수 없습니다. 그룹장을 먼저 바꿔 주세요."));
        }

        @Test
        @DisplayName("TC-008 DELETE 본문 JSON의 enrollment_id·version을 받아 200과 해제 뒤 구성원·version을 돌려준다")
        void readsDeleteBody() throws Exception {
            when(groupMembershipService.release(eq(20L), any())).thenReturn(new GroupMembershipResponse(20L, 0,
                    List.of(), 3L));

            mockMvc.perform(delete(MEMBERSHIPS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enrollment_id\": 203, \"version\": 2}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.member_count").value(0))
                    .andExpect(jsonPath("$.data.version").value(3));
            ArgumentCaptor<GroupMembershipRequest> request = ArgumentCaptor.forClass(GroupMembershipRequest.class);
            verify(groupMembershipService).release(eq(20L), request.capture());
            assertThat(request.getValue().getEnrollmentId()).isEqualTo(203L);
            assertThat(request.getValue().getVersion()).isEqualTo(2L);
        }
    }

    @Nested
    @DisplayName("ATT-25 GET /groups/{groupId}")
    class GroupDetail {

        @Test
        @DisplayName("TC-006 상세 응답은 snake_case이고 구성원·min_allowed·leader가 그대로 나간다")
        void response() throws Exception {
            when(groupQueryService.getGroup(21L)).thenReturn(new GroupDetailResponse(21L, 1L, "멘멘 스터디 A",
                    GroupType.STUDY, StudyKind.MENMEN, Track.ANALYSIS, 11L, SeasonPeriod.Type.VACATION, 7,
                    FIRST_WEEK, 1, 7, LEADER, List.of(new GroupDetailResponse.Member(53L, 205L, 5L, "최유진", "98",
                    28, SeasonRole.BASE)), 2L));

            mockMvc.perform(get("/api/v1/admin/attendance/groups/21").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.id").value(21))
                    .andExpect(jsonPath("$.data.season_id").value(1))
                    .andExpect(jsonPath("$.data.study_kind").value("MENMEN"))
                    .andExpect(jsonPath("$.data.track").value("ANALYSIS"))
                    .andExpect(jsonPath("$.data.season_period_id").value(11))
                    .andExpect(jsonPath("$.data.period_type").value("VACATION"))
                    .andExpect(jsonPath("$.data.planned_sessions").value(7))
                    .andExpect(jsonPath("$.data.member_count").value(1))
                    .andExpect(jsonPath("$.data.min_allowed").value(7))
                    .andExpect(jsonPath("$.data.leader.name").value("박지훈"))
                    .andExpect(jsonPath("$.data.members[0].membership_id").value(53))
                    .andExpect(jsonPath("$.data.members[0].enrollment_id").value(205))
                    .andExpect(jsonPath("$.data.members[0].member_id").value(5))
                    .andExpect(jsonPath("$.data.members[0].name_suffix").value("98"))
                    .andExpect(jsonPath("$.data.members[0].term").value(28))
                    .andExpect(jsonPath("$.data.members[0].season_role").value("BASE"))
                    .andExpect(jsonPath("$.data.version").value(2));
        }
    }

    @Nested
    @DisplayName("ATT-31 PUT /groups/{groupId}/leader")
    class ChangeLeader {

        private static final String LEADER = "/api/v1/admin/attendance/groups/21/leader";

        @Test
        @DisplayName("TC-012 [예외] 본문 없음·enrollment_id 누락·enrollment_id null·version 누락·문자열 숫자 enrollment_id·"
                + "모르는 필드 → 400")
        void bodyRequired() throws Exception {
            for (String body : List.of("", "{\"version\": 2}", "{\"enrollment_id\": null, \"version\": 2}",
                    "{\"enrollment_id\": 201}", "{\"enrollment_id\": \"201\", \"version\": 2}",
                    "{\"enrollment_id\": 201, \"version\": 2, \"member_id\": 1}")) {
                mockMvc.perform(put(LEADER).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(groupLeaderService);
        }

        @Test
        @DisplayName("TC-013 본문을 서비스로 넘기고 200과 새·이전 그룹장, 계정 정리 여부, 바뀜 여부, version을 snake_case로 "
                + "돌려준다")
        void changesLeader() throws Exception {
            when(groupLeaderService.change(eq(21L), any())).thenReturn(new GroupLeaderChangeResponse(21L,
                    new GroupResponse.Leader(201L, 1L, "김민수", null),
                    new GroupResponse.Leader(205L, 5L, "최유진", null), false, true, 3L));

            mockMvc.perform(put(LEADER).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enrollment_id\": 201, \"version\": 2}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.group_id").value(21))
                    .andExpect(jsonPath("$.data.leader.enrollment_id").value(201))
                    .andExpect(jsonPath("$.data.leader.member_id").value(1))
                    .andExpect(jsonPath("$.data.leader.name").value("김민수"))
                    .andExpect(jsonPath("$.data.leader.name_suffix").value(nullValue()))
                    .andExpect(jsonPath("$.data.previous_leader.enrollment_id").value(205))
                    .andExpect(jsonPath("$.data.previous_leader.member_id").value(5))
                    .andExpect(jsonPath("$.data.previous_leader.name").value("최유진"))
                    .andExpect(jsonPath("$.data.previous_leader.name_suffix").value(nullValue()))
                    .andExpect(jsonPath("$.data.previous_leader_account_removed").value(false))
                    .andExpect(jsonPath("$.data.changed").value(true))
                    .andExpect(jsonPath("$.data.version").value(3));
            ArgumentCaptor<GroupLeaderChangeRequest> request = ArgumentCaptor.forClass(GroupLeaderChangeRequest.class);
            verify(groupLeaderService).change(eq(21L), request.capture());
            assertThat(request.getValue().getEnrollmentId()).isEqualTo(201L);
            assertThat(request.getValue().getVersion()).isEqualTo(2L);
        }
    }
}
