package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.SeasonRequests;
import com.boaz.backend.domain.attendance.dto.request.SeasonCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonPreviewRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.SeasonActivateResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonCreateResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonPreviewResponse;
import com.boaz.backend.domain.attendance.entity.ScoreRule;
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
import com.boaz.backend.domain.attendance.service.SeasonCommandService;
import com.boaz.backend.domain.attendance.service.SeasonQueryService;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.DefaultPermissions;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.TestSecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.mockito.ArgumentCaptor;
import org.openapitools.jackson.nullable.JsonNullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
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

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 요청 바인딩과 응답 필드 이름(snake_case)을 본다. 권한은 {@code AttendanceSeasonPermissionGridTest}가 본다. */
@ActiveProfiles("test")
@WebMvcTest(
    value = SeasonController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
@DisplayName("반기 컨트롤러")
class SeasonControllerTest {

    private static final String BASE = "/api/v1/admin/attendance/seasons";

    @Autowired MockMvc mockMvc;

    @MockitoBean SeasonQueryService seasonQueryService;
    @MockitoBean SeasonCommandService seasonCommandService;

    private static UsernamePasswordAuthenticationToken auth() {
        return AuthFixtures.adminAuth(7L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
    }

    private static final ActivityWeekNosResponse NOS = new ActivityWeekNosResponse(4, 4, 2, null);

    /** 반기 상세(ATT-02)·수정(ATT-04) 응답 예시. */
    private static SeasonDetailResponse detailResponse() {
        SeasonDetailResponse.WeekRef w1 = new SeasonDetailResponse.WeekRef(101L, 1);
        return new SeasonDetailResponse(1L, "26-2", 2026,
                ActivitySeason.Half.H2, ActivitySeason.Status.DRAFT, true, 28, 27,
                LocalDate.of(2026, 7, 9), LocalDate.of(2026, 7, 9), LocalDate.of(2026, 7, 20),
                LocalDate.of(2026, 9, 7),
                List.of(new SeasonDetailResponse.BaseWeekday(Track.VISUALIZATION, DayOfWeek.MONDAY)),
                new SeasonDetailResponse.FirstWeeks(w1, w1, new SeasonDetailResponse.WeekRef(103L, 3),
                        new SeasonDetailResponse.WeekRef(109L, 9)),
                4, new SeasonDetailResponse.EntryWeek(104L, 4, LocalDate.of(2026, 7, 27), LocalDate.of(2026, 8, 2)),
                new SeasonDetailResponse.ScoreRuleSet(801L, "Version 3"),
                List.of(new SeasonDetailResponse.Period(11L, SeasonPeriod.Type.VACATION, LocalDate.of(2026, 7, 6),
                        LocalDate.of(2026, 8, 23), 7)),
                22,
                List.of(new SeasonDetailResponse.VoidWeek(112L, 12, SeasonPeriod.Type.SEMESTER, 5,
                        LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 4))),
                List.of(new RosterCountResponse(28, SeasonRole.BASE, 2)));
    }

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
        @DisplayName("TC-004 응답 필드는 snake_case, 점수 규칙 버전은 id·이름으로 나간다")
        void response() throws Exception {
            when(seasonQueryService.getSeason(1L)).thenReturn(detailResponse());

            mockMvc.perform(get(BASE + "/1").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.is_editable").value(true))
                    .andExpect(jsonPath("$.data.vacation_study_start_on").value("2026-07-20"))
                    .andExpect(jsonPath("$.data.base_weekdays[0].day_of_week").value("MONDAY"))
                    .andExpect(jsonPath("$.data.first_weeks.vacation_study.week_id").value(103))
                    .andExpect(jsonPath("$.data.first_weeks.semester_study.week_no").value(9))
                    .andExpect(jsonPath("$.data.adv_leader_entry_from_week_no").value(4))
                    .andExpect(jsonPath("$.data.adv_leader_entry_from_week.start_date").value("2026-07-27"))
                    .andExpect(jsonPath("$.data.score_rule_set.id").value(801))
                    .andExpect(jsonPath("$.data.score_rule_set.name").value("Version 3"))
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
        @DisplayName("TC-013 group_id·로그인 계정 id·권한을 서비스에 넘기고, 응답 필드는 snake_case")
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
        @DisplayName("TC-014 group_id를 안 보내면 null로 넘긴다. [예외] 숫자가 아닌 group_id → 400 INVALID_PARAMETER_TYPE")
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
        @DisplayName("TC-015 [예외] 서비스의 그룹장 검사가 거부 → 403 ACCESS_DENIED")
        void hostDenied() throws Exception {
            when(seasonQueryService.getWeeks(eq(1L), eq(22L), eq(7L), any()))
                    .thenThrow(new CustomException(ErrorCode.ACCESS_DENIED));

            mockMvc.perform(get(BASE + "/1/weeks").param("group_id", "22").with(authentication(auth())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }

        @Test
        @DisplayName("TC-016 [예외] 숫자가 아닌 반기 id → 400 INVALID_PARAMETER_TYPE, 서비스를 부르지 않는다")
        void badSeasonId() throws Exception {
            mockMvc.perform(get(BASE + "/abc/weeks").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            verifyNoInteractions(seasonQueryService);
        }
    }

    // ── 반기 설정 쓰기 ──────────────────────────────────────────────

    private static String previewJson() {
        return SeasonRequests.json(SeasonRequests.previewBody());
    }

    private static String previewJson(Consumer<Map<String, Object>> change) {
        Map<String, Object> body = SeasonRequests.previewBody();
        change.accept(body);
        return SeasonRequests.json(body);
    }

    private static String createJson(Consumer<Map<String, Object>> change) {
        Map<String, Object> body = SeasonRequests.createBody(801L);
        change.accept(body);
        return SeasonRequests.json(body);
    }

    private void expectBadRequest(MockHttpServletRequestBuilder request, String body) throws Exception {
        mockMvc.perform(request.with(authentication(auth())).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
    }

    @Nested
    @DisplayName("ATT-82 POST /seasons/preview")
    class Preview {

        @Test
        @DisplayName("TC-016 200과 계산 결과. 요청의 날짜·enum·휴강 목록을 그대로 넘기고 응답 필드는 snake_case")
        void previewed() throws Exception {
            when(seasonCommandService.preview(any())).thenReturn(new SeasonPreviewResponse(2026,
                    ActivitySeason.Half.H2, new SeasonPreviewResponse.Conflicts(true, false), 22,
                    List.of(new SeasonPreviewResponse.Week(1, SeasonPeriod.Type.VACATION, 1, LocalDate.of(2026, 7, 6),
                            LocalDate.of(2026, 7, 12), false, new ActivityWeekNosResponse(1, 1, null, null))),
                    new SeasonPreviewResponse.FirstWeeks(new SeasonPreviewResponse.WeekNoRef(1),
                            new SeasonPreviewResponse.WeekNoRef(1), new SeasonPreviewResponse.WeekNoRef(3),
                            new SeasonPreviewResponse.WeekNoRef(9)),
                    4, List.of(new RosterCountResponse(28, SeasonRole.BASE, 1)),
                    List.of(new SeasonPreviewResponse.RosterMember(1L, "김민수", null, 28, Track.ENGINEERING,
                            SeasonRole.BASE))));

            mockMvc.perform(post(BASE + "/preview").with(authentication(auth()))
                            .contentType(MediaType.APPLICATION_JSON).content(previewJson()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.conflicts.duplicate_year_half").value(true))
                    .andExpect(jsonPath("$.data.conflicts.duplicate_base_term").value(false))
                    .andExpect(jsonPath("$.data.total_week_count").value(22))
                    .andExpect(jsonPath("$.data.weeks[0].period_week_no").value(1))
                    .andExpect(jsonPath("$.data.weeks[0].is_void").value(false))
                    .andExpect(jsonPath("$.data.weeks[0].activity_week_nos.vacation_study").value(nullValue()))
                    .andExpect(jsonPath("$.data.first_weeks.semester_study.week_no").value(9))
                    .andExpect(jsonPath("$.data.adv_leader_entry_from_week_no").value(4))
                    .andExpect(jsonPath("$.data.roster_summary[0].season_role").value("BASE"))
                    .andExpect(jsonPath("$.data.roster_members[0].member_id").value(1))
                    .andExpect(jsonPath("$.data.roster_members[0].name_suffix").value(nullValue()));

            ArgumentCaptor<SeasonPreviewRequest> request = ArgumentCaptor.forClass(SeasonPreviewRequest.class);
            verify(seasonCommandService).preview(request.capture());
            SeasonPreviewRequest value = request.getValue();
            assertThat(value.getHalf()).isEqualTo(ActivitySeason.Half.H2);
            assertThat(value.getBaseTerm()).isEqualTo(28);
            assertThat(value.getPeriods().get(1).getPeriodType()).isEqualTo(SeasonPeriod.Type.SEMESTER);
            assertThat(value.getPeriods().get(1).getEndDate()).isEqualTo(LocalDate.of(2026, 12, 13));
            assertThat(value.getBaseWeekdays().get(2).getDayOfWeek()).isEqualTo(DayOfWeek.THURSDAY);
            assertThat(value.getVacationStudyStartOn()).isEqualTo(LocalDate.of(2026, 7, 20));
            assertThat(value.getVoidWeekNos()).containsExactly(12);
        }

        @Test
        @DisplayName("TC-017 [예외] score_rule_set_id(확정에만 있음), 필수 항목 누락, 문자열 기수·휴강 번호, 기수 0, "
                + "날짜 형식 오류, 기간의 없는 필드, 없는 기간 종류 → 400 INVALID_INPUT_VALUE")
        void invalidBody() throws Exception {
            List<Consumer<Map<String, Object>>> changes = List.of(
                    b -> b.put("score_rule_set_id", 801),
                    b -> b.remove("name"),
                    b -> b.remove("base_weekdays"),
                    b -> b.remove("semester_study_start_on"),
                    b -> b.put("base_term", "28"),
                    b -> b.put("base_term", 0),
                    b -> b.put("adv_term", 1.5),
                    b -> b.put("name", "2026-2"),
                    b -> b.put("half", "h2"),
                    b -> b.put("base_start_on", "2026/07/09"),
                    b -> b.put("void_week_nos", List.of("12")),
                    b -> ((List<Map<String, Object>>) b.get("periods")).get(0).put("id", 11),
                    b -> ((List<Map<String, Object>>) b.get("periods")).get(0).put("period_type", "SUMMER"));
            for (Consumer<Map<String, Object>> change : changes) {
                expectBadRequest(post(BASE + "/preview"), previewJson(change));
            }
            verifyNoInteractions(seasonCommandService);
        }
    }

    @Nested
    @DisplayName("ATT-03 POST /seasons")
    class Create {

        @Test
        @DisplayName("TC-024 201과 확정 결과 요약. score_rule_set_id를 서비스에 넘기고 응답 필드는 snake_case")
        void created() throws Exception {
            when(seasonCommandService.create(any())).thenReturn(new SeasonCreateResponse(1L, "26-2", 2026,
                    ActivitySeason.Half.H2, ActivitySeason.Status.DRAFT, 22,
                    List.of(new SeasonDetailResponse.VoidWeek(112L, 12, SeasonPeriod.Type.SEMESTER, 5,
                            LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 4))),
                    new SeasonDetailResponse.FirstWeeks(new SeasonDetailResponse.WeekRef(101L, 1),
                            new SeasonDetailResponse.WeekRef(101L, 1), new SeasonDetailResponse.WeekRef(103L, 3),
                            new SeasonDetailResponse.WeekRef(109L, 9)),
                    4, new SeasonDetailResponse.EntryWeek(104L, 4, LocalDate.of(2026, 7, 27), LocalDate.of(2026, 8, 2)),
                    List.of(new RosterCountResponse(28, SeasonRole.BASE, 2))));

            mockMvc.perform(post(BASE).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content(createJson(b -> { })))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value(201))
                    .andExpect(jsonPath("$.data.status").value("DRAFT"))
                    .andExpect(jsonPath("$.data.void_weeks[0].week_id").value(112))
                    .andExpect(jsonPath("$.data.first_weeks.vacation_study.week_id").value(103))
                    .andExpect(jsonPath("$.data.adv_leader_entry_from_week.week_id").value(104))
                    .andExpect(jsonPath("$.data.roster_summary[0].count").value(2));

            ArgumentCaptor<SeasonCreateRequest> request = ArgumentCaptor.forClass(SeasonCreateRequest.class);
            verify(seasonCommandService).create(request.capture());
            assertThat(request.getValue().getScoreRuleSetId()).isEqualTo(801L);
            assertThat(request.getValue().getName()).isEqualTo("26-2");
        }

        @Test
        @DisplayName("TC-025 [예외] score_rule_set_id 누락·null·문자열, base_term 누락 → 400 INVALID_INPUT_VALUE")
        void invalidBody() throws Exception {
            for (Consumer<Map<String, Object>> change : List.<Consumer<Map<String, Object>>>of(
                    b -> b.remove("score_rule_set_id"),
                    b -> b.put("score_rule_set_id", null),
                    b -> b.put("score_rule_set_id", "801"),
                    b -> b.remove("base_term"))) {
                expectBadRequest(post(BASE), createJson(change));
            }
            verifyNoInteractions(seasonCommandService);
        }

        @Test
        @DisplayName("TC-026 [예외] 필수 키가 빠진 버전 → 409 SCORE_RULE_SET_INCOMPLETE, data.missing_rule_keys에 scope·rule_key")
        void incompleteRuleSet() throws Exception {
            when(seasonCommandService.create(any())).thenThrow(CustomException.withData(
                    ErrorCode.SCORE_RULE_SET_INCOMPLETE, Map.of("missing_rule_keys",
                            List.of(Map.of("scope", ScoreRule.Scope.STUDY, "rule_key", "STUDY_LEADER")))));

            mockMvc.perform(post(BASE).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content(createJson(b -> { })))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("SCORE_RULE_SET_INCOMPLETE"))
                    .andExpect(jsonPath("$.message").value("필수 점수 규칙이 빠진 버전입니다."))
                    .andExpect(jsonPath("$.data.missing_rule_keys[0].scope").value("STUDY"))
                    .andExpect(jsonPath("$.data.missing_rule_keys[0].rule_key").value("STUDY_LEADER"));
        }
    }

    @Nested
    @DisplayName("ATT-04 PATCH /seasons/{seasonId}")
    class Update {

        @Test
        @DisplayName("TC-009 200과 반기 상세. 생략한 필드는 undefined, null은 null로 서비스에 넘긴다")
        void updated() throws Exception {
            when(seasonCommandService.update(eq(1L), any())).thenReturn(detailResponse());

            mockMvc.perform(patch(BASE + "/1").with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"name": "26-2", "adv_leader_entry_from_week_no": null, "score_rule_set_id": 802,
                                     "periods": [{"period_type": "SEMESTER", "start_date": "2026-08-31",
                                                  "end_date": "2026-12-20"}]}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.score_rule_set.name").value("Version 3"))
                    .andExpect(jsonPath("$.data.total_week_count").value(22));

            ArgumentCaptor<SeasonUpdateRequest> request = ArgumentCaptor.forClass(SeasonUpdateRequest.class);
            verify(seasonCommandService).update(eq(1L), request.capture());
            SeasonUpdateRequest value = request.getValue();
            assertThat(value.getName()).isEqualTo(JsonNullable.of("26-2"));
            assertThat(value.getHalf().isPresent()).isFalse();
            assertThat(value.getBaseWeekdays().isPresent()).isFalse();
            assertThat(value.getAdvLeaderEntryFromWeekNo()).isEqualTo(JsonNullable.of(null));
            assertThat(value.getScoreRuleSetId()).isEqualTo(JsonNullable.of(802L));
            assertThat(value.getPeriods().get()).singleElement()
                    .satisfies(period -> assertThat(period.getEndDate()).isEqualTo(LocalDate.of(2026, 12, 20)));
        }

        @Test
        @DisplayName("TC-010 [예외] base_term·adv_term(받지 않는 필드), 형식이 틀린 이름·빈 이름, 문자열 리더 입력 시작, "
                + "숫자 날짜 → 400 INVALID_INPUT_VALUE")
        void invalidBody() throws Exception {
            for (String body : List.of(
                    "{\"base_term\": 28}",
                    "{\"adv_term\": 27}",
                    "{\"name\": \"26-3\"}",
                    "{\"name\": \"\"}",
                    "{\"adv_leader_entry_from_week_no\": \"4\"}",
                    "{\"base_start_on\": 20260709}",
                    "{\"periods\": [{\"period_type\": \"SEMESTER\", \"weeks\": 15}]}")) {
                expectBadRequest(patch(BASE + "/1"), body);
            }
            verifyNoInteractions(seasonCommandService);
        }
    }

    @Nested
    @DisplayName("ATT-05 PATCH /seasons/{seasonId}/activate")
    class Activate {

        @Test
        @DisplayName("TC-004 본문 없이 또는 빈 객체로 200. 응답은 상태와 is_editable=false")
        void activated() throws Exception {
            when(seasonCommandService.activate(1L)).thenReturn(new SeasonActivateResponse(1L, "26-2", 2026,
                    ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE, false));

            mockMvc.perform(patch(BASE + "/1/activate").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                    .andExpect(jsonPath("$.data.is_editable").value(false));
            mockMvc.perform(patch(BASE + "/1/activate").with(authentication(auth()))
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("TC-005 [예외] 본문에 필드 → 400. 다른 반기가 ACTIVE → 409 ACTIVE_SEASON_EXISTS와 data, "
                + "DRAFT가 아님 → 409 SEASON_NOT_DRAFT(활성화 메시지)")
        void errors() throws Exception {
            expectBadRequest(patch(BASE + "/1/activate"), "{\"status\": \"ACTIVE\"}");
            verifyNoInteractions(seasonCommandService);

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("active_season_id", 3L);
            data.put("active_season_name", "26-1");
            when(seasonCommandService.activate(1L))
                    .thenThrow(CustomException.withData(ErrorCode.ACTIVE_SEASON_EXISTS, data));
            when(seasonCommandService.activate(2L)).thenThrow(
                    CustomException.withMessage(ErrorCode.SEASON_NOT_DRAFT, "예정 상태의 반기만 활성화할 수 있습니다."));

            mockMvc.perform(patch(BASE + "/1/activate").with(authentication(auth())))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("ACTIVE_SEASON_EXISTS"))
                    .andExpect(jsonPath("$.message").value("진행 중인 반기가 있습니다. 먼저 종료해 주세요."))
                    .andExpect(jsonPath("$.data.active_season_id").value(3))
                    .andExpect(jsonPath("$.data.active_season_name").value("26-1"));
            mockMvc.perform(patch(BASE + "/2/activate").with(authentication(auth())))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("SEASON_NOT_DRAFT"))
                    .andExpect(jsonPath("$.message").value("예정 상태의 반기만 활성화할 수 있습니다."));
        }
    }

    @Nested
    @DisplayName("ATT-83 DELETE /seasons/{seasonId}")
    class Delete {

        @Test
        @DisplayName("TC-006 200과 data null. 없는 반기 → 404 SEASON_NOT_FOUND, DRAFT가 아님 → 409 SEASON_NOT_DELETABLE")
        void deleteSeason() throws Exception {
            doThrow(new CustomException(ErrorCode.SEASON_NOT_FOUND)).when(seasonCommandService).delete(2L);
            doThrow(new CustomException(ErrorCode.SEASON_NOT_DELETABLE)).when(seasonCommandService).delete(3L);

            mockMvc.perform(delete(BASE + "/1").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").value(nullValue()));
            verify(seasonCommandService).delete(1L);
            mockMvc.perform(delete(BASE + "/2").with(authentication(auth())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("SEASON_NOT_FOUND"))
                    .andExpect(jsonPath("$.message").value("반기를 찾을 수 없습니다."));
            mockMvc.perform(delete(BASE + "/3").with(authentication(auth())))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("SEASON_NOT_DELETABLE"))
                    .andExpect(jsonPath("$.message").value("예정 상태의 반기만 삭제할 수 있습니다."));
        }
    }
}
