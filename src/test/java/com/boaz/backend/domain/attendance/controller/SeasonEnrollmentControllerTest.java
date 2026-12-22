package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.EnrollmentCreateResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterCountResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.ParallelQuitType;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.service.RosterCommandService;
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
import org.openapitools.jackson.nullable.JsonNullable;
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

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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

/** 요청 바인딩·본문 검증과 응답 필드 이름(snake_case)을 본다. 권한은 {@code AttendanceSeasonPermissionGridTest}가 본다. */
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
    @MockitoBean RosterCommandService rosterCommandService;

    private static UsernamePasswordAuthenticationToken auth() {
        return AuthFixtures.adminAuth(7L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
    }

    private static RosterResponse roster() {
        return new RosterResponse(List.of(new RosterCountResponse(28, SeasonRole.BASE, 1)), 1, List.of(
                new RosterResponse.Enrollment(201L, 1L, "김민수", null, 28, Track.ENGINEERING, Member.Status.ACTIVE,
                        SeasonRole.BASE, true, false, null, Track.ANALYSIS, LocalDate.of(2026, 9, 14),
                        ParallelQuitType.GIVE_UP, "취업으로 분석 세션 참여가 어려움", false, null, List.of(), false, 0L)));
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
                    .andExpect(jsonPath("$.data.enrollments[0].base_session_presented").value(false))
                    .andExpect(jsonPath("$.data.enrollments[0].leave_on").value(nullValue()))
                    .andExpect(jsonPath("$.data.enrollments[0].parallel_quit_on").value("2026-09-14"))
                    .andExpect(jsonPath("$.data.enrollments[0].parallel_quit_type").value("GIVE_UP"))
                    .andExpect(jsonPath("$.data.enrollments[0].parallel_quit_reason").value("취업으로 분석 세션 참여가 어려움"))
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

        @Test
        @DisplayName("TC-011 소속 그룹 groups[]를 group_id·name·group_type·study_kind(ADV 팀이면 null) snake_case로 돌려준다")
        void groups() throws Exception {
            RosterResponse.Enrollment enrollment = new RosterResponse.Enrollment(201L, 1L, "김민수", null, 28,
                    Track.ENGINEERING, Member.Status.ACTIVE, SeasonRole.ADV, true, true,
                    LocalDate.of(2026, 8, 10), null, null, null, null, null, null,
                    List.of(new RosterResponse.Group(20L, "ADV 1팀", ActivityGroup.GroupType.ADV_TEAM, null),
                            new RosterResponse.Group(21L, "멘멘 스터디 A", ActivityGroup.GroupType.STUDY,
                                    ActivityGroup.StudyKind.MENMEN)),
                    false, 0L);
            when(rosterQueryService.getRoster(eq(1L), any()))
                    .thenReturn(new RosterResponse(List.of(), 1, List.of(enrollment)));

            mockMvc.perform(get(ROSTER).with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.enrollments[0].base_session_presented").value(true))
                    .andExpect(jsonPath("$.data.enrollments[0].leave_on").value("2026-08-10"))
                    .andExpect(jsonPath("$.data.enrollments[0].groups[0].group_id").value(20))
                    .andExpect(jsonPath("$.data.enrollments[0].groups[0].name").value("ADV 1팀"))
                    .andExpect(jsonPath("$.data.enrollments[0].groups[0].group_type").value("ADV_TEAM"))
                    .andExpect(jsonPath("$.data.enrollments[0].groups[0].study_kind").value(nullValue()))
                    .andExpect(jsonPath("$.data.enrollments[0].groups[1].group_type").value("STUDY"))
                    .andExpect(jsonPath("$.data.enrollments[0].groups[1].study_kind").value("MENMEN"));
        }
    }

    private static final String ENROLLMENT = "/api/v1/admin/attendance/enrollments/205";

    private static RosterResponse.Enrollment row(String note, long version) {
        return new RosterResponse.Enrollment(205L, 5L, "최유진", null, 26, Track.ENGINEERING, Member.Status.ACTIVE,
                SeasonRole.COMPLETED, true, false, null, null, null, null, null, null, note, List.of(), false, version);
    }

    @Nested
    @DisplayName("ATT-19 POST /seasons/{seasonId}/enrollments")
    class Add {

        @Test
        @DisplayName("TC-013 201과 만든 명단 행. 요청·응답 필드는 snake_case, is_rejoined는 명단 행과 같은 높이에 붙는다")
        void created() throws Exception {
            when(rosterCommandService.addEnrollments(eq(1L), any())).thenReturn(new EnrollmentCreateResponse(
                    List.of(new EnrollmentCreateResponse.Item(row(null, 0), true))));

            mockMvc.perform(post(ROSTER).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"enrollments": [{"member_id": 5, "season_role": "BASE", "menmen_joined": false,
                                      "parallel_track": "ANALYSIS", "note": "병행"}]}
                                    """))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value(201))
                    .andExpect(jsonPath("$.data.enrollments[0].enrollment_id").value(205))
                    .andExpect(jsonPath("$.data.enrollments[0].member_status").value("ACTIVE"))
                    .andExpect(jsonPath("$.data.enrollments[0].is_cancelled").value(false))
                    .andExpect(jsonPath("$.data.enrollments[0].is_rejoined").value(true))
                    .andExpect(jsonPath("$.data.enrollments[0].enrollment").doesNotExist());

            ArgumentCaptor<EnrollmentCreateRequest> request = ArgumentCaptor.forClass(EnrollmentCreateRequest.class);
            verify(rosterCommandService).addEnrollments(eq(1L), request.capture());
            EnrollmentCreateRequest.Item item = request.getValue().getEnrollments().get(0);
            assertThat(item.getMemberId()).isEqualTo(5L);
            assertThat(item.getSeasonRole()).isEqualTo(SeasonRole.BASE);
            assertThat(item.getMenmenJoined()).isFalse();
            assertThat(item.getParallelTrack()).isEqualTo(Track.ANALYSIS);
            assertThat(item.getNote()).isEqualTo("병행");
        }

        @Test
        @DisplayName("TC-014 [예외] 빈 enrollments, season_role 누락, 문자열 member_id, 없는 필드(ATT-21로만 받는 필드 포함), "
                + "빈 note → 400 INVALID_INPUT_VALUE")
        void invalidBody() throws Exception {
            for (String body : List.of(
                    "{\"enrollments\": []}",
                    "{}",
                    "{\"enrollments\": [{\"member_id\": 5}]}",
                    "{\"enrollments\": [{\"member_id\": \"5\", \"season_role\": \"BASE\"}]}",
                    "{\"enrollments\": [{\"member_id\": 5, \"season_role\": \"BASE\", \"chinba\": true}]}",
                    "{\"enrollments\": [{\"member_id\": 5, \"season_role\": \"ADV\", \"base_session_presented\": true}]}",
                    "{\"enrollments\": [{\"member_id\": 5, \"season_role\": \"ADV\", \"leave_on\": \"2026-08-10\"}]}",
                    "{\"enrollments\": [{\"member_id\": 5, \"season_role\": \"ADV\", \"parallel_quit_on\": \"2026-08-10\"}]}",
                    "{\"enrollments\": [{\"member_id\": 5, \"season_role\": \"BASE\", \"note\": \" \"}]}",
                    "{\"enrollments\": [{\"member_id\": 5, \"season_role\": \"LEADER\"}]}")) {
                mockMvc.perform(post(ROSTER).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(rosterCommandService);
        }

        @Test
        @DisplayName("TC-015 [예외] 회원 때문에 난 에러는 data.member_ids에 걸린 회원 id를 담는다")
        void memberIdsData() throws Exception {
            when(rosterCommandService.addEnrollments(eq(1L), any())).thenThrow(
                    CustomException.withData(ErrorCode.DUPLICATE_ENROLLMENT, Map.of("member_ids", List.of(2L, 5L))));

            mockMvc.perform(post(ROSTER).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enrollments\": [{\"member_id\": 5, \"season_role\": \"BASE\"}]}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("DUPLICATE_ENROLLMENT"))
                    .andExpect(jsonPath("$.message").value("이미 이번 반기에 등록된 회원입니다."))
                    .andExpect(jsonPath("$.data.member_ids[0]").value(2))
                    .andExpect(jsonPath("$.data.member_ids[1]").value(5));
        }
    }

    @Nested
    @DisplayName("ATT-21 PATCH /enrollments/{enrollmentId}")
    class Update {

        @Test
        @DisplayName("TC-010 200과 수정 뒤 명단 행. 생략한 필드는 undefined, null은 null로 서비스에 넘긴다")
        void updated() throws Exception {
            when(rosterCommandService.updateEnrollment(eq(205L), any())).thenReturn(row("스터디장으로만 참여", 1));

            mockMvc.perform(patch(ENROLLMENT).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"season_role": "COMPLETED", "parallel_track": null, "note": "스터디장으로만 참여",
                                     "base_session_presented": false, "leave_on": "2026-08-10",
                                     "parallel_quit_type": "GIVE_UP", "parallel_quit_reason": null, "version": 0}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.enrollment_id").value(205))
                    .andExpect(jsonPath("$.data.note").value("스터디장으로만 참여"))
                    .andExpect(jsonPath("$.data.version").value(1));

            ArgumentCaptor<EnrollmentUpdateRequest> request = ArgumentCaptor.forClass(EnrollmentUpdateRequest.class);
            verify(rosterCommandService).updateEnrollment(eq(205L), request.capture());
            EnrollmentUpdateRequest value = request.getValue();
            assertThat(value.getVersion()).isZero();
            assertThat(value.getSeasonRole()).isEqualTo(JsonNullable.of(SeasonRole.COMPLETED));
            assertThat(value.getMenmenJoined()).isEqualTo(JsonNullable.undefined());
            assertThat(value.getParallelTrack()).isEqualTo(JsonNullable.of(null));
            assertThat(value.getNote()).isEqualTo(JsonNullable.of("스터디장으로만 참여"));
            assertThat(value.getBaseSessionPresented()).isEqualTo(JsonNullable.of(false));
            assertThat(value.getLeaveOn()).isEqualTo(JsonNullable.of(LocalDate.of(2026, 8, 10)));
            assertThat(value.getParallelQuitOn()).isEqualTo(JsonNullable.undefined());
            assertThat(value.getParallelQuitType()).isEqualTo(JsonNullable.of(ParallelQuitType.GIVE_UP));
            assertThat(value.getParallelQuitReason()).isEqualTo(JsonNullable.of(null));
        }

        @Test
        @DisplayName("TC-011 [예외] version 누락, 빈 note, 빈 parallel_track, 문자열 menmen_joined, member_id(없는 필드), 형식이 "
                + "틀린 leave_on·parallel_quit_type·base_session_presented → 400")
        void invalidBody() throws Exception {
            for (String body : List.of(
                    "{\"note\": \"비고\"}",
                    "{\"version\": 0, \"note\": \"\"}",
                    "{\"version\": 0, \"parallel_track\": \"\"}",
                    "{\"version\": 0, \"menmen_joined\": \"false\"}",
                    "{\"version\": 0, \"leave_on\": \"2026-8-10\"}",
                    "{\"version\": 0, \"leave_on\": \"\"}",
                    "{\"version\": 0, \"parallel_quit_type\": \"LEAVE\"}",
                    "{\"version\": 0, \"base_session_presented\": 1}",
                    "{\"version\": 0, \"member_id\": 3}")) {
                mockMvc.perform(patch(ENROLLMENT).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(rosterCommandService);
        }
    }

    @Nested
    @DisplayName("ATT-22 DELETE /enrollments/{enrollmentId}")
    class Cancel {

        @Test
        @DisplayName("TC-009 200과 data null. 본문 version을 서비스에 넘긴다")
        void cancelled() throws Exception {
            mockMvc.perform(delete(ENROLLMENT).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"version\": 2}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").value(nullValue()));

            verify(rosterCommandService).cancelEnrollment(205L, 2L);
        }

        @Test
        @DisplayName("TC-010 [예외] 본문 version 누락·본문 없음 → 400 INVALID_INPUT_VALUE")
        void missingVersion() throws Exception {
            mockMvc.perform(delete(ENROLLMENT).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            mockMvc.perform(delete(ENROLLMENT).with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            verifyNoInteractions(rosterCommandService);
        }

        @Test
        @DisplayName("TC-011 [예외] 사용 중인 등록은 서비스가 정한 취소용 메시지로 409 ENROLLMENT_IN_USE")
        void inUseMessage() throws Exception {
            doThrow(CustomException.withMessage(ErrorCode.ENROLLMENT_IN_USE,
                    "출결 기록이나 그룹장 이력이 있어 취소할 수 없습니다."))
                    .when(rosterCommandService).cancelEnrollment(205L, 2L);

            mockMvc.perform(delete(ENROLLMENT).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"version\": 2}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("ENROLLMENT_IN_USE"))
                    .andExpect(jsonPath("$.message").value("출결 기록이나 그룹장 이력이 있어 취소할 수 없습니다."));
        }
    }
}
