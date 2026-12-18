package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.response.ActivityWeekNosResponse;
import com.boaz.backend.domain.attendance.dto.response.CurrentSeasonResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterCountResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonSummaryResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonWeekResponse;
import com.boaz.backend.domain.attendance.dto.response.TermOptionResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.SeasonQueryService;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.DefaultPermissions;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 요청 바인딩과 응답 필드 이름(snake_case)을 본다. 권한은 {@code AttendanceSeasonPermissionGridTest}가 본다. */
@ActiveProfiles("test")
@WebMvcTest(
    value = SeasonController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
@DisplayName("반기 조회 컨트롤러")
class SeasonControllerTest {

    private static final String BASE = "/api/v1/admin/attendance/seasons";

    @Autowired MockMvc mockMvc;

    @MockitoBean SeasonQueryService seasonQueryService;

    private static UsernamePasswordAuthenticationToken auth() {
        return AuthFixtures.adminAuth(7L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
    }

    private static final ActivityWeekNosResponse NOS = new ActivityWeekNosResponse(4, 4, 2, null);

    @Nested
    @DisplayName("ATT-01 GET /seasons")
    class Seasons {

        @Test
        @DisplayName("TC-002 응답 필드는 snake_case")
        void response() throws Exception {
            when(seasonQueryService.getSeasons()).thenReturn(List.of(new SeasonSummaryResponse(1L, "26-2", 2026,
                    ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE, 28, 27,
                    LocalDate.of(2026, 7, 6), LocalDate.of(2026, 12, 13), false)));

            mockMvc.perform(get(BASE).with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].id").value(1))
                    .andExpect(jsonPath("$.data[0].half").value("H2"))
                    .andExpect(jsonPath("$.data[0].base_term").value(28))
                    .andExpect(jsonPath("$.data[0].adv_term").value(27))
                    .andExpect(jsonPath("$.data[0].start_date").value("2026-07-06"))
                    .andExpect(jsonPath("$.data[0].end_date").value("2026-12-13"))
                    .andExpect(jsonPath("$.data[0].is_editable").value(false));
        }
    }

    @Nested
    @DisplayName("ATT-02 GET /seasons/{seasonId}")
    class Detail {

        @Test
        @DisplayName("TC-004 응답 필드는 snake_case, 점수 규칙 버전은 null로 나간다")
        void response() throws Exception {
            SeasonDetailResponse.WeekRef w1 = new SeasonDetailResponse.WeekRef(101L, 1);
            when(seasonQueryService.getSeason(1L)).thenReturn(new SeasonDetailResponse(1L, "26-2", 2026,
                    ActivitySeason.Half.H2, ActivitySeason.Status.DRAFT, true, 28, 27,
                    LocalDate.of(2026, 7, 9), LocalDate.of(2026, 7, 9), LocalDate.of(2026, 7, 20),
                    LocalDate.of(2026, 9, 7),
                    List.of(new SeasonDetailResponse.BaseWeekday(Track.VISUALIZATION, DayOfWeek.MONDAY)),
                    new SeasonDetailResponse.FirstWeeks(w1, w1, new SeasonDetailResponse.WeekRef(103L, 3),
                            new SeasonDetailResponse.WeekRef(109L, 9)),
                    4, new SeasonDetailResponse.EntryWeek(104L, 4, LocalDate.of(2026, 7, 27), LocalDate.of(2026, 8, 2)),
                    null,
                    List.of(new SeasonDetailResponse.Period(11L, SeasonPeriod.Type.VACATION, LocalDate.of(2026, 7, 6),
                            LocalDate.of(2026, 8, 23), 7)),
                    22,
                    List.of(new SeasonDetailResponse.VoidWeek(112L, 12, SeasonPeriod.Type.SEMESTER, 5,
                            LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 4))),
                    List.of(new RosterCountResponse(28, SeasonRole.BASE, 2))));

            mockMvc.perform(get(BASE + "/1").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.is_editable").value(true))
                    .andExpect(jsonPath("$.data.vacation_study_start_on").value("2026-07-20"))
                    .andExpect(jsonPath("$.data.base_weekdays[0].day_of_week").value("MONDAY"))
                    .andExpect(jsonPath("$.data.first_weeks.vacation_study.week_id").value(103))
                    .andExpect(jsonPath("$.data.first_weeks.semester_study.week_no").value(9))
                    .andExpect(jsonPath("$.data.adv_leader_entry_from_week_no").value(4))
                    .andExpect(jsonPath("$.data.adv_leader_entry_from_week.start_date").value("2026-07-27"))
                    .andExpect(jsonPath("$.data.score_rule_set").value(nullValue()))
                    .andExpect(jsonPath("$.data.periods[0].period_type").value("VACATION"))
                    .andExpect(jsonPath("$.data.periods[0].week_count").value(7))
                    .andExpect(jsonPath("$.data.total_week_count").value(22))
                    .andExpect(jsonPath("$.data.void_weeks[0].period_week_no").value(5))
                    .andExpect(jsonPath("$.data.roster_summary[0].season_role").value("BASE"));
        }

        @Test
        @DisplayName("TC-005 [예외] 없는 반기 → 404 SEASON_NOT_FOUND, 숫자가 아닌 id → 400 INVALID_PARAMETER_TYPE")
        void errors() throws Exception {
            when(seasonQueryService.getSeason(9L)).thenThrow(new CustomException(ErrorCode.SEASON_NOT_FOUND));

            mockMvc.perform(get(BASE + "/9").with(authentication(auth())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("SEASON_NOT_FOUND"));
            mockMvc.perform(get(BASE + "/abc").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
        }
    }

    @Nested
    @DisplayName("ATT-06 GET /seasons/current")
    class Current {

        @Test
        @DisplayName("TC-006 /current는 반기 id가 아니라 현재 반기 조회로 간다. 응답 필드는 snake_case, 빈 값은 null로 나간다")
        void response() throws Exception {
            when(seasonQueryService.getCurrentSeason()).thenReturn(new CurrentSeasonResponse(
                    new CurrentSeasonResponse.Season(1L, "26-2", ActivitySeason.Status.ACTIVE),
                    CurrentSeasonResponse.State.IN_WEEK, SeasonPeriod.Type.VACATION,
                    new CurrentSeasonResponse.Week(104L, 4, SeasonPeriod.Type.VACATION, 4, LocalDate.of(2026, 7, 27),
                            LocalDate.of(2026, 8, 2), false, true, false, NOS, true),
                    null));

            mockMvc.perform(get(BASE + "/current").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.season.season_id").value(1))
                    .andExpect(jsonPath("$.data.state").value("IN_WEEK"))
                    .andExpect(jsonPath("$.data.period_type").value("VACATION"))
                    .andExpect(jsonPath("$.data.current_week.week_id").value(104))
                    .andExpect(jsonPath("$.data.current_week.period_week_no").value(4))
                    .andExpect(jsonPath("$.data.current_week.is_void").value(false))
                    .andExpect(jsonPath("$.data.current_week.is_current").value(true))
                    .andExpect(jsonPath("$.data.current_week.is_closed").value(false))
                    .andExpect(jsonPath("$.data.current_week.activity_week_nos.vacation_study").value(2))
                    .andExpect(jsonPath("$.data.current_week.activity_week_nos.semester_study").value(nullValue()))
                    .andExpect(jsonPath("$.data.current_week.is_adv_leader_entry_open").value(true))
                    .andExpect(jsonPath("$.data.next_week").value(nullValue()));
        }

        @Test
        @DisplayName("TC-007 ACTIVE 반기가 없으면 200과 state=NO_ACTIVE_SEASON, season은 null")
        void noActive() throws Exception {
            when(seasonQueryService.getCurrentSeason()).thenReturn(CurrentSeasonResponse.noActiveSeason());

            mockMvc.perform(get(BASE + "/current").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.state").value("NO_ACTIVE_SEASON"))
                    .andExpect(jsonPath("$.data.season").value(nullValue()))
                    .andExpect(jsonPath("$.data.current_week").value(nullValue()));
        }
    }

    @Nested
    @DisplayName("ATT-07 GET /seasons/{seasonId}/term-options")
    class TermOptions {

        @Test
        @DisplayName("TC-003 응답 필드는 snake_case")
        void response() throws Exception {
            when(seasonQueryService.getTermOptions(1L)).thenReturn(List.of(new TermOptionResponse(27, 2,
                    List.of(SeasonRole.BASE, SeasonRole.ADV),
                    List.of(new TermOptionResponse.RoleCount(SeasonRole.BASE, 1),
                            new TermOptionResponse.RoleCount(SeasonRole.ADV, 1)))));

            mockMvc.perform(get(BASE + "/1/term-options").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].term").value(27))
                    .andExpect(jsonPath("$.data[0].count").value(2))
                    .andExpect(jsonPath("$.data[0].season_roles[1]").value("ADV"))
                    .andExpect(jsonPath("$.data[0].role_counts[1].season_role").value("ADV"))
                    .andExpect(jsonPath("$.data[0].role_counts[1].count").value(1));
        }
    }

    @Nested
    @DisplayName("ATT-08 GET /seasons/{seasonId}/weeks")
    class Weeks {

        private final SeasonWeekResponse week = new SeasonWeekResponse(104L, 4, 11L, SeasonPeriod.Type.VACATION, 4,
                LocalDate.of(2026, 7, 27), LocalDate.of(2026, 8, 2), false, true, false, NOS, 2, true, true);

        @Test
        @DisplayName("TC-007 group_id·로그인 계정 id·권한을 서비스에 넘기고, 응답 필드는 snake_case")
        void response() throws Exception {
            when(seasonQueryService.getWeeks(eq(1L), eq(22L), eq(7L),
                    eq(DefaultPermissions.of(Admin.Role.TEAM, Admin.TeamName.운영지원팀))))
                    .thenReturn(List.of(week));

            mockMvc.perform(get(BASE + "/1/weeks").param("group_id", "22").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].week_id").value(104))
                    .andExpect(jsonPath("$.data[0].period_id").value(11))
                    .andExpect(jsonPath("$.data[0].period_type").value("VACATION"))
                    .andExpect(jsonPath("$.data[0].is_current").value(true))
                    .andExpect(jsonPath("$.data[0].activity_week_nos.adv").value(4))
                    .andExpect(jsonPath("$.data[0].activity_week_no").value(2))
                    .andExpect(jsonPath("$.data[0].is_adv_leader_entry_start").value(true))
                    .andExpect(jsonPath("$.data[0].is_adv_leader_entry_open").value(true));
        }

        @Test
        @DisplayName("TC-008 group_id를 안 보내면 null로 넘긴다. [예외] 숫자가 아닌 group_id → 400 INVALID_PARAMETER_TYPE")
        void groupIdBinding() throws Exception {
            when(seasonQueryService.getWeeks(eq(1L), isNull(), eq(7L), any())).thenReturn(List.of());

            mockMvc.perform(get(BASE + "/1/weeks").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").isEmpty());
            mockMvc.perform(get(BASE + "/1/weeks").param("group_id", "x").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
        }

        @Test
        @DisplayName("TC-009 [예외] 서비스의 그룹장 검사가 거부 → 403 ACCESS_DENIED")
        void hostDenied() throws Exception {
            when(seasonQueryService.getWeeks(eq(1L), eq(22L), eq(7L), any()))
                    .thenThrow(new CustomException(ErrorCode.ACCESS_DENIED));

            mockMvc.perform(get(BASE + "/1/weeks").param("group_id", "22").with(authentication(auth())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }

        @Test
        @DisplayName("TC-010 [예외] 숫자가 아닌 반기 id → 400 INVALID_PARAMETER_TYPE, 서비스를 부르지 않는다")
        void badSeasonId() throws Exception {
            mockMvc.perform(get(BASE + "/abc/weeks").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            verifyNoInteractions(seasonQueryService);
        }
    }
}
