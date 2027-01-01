package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.HostAccountIssueRequest;
import com.boaz.backend.domain.attendance.dto.response.HostAccountIssueResponse;
import com.boaz.backend.domain.attendance.dto.response.HostAccountIssueResponse.HostAccountStatus;
import com.boaz.backend.domain.attendance.service.HostAccountIssueService;
import com.boaz.backend.global.config.JacksonConfig;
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
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 요청 바인딩·검증과 응답 필드 이름(snake_case)을 본다. 권한은 {@code HostAccountIssuePermissionGridTest}가 본다. */
@ActiveProfiles("test")
@WebMvcTest(
    value = HostAccountIssueController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
@DisplayName("ATT-81 POST /groups/{groupId}/leader/account")
class HostAccountIssueControllerTest {

    private static final String URL = "/api/v1/admin/attendance/groups/21/leader/account";

    @Autowired MockMvc mockMvc;

    @MockitoBean HostAccountIssueService hostAccountIssueService;

    private static UsernamePasswordAuthenticationToken auth() {
        return AuthFixtures.adminAuth(8L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
    }

    private static String body(String enrollmentId, String username, String password) {
        return "{\"enrollment_id\": %s, \"username\": %s, \"password\": %s}".formatted(enrollmentId, username, password);
    }

    private void expectInvalid(String content) throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(content).with(authentication(auth())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
    }

    @Test
    @DisplayName("TC-012 본문과 요청 계정을 서비스로 넘기고 201과 계정 요약·그룹장 정보를 snake_case로 돌려준다. 비밀번호는 없다")
    void issue() throws Exception {
        when(hostAccountIssueService.issue(eq(21L), any(), any())).thenReturn(new HostAccountIssueResponse(903L,
                "minsu_kim", Admin.Role.HOST, Admin.TeamName.그룹리더, 1L, 21L,
                new HostAccountIssueResponse.Leader(201L, 1L, "김민수", null, HostAccountStatus.HAS_ACCOUNT,
                        "minsu_kim")));

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                        .content(body("201", "\"minsu_kim\"", "\"Boaz!2026host\"")).with(authentication(auth())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value(201))
                .andExpect(jsonPath("$.data.admin_id").value(903))
                .andExpect(jsonPath("$.data.username").value("minsu_kim"))
                .andExpect(jsonPath("$.data.role").value("HOST"))
                .andExpect(jsonPath("$.data.team_name").value("그룹리더"))
                .andExpect(jsonPath("$.data.member_id").value(1))
                .andExpect(jsonPath("$.data.group_id").value(21))
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.leader.enrollment_id").value(201))
                .andExpect(jsonPath("$.data.leader.member_id").value(1))
                .andExpect(jsonPath("$.data.leader.name").value("김민수"))
                .andExpect(jsonPath("$.data.leader.name_suffix").value(nullValue()))
                .andExpect(jsonPath("$.data.leader.host_account_status").value("HAS_ACCOUNT"))
                .andExpect(jsonPath("$.data.leader.username").value("minsu_kim"));

        ArgumentCaptor<HostAccountIssueRequest> request = ArgumentCaptor.forClass(HostAccountIssueRequest.class);
        ArgumentCaptor<Admin> admin = ArgumentCaptor.forClass(Admin.class);
        verify(hostAccountIssueService).issue(eq(21L), request.capture(), admin.capture());
        assertThat(request.getValue().getEnrollmentId()).isEqualTo(201L);
        assertThat(request.getValue().getUsername()).isEqualTo("minsu_kim");
        assertThat(request.getValue().getPassword()).isEqualTo("Boaz!2026host");
        assertThat(admin.getValue().getId()).isEqualTo(8L);
    }

    @Test
    @DisplayName("TC-013 [예외] username이 4~20자 영문 소문자·숫자·_가 아니면 400 INVALID_INPUT_VALUE이고 서비스를 부르지 않는다. "
            + "4자·20자는 통과")
    void invalidUsername() throws Exception {
        for (String username : List.of("abc", "a".repeat(21), "Minsu", "min-su", "민수kim", "min su", "")) {
            expectInvalid(body("201", "\"" + username + "\"", "\"Boaz!2026host\""));
        }
        verifyNoInteractions(hostAccountIssueService);

        for (String username : List.of("ab_1", "a".repeat(20))) {
            mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                            .content(body("201", "\"" + username + "\"", "\"Boaz!2026host\""))
                            .with(authentication(auth())))
                    .andExpect(status().isCreated());
        }
    }

    @Test
    @DisplayName("TC-014 [예외] 비밀번호가 ADMIN-02 형식(8자 이상, 영문·숫자·특수문자 포함)이 아니면 400 INVALID_INPUT_VALUE")
    void invalidPassword() throws Exception {
        for (String password : List.of("Bo!1", "boazhost2026", "Boaz!host", "2026!2026")) {
            expectInvalid(body("201", "\"minsu_kim\"", "\"" + password + "\""));
        }
        verifyNoInteractions(hostAccountIssueService);
    }

    @Test
    @DisplayName("TC-015 [예외] enrollment_id·username·password 누락이나 null, 숫자가 아닌 enrollment_id, DTO에 없는 필드"
            + "(role·name 등) → 400 INVALID_INPUT_VALUE")
    void invalidBody() throws Exception {
        expectInvalid("{\"username\": \"minsu_kim\", \"password\": \"Boaz!2026host\"}");
        expectInvalid(body("null", "\"minsu_kim\"", "\"Boaz!2026host\""));
        expectInvalid("{\"enrollment_id\": 201, \"password\": \"Boaz!2026host\"}");
        expectInvalid(body("201", "null", "\"Boaz!2026host\""));
        expectInvalid("{\"enrollment_id\": 201, \"username\": \"minsu_kim\"}");
        expectInvalid(body("201", "\"minsu_kim\"", "null"));
        expectInvalid(body("\"abc\"", "\"minsu_kim\"", "\"Boaz!2026host\""));
        expectInvalid("{\"enrollment_id\": 201, \"username\": \"minsu_kim\", \"password\": \"Boaz!2026host\", "
                + "\"role\": \"MASTER\"}");
        expectInvalid("{\"enrollment_id\": 201, \"username\": \"minsu_kim\", \"password\": \"Boaz!2026host\", "
                + "\"name\": \"김민수\"}");
        verifyNoInteractions(hostAccountIssueService);
    }
}
