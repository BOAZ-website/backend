package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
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
import com.boaz.backend.domain.attendance.service.StudyDisplayStatus;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
}
