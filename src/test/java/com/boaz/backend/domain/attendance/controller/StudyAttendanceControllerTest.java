package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.StudyRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyRoundsResponse;
import com.boaz.backend.domain.attendance.dto.response.StudySheetResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService;
import com.boaz.backend.domain.attendance.service.StudyDisplayStatus;
import com.boaz.backend.domain.attendance.service.StudyRecordCommandService;
import com.boaz.backend.domain.attendance.service.StudyResult;
import com.boaz.backend.domain.attendance.service.StudySheetQueryService;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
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
    value = StudyAttendanceController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
@DisplayName("스터디 출결 컨트롤러")
class StudyAttendanceControllerTest {

    private static final String BASE = "/api/v1/admin/attendance/study";

    @Autowired MockMvc mockMvc;

    @MockitoBean StudySheetQueryService studySheetQueryService;
    @MockitoBean StudyRecordCommandService studyRecordCommandService;

    private static UsernamePasswordAuthenticationToken auth() {
        return AuthFixtures.adminAuth(1L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
    }

    private static final StudyRoundsResponse.RoundWeek WEEK = new StudyRoundsResponse.RoundWeek(103L, 3, 1);

    @Test
    @DisplayName("ATT-49 TC-003 200과 snake_case 응답. 미제출의 제출 값은 null로 내려간다")
    void rounds() throws Exception {
        when(studySheetQueryService.getRounds(22L)).thenReturn(new StudyRoundsResponse(22L,
                ActivityGroup.StudyKind.GENERAL, SeasonPeriod.Type.VACATION, new StudyRoundsResponse.Summary(9, 1),
                List.of(new StudyRoundsResponse.Round(1, 551L, LocalDate.of(2026, 7, 22), WEEK, true,
                        StudyDisplayStatus.CONFIRMED, new StudyRoundsResponse.RoundSubmission(704L,
                        AttendanceSubmission.Status.CONFIRMED, 1L)),
                        new StudyRoundsResponse.Round(2, null, null, null, false, StudyDisplayStatus.PLANNED,
                                new StudyRoundsResponse.RoundSubmission(null, null, null)))));

        mockMvc.perform(get(BASE + "/groups/22/rounds").with(authentication(auth())))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"status": 200, "data": {"group_id": 22, "study_kind": "GENERAL", "period_type": "VACATION",
                          "summary": {"planned_sessions": 9, "confirmed_round_count": 1},
                          "rounds": [
                            {"round_no": 1, "study_round_id": 551, "held_on": "2026-07-22",
                             "week": {"week_id": 103, "week_no": 3, "activity_week_no": 1}, "is_closed": true,
                             "display_status": "CONFIRMED",
                             "submission": {"submission_id": 704, "status": "CONFIRMED", "version": 1}},
                            {"round_no": 2, "study_round_id": null, "held_on": null, "week": null, "is_closed": false,
                             "display_status": "PLANNED",
                             "submission": {"submission_id": null, "status": null, "version": null}}]}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("ATT-48 TC-005 200과 snake_case 응답")
    void sheet() throws Exception {
        when(studySheetQueryService.getSheet(21L)).thenReturn(new StudySheetResponse(
                new StudySheetResponse.Group(21L, "멘멘 스터디 A", ActivityGroup.StudyKind.MENMEN, Track.ENGINEERING,
                        SeasonPeriod.Type.VACATION, new GroupResponse.FirstWeek(103L, 3), ActivitySeason.Status.ACTIVE),
                List.of(AttendanceRecord.Status.PRESENT, AttendanceRecord.Status.ABSENT_STUDY),
                new StudySheetResponse.Summary(7, 7, 1),
                List.of(new StudySheetResponse.Member(201L, 1L, "김민수", null, 28, MemberEnrollment.SeasonRole.BASE,
                        List.of(StudyRow.MENMEN, StudyRow.CHINBA), 1, 1, 1, 14.29, StudyResult.FAIL)),
                List.of(new StudySheetResponse.Round(1, 561L, LocalDate.of(2026, 7, 22), WEEK, true, true,
                        StudyDisplayStatus.PENDING, new StudyRoundsResponse.RoundSubmission(711L,
                        AttendanceSubmission.Status.PENDING, 1L),
                        List.of(new StudySheetResponse.Cell(201L, StudyRow.MENMEN, 541L, new BaseSheetResponse.Record(631L,
                                AttendanceRecord.Status.PRESENT, AttendanceRecord.Source.SUBMISSION, 0L), null,
                                AttendanceRecord.Status.PRESENT, false)))),
                List.of(new StudySheetResponse.PendingSubmission(711L, 1, new SubmissionDetailResponse.Account(901L,
                        "박지훈"), OffsetDateTime.parse("2026-07-22T21:00:00+09:00"), 1L))));

        mockMvc.perform(get(BASE + "/groups/21/sheet").with(authentication(auth())))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"status": 200, "data": {
                          "group": {"group_id": 21, "name": "멘멘 스터디 A", "study_kind": "MENMEN", "track": "ENGINEERING",
                            "period_type": "VACATION", "activity_first_week": {"week_id": 103, "week_no": 3},
                            "season_status": "ACTIVE"},
                          "allowed_statuses": ["PRESENT", "ABSENT_STUDY"],
                          "summary": {"planned_sessions": 7, "evaluation_count": 7, "confirmed_round_count": 1},
                          "members": [{"enrollment_id": 201, "member_id": 1, "name": "김민수", "name_suffix": null,
                            "term": 28, "season_role": "BASE", "study_rows": ["MENMEN", "CHINBA"], "present_count": 1,
                            "absent_count": 1, "missing_submission_count": 1, "attendance_rate": 14.29,
                            "study_result": "FAIL"}],
                          "rounds": [{"round_no": 1, "study_round_id": 561, "held_on": "2026-07-22",
                            "week": {"week_id": 103, "week_no": 3, "activity_week_no": 1}, "can_direct_edit": true,
                            "is_closed": true, "display_status": "PENDING",
                            "submission": {"submission_id": 711, "status": "PENDING", "version": 1},
                            "cells": [{"enrollment_id": 201, "study_row": "MENMEN", "session_id": 541,
                              "record": {"record_id": 631, "status": "PRESENT", "source": "SUBMISSION", "version": 0},
                              "reason": null, "effective_status": "PRESENT", "is_missing_submission": false}]}],
                          "pending_submissions": [{"submission_id": 711, "round_no": 1,
                            "submitted_by": {"admin_id": 901, "name": "박지훈"},
                            "submitted_at": "2026-07-22T21:00:00+09:00", "version": 1}]}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("ATT-48 TC-006 [예외] 숫자가 아닌 groupId → 400, 서비스의 404는 그대로 내려간다")
    void errors() throws Exception {
        when(studySheetQueryService.getSheet(9L)).thenThrow(new CustomException(ErrorCode.GROUP_NOT_FOUND));

        mockMvc.perform(get(BASE + "/groups/x/sheet").with(authentication(auth())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
        mockMvc.perform(get(BASE + "/groups/9/sheet").with(authentication(auth())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error_code").value("GROUP_NOT_FOUND"));
    }

    private static final String CELL =
            "{\"enrollment_id\": 204, \"status\": \"PRESENT\", \"record_id\": null, \"version\": null}";

    private ResultActions save(String body) throws Exception {
        return mockMvc.perform(put(BASE + "/records").with(authentication(auth()))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String body(String fields) {
        return "{\"group_id\": 22, \"round_no\": 5, \"study_row\": \"GENERAL\", " + fields + "}";
    }

    @Test
    @DisplayName("ATT-50 TC-012 요청 값과 요청 계정 id를 넘기고 응답은 snake_case다. held_on을 빼면 null로 넘긴다")
    void saveRecords() throws Exception {
        when(studyRecordCommandService.save(any(), eq(1L))).thenReturn(new StudyRecordsResponse(
                new StudyRecordsResponse.Round(555L, 5, LocalDate.of(2026, 8, 5)),
                new StudyRecordsResponse.Session(535L, StudyRow.GENERAL), true, 1, 1,
                List.of(new BaseRecordsResponse.Result(204L, AttendanceRecordService.Result.CREATED, null,
                        new BaseSheetResponse.Record(641L, AttendanceRecord.Status.PRESENT,
                                AttendanceRecord.Source.DIRECT, 0L)))));

        save(body("\"held_on\": \"2026-08-05\", \"cells\": [" + CELL + "]")).andExpect(status().isOk())
                .andExpect(content().json("""
                        {"status": 200, "data": {
                          "study_round": {"study_round_id": 555, "round_no": 5, "held_on": "2026-08-05"},
                          "session": {"session_id": 535, "study_row": "GENERAL"},
                          "is_direct_completed": true, "required_count": 1, "recorded_count": 1,
                          "results": [{"enrollment_id": 204, "result": "CREATED", "error_code": null,
                            "record": {"record_id": 641, "status": "PRESENT", "source": "DIRECT", "version": 0}}]}}
                        """, JsonCompareMode.STRICT));
        save(body("\"cells\": [" + CELL + "]")).andExpect(status().isOk());

        ArgumentCaptor<StudyRecordsRequest> captor = ArgumentCaptor.forClass(StudyRecordsRequest.class);
        verify(studyRecordCommandService, times(2)).save(captor.capture(), eq(1L));
        StudyRecordsRequest request = captor.getAllValues().getFirst();
        assertThat(request.getGroupId()).isEqualTo(22L);
        assertThat(request.getRoundNo()).isEqualTo(5);
        assertThat(request.getStudyRow()).isEqualTo(StudyRow.GENERAL);
        assertThat(request.getHeldOn()).isEqualTo(LocalDate.of(2026, 8, 5));
        assertThat(request.getCells().getFirst().getEnrollmentId()).isEqualTo(204L);
        assertThat(captor.getAllValues().getLast().getHeldOn()).isNull();
    }

    @Test
    @DisplayName("ATT-50 TC-013 [예외] 본문 형식 오류 → 400 INVALID_INPUT_VALUE, 서비스는 부르지 않는다: 필수 필드 누락, 문자열 숫자, "
            + "enum·날짜가 아닌 값, cells의 null 항목, 모르는 필드")
    void invalidRecordsBody() throws Exception {
        String cells = "\"cells\": [" + CELL + "]";
        for (String body : List.of(
                "{\"round_no\": 5, \"study_row\": \"GENERAL\", " + cells + "}",
                "{\"group_id\": 22, \"study_row\": \"GENERAL\", " + cells + "}",
                "{\"group_id\": 22, \"round_no\": 5, " + cells + "}",
                "{\"group_id\": 22, \"round_no\": \"5\", \"study_row\": \"GENERAL\", " + cells + "}",
                "{\"group_id\": 22, \"round_no\": 5, \"study_row\": \"BASE\", " + cells + "}",
                body("\"held_on\": \"2026-08-32\", " + cells),
                body("\"held_on\": \"2026-08-05\""),
                body("\"cells\": [null]"),
                body("\"held_on_reason\": \"정정\", " + cells))) {
            save(body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }
        verifyNoInteractions(studyRecordCommandService);
    }

    @Test
    @DisplayName("ATT-50 TC-014 [예외] 같은 날 제한 → 409, 교착·잠금 대기 시간 초과 → 409 CONCURRENT_REQUEST_CONFLICT")
    void recordsConflict() throws Exception {
        when(studyRecordCommandService.save(any(), eq(1L)))
                .thenThrow(new CustomException(ErrorCode.STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED))
                .thenThrow(new CannotAcquireLockException("deadlock"));

        save(body("\"cells\": [" + CELL + "]")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error_code").value("STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED"));
        save(body("\"cells\": [" + CELL + "]")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error_code").value("CONCURRENT_REQUEST_CONFLICT"));
    }
}
