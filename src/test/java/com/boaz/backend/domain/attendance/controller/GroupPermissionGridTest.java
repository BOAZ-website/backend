package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.service.AdvRecordCommandService;
import com.boaz.backend.domain.attendance.service.AdvSheetQueryService;
import com.boaz.backend.domain.attendance.service.AdvTrackRecordCommandService;
import com.boaz.backend.domain.attendance.service.AdvTrackSheetQueryService;
import com.boaz.backend.domain.attendance.service.BaseRecordCommandService;
import com.boaz.backend.domain.attendance.service.BaseSheetQueryService;
import com.boaz.backend.domain.attendance.service.GroupCommandService;
import com.boaz.backend.domain.attendance.service.GroupLeaderService;
import com.boaz.backend.domain.attendance.service.GroupMembershipService;
import com.boaz.backend.domain.attendance.service.GroupQueryService;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.PermissionTestSecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 그룹·BASE·ADV 출결 API의 {@code @PreAuthorize}(2층)만 본다. 기대값은 명세서(ATT-24~32·37·38·41·42)의 "필요한
 * permission"·"기본으로 가진 계정"에서 옮겼다.
 */
@ActiveProfiles("test")
@WebMvcTest(
    controllers = {GroupController.class, BaseAttendanceController.class, AdvAttendanceController.class},
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({PermissionTestSecurityConfig.class, JacksonConfig.class})
@DisplayName("그룹·BASE·ADV 출결 API 권한")
class GroupPermissionGridTest {

    private static final String BASE = "/api/v1/admin/attendance";

    private static final String GROUP_CREATE = """
            {"group_type": "STUDY", "study_kind": "GENERAL", "season_period_id": 11, "name": "SQL 심화 스터디",
             "planned_sessions": 12, "leader_enrollment_id": 204, "member_enrollment_ids": [203, 204]}
            """;

    @Autowired MockMvc mockMvc;

    @MockitoBean GroupQueryService groupQueryService;
    @MockitoBean GroupCommandService groupCommandService;
    @MockitoBean GroupMembershipService groupMembershipService;
    @MockitoBean GroupLeaderService groupLeaderService;
    @MockitoBean BaseSheetQueryService baseSheetQueryService;
    @MockitoBean BaseRecordCommandService baseRecordCommandService;
    @MockitoBean AdvSheetQueryService advSheetQueryService;
    @MockitoBean AdvRecordCommandService advRecordCommandService;
    @MockitoBean AdvTrackSheetQueryService advTrackSheetQueryService;
    @MockitoBean AdvTrackRecordCommandService advTrackRecordCommandService;

    private record Subject(String label, Admin.Role role, Admin.TeamName team) {

        UsernamePasswordAuthenticationToken auth() {
            return AuthFixtures.adminAuth(1L, role, team);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private record Endpoint(String label, Supplier<MockHttpServletRequestBuilder> request) {

        @Override
        public String toString() {
            return label;
        }
    }

    private static final List<Subject> SUBJECTS = List.of(
            new Subject("(MASTER,서비스운영팀)", Admin.Role.MASTER, Admin.TeamName.서비스운영팀),
            new Subject("(SUPER,대표진)", Admin.Role.SUPER, Admin.TeamName.대표진),
            new Subject("(SUPER,차기대표진)", Admin.Role.SUPER, Admin.TeamName.차기대표진),
            new Subject("(TEAM,서비스운영팀)", Admin.Role.TEAM, Admin.TeamName.서비스운영팀),
            new Subject("(TEAM,운영지원팀)", Admin.Role.TEAM, Admin.TeamName.운영지원팀),
            new Subject("(TEAM,기획팀)폴백", Admin.Role.TEAM, Admin.TeamName.기획팀),
            new Subject("(HOST,그룹리더)", Admin.Role.HOST, Admin.TeamName.그룹리더),
            new Subject("(SUPER,그룹리더)권한0", Admin.Role.SUPER, Admin.TeamName.그룹리더)
    );

    private static final List<Endpoint> ENDPOINTS = List.of(
            new Endpoint("ATT-24 GET /seasons/{id}/groups", () -> get(BASE + "/seasons/1/groups")),
            new Endpoint("ATT-25 GET /groups/{id}", () -> get(BASE + "/groups/20")),
            new Endpoint("ATT-26 POST /seasons/{id}/groups", () -> post(BASE + "/seasons/1/groups")
                    .contentType(MediaType.APPLICATION_JSON).content(GROUP_CREATE)),
            new Endpoint("ATT-27 PATCH /groups/{id}", () -> patch(BASE + "/groups/20")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"version\": 0}")),
            new Endpoint("ATT-28 DELETE /groups/{id}", () -> delete(BASE + "/groups/20")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"version\": 0}")),
            new Endpoint("ATT-29 POST /groups/{id}/memberships", () -> post(BASE + "/groups/20/memberships")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"enrollment_id\": 203, \"version\": 0}")),
            new Endpoint("ATT-30 DELETE /groups/{id}/memberships", () -> delete(BASE + "/groups/20/memberships")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"enrollment_id\": 203, \"version\": 0}")),
            new Endpoint("ATT-31 PUT /groups/{id}/leader", () -> put(BASE + "/groups/20/leader")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"enrollment_id\": 203, \"version\": 0}")),
            new Endpoint("ATT-32 PATCH /groups/{id}/planned-sessions", () -> patch(BASE + "/groups/20/planned-sessions")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"planned_sessions\": 8, \"version\": 0}")),
            new Endpoint("ATT-37 GET /base/sheet", () -> get(BASE + "/base/sheet")
                    .param("season_id", "1").param("track", "ENGINEERING")),
            new Endpoint("ATT-38 PUT /base/records", () -> put(BASE + "/base/records")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"week_id\": 101, \"track\": \"ENGINEERING\", "
                            + "\"cells\": [{\"enrollment_id\": 201, \"status\": \"PRESENT\", \"record_id\": null, "
                            + "\"version\": null}]}")),
            new Endpoint("ATT-41 GET /adv/sheet", () -> get(BASE + "/adv/sheet").param("week_id", "104")),
            new Endpoint("ATT-42 PUT /adv/records", () -> put(BASE + "/adv/records")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"week_id\": 104, \"group_id\": 20, "
                            + "\"cells\": [{\"enrollment_id\": 203, \"status\": \"PRESENT\", \"record_id\": null, "
                            + "\"version\": null}]}")),
            new Endpoint("ATT-85 GET /adv/track-sheet", () -> get(BASE + "/adv/track-sheet")
                    .param("season_id", "1").param("track", "ENGINEERING")),
            new Endpoint("ATT-86 PUT /adv/track-records", () -> put(BASE + "/adv/track-records")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"week_id\": 101, \"track\": \"ENGINEERING\", "
                            + "\"cells\": [{\"enrollment_id\": 203, \"status\": \"PRESENT\", \"record_id\": null, "
                            + "\"version\": null}]}"))
    );

    /** O = 2층 통과, X = 403. */
    private static final String[] GRID = {
            //                       24    25    26    27    28    29    30    31    32    37    38    41    42    85    86
            "(MASTER,서비스운영팀)      O     O     O     O     O     O     O     O     O     O     O     O     O     O     O",
            "(SUPER,대표진)            O     O     X     X     X     X     X     X     X     O     X     O     X     O     X",
            "(SUPER,차기대표진)         O     O     X     X     X     X     X     X     X     O     X     O     X     O     X",
            "(TEAM,서비스운영팀)        X     X     X     X     X     X     X     X     X     X     X     X     X     X     X",
            "(TEAM,운영지원팀)          O     O     O     O     O     O     O     O     O     O     O     O     O     O     O",
            "(TEAM,기획팀)폴백          X     X     X     X     X     X     X     X     X     X     X     X     X     X     X",
            "(HOST,그룹리더)           X     X     X     X     X     X     X     X     X     X     X     X     X     X     X",
            "(SUPER,그룹리더)권한0      X     X     X     X     X     X     X     X     X     X     X     X     X     X     X",
    };

    static Stream<Arguments> grid() {
        return IntStream.range(0, SUBJECTS.size())
                .boxed()
                .flatMap(row -> {
                    Subject subject = SUBJECTS.get(row);
                    String[] cells = GRID[row].trim().split("\\s+");
                    if (!cells[0].equals(subject.label())) {
                        throw new IllegalStateException("격자 라벨 불일치: " + cells[0] + " != " + subject.label());
                    }
                    if (cells.length != ENDPOINTS.size() + 1) {
                        throw new IllegalStateException("격자 칸 수 불일치: " + subject.label());
                    }
                    return IntStream.range(0, ENDPOINTS.size())
                            .mapToObj(col -> Arguments.of(subject, ENDPOINTS.get(col), "O".equals(cells[col + 1])));
                });
    }

    /** 2xx면 "통과", 403이면 "거부", 그 밖이면 상태 코드. */
    private String outcomeOf(Endpoint endpoint, UsernamePasswordAuthenticationToken auth) throws Exception {
        int status = mockMvc.perform(endpoint.request().get().with(authentication(auth))).andReturn().getResponse()
                .getStatus();
        return status / 100 == 2 ? "통과" : status == 403 ? "거부" : String.valueOf(status);
    }

    private static String expected(boolean allowed) {
        return allowed ? "통과" : "거부";
    }

    private void verifyNoServiceCalls() {
        verifyNoInteractions(groupQueryService, groupCommandService, groupMembershipService, groupLeaderService,
                baseSheetQueryService, baseRecordCommandService, advSheetQueryService, advRecordCommandService,
                advTrackSheetQueryService, advTrackRecordCommandService);
    }

    @ParameterizedTest(name = "{0}, {1}: {2}")
    @DisplayName("TC-001 그룹·BASE·ADV 출결 API 2층 격자: 기본 세트 주체와 엔드포인트")
    @MethodSource("grid")
    void grid(Subject subject, Endpoint endpoint, boolean allowed) throws Exception {
        var result = mockMvc.perform(endpoint.request().get().with(authentication(subject.auth())));

        if (allowed) {
            result.andExpect(status().is2xxSuccessful());
        } else {
            result.andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
            verifyNoServiceCalls();
        }
    }

    @Test
    @DisplayName("TC-002 권한 하나만 가진 계정: 그룹 관리는 그룹 조회·쓰기만, 스터디 조회는 그룹 조회만, ADV 조회는 "
            + "그룹 조회와 ADV 출석부·부문 출석 현황 조회만, BASE 조회는 BASE 출석부 조회만, BASE·ADV 입력은 각 출결 입력만 통과한다(입력 권한만으로 출석부 조회는 못 함)")
    void singlePermission() throws Exception {
        Admin admin = AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
        UsernamePasswordAuthenticationToken groupWrite =
                AuthFixtures.adminAuth(admin, Set.of(Permission.ATTENDANCE_GROUP_WRITE));
        UsernamePasswordAuthenticationToken advRead =
                AuthFixtures.adminAuth(admin, Set.of(Permission.ATTENDANCE_ADV_READ));
        UsernamePasswordAuthenticationToken studyRead =
                AuthFixtures.adminAuth(admin, Set.of(Permission.ATTENDANCE_STUDY_READ));
        UsernamePasswordAuthenticationToken baseRead =
                AuthFixtures.adminAuth(admin, Set.of(Permission.ATTENDANCE_BASE_READ));
        UsernamePasswordAuthenticationToken baseWrite =
                AuthFixtures.adminAuth(admin, Set.of(Permission.ATTENDANCE_BASE_WRITE));
        UsernamePasswordAuthenticationToken advWrite =
                AuthFixtures.adminAuth(admin, Set.of(Permission.ATTENDANCE_ADV_WRITE));

        for (Endpoint endpoint : ENDPOINTS) {
            boolean isGroupRead = endpoint.label().matches("ATT-(24|25) .*");
            boolean isGroup = endpoint.label().matches("ATT-(2[4-9]|3[0-2]) .*");
            boolean isSheet = endpoint.label().startsWith("ATT-37");
            boolean isRecords = endpoint.label().startsWith("ATT-38");
            boolean isAdvSheet = endpoint.label().matches("ATT-(41|85) .*");
            boolean isAdvRecords = endpoint.label().matches("ATT-(42|86) .*");
            assertThat(outcomeOf(endpoint, groupWrite)).as("그룹 관리 %s", endpoint).isEqualTo(expected(isGroup));
            assertThat(outcomeOf(endpoint, advRead)).as("ADV 조회 %s", endpoint)
                    .isEqualTo(expected(isGroupRead || isAdvSheet));
            assertThat(outcomeOf(endpoint, advWrite)).as("ADV 입력 %s", endpoint).isEqualTo(expected(isAdvRecords));
            assertThat(outcomeOf(endpoint, studyRead)).as("스터디 조회 %s", endpoint)
                    .isEqualTo(expected(isGroupRead));
            assertThat(outcomeOf(endpoint, baseRead)).as("BASE 조회 %s", endpoint).isEqualTo(expected(isSheet));
            assertThat(outcomeOf(endpoint, baseWrite)).as("BASE 입력 %s", endpoint).isEqualTo(expected(isRecords));
        }
    }

    @Test
    @DisplayName("TC-003 [예외] 토큰 없음 → 401")
    void unauthenticated() throws Exception {
        for (Endpoint endpoint : ENDPOINTS) {
            mockMvc.perform(endpoint.request().get())
                    .andExpect(status().isUnauthorized());
        }
        verifyNoServiceCalls();
    }

    @Test
    @DisplayName("TC-004 [예외] 권한이 하나도 없는 계정 → 모든 엔드포인트 403 ACCESS_DENIED, 서비스는 부르지 않는다")
    void noPermission() throws Exception {
        UsernamePasswordAuthenticationToken none = AuthFixtures.adminAuth(
                AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.운영지원팀), Set.of());

        for (Endpoint endpoint : ENDPOINTS) {
            mockMvc.perform(endpoint.request().get().with(authentication(none)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }
        verifyNoServiceCalls();
    }
}
