package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.StudyKind;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.GroupQueryService;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.TestSecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
}
