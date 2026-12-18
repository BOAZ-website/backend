package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.response.RosterCountResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.service.RosterQueryService;
import com.boaz.backend.domain.member.entity.Member;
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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 요청 바인딩과 응답 필드 이름(snake_case)을 본다. 권한은 {@code AttendanceSeasonPermissionGridTest}가 본다. */
@ActiveProfiles("test")
@WebMvcTest(
    value = SeasonEnrollmentController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
@DisplayName("반기 명단 컨트롤러")
class SeasonEnrollmentControllerTest {

    private static final String ROSTER = "/api/v1/admin/attendance/seasons/1/enrollments";

    @Autowired MockMvc mockMvc;

    @MockitoBean RosterQueryService rosterQueryService;

    private static UsernamePasswordAuthenticationToken auth() {
        return AuthFixtures.adminAuth(7L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
    }

    private static RosterResponse roster() {
        return new RosterResponse(List.of(new RosterCountResponse(28, SeasonRole.BASE, 1)), 1, List.of(
                new RosterResponse.Enrollment(201L, 1L, "김민수", null, 28, Track.ENGINEERING, Member.Status.ACTIVE,
                        SeasonRole.BASE, true, Track.ANALYSIS, false, null, List.of(), false, 0L)));
    }

    @Nested
    @DisplayName("ATT-18 GET /seasons/{seasonId}/enrollments")
    class Roster {

        @Test
        @DisplayName("TC-006 필터는 반복·쉼표를 모두 받아 서비스에 넘기고, 응답 필드는 snake_case")
        void bindingAndResponse() throws Exception {
            when(rosterQueryService.getRoster(eq(1L), any())).thenReturn(roster());

            mockMvc.perform(get(ROSTER).param("term", "28,27").param("season_role", "BASE")
                            .param("season_role", "ADV").param("track", "ENGINEERING,ANALYSIS")
                            .param("keyword", "김").param("include_cancelled", "true")
                            .with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.summary[0].season_role").value("BASE"))
                    .andExpect(jsonPath("$.data.total_count").value(1))
                    .andExpect(jsonPath("$.data.enrollments[0].enrollment_id").value(201))
                    .andExpect(jsonPath("$.data.enrollments[0].member_id").value(1))
                    .andExpect(jsonPath("$.data.enrollments[0].name_suffix").value(nullValue()))
                    .andExpect(jsonPath("$.data.enrollments[0].member_status").value("ACTIVE"))
                    .andExpect(jsonPath("$.data.enrollments[0].menmen_joined").value(true))
                    .andExpect(jsonPath("$.data.enrollments[0].parallel_track").value("ANALYSIS"))
                    .andExpect(jsonPath("$.data.enrollments[0].is_parallel_completed").value(false))
                    .andExpect(jsonPath("$.data.enrollments[0].groups").isEmpty())
                    .andExpect(jsonPath("$.data.enrollments[0].is_cancelled").value(false))
                    .andExpect(jsonPath("$.data.enrollments[0].version").value(0));

            ArgumentCaptor<RosterQueryService.Filter> filter = ArgumentCaptor.forClass(RosterQueryService.Filter.class);
            verify(rosterQueryService).getRoster(eq(1L), filter.capture());
            assertThat(filter.getValue()).isEqualTo(new RosterQueryService.Filter(Set.of(28, 27),
                    Set.of(SeasonRole.BASE, SeasonRole.ADV), Set.of(Track.ENGINEERING, Track.ANALYSIS), "김", true));
        }

        @Test
        @DisplayName("TC-007 필터를 안 보내면 조건 없이, 등록 취소 행은 빼고 조회한다")
        void defaults() throws Exception {
            when(rosterQueryService.getRoster(eq(1L), any())).thenReturn(roster());

            mockMvc.perform(get(ROSTER).with(authentication(auth()))).andExpect(status().isOk());

            ArgumentCaptor<RosterQueryService.Filter> filter = ArgumentCaptor.forClass(RosterQueryService.Filter.class);
            verify(rosterQueryService).getRoster(eq(1L), filter.capture());
            assertThat(filter.getValue()).isEqualTo(new RosterQueryService.Filter(null, null, null, null, false));
        }

        @Test
        @DisplayName("TC-008 [예외] enum이 아닌 season_role·track, 숫자가 아닌 term → 400 INVALID_PARAMETER_TYPE")
        void invalidParameters() throws Exception {
            mockMvc.perform(get(ROSTER).param("season_role", "BASE,LEADER").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            mockMvc.perform(get(ROSTER).param("track", "DESIGN").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            mockMvc.perform(get(ROSTER).param("term", "28,x").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            verifyNoInteractions(rosterQueryService);
        }

        @Test
        @DisplayName("TC-009 [예외] 없는 반기 → 404 SEASON_NOT_FOUND")
        void notFound() throws Exception {
            when(rosterQueryService.getRoster(eq(1L), any())).thenThrow(new CustomException(ErrorCode.SEASON_NOT_FOUND));

            mockMvc.perform(get(ROSTER).with(authentication(auth())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("SEASON_NOT_FOUND"));
        }
    }
}
