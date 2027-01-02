package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.AdvRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.AdvTrackRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvDashboardResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvTrackRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvTrackSheetResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvWeekSheetResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.AdvRecordCommandService;
import com.boaz.backend.domain.attendance.service.AdvSheetQueryService;
import com.boaz.backend.domain.attendance.service.AdvTrackRecordCommandService;
import com.boaz.backend.domain.attendance.service.AdvTrackSheetQueryService;
import com.boaz.backend.domain.attendance.service.AdvWeekState;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService;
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
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@WebMvcTest(
    value = AdvAttendanceController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
@DisplayName("ADV 출결 컨트롤러")
class AdvAttendanceControllerTest {

    private static final String SHEET = "/api/v1/admin/attendance/adv/sheet";
    private static final String RECORDS = "/api/v1/admin/attendance/adv/records";
    private static final String TRACK_SHEET = "/api/v1/admin/attendance/adv/track-sheet";
    private static final String TRACK_RECORDS = "/api/v1/admin/attendance/adv/track-records";

    @Autowired MockMvc mockMvc;

    @MockitoBean AdvSheetQueryService advSheetQueryService;
    @MockitoBean AdvRecordCommandService advRecordCommandService;
    @MockitoBean AdvTrackSheetQueryService advTrackSheetQueryService;
    @MockitoBean AdvTrackRecordCommandService advTrackRecordCommandService;

    private static UsernamePasswordAuthenticationToken auth() {
        return AuthFixtures.adminAuth(7L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
    }

    @Nested
    @DisplayName("ATT-41 GET /adv/sheet")
    class Sheet {

        @Test
        @DisplayName("TC-015 주차 조회 응답은 명세의 snake_case 필드이고 submitted_at은 +09:00이 붙은 문자열이다. 미제출이면 submission의 하위 "
                + "필드가 모두 null이다")
        void week() throws Exception {
            BaseSheetResponse.Record record = new BaseSheetResponse.Record(622L, AttendanceRecord.Status.REMOTE,
                    AttendanceRecord.Source.DIRECT, 0L);
            AdvWeekSheetResponse.Team submitted = new AdvWeekSheetResponse.Team(20L, "ADV 1팀", Track.ENGINEERING, 4,
                    new AdvWeekSheetResponse.Session(512L, null),
                    new AdvWeekSheetResponse.Submission(701L, AttendanceSubmission.Status.PENDING, 0L,
                            OffsetDateTime.parse("2026-08-01T21:10:00+09:00")),
                    false, "SUBMISSION_PENDING", true, 1,
                    new AdvWeekSheetResponse.Summary(2, 1, 1, 1,
                            List.of(new BaseSheetResponse.StatusCount(AttendanceRecord.Status.REMOTE, 1))),
                    List.of(new AdvWeekSheetResponse.Member(204L, 4L, "박지훈", null, 27, true, null, record,
                                    AttendanceRecord.Status.REMOTE, false),
                            new AdvWeekSheetResponse.Member(203L, 3L, "이서연", null, 27, false,
                                    LocalDate.of(2026, 8, 5), null,
                                    AttendanceRecord.Status.UNEXCUSED_ABSENCE, true)));
            AdvWeekSheetResponse.Team none = new AdvWeekSheetResponse.Team(21L, "ADV 2팀", Track.ENGINEERING, null,
                    new AdvWeekSheetResponse.Session(null, null),
                    new AdvWeekSheetResponse.Submission(null, null, null, null), true, null, false, 0,
                    new AdvWeekSheetResponse.Summary(0, 0, 0, 0, List.of()), List.of());
            when(advSheetQueryService.getSheet(null, 104L)).thenReturn(new AdvWeekSheetResponse(
                    new BaseSheetResponse.Season(1L, ActivitySeason.Status.ACTIVE),
                    new AdvWeekSheetResponse.Week(104L, 4, SeasonPeriod.Type.VACATION, 4, LocalDate.of(2026, 7, 27),
                            LocalDate.of(2026, 8, 2), false, false, true),
                    4, new AdvWeekSheetResponse.EntryWeek(104L, 4), AdvWeekState.EntryMode.LEADER_SUBMISSION,
                    List.of(AttendanceRecord.Status.PRESENT), List.of(submitted, none)));

            mockMvc.perform(get(SHEET).param("week_id", "104").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("\"submitted_at\":\"2026-08-01T21:10:00+09:00\"")))
                    .andExpect(content().json("""
                            {"status": 200, "data": {
                              "season": {"season_id": 1, "status": "ACTIVE"},
                              "week": {"week_id": 104, "week_no": 4, "period_type": "VACATION", "period_week_no": 4,
                                "start_date": "2026-07-27", "end_date": "2026-08-02", "is_void": false,
                                "is_current": false, "is_closed": true},
                              "adv_leader_entry_from_week_no": 4,
                              "adv_leader_entry_from_week": {"week_id": 104, "week_no": 4},
                              "entry_mode": "LEADER_SUBMISSION",
                              "allowed_statuses": ["PRESENT"],
                              "teams": [
                                {"group_id": 20, "name": "ADV 1팀", "track": "ENGINEERING", "activity_week_no": 4,
                                 "session": {"session_id": 512, "held_on": null},
                                 "submission": {"submission_id": 701, "status": "PENDING", "version": 0,
                                   "submitted_at": "2026-08-01T21:10:00+09:00"},
                                 "can_direct_edit": false, "direct_edit_blocked_reason": "SUBMISSION_PENDING",
                                 "is_team_remote": true, "team_remote_count": 1,
                                 "summary": {"total_count": 2, "recorded_count": 1, "unrecorded_count": 1,
                                   "missing_submission_count": 1, "status_counts": [{"status": "REMOTE", "count": 1}]},
                                 "members": [
                                   {"enrollment_id": 204, "member_id": 4, "name": "박지훈", "name_suffix": null,
                                    "term": 27, "is_on_leave": true, "parallel_quit_on": null,
                                    "record": {"record_id": 622, "status": "REMOTE", "source": "DIRECT",
                                    "version": 0}, "effective_status": "REMOTE", "is_missing_submission": false},
                                   {"enrollment_id": 203, "member_id": 3, "name": "이서연", "name_suffix": null,
                                    "term": 27, "is_on_leave": false, "parallel_quit_on": "2026-08-05", "record": null, "effective_status": "UNEXCUSED_ABSENCE",
                                    "is_missing_submission": true}]},
                                {"group_id": 21, "name": "ADV 2팀", "track": "ENGINEERING", "activity_week_no": null,
                                 "session": {"session_id": null, "held_on": null},
                                 "submission": {"submission_id": null, "status": null, "version": null,
                                   "submitted_at": null},
                                 "can_direct_edit": true, "direct_edit_blocked_reason": null,
                                 "is_team_remote": false, "team_remote_count": 0,
                                 "summary": {"total_count": 0, "recorded_count": 0, "unrecorded_count": 0,
                                   "missing_submission_count": 0, "status_counts": []},
                                 "members": []}]}}
                            """, JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("TC-016 week_id를 생략하면 대시보드를 준다. 응답은 명세의 snake_case 필드이고 version·can_direct_edit이 없다")
        void dashboard() throws Exception {
            when(advSheetQueryService.getSheet(1L, null)).thenReturn(new AdvDashboardResponse(
                    new BaseSheetResponse.Season(1L, ActivitySeason.Status.ACTIVE),
                    List.of(AttendanceRecord.Status.PRESENT),
                    List.of(new AdvDashboardResponse.Week(104L, 4, 4, SeasonPeriod.Type.VACATION, 4,
                            LocalDate.of(2026, 7, 27), LocalDate.of(2026, 8, 2), false, true, false)),
                    List.of(new AdvDashboardResponse.Row(204L, 4L, "박지훈", null, 27, false,
                            LocalDate.of(2026, 8, 5), 20L, "ADV 1팀",
                            Track.ENGINEERING, List.of(new AdvDashboardResponse.Cell(104L, null, null, false,
                            AttendanceSubmission.Status.PENDING))))));

            mockMvc.perform(get(SHEET).param("season_id", "1").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"status": 200, "data": {
                              "season": {"season_id": 1, "status": "ACTIVE"},
                              "allowed_statuses": ["PRESENT"],
                              "weeks": [{"week_id": 104, "week_no": 4, "activity_week_no": 4,
                                "period_type": "VACATION", "period_week_no": 4, "start_date": "2026-07-27",
                                "end_date": "2026-08-02", "is_void": false, "is_closed": true, "is_future": false}],
                              "rows": [{"enrollment_id": 204, "member_id": 4, "name": "박지훈", "name_suffix": null,
                                "term": 27, "is_on_leave": false, "parallel_quit_on": "2026-08-05", "group_id": 20, "group_name": "ADV 1팀", "track": "ENGINEERING",
                                "cells": [{"week_id": 104, "status": null, "effective_status": null,
                                  "is_missing_submission": false, "submission_status": "PENDING"}]}]}}
                            """, JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("TC-017 [예외] 숫자가 아닌 week_id·season_id → 400 INVALID_PARAMETER_TYPE(서비스를 부르지 않음). 둘 다 없으면 서비스의 "
                + "400 INVALID_INPUT_VALUE를 그대로 준다")
        void invalidParameters() throws Exception {
            for (String name : List.of("week_id", "season_id")) {
                mockMvc.perform(get(SHEET).param(name, "x").with(authentication(auth())))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            }
            verifyNoInteractions(advSheetQueryService);

            when(advSheetQueryService.getSheet(null, null))
                    .thenThrow(new CustomException(ErrorCode.INVALID_INPUT_VALUE));
            mockMvc.perform(get(SHEET).with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }
    }

    @Nested
    @DisplayName("ATT-42 PUT /adv/records")
    class Records {

        private static final String CELL =
                "{\"enrollment_id\": 203, \"status\": \"PRESENT\", \"record_id\": null, \"version\": null}";

        private ResultActions perform(String body) throws Exception {
            return mockMvc.perform(put(RECORDS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                    .content(body));
        }

        private static String body(String cell) {
            return "{\"week_id\": 104, \"group_id\": 20, \"cells\": [" + cell + "]}";
        }

        @Test
        @DisplayName("TC-011 [예외] 본문 형식 오류 → 400 INVALID_INPUT_VALUE, 서비스는 부르지 않는다: week_id·group_id·cells·enrollment_id "
                + "누락, 문자열 숫자, enum이 아닌 status, cells의 null 항목, 모르는 필드(track, 셀의 note)")
        void invalidBody() throws Exception {
            for (String body : List.of(
                    "{\"group_id\": 20, \"cells\": [" + CELL + "]}",
                    "{\"week_id\": 104, \"cells\": [" + CELL + "]}",
                    "{\"week_id\": 104, \"group_id\": 20}",
                    "{\"week_id\": \"104\", \"group_id\": 20, \"cells\": [" + CELL + "]}",
                    "{\"week_id\": 104, \"group_id\": \"20\", \"cells\": [" + CELL + "]}",
                    "{\"week_id\": 104, \"group_id\": 20, \"track\": \"ENGINEERING\", \"cells\": [" + CELL + "]}",
                    body("null"),
                    body("{\"status\": \"PRESENT\"}"),
                    body("{\"enrollment_id\": 203, \"status\": \"HERE\"}"),
                    body("{\"enrollment_id\": 203, \"status\": \"PRESENT\", \"note\": \"비고\"}"))) {
                perform(body).andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(advRecordCommandService);
        }

        @Test
        @DisplayName("TC-012 요청 값과 요청 계정 id를 서비스에 넘긴다. 셀의 status 누락과 null은 구분해 넘긴다")
        void binding() throws Exception {
            perform(body("{\"enrollment_id\": 203}, {\"enrollment_id\": 204, \"status\": null, \"reason\": "
                    + "\"중복 입력 정정\", \"record_id\": 622, \"version\": 0}")).andExpect(status().isOk());

            ArgumentCaptor<AdvRecordsRequest> captor = ArgumentCaptor.forClass(AdvRecordsRequest.class);
            verify(advRecordCommandService).save(captor.capture(), eq(7L));
            AdvRecordsRequest request = captor.getValue();
            assertThat(request.getWeekId()).isEqualTo(104L);
            assertThat(request.getGroupId()).isEqualTo(20L);
            assertThat(request.getCells().get(0).getStatus()).isEqualTo(JsonNullable.undefined());
            assertThat(request.getCells().get(1).getStatus()).isEqualTo(JsonNullable.of(null));
            assertThat(request.getCells().get(1).getRecordId()).isEqualTo(JsonNullable.of(622L));
            assertThat(request.getCells().get(1).getVersion()).isEqualTo(JsonNullable.of(0L));
            assertThat(request.getCells().get(1).getReason()).isEqualTo("중복 입력 정정");
        }

        @Test
        @DisplayName("TC-013 응답은 명세의 snake_case 필드다(출석부, 팀 비대면, 집계, 셀 결과)")
        void serialization() throws Exception {
            when(advRecordCommandService.save(any(), eq(7L))).thenReturn(new AdvRecordsResponse(
                    new AdvWeekSheetResponse.Session(512L, null), true,
                    new BaseSheetResponse.Summary(2, 1, 1,
                            List.of(new BaseSheetResponse.StatusCount(AttendanceRecord.Status.REMOTE, 1))),
                    List.of(new BaseRecordsResponse.Result(204L, AttendanceRecordService.Result.UPDATED, null,
                                    new BaseSheetResponse.Record(622L, AttendanceRecord.Status.REMOTE,
                                            AttendanceRecord.Source.DIRECT, 1L)),
                            new BaseRecordsResponse.Result(203L, AttendanceRecordService.Result.INVALID,
                                    "INVALID_INPUT_VALUE", null))));

            perform(body(CELL)).andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"status": 200, "data": {
                              "session": {"session_id": 512, "held_on": null},
                              "is_team_remote": true,
                              "summary": {"total_count": 2, "recorded_count": 1, "unrecorded_count": 1,
                                "status_counts": [{"status": "REMOTE", "count": 1}]},
                              "results": [
                                {"enrollment_id": 204, "result": "UPDATED", "error_code": null,
                                 "record": {"record_id": 622, "status": "REMOTE", "source": "DIRECT", "version": 1}},
                                {"enrollment_id": 203, "result": "INVALID", "error_code": "INVALID_INPUT_VALUE",
                                 "record": null}]}}
                            """, JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("TC-014 [예외] 승인 대기 제출 → 409 SUBMISSION_PENDING, 교착·잠금 대기 시간 초과 → 409 CONCURRENT_REQUEST_CONFLICT")
        void conflict() throws Exception {
            when(advRecordCommandService.save(any(), eq(7L)))
                    .thenThrow(new CustomException(ErrorCode.SUBMISSION_PENDING))
                    .thenThrow(new CannotAcquireLockException("deadlock"));

            perform(body(CELL)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("SUBMISSION_PENDING"))
                    .andExpect(jsonPath("$.message").value("승인 대기 중인 제출이 있습니다. 먼저 검토해 주세요."));
            perform(body(CELL)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("CONCURRENT_REQUEST_CONFLICT"));
        }
    }

    @Nested
    @DisplayName("ATT-85 GET /adv/track-sheet")
    class TrackSheet {

        @Test
        @DisplayName("TC-008 응답은 명세의 snake_case 필드다. 팀이 없는 회원은 group_id·group_name이 null이다")
        void serialization() throws Exception {
            when(advTrackSheetQueryService.getSheet(1L, 101L, Track.ENGINEERING)).thenReturn(new AdvTrackSheetResponse(
                    new BaseSheetResponse.Season(1L, ActivitySeason.Status.ACTIVE), Track.ENGINEERING,
                    List.of(AttendanceRecord.Status.PRESENT),
                    List.of(new AdvTrackSheetResponse.Week(101L, 1, 1, SeasonPeriod.Type.VACATION, 1,
                            LocalDate.of(2026, 7, 6), LocalDate.of(2026, 7, 12), false, false, true,
                            AdvWeekState.EntryMode.DIRECT, true, null, new BaseSheetResponse.Summary(2, 1, 1,
                            List.of(new BaseSheetResponse.StatusCount(AttendanceRecord.Status.REMOTE, 1))))),
                    List.of(new AdvTrackSheetResponse.Row(204L, 4L, "박지훈", null, 27, false, false, null, null, null,
                                    List.of(new AdvTrackSheetResponse.Cell(101L, new BaseSheetResponse.Record(651L,
                                            AttendanceRecord.Status.REMOTE, AttendanceRecord.Source.DIRECT, 0L),
                                            AttendanceRecord.Status.REMOTE, false, null))),
                            new AdvTrackSheetResponse.Row(203L, 3L, "이서연", "B", 27, true, true,
                                    LocalDate.of(2026, 8, 5), 20L, "ADV 1팀", List.of(new AdvTrackSheetResponse.Cell(
                                    101L, null, AttendanceRecord.Status.UNEXCUSED_ABSENCE, true,
                                    AttendanceSubmission.Status.CONFIRMED))))));

            mockMvc.perform(get(TRACK_SHEET).param("season_id", "1").param("week_id", "101")
                            .param("track", "ENGINEERING").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"status": 200, "data": {
                              "season": {"season_id": 1, "status": "ACTIVE"}, "track": "ENGINEERING",
                              "allowed_statuses": ["PRESENT"],
                              "weeks": [{"week_id": 101, "week_no": 1, "activity_week_no": 1,
                                "period_type": "VACATION", "period_week_no": 1, "start_date": "2026-07-06",
                                "end_date": "2026-07-12", "is_void": false, "is_current": false, "is_closed": true,
                                "entry_mode": "DIRECT", "can_edit": true, "edit_blocked_reason": null,
                                "summary": {"total_count": 2, "recorded_count": 1, "unrecorded_count": 1,
                                  "status_counts": [{"status": "REMOTE", "count": 1}]}}],
                              "rows": [
                                {"enrollment_id": 204, "member_id": 4, "name": "박지훈", "name_suffix": null,
                                 "term": 27, "is_parallel": false, "is_on_leave": false, "parallel_quit_on": null,
                                 "group_id": null, "group_name": null,
                                 "cells": [{"week_id": 101, "record": {"record_id": 651, "status": "REMOTE",
                                   "source": "DIRECT", "version": 0}, "effective_status": "REMOTE",
                                   "is_missing_submission": false, "submission_status": null}]},
                                {"enrollment_id": 203, "member_id": 3, "name": "이서연", "name_suffix": "B",
                                 "term": 27, "is_parallel": true, "is_on_leave": true,
                                 "parallel_quit_on": "2026-08-05", "group_id": 20, "group_name": "ADV 1팀",
                                 "cells": [{"week_id": 101, "record": null, "effective_status": "UNEXCUSED_ABSENCE",
                                   "is_missing_submission": true, "submission_status": "CONFIRMED"}]}]}}
                            """, JsonCompareMode.STRICT));
        }

        @Test
        @DisplayName("TC-009 [예외] enum이 아닌 track, 숫자가 아닌 week_id·season_id → 400 INVALID_PARAMETER_TYPE(서비스를 부르지 않음)")
        void invalidParameters() throws Exception {
            for (String query : List.of("track=BACKEND&season_id=1", "track=ENGINEERING&season_id=x",
                    "track=ENGINEERING&week_id=x")) {
                mockMvc.perform(get(TRACK_SHEET + "?" + query).with(authentication(auth())))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            }
            verifyNoInteractions(advTrackSheetQueryService);
        }
    }

    @Nested
    @DisplayName("ATT-86 PUT /adv/track-records")
    class TrackRecords {

        private static final String CELL =
                "{\"enrollment_id\": 203, \"status\": \"PRESENT\", \"record_id\": null, \"version\": null}";

        private ResultActions perform(String body) throws Exception {
            return mockMvc.perform(put(TRACK_RECORDS).with(authentication(auth()))
                    .contentType(MediaType.APPLICATION_JSON).content(body));
        }

        private static String body(String cell) {
            return "{\"week_id\": 101, \"track\": \"ENGINEERING\", \"cells\": [" + cell + "]}";
        }

        @Test
        @DisplayName("TC-008 [예외] 본문 형식 오류 → 400 INVALID_INPUT_VALUE, 서비스는 부르지 않는다: week_id·track·cells 누락, enum이 아닌 "
                + "track, cells의 null 항목, 모르는 필드(group_id)")
        void invalidBody() throws Exception {
            for (String body : List.of(
                    "{\"track\": \"ENGINEERING\", \"cells\": [" + CELL + "]}",
                    "{\"week_id\": 101, \"cells\": [" + CELL + "]}",
                    "{\"week_id\": 101, \"track\": \"ENGINEERING\"}",
                    "{\"week_id\": 101, \"track\": \"BACKEND\", \"cells\": [" + CELL + "]}",
                    "{\"week_id\": 101, \"track\": \"ENGINEERING\", \"group_id\": 20, \"cells\": [" + CELL + "]}",
                    body("null"))) {
                perform(body).andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(advTrackRecordCommandService);
        }

        @Test
        @DisplayName("TC-009 요청 값과 요청 계정 id를 서비스에 넘기고, 응답은 명세의 snake_case 필드(집계, 셀 결과)다")
        void bindingAndSerialization() throws Exception {
            when(advTrackRecordCommandService.save(any(), eq(7L))).thenReturn(new AdvTrackRecordsResponse(
                    new BaseSheetResponse.Summary(2, 1, 1,
                            List.of(new BaseSheetResponse.StatusCount(AttendanceRecord.Status.PRESENT, 1))),
                    List.of(new BaseRecordsResponse.Result(203L, AttendanceRecordService.Result.CREATED, null,
                            new BaseSheetResponse.Record(652L, AttendanceRecord.Status.PRESENT,
                                    AttendanceRecord.Source.DIRECT, 0L)))));

            perform(body(CELL)).andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"status": 200, "data": {
                              "summary": {"total_count": 2, "recorded_count": 1, "unrecorded_count": 1,
                                "status_counts": [{"status": "PRESENT", "count": 1}]},
                              "results": [{"enrollment_id": 203, "result": "CREATED", "error_code": null,
                                "record": {"record_id": 652, "status": "PRESENT", "source": "DIRECT",
                                  "version": 0}}]}}
                            """, JsonCompareMode.STRICT));

            ArgumentCaptor<AdvTrackRecordsRequest> captor = ArgumentCaptor.forClass(AdvTrackRecordsRequest.class);
            verify(advTrackRecordCommandService).save(captor.capture(), eq(7L));
            assertThat(captor.getValue().getWeekId()).isEqualTo(101L);
            assertThat(captor.getValue().getTrack()).isEqualTo(Track.ENGINEERING);
            assertThat(captor.getValue().getCells().get(0).getEnrollmentId()).isEqualTo(203L);
        }

        @Test
        @DisplayName("TC-010 [예외] 팀 입력 주차 → 409 ADV_TEAM_ENTRY_WEEK, 교착·잠금 대기 시간 초과 → 409 CONCURRENT_REQUEST_CONFLICT")
        void conflict() throws Exception {
            when(advTrackRecordCommandService.save(any(), eq(7L)))
                    .thenThrow(new CustomException(ErrorCode.ADV_TEAM_ENTRY_WEEK))
                    .thenThrow(new CannotAcquireLockException("deadlock"));

            perform(body(CELL)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("ADV_TEAM_ENTRY_WEEK"))
                    .andExpect(jsonPath("$.message").value("이 주차는 팀 화면에서 입력합니다."));
            perform(body(CELL)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("CONCURRENT_REQUEST_CONFLICT"));
        }
    }
}
