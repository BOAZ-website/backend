package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.service.AdvLeaderSubmissionService;
import com.boaz.backend.domain.attendance.service.AdvLeaderWeekQueryService;
import com.boaz.backend.domain.attendance.service.LeaderGroupQueryService;
import com.boaz.backend.domain.attendance.service.StudyLeaderRoundQueryService;
import com.boaz.backend.domain.attendance.service.StudyLeaderSubmissionService;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.PermissionTestSecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HOST 리더 입력 API의 {@code @PreAuthorize}(2층)만 본다. 기대값은 명세서(ATT-67~69)의 "필요한 permission"·"기본으로 가진
 * 계정"에서 옮겼다. 담당 그룹 권한은 기본 세트에 없고 현재 그룹장에게 파생되므로(#285), 기본 세트만 가진 계정은 모두 403이다.
 */
@ActiveProfiles("test")
@WebMvcTest(
    controllers = LeaderAttendanceController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({PermissionTestSecurityConfig.class, JacksonConfig.class})
@DisplayName("HOST 리더 입력 API 권한")
class LeaderPermissionGridTest {

    private static final String BASE = "/api/v1/admin/attendance/leader";

    @Autowired MockMvc mockMvc;

    @MockitoBean LeaderGroupQueryService leaderGroupQueryService;
    @MockitoBean AdvLeaderWeekQueryService advLeaderWeekQueryService;
    @MockitoBean AdvLeaderSubmissionService advLeaderSubmissionService;
    @MockitoBean StudyLeaderRoundQueryService studyLeaderRoundQueryService;
    @MockitoBean StudyLeaderSubmissionService studyLeaderSubmissionService;

    private record Endpoint(String label, Supplier<MockHttpServletRequestBuilder> request) {

        @Override
        public String toString() {
            return label;
        }
    }

    private static final List<Endpoint> ENDPOINTS = List.of(
            new Endpoint("ATT-67 GET /leader/groups", () -> get(BASE + "/groups")),
            new Endpoint("ATT-68 GET /leader/groups/{id}/weeks/{id}/submission",
                    () -> get(BASE + "/groups/20/weeks/104/submission")),
            // 권한 검사는 인자를 만든 뒤라 올바른 data 파트를 보낸다.
            new Endpoint("ATT-69 PUT /leader/groups/{id}/weeks/{id}/submission",
                    () -> multipart(HttpMethod.PUT, BASE + "/groups/20/weeks/104/submission")
                            .file(new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE,
                                    "{\"version\": null, \"items\": []}".getBytes()))),
            new Endpoint("ATT-70 GET /leader/groups/{id}/rounds/{no}/submission",
                    () -> get(BASE + "/groups/22/rounds/2/submission")),
            new Endpoint("ATT-71 PUT /leader/groups/{id}/rounds/{no}/submission",
                    () -> multipart(HttpMethod.PUT, BASE + "/groups/22/rounds/2/submission")
                            .file(new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE,
                                    "{\"version\": null, \"items\": []}".getBytes())))
    );

    /** 2xx면 "통과", 403이면 "거부", 그 밖이면 상태 코드. */
    private String outcomeOf(Endpoint endpoint, UsernamePasswordAuthenticationToken auth) throws Exception {
        int status = mockMvc.perform(endpoint.request().get().with(authentication(auth))).andReturn().getResponse()
                .getStatus();
        return status / 100 == 2 ? "통과" : status == 403 ? "거부" : String.valueOf(status);
    }

    private void verifyNoServiceCalls() {
        verifyNoInteractions(leaderGroupQueryService, advLeaderWeekQueryService, advLeaderSubmissionService,
                studyLeaderRoundQueryService, studyLeaderSubmissionService);
    }

    private static UsernamePasswordAuthenticationToken host(Set<Permission> permissions) {
        return AuthFixtures.adminAuth(AuthFixtures.admin(1L, Admin.Role.HOST, Admin.TeamName.그룹리더), permissions);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Admin.TeamName.class)
    @DisplayName("TC-001 기본 세트만 가진 계정은 팀과 관계없이 모든 API가 403이다(MASTER 포함)")
    void defaultsDenied(Admin.TeamName team) throws Exception {
        List<UsernamePasswordAuthenticationToken> subjects = List.of(
                AuthFixtures.adminAuth(1L, Admin.Role.MASTER, team),
                AuthFixtures.adminAuth(1L, Admin.Role.SUPER, team),
                AuthFixtures.adminAuth(1L, Admin.Role.TEAM, team),
                AuthFixtures.adminAuth(1L, Admin.Role.HOST, team));
        for (UsernamePasswordAuthenticationToken subject : subjects) {
            for (Endpoint endpoint : ENDPOINTS) {
                mockMvc.perform(endpoint.request().get().with(authentication(subject)))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
            }
        }
        verifyNoServiceCalls();
    }

    @Test
    @DisplayName("TC-002 권한 하나만 가진 계정: ADV 담당 그룹 조회는 ATT-67·68, 스터디 담당 그룹 조회는 ATT-67·70, ADV 담당 그룹 쓰기는 "
            + "ATT-69만, 스터디 담당 그룹 쓰기는 ATT-71만 통과한다. 운영진 출결 권한으로는 모두 못 한다")
    void singlePermission() throws Exception {
        Map<String, List<String>> passes = Map.of(
                "ATT-67", List.of("ADV_READ", "STUDY_READ"),
                "ATT-68", List.of("ADV_READ"),
                "ATT-69", List.of("ADV_WRITE"),
                "ATT-70", List.of("STUDY_READ"),
                "ATT-71", List.of("STUDY_WRITE"));
        Map<String, Set<Permission>> subjects = Map.of(
                "ADV_READ", Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ),
                "STUDY_READ", Set.of(Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ),
                "ADV_WRITE", Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE),
                "STUDY_WRITE", Set.of(Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE),
                "STAFF", Set.of(Permission.ATTENDANCE_ADV_READ, Permission.ATTENDANCE_STUDY_READ,
                        Permission.ATTENDANCE_ADV_WRITE, Permission.ATTENDANCE_STUDY_WRITE));
        for (Endpoint endpoint : ENDPOINTS) {
            List<String> allowed = passes.get(endpoint.label().substring(0, 6));
            for (Map.Entry<String, Set<Permission>> subject : subjects.entrySet()) {
                assertThat(outcomeOf(endpoint, host(subject.getValue())))
                        .as("%s %s", subject.getKey(), endpoint)
                        .isEqualTo(allowed.contains(subject.getKey()) ? "통과" : "거부");
            }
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
}
