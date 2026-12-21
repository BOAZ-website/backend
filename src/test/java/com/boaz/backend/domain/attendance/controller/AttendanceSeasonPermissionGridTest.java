package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.response.CurrentSeasonResponse;
import com.boaz.backend.domain.attendance.dto.response.EnrollmentCreateResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.SeasonRequests;
import com.boaz.backend.domain.attendance.service.RosterCommandService;
import com.boaz.backend.domain.attendance.service.SeasonCommandService;
import com.boaz.backend.domain.attendance.service.SeasonWeekCommandService;
import com.boaz.backend.domain.attendance.service.RosterQueryService;
import com.boaz.backend.domain.attendance.service.SeasonQueryService;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.PermissionTestSecurityConfig;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 반기·명단 API의 {@code @PreAuthorize}(2층)만 본다. HOST 그룹장 검사(3층)는 {@code SeasonQueryServiceTest}가 본다.
 * 기대값은 명세서(ATT-01·02·06·07·08·18·19·21·22·83)의 "필요한 permission"·"기본으로 가진 계정"에서 옮겼다.
 */
@ActiveProfiles("test")
@WebMvcTest(
    controllers = {SeasonController.class, SeasonEnrollmentController.class, SeasonWeekController.class},
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({PermissionTestSecurityConfig.class, JacksonConfig.class})
@DisplayName("반기·명단·주차 API 권한")
class AttendanceSeasonPermissionGridTest {

    private static final String BASE = "/api/v1/admin/attendance";

    @Autowired MockMvc mockMvc;

    @MockitoBean SeasonQueryService seasonQueryService;
    @MockitoBean RosterQueryService rosterQueryService;
    @MockitoBean RosterCommandService rosterCommandService;
    @MockitoBean SeasonCommandService seasonCommandService;
    @MockitoBean SeasonWeekCommandService seasonWeekCommandService;

    private record Subject(String label, Admin.Role role, Admin.TeamName team) {

        UsernamePasswordAuthenticationToken auth() {
            return AuthFixtures.adminAuth(1L, role, team);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private record Endpoint(String label, Supplier<MockHttpServletRequestBuilder> request) {

        @Override
        public String toString() {
            return label;
        }
    }

    private static final List<Subject> SUBJECTS = List.of(
            new Subject("(MASTER,서비스운영팀)", Admin.Role.MASTER, Admin.TeamName.서비스운영팀),
            new Subject("(SUPER,대표진)", Admin.Role.SUPER, Admin.TeamName.대표진),
            new Subject("(SUPER,차기대표진)", Admin.Role.SUPER, Admin.TeamName.차기대표진),
            new Subject("(TEAM,서비스운영팀)", Admin.Role.TEAM, Admin.TeamName.서비스운영팀),
            new Subject("(TEAM,운영지원팀)", Admin.Role.TEAM, Admin.TeamName.운영지원팀),
            new Subject("(TEAM,기획팀)폴백", Admin.Role.TEAM, Admin.TeamName.기획팀),
            new Subject("(HOST,그룹리더)", Admin.Role.HOST, Admin.TeamName.그룹리더),
            new Subject("(SUPER,그룹리더)권한0", Admin.Role.SUPER, Admin.TeamName.그룹리더)
    );

    private static final List<Endpoint> ENDPOINTS = List.of(
            new Endpoint("ATT-01 GET /seasons", () -> get(BASE + "/seasons")),
            new Endpoint("ATT-02 GET /seasons/{id}", () -> get(BASE + "/seasons/1")),
            new Endpoint("ATT-06 GET /seasons/current", () -> get(BASE + "/seasons/current")),
            new Endpoint("ATT-07 GET /seasons/{id}/term-options", () -> get(BASE + "/seasons/1/term-options")),
            new Endpoint("ATT-08 GET /seasons/{id}/weeks", () -> get(BASE + "/seasons/1/weeks")),
            new Endpoint("ATT-18 GET /seasons/{id}/enrollments", () -> get(BASE + "/seasons/1/enrollments")),
            new Endpoint("ATT-19 POST /seasons/{id}/enrollments", () -> post(BASE + "/seasons/1/enrollments")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"enrollments\": [{\"member_id\": 5, \"season_role\": \"BASE\"}]}")),
            new Endpoint("ATT-21 PATCH /enrollments/{id}", () -> patch(BASE + "/enrollments/205")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"version\": 0}")),
            new Endpoint("ATT-22 DELETE /enrollments/{id}", () -> delete(BASE + "/enrollments/205")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"version\": 0}")),
            new Endpoint("ATT-82 POST /seasons/preview", () -> post(BASE + "/seasons/preview")
                    .contentType(MediaType.APPLICATION_JSON).content(SeasonRequests.json(SeasonRequests.previewBody()))),
            new Endpoint("ATT-03 POST /seasons", () -> post(BASE + "/seasons")
                    .contentType(MediaType.APPLICATION_JSON).content(SeasonRequests.json(SeasonRequests.createBody(801L)))),
            new Endpoint("ATT-04 PATCH /seasons/{id}", () -> patch(BASE + "/seasons/1")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"name\": \"26-2\"}")),
            new Endpoint("ATT-05 PATCH /seasons/{id}/activate", () -> patch(BASE + "/seasons/1/activate")),
            new Endpoint("ATT-09 PATCH /weeks/{id}/void", () -> patch(BASE + "/weeks/112/void")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"is_void\": true}")),
            new Endpoint("ATT-83 DELETE /seasons/{id}", () -> delete(BASE + "/seasons/1"))
    );

    /** O = 2층 통과, X = 403. */
    private static final String[] GRID = {
            //                       01    02    06    07    08    18    19    21    22    82    03    04    05    09    83
            "(MASTER,서비스운영팀)      O     O     O     O     O     O     O     O     O     O     O     O     O     O     O",
            "(SUPER,대표진)            O     O     O     O     O     O     X     X     X     X     X     X     X     X     X",
            "(SUPER,차기대표진)         O     O     O     O     O     O     X     X     X     X     X     X     X     X     X",
            "(TEAM,서비스운영팀)        X     X     X     X     X     X     X     X     X     X     X     X     X     X     X",
            "(TEAM,운영지원팀)          O     O     O     O     O     O     O     O     O     O     O     O     O     O     O",
            "(TEAM,기획팀)폴백          X     X     X     X     X     X     X     X     X     X     X     X     X     X     X",
            "(HOST,그룹리더)           X     X     X     X     X     X     X     X     X     X     X     X     X     X     X",
            "(SUPER,그룹리더)권한0      X     X     X     X     X     X     X     X     X     X     X     X     X     X     X",
    };

    static Stream<Arguments> grid() {
        return IntStream.range(0, SUBJECTS.size())
                .boxed()
                .flatMap(row -> {
                    Subject subject = SUBJECTS.get(row);
                    String[] cells = GRID[row].trim().split("\\s+");
                    if (!cells[0].equals(subject.label())) {
                        throw new IllegalStateException("격자 라벨 불일치: " + cells[0] + " != " + subject.label());
                    }
                    if (cells.length != ENDPOINTS.size() + 1) {
                        throw new IllegalStateException("격자 칸 수 불일치: " + subject.label());
                    }
                    return IntStream.range(0, ENDPOINTS.size())
                            .mapToObj(col -> Arguments.of(subject, ENDPOINTS.get(col), "O".equals(cells[col + 1])));
                });
    }

    @BeforeEach
    void stubService() {
        when(seasonQueryService.getSeasons()).thenReturn(List.of());
        when(seasonQueryService.getCurrentSeason()).thenReturn(CurrentSeasonResponse.noActiveSeason());
        when(seasonQueryService.getTermOptions(any())).thenReturn(List.of());
        when(seasonQueryService.getWeeks(any(), any(), any(), any())).thenReturn(List.of());
        when(rosterQueryService.getRoster(any(), any())).thenReturn(new RosterResponse(List.of(), 0, List.of()));
        when(rosterCommandService.addEnrollments(any(), any())).thenReturn(new EnrollmentCreateResponse(List.of()));
    }

    /** 2xx면 "통과", 403이면 "거부", 그 밖이면 상태 코드. */
    private String outcomeOf(Endpoint endpoint, UsernamePasswordAuthenticationToken auth) throws Exception {
        int status = mockMvc.perform(endpoint.request().get().with(authentication(auth))).andReturn().getResponse()
                .getStatus();
        return status / 100 == 2 ? "통과" : status == 403 ? "거부" : String.valueOf(status);
    }

    private static String expected(boolean allowed) {
        return allowed ? "통과" : "거부";
    }

    @ParameterizedTest(name = "{0}, {1}: {2}")
    @DisplayName("TC-001 반기·명단 API 2층 격자: 기본 세트 주체와 엔드포인트")
    @MethodSource("grid")
    void grid(Subject subject, Endpoint endpoint, boolean allowed) throws Exception {
        var result = mockMvc.perform(endpoint.request().get().with(authentication(subject.auth())));

        if (allowed) {
            result.andExpect(status().is2xxSuccessful());
        } else {
            result.andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
            verifyNoInteractions(seasonQueryService, rosterQueryService, rosterCommandService, seasonCommandService,
                    seasonWeekCommandService);
        }
    }

    @Test
    @DisplayName("TC-002 권한 하나만 가진 계정: 반기 설정 권한은 반기 조회·설정만, 명단 권한은 명단 조회·쓰기만, "
            + "HOST 담당 그룹 권한은 주차 목록(ATT-08)만 통과한다")
    void singlePermission() throws Exception {
        Admin admin = AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
        UsernamePasswordAuthenticationToken config =
                AuthFixtures.adminAuth(admin, Set.of(Permission.SEASON_CONFIG_WRITE));
        UsernamePasswordAuthenticationToken roster =
                AuthFixtures.adminAuth(admin, Set.of(Permission.ATTENDANCE_ROSTER_WRITE));
        UsernamePasswordAuthenticationToken host = AuthFixtures.adminAuth(
                AuthFixtures.admin(2L, Admin.Role.HOST, Admin.TeamName.그룹리더),
                Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ));

        for (Endpoint endpoint : ENDPOINTS) {
            boolean isRoster = endpoint.label().matches("ATT-(18|19|21|22) .*");
            boolean isWeeks = endpoint.label().startsWith("ATT-08");
            assertThat(outcomeOf(endpoint, config)).as("설정 권한 %s", endpoint).isEqualTo(expected(!isRoster));
            assertThat(outcomeOf(endpoint, roster)).as("명단 권한 %s", endpoint).isEqualTo(expected(isRoster));
            assertThat(outcomeOf(endpoint, host)).as("HOST %s", endpoint).isEqualTo(expected(isWeeks));
        }
    }

    @Test
    @DisplayName("TC-003 [예외] 토큰 없음 → 401")
    void unauthenticated() throws Exception {
        for (Endpoint endpoint : ENDPOINTS) {
            mockMvc.perform(endpoint.request().get())
                    .andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(seasonQueryService, rosterQueryService, rosterCommandService, seasonCommandService,
                seasonWeekCommandService);
    }
}
