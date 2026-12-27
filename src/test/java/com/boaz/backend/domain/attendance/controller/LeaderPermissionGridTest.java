package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.service.AdvLeaderWeekQueryService;
import com.boaz.backend.domain.attendance.service.LeaderGroupQueryService;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HOST 리더 입력 API의 {@code @PreAuthorize}(2층)만 본다. 기대값은 명세서(ATT-67·68)의 "필요한 permission"·"기본으로 가진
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

    private record Endpoint(String label, Supplier<MockHttpServletRequestBuilder> request) {

        @Override
        public String toString() {
            return label;
        }
    }

    private static final List<Endpoint> ENDPOINTS = List.of(
            new Endpoint("ATT-67 GET /leader/groups", () -> get(BASE + "/groups")),
            new Endpoint("ATT-68 GET /leader/groups/{id}/weeks/{id}/submission",
                    () -> get(BASE + "/groups/20/weeks/104/submission"))
    );

    /** 2xx면 "통과", 403이면 "거부", 그 밖이면 상태 코드. */
    private String outcomeOf(Endpoint endpoint, UsernamePasswordAuthenticationToken auth) throws Exception {
        int status = mockMvc.perform(endpoint.request().get().with(authentication(auth))).andReturn().getResponse()
                .getStatus();
        return status / 100 == 2 ? "통과" : status == 403 ? "거부" : String.valueOf(status);
    }

    private static UsernamePasswordAuthenticationToken host(Set<Permission> permissions) {
        return AuthFixtures.adminAuth(AuthFixtures.admin(1L, Admin.Role.HOST, Admin.TeamName.그룹리더), permissions);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Admin.TeamName.class)
    @DisplayName("TC-001 기본 세트만 가진 계정은 팀과 관계없이 두 API 모두 403이다(MASTER 포함)")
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
        verifyNoInteractions(leaderGroupQueryService, advLeaderWeekQueryService);
    }

    @Test
    @DisplayName("TC-002 권한 하나만 가진 계정: ADV 담당 그룹 조회는 두 API, 스터디 담당 그룹 조회는 ATT-67만 통과한다. 담당 그룹 쓰기와 "
            + "운영진 출결 조회 권한으로는 둘 다 못 한다")
    void singlePermission() throws Exception {
        for (Endpoint endpoint : ENDPOINTS) {
            boolean isGroups = endpoint.label().startsWith("ATT-67");
            assertThat(outcomeOf(endpoint, host(Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ))))
                    .as("ADV 담당 그룹 조회 %s", endpoint).isEqualTo("통과");
            assertThat(outcomeOf(endpoint, host(Set.of(Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ))))
                    .as("스터디 담당 그룹 조회 %s", endpoint).isEqualTo(isGroups ? "통과" : "거부");
            assertThat(outcomeOf(endpoint, host(Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE,
                    Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE))))
                    .as("담당 그룹 쓰기 %s", endpoint).isEqualTo("거부");
            assertThat(outcomeOf(endpoint, host(Set.of(Permission.ATTENDANCE_ADV_READ,
                    Permission.ATTENDANCE_STUDY_READ))))
                    .as("운영진 출결 조회 %s", endpoint).isEqualTo("거부");
        }
    }

    @Test
    @DisplayName("TC-003 [예외] 토큰 없음 → 401")
    void unauthenticated() throws Exception {
        for (Endpoint endpoint : ENDPOINTS) {
            mockMvc.perform(endpoint.request().get())
                    .andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(leaderGroupQueryService, advLeaderWeekQueryService);
    }
}
