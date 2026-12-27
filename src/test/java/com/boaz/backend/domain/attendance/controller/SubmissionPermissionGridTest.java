package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.service.SubmissionQueryService;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 제출 확인 API(ATT-44·45)의 {@code @PreAuthorize}(2층)만 본다. 그룹 종류별 판정(3층)은 {@code SubmissionQueryServiceTest}가 본다.
 * 기대값은 명세서의 "필요한 permission"·"기본으로 가진 계정"에서 옮겼다.
 */
@ActiveProfiles("test")
@WebMvcTest(
    controllers = SubmissionController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({PermissionTestSecurityConfig.class, JacksonConfig.class})
@DisplayName("제출 확인 API 권한")
class SubmissionPermissionGridTest {

    private static final List<String> ENDPOINTS = List.of(
            "/api/v1/admin/attendance/submissions/701",
            "/api/v1/admin/attendance/submissions/701/evidences/902/url");

    @Autowired MockMvc mockMvc;

    @MockitoBean SubmissionQueryService submissionQueryService;

    /** 기본 세트 주체와 두 API를 통과하는지. */
    static Stream<Arguments> grid() {
        return Stream.of(
                Arguments.of(Admin.Role.MASTER, Admin.TeamName.서비스운영팀, true),
                Arguments.of(Admin.Role.SUPER, Admin.TeamName.대표진, true),
                Arguments.of(Admin.Role.SUPER, Admin.TeamName.차기대표진, true),
                Arguments.of(Admin.Role.TEAM, Admin.TeamName.운영지원팀, true),
                Arguments.of(Admin.Role.TEAM, Admin.TeamName.서비스운영팀, false),
                Arguments.of(Admin.Role.TEAM, Admin.TeamName.기획팀, false),
                Arguments.of(Admin.Role.HOST, Admin.TeamName.그룹리더, false),
                Arguments.of(Admin.Role.SUPER, Admin.TeamName.그룹리더, false));
    }

    private int statusOf(String endpoint, UsernamePasswordAuthenticationToken auth) throws Exception {
        return mockMvc.perform(get(endpoint).with(authentication(auth))).andReturn().getResponse().getStatus();
    }

    @ParameterizedTest(name = "({0},{1}): {2}")
    @DisplayName("TC-013 2층 격자: 기본 세트로 ADV·스터디 출결 조회 권한이 있는 계정만 통과한다")
    @MethodSource("grid")
    void grid(Admin.Role role, Admin.TeamName team, boolean allowed) throws Exception {
        for (String endpoint : ENDPOINTS) {
            var result = mockMvc.perform(get(endpoint).with(authentication(AuthFixtures.adminAuth(1L, role, team))));
            if (allowed) {
                result.andExpect(status().is2xxSuccessful());
            } else {
                result.andExpect(status().isForbidden()).andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
            }
        }
        if (!allowed) {
            verifyNoInteractions(submissionQueryService);
        }
    }

    @Test
    @DisplayName("TC-014 권한 하나만 가진 계정: ADV 출결 조회나 스터디 출결 조회 하나면 통과하고, HOST 담당 그룹 권한은 거부된다")
    void singlePermission() throws Exception {
        Admin admin = AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
        Map<Permission, Integer> expected = Map.of(
                Permission.ATTENDANCE_ADV_READ, 200,
                Permission.ATTENDANCE_STUDY_READ, 200,
                Permission.ATTENDANCE_BASE_READ, 403,
                Permission.ATTENDANCE_ADV_WRITE, 403,
                Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ, 403,
                Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE, 403);
        for (String endpoint : ENDPOINTS) {
            expected.forEach((permission, status) -> {
                try {
                    assertThat(statusOf(endpoint, AuthFixtures.adminAuth(admin, Set.of(permission))))
                            .as("%s %s", permission, endpoint).isEqualTo(status);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
        }
    }
}
