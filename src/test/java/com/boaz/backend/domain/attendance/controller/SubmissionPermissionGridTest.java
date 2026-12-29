package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.service.SubmissionApprovalService;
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
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 제출 확인·승인 API(ATT-44·45·46)의 {@code @PreAuthorize}(2층)만 본다. 그룹 종류별 판정(3층)은 {@code SubmissionQueryServiceTest}·
 * {@code SubmissionApprovalServiceTest}가 본다. 기대값은 명세서의 "필요한 permission"·"기본으로 가진 계정"에서 옮겼다.
 */
@ActiveProfiles("test")
@WebMvcTest(
    controllers = SubmissionController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({PermissionTestSecurityConfig.class, JacksonConfig.class})
@DisplayName("제출 확인·승인 API 권한")
class SubmissionPermissionGridTest {

    private static final String BASE = "/api/v1/admin/attendance/submissions/701";

    /** 조회 두 개(ATT-44·45). */
    private static final List<Supplier<MockHttpServletRequestBuilder>> READS = List.of(
            () -> get(BASE), () -> get(BASE + "/evidences/902/url"));

    /** 승인(ATT-46). */
    private static final Supplier<MockHttpServletRequestBuilder> APPROVE = () -> patch(BASE + "/approve")
            .contentType(MediaType.APPLICATION_JSON).content("{\"version\": 0}");

    @Autowired MockMvc mockMvc;

    @MockitoBean SubmissionQueryService submissionQueryService;
    @MockitoBean SubmissionApprovalService submissionApprovalService;

    /** 기본 세트 주체, 조회 통과, 승인 통과. */
    static Stream<Arguments> grid() {
        return Stream.of(
                Arguments.of(Admin.Role.MASTER, Admin.TeamName.서비스운영팀, true, true),
                Arguments.of(Admin.Role.SUPER, Admin.TeamName.대표진, true, false),
                Arguments.of(Admin.Role.SUPER, Admin.TeamName.차기대표진, true, false),
                Arguments.of(Admin.Role.TEAM, Admin.TeamName.운영지원팀, true, true),
                Arguments.of(Admin.Role.TEAM, Admin.TeamName.서비스운영팀, false, false),
                Arguments.of(Admin.Role.TEAM, Admin.TeamName.기획팀, false, false),
                Arguments.of(Admin.Role.HOST, Admin.TeamName.그룹리더, false, false),
                Arguments.of(Admin.Role.SUPER, Admin.TeamName.그룹리더, false, false));
    }

    private int statusOf(Supplier<MockHttpServletRequestBuilder> request, UsernamePasswordAuthenticationToken auth)
            throws Exception {
        return mockMvc.perform(request.get().with(authentication(auth))).andReturn().getResponse().getStatus();
    }

    @ParameterizedTest(name = "({0},{1}): 조회 {2}, 승인 {3}")
    @DisplayName("TC-013 2층 격자: 조회는 ADV·스터디 출결 조회 권한, 승인은 ADV·스터디 출결 관리 권한이 기본 세트에 있는 계정만 통과한다")
    @MethodSource("grid")
    void grid(Admin.Role role, Admin.TeamName team, boolean readAllowed, boolean writeAllowed) throws Exception {
        UsernamePasswordAuthenticationToken auth = AuthFixtures.adminAuth(1L, role, team);
        for (Supplier<MockHttpServletRequestBuilder> read : READS) {
            assertOutcome(read, auth, readAllowed);
        }
        assertOutcome(APPROVE, auth, writeAllowed);
        if (!readAllowed) {
            verifyNoInteractions(submissionQueryService);
        }
        if (!writeAllowed) {
            verifyNoInteractions(submissionApprovalService);
        }
    }

    private void assertOutcome(Supplier<MockHttpServletRequestBuilder> request,
                               UsernamePasswordAuthenticationToken auth, boolean allowed) throws Exception {
        var result = mockMvc.perform(request.get().with(authentication(auth)));
        if (allowed) {
            result.andExpect(status().is2xxSuccessful());
        } else {
            result.andExpect(status().isForbidden()).andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }
    }

    @Test
    @DisplayName("TC-014 권한 하나만 가진 계정: 조회는 ADV나 스터디 출결 조회 하나, 승인은 ADV나 스터디 출결 관리 하나면 통과한다. "
            + "HOST 담당 그룹 권한은 모두 거부된다")
    void singlePermission() throws Exception {
        Admin admin = AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
        // 권한 → (조회 상태, 승인 상태)
        Map<Permission, List<Integer>> expected = Map.of(
                Permission.ATTENDANCE_ADV_READ, List.of(200, 403),
                Permission.ATTENDANCE_STUDY_READ, List.of(200, 403),
                Permission.ATTENDANCE_ADV_WRITE, List.of(403, 200),
                Permission.ATTENDANCE_STUDY_WRITE, List.of(403, 200),
                Permission.ATTENDANCE_BASE_READ, List.of(403, 403),
                Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ, List.of(403, 403),
                Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE, List.of(403, 403));
        for (Map.Entry<Permission, List<Integer>> entry : expected.entrySet()) {
            UsernamePasswordAuthenticationToken auth = AuthFixtures.adminAuth(admin, Set.of(entry.getKey()));
            for (Supplier<MockHttpServletRequestBuilder> read : READS) {
                assertThat(statusOf(read, auth)).as("%s 조회", entry.getKey()).isEqualTo(entry.getValue().get(0));
            }
            assertThat(statusOf(APPROVE, auth)).as("%s 승인", entry.getKey()).isEqualTo(entry.getValue().get(1));
        }
    }

    @Test
    @DisplayName("TC-018 [예외] 토큰 없음 → 조회(ATT-44·45)와 승인(ATT-46) 모두 401이고 서비스를 부르지 않는다")
    void unauthenticated() throws Exception {
        for (Supplier<MockHttpServletRequestBuilder> request : Stream.concat(READS.stream(), Stream.of(APPROVE)).toList()) {
            mockMvc.perform(request.get()).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(submissionQueryService, submissionApprovalService);
    }
}
