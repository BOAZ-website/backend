package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.response.WeekVoidResponse;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.SeasonWeekCommandService;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.TestSecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
    value = SeasonWeekController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
@DisplayName("주차 휴강 컨트롤러")
class SeasonWeekControllerTest {

    private static final String VOID = "/api/v1/admin/attendance/weeks/112/void";

    @Autowired MockMvc mockMvc;

    @MockitoBean SeasonWeekCommandService seasonWeekCommandService;

    private static UsernamePasswordAuthenticationToken auth() {
        return AuthFixtures.adminAuth(7L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
    }

    @Nested
    @DisplayName("ATT-09 PATCH /weeks/{weekId}/void")
    class ChangeVoid {

        @Test
        @DisplayName("TC-006 200과 처리 결과. dry_run 기본은 false, 응답 필드는 snake_case")
        void changed() throws Exception {
            when(seasonWeekCommandService.changeVoid(112L, true, false)).thenReturn(new WeekVoidResponse(112L, 12,
                    SeasonPeriod.Type.SEMESTER, 5, LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 4), true, true,
                    false, new WeekVoidResponse.Impact(3, 12, 0, 0, 0)));

            mockMvc.perform(patch(VOID).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"is_void\": true}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.week_id").value(112))
                    .andExpect(jsonPath("$.data.period_week_no").value(5))
                    .andExpect(jsonPath("$.data.is_void").value(true))
                    .andExpect(jsonPath("$.data.changed").value(true))
                    .andExpect(jsonPath("$.data.dry_run").value(false))
                    .andExpect(jsonPath("$.data.impact.session_count").value(3))
                    .andExpect(jsonPath("$.data.impact.record_count").value(12))
                    .andExpect(jsonPath("$.data.impact.pending_submission_count").value(0))
                    .andExpect(jsonPath("$.data.impact.study_round_count").value(0));
        }

        @Test
        @DisplayName("TC-007 dry_run=true와 is_void=false를 서비스에 넘긴다")
        void dryRun() throws Exception {
            when(seasonWeekCommandService.changeVoid(112L, false, true)).thenReturn(new WeekVoidResponse(112L, 12,
                    SeasonPeriod.Type.SEMESTER, 5, LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 4), false, true,
                    true, new WeekVoidResponse.Impact(0, 0, 0, 0, 0)));

            mockMvc.perform(patch(VOID).param("dry_run", "true").with(authentication(auth()))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"is_void\": false}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.dry_run").value(true));
            verify(seasonWeekCommandService).changeVoid(112L, false, true);
        }

        @Test
        @DisplayName("TC-008 [예외] is_void 누락·null·문자열, 없는 필드 → 400 INVALID_INPUT_VALUE. 잘못된 dry_run → 400 "
                + "INVALID_PARAMETER_TYPE")
        void invalidRequest() throws Exception {
            for (String body : List.of("{}", "{\"is_void\": null}", "{\"is_void\": \"true\"}",
                    "{\"is_void\": true, \"week_no\": 12}")) {
                mockMvc.perform(patch(VOID).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            mockMvc.perform(patch(VOID).param("dry_run", "maybe").with(authentication(auth()))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"is_void\": true}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            verifyNoInteractions(seasonWeekCommandService);
        }

        @Test
        @DisplayName("TC-009 [예외] 휴강 한도 → 400 SEASON_VOID_WEEK_LIMIT_EXCEEDED, ARCHIVED → 409 SEASON_ARCHIVED")
        void serviceErrors() throws Exception {
            when(seasonWeekCommandService.changeVoid(112L, true, false))
                    .thenThrow(new CustomException(ErrorCode.SEASON_VOID_WEEK_LIMIT_EXCEEDED));
            when(seasonWeekCommandService.changeVoid(112L, false, false))
                    .thenThrow(new CustomException(ErrorCode.SEASON_ARCHIVED));

            mockMvc.perform(patch(VOID).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"is_void\": true}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("SEASON_VOID_WEEK_LIMIT_EXCEEDED"))
                    .andExpect(jsonPath("$.message").value("휴강은 최대 2주까지 지정할 수 있습니다."));
            mockMvc.perform(patch(VOID).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"is_void\": false}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("SEASON_ARCHIVED"));
        }
    }
}
