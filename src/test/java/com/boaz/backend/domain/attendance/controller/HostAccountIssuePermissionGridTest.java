package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.service.HostAccountIssueService;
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

import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Stream;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HOST 계정 발급(ATT-81)의 {@code @PreAuthorize}(2층)만 본다. 기대값은 명세서 "필요한 permission"(HOST_ACCOUNT_WRITE)과
 * "기본으로 가진 계정"(서비스운영팀장 MASTER, 운영지원팀)에서 옮겼다. 그룹장 자신(HOST)도 발급할 수 없다.
 */
@ActiveProfiles("test")
@WebMvcTest(
    controllers = HostAccountIssueController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({PermissionTestSecurityConfig.class, JacksonConfig.class})
@DisplayName("ATT-81 HOST 계정 발급 API 권한")
class HostAccountIssuePermissionGridTest {

    private static final String BODY =
            "{\"enrollment_id\": 201, \"username\": \"minsu_kim\", \"password\": \"Boaz!2026host\"}";

    @Autowired MockMvc mockMvc;

    @MockitoBean HostAccountIssueService hostAccountIssueService;

    private static MockHttpServletRequestBuilder request() {
        return post("/api/v1/admin/attendance/groups/21/leader/account")
                .contentType(MediaType.APPLICATION_JSON).content(BODY);
    }

    static Stream<Arguments> subjects() {
        return Stream.of(
                Arguments.of("(MASTER,서비스운영팀)", Admin.Role.MASTER, Admin.TeamName.서비스운영팀, true),
                Arguments.of("(SUPER,대표진)", Admin.Role.SUPER, Admin.TeamName.대표진, false),
                Arguments.of("(SUPER,차기대표진)", Admin.Role.SUPER, Admin.TeamName.차기대표진, false),
                Arguments.of("(TEAM,서비스운영팀)", Admin.Role.TEAM, Admin.TeamName.서비스운영팀, false),
                Arguments.of("(TEAM,운영지원팀)", Admin.Role.TEAM, Admin.TeamName.운영지원팀, true),
                Arguments.of("(TEAM,기획팀)폴백", Admin.Role.TEAM, Admin.TeamName.기획팀, false),
                Arguments.of("(HOST,그룹리더)", Admin.Role.HOST, Admin.TeamName.그룹리더, false),
                Arguments.of("(SUPER,그룹리더)권한0", Admin.Role.SUPER, Admin.TeamName.그룹리더, false));
    }

    @ParameterizedTest(name = "{0}: {3}")
    @DisplayName("TC-001 기본 세트 주체별 2층 통과 여부: MASTER·운영지원팀만 통과, 나머지는 403 ACCESS_DENIED이고 서비스를 부르지 않는다")
    @MethodSource("subjects")
    void grid(String label, Admin.Role role, Admin.TeamName team, boolean allowed) throws Exception {
        var result = mockMvc.perform(request().with(authentication(AuthFixtures.adminAuth(1L, role, team))));

        if (allowed) {
            result.andExpect(status().isCreated());
        } else {
            result.andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
            verifyNoInteractions(hostAccountIssueService);
        }
    }

    @Test
    @DisplayName("TC-002 HOST_ACCOUNT_WRITE 하나만 있으면 통과하고, HOST_ACCOUNT_READ·ADMIN_ACCOUNT_WRITE·출결 권한·담당 그룹 권한만으로는 403")
    void singlePermission() throws Exception {
        Admin admin = AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);

        mockMvc.perform(request().with(authentication(
                        AuthFixtures.adminAuth(admin, Set.of(Permission.HOST_ACCOUNT_WRITE)))))
                .andExpect(status().isCreated());

        Set<Permission> others = EnumSet.allOf(Permission.class);
        others.remove(Permission.HOST_ACCOUNT_WRITE);
        for (Permission permission : others) {
            UsernamePasswordAuthenticationToken auth = AuthFixtures.adminAuth(admin, Set.of(permission));
            mockMvc.perform(request().with(authentication(auth)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }
    }

    @Test
    @DisplayName("TC-003 [예외] 토큰 없음 → 401, 서비스는 부르지 않는다")
    void unauthenticated() throws Exception {
        mockMvc.perform(request()).andExpect(status().isUnauthorized());
        verifyNoInteractions(hostAccountIssueService);
    }
}
