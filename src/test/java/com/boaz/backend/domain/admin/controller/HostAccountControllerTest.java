package com.boaz.backend.domain.admin.controller;

import com.boaz.backend.domain.admin.dto.response.GroupLeaderAccountResponse;
import com.boaz.backend.domain.admin.dto.response.HostAccountResponse;
import com.boaz.backend.domain.admin.dto.response.HostAccountResponse.GroupRef;
import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.service.HostAccountService;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.StudyKind;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.TestSecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 2층 permission 판정은 {@code AdminPermissionGridTest}가 본다. 여기서는 요청 바인딩과 응답 JSON을 본다. */
@ActiveProfiles("test")
@WebMvcTest(
    value = HostAccountController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
class HostAccountControllerTest {

    private static final String BASE = "/api/v1/admin/host-accounts";

    @Autowired MockMvc mockMvc;

    @MockitoBean HostAccountService hostAccountService;

    private UsernamePasswordAuthenticationToken adminAuth() {
        return AuthFixtures.adminAuth(1L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
    }

    @Nested
    @DisplayName("ADMIN-09 GET /api/v1/admin/host-accounts")
    class GetHostAccounts {

        @Test
        @DisplayName("TC-007 200 + 사람별 배열. HOST의 team_name은 null로 내려가고 adv_teams·study_teams는 [{group_id, name}] 배열이다")
        void success() throws Exception {
            when(hostAccountService.getHostAccounts()).thenReturn(List.of(
                    HostAccountResponse.builder()
                            .memberId(100L).adminId(42L).name("김민수").displayName("김민수98").term(27)
                            .track(Track.ENGINEERING).username("minsu27").role(Admin.Role.TEAM)
                            .teamName(Admin.TeamName.서비스운영팀).isLeader(false)
                            .advTeams(List.of(new GroupRef(10L, "데이터 파이프라인")))
                            .studyTeams(List.of(new GroupRef(20L, "SQL 스터디"), new GroupRef(21L, "K8s 스터디")))
                            .build(),
                    HostAccountResponse.builder()
                            .memberId(101L).adminId(43L).name("이서연").displayName("이서연").term(27)
                            .track(Track.ANALYSIS).username("host1").role(Admin.Role.HOST)
                            .teamName(null).isLeader(false).advTeams(List.of()).studyTeams(List.of())
                            .build()));

            mockMvc.perform(get(BASE).with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(200))
                    .andExpect(jsonPath("$.data.length()").value(2))
                    .andExpect(jsonPath("$.data[0].member_id").value(100))
                    .andExpect(jsonPath("$.data[0].admin_id").value(42))
                    .andExpect(jsonPath("$.data[0].name").value("김민수"))
                    .andExpect(jsonPath("$.data[0].display_name").value("김민수98"))
                    .andExpect(jsonPath("$.data[0].term").value(27))
                    .andExpect(jsonPath("$.data[0].track").value("ENGINEERING"))
                    .andExpect(jsonPath("$.data[0].username").value("minsu27"))
                    .andExpect(jsonPath("$.data[0].role").value("TEAM"))
                    .andExpect(jsonPath("$.data[0].team_name").value("서비스운영팀"))
                    .andExpect(jsonPath("$.data[0].is_leader").value(false))
                    .andExpect(jsonPath("$.data[0].adv_teams[0].group_id").value(10))
                    .andExpect(jsonPath("$.data[0].adv_teams[0].name").value("데이터 파이프라인"))
                    .andExpect(jsonPath("$.data[0].study_teams.length()").value(2))
                    .andExpect(jsonPath("$.data[0].study_teams[1].group_id").value(21))
                    .andExpect(jsonPath("$.data[1].role").value("HOST"))
                    .andExpect(jsonPath("$.data[1].team_name").hasJsonPath())
                    .andExpect(jsonPath("$.data[1].team_name").isEmpty())
                    .andExpect(jsonPath("$.data[1].adv_teams").isArray())
                    .andExpect(jsonPath("$.data[1].adv_teams").isEmpty())
                    .andExpect(jsonPath("$.data[1].study_teams").isEmpty());
        }

        @Test
        @DisplayName("TC-008 결과가 없으면 200 + 빈 배열")
        void empty() throws Exception {
            when(hostAccountService.getHostAccounts()).thenReturn(List.of());

            mockMvc.perform(get(BASE).with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").isArray())
                    .andExpect(jsonPath("$.data").isEmpty());
        }

        @Test
        @DisplayName("TC-009 [Security] 미인증 → 401 TOKEN_NOT_FOUND, User 토큰 → 403 ACCESS_DENIED")
        void unauthenticated() throws Exception {
            mockMvc.perform(get(BASE))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error_code").value("TOKEN_NOT_FOUND"));
            mockMvc.perform(get(BASE).with(authentication(AuthFixtures.userAuth(1L))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
            verifyNoInteractions(hostAccountService);
        }
    }

    @Nested
    @DisplayName("ADMIN-13 GET /api/v1/admin/host-accounts/groups")
    class GetGroupLeaderAccounts {

        @Test
        @DisplayName("TC-008 group_type을 서비스로 넘기고 200 + 그룹별 배열. 계정이 없는 행은 admin_id·username·role이 null로 내려간다")
        void success() throws Exception {
            when(hostAccountService.getGroupLeaderAccounts(GroupType.STUDY)).thenReturn(List.of(
                    GroupLeaderAccountResponse.builder()
                            .groupId(20L).groupName("A조").groupType(GroupType.STUDY).studyKind(StudyKind.MENMEN)
                            .memberId(101L).name("이서연").displayName("이서연").term(26).track(Track.ANALYSIS)
                            .adminId(43L).username("seoyeon26").role(Admin.Role.TEAM)
                            .build(),
                    GroupLeaderAccountResponse.builder()
                            .groupId(24L).groupName("쿠버네티스 스터디").groupType(GroupType.STUDY)
                            .studyKind(StudyKind.GENERAL).memberId(102L).name("박지훈").displayName("박지훈")
                            .term(27).track(Track.ENGINEERING)
                            .build()));

            mockMvc.perform(get(BASE + "/groups").param("group_type", "STUDY").with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(2))
                    .andExpect(jsonPath("$.data[0].group_id").value(20))
                    .andExpect(jsonPath("$.data[0].group_name").value("A조"))
                    .andExpect(jsonPath("$.data[0].group_type").value("STUDY"))
                    .andExpect(jsonPath("$.data[0].study_kind").value("MENMEN"))
                    .andExpect(jsonPath("$.data[0].member_id").value(101))
                    .andExpect(jsonPath("$.data[0].name").value("이서연"))
                    .andExpect(jsonPath("$.data[0].display_name").value("이서연"))
                    .andExpect(jsonPath("$.data[0].term").value(26))
                    .andExpect(jsonPath("$.data[0].track").value("ANALYSIS"))
                    .andExpect(jsonPath("$.data[0].admin_id").value(43))
                    .andExpect(jsonPath("$.data[0].username").value("seoyeon26"))
                    .andExpect(jsonPath("$.data[0].role").value("TEAM"))
                    .andExpect(jsonPath("$.data[1].admin_id").hasJsonPath())
                    .andExpect(jsonPath("$.data[1].admin_id").isEmpty())
                    .andExpect(jsonPath("$.data[1].username").isEmpty())
                    .andExpect(jsonPath("$.data[1].role").isEmpty());
            verify(hostAccountService).getGroupLeaderAccounts(GroupType.STUDY);
        }

        @Test
        @DisplayName("TC-009 ADV 팀 행의 study_kind는 null로 내려간다")
        void advTeam() throws Exception {
            when(hostAccountService.getGroupLeaderAccounts(GroupType.ADV_TEAM)).thenReturn(List.of(
                    GroupLeaderAccountResponse.builder()
                            .groupId(10L).groupName("A팀").groupType(GroupType.ADV_TEAM)
                            .memberId(100L).name("김민수").displayName("김민수").term(27).track(Track.ANALYSIS)
                            .adminId(42L).username("host1").role(Admin.Role.HOST)
                            .build()));

            mockMvc.perform(get(BASE + "/groups").param("group_type", "ADV_TEAM").with(authentication(adminAuth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].group_type").value("ADV_TEAM"))
                    .andExpect(jsonPath("$.data[0].study_kind").hasJsonPath())
                    .andExpect(jsonPath("$.data[0].study_kind").isEmpty());
        }

        @Test
        @DisplayName("TC-010 [예외] group_type이 없거나 빈 값 → 400 MISSING_PARAMETER")
        void missingGroupType() throws Exception {
            mockMvc.perform(get(BASE + "/groups").with(authentication(adminAuth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("MISSING_PARAMETER"));
            mockMvc.perform(get(BASE + "/groups").param("group_type", "").with(authentication(adminAuth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("MISSING_PARAMETER"));
            verifyNoInteractions(hostAccountService);
        }

        @ParameterizedTest(name = "group_type={0}")
        @ValueSource(strings = {"ALL", "adv_team", "MENMEN"})
        @DisplayName("TC-011 [예외] 허용하지 않는 group_type → 400 INVALID_PARAMETER_TYPE")
        void invalidGroupType(String value) throws Exception {
            mockMvc.perform(get(BASE + "/groups").param("group_type", value).with(authentication(adminAuth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            verifyNoInteractions(hostAccountService);
        }

        @Test
        @DisplayName("TC-012 [Security] 미인증 → 401 TOKEN_NOT_FOUND, User 토큰 → 403 ACCESS_DENIED")
        void unauthenticated() throws Exception {
            mockMvc.perform(get(BASE + "/groups").param("group_type", "STUDY"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error_code").value("TOKEN_NOT_FOUND"));
            mockMvc.perform(get(BASE + "/groups").param("group_type", "STUDY")
                            .with(authentication(AuthFixtures.userAuth(1L))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
            verifyNoInteractions(hostAccountService);
        }
    }
}
