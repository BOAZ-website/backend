package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.BaseSheetQueryService;
import com.boaz.backend.global.common.enums.Track;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 요청 바인딩과 응답 필드 이름(snake_case)을 본다. 권한은 권한 격자 테스트가 본다. */
@ActiveProfiles("test")
@WebMvcTest(
    value = BaseAttendanceController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
@DisplayName("BASE 출결 컨트롤러")
class BaseAttendanceControllerTest {

    private static final String SHEET = "/api/v1/admin/attendance/base/sheet";

    @Autowired MockMvc mockMvc;

    @MockitoBean BaseSheetQueryService baseSheetQueryService;

    private static UsernamePasswordAuthenticationToken auth() {
        return AuthFixtures.adminAuth(7L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
    }

    @Nested
    @DisplayName("ATT-37 GET /base/sheet")
    class Sheet {

        @Test
        @DisplayName("TC-018 [예외] track=ALL은 enum 변환을 통과해 서비스로 가고, 서비스의 400 INVALID_TRACK_SELECTION을 그대로 준다")
        void trackAll() throws Exception {
            when(baseSheetQueryService.getSheet(1L, null, Track.ALL))
                    .thenThrow(new CustomException(ErrorCode.INVALID_TRACK_SELECTION));

            mockMvc.perform(get(SHEET).param("season_id", "1").param("track", "ALL").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_TRACK_SELECTION"));
        }

        @Test
        @DisplayName("TC-019 [예외] track이 enum이 아니면 400 INVALID_PARAMETER_TYPE, 없으면 400 MISSING_PARAMETER. "
                + "season_id·week_id가 숫자가 아니면 400 INVALID_PARAMETER_TYPE. 서비스는 부르지 않는다")
        void invalidParameters() throws Exception {
            mockMvc.perform(get(SHEET).param("season_id", "1").param("track", "AI").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"))
                    .andExpect(jsonPath("$.message").value("파라미터 'track'의 값이 올바르지 않습니다."));
            mockMvc.perform(get(SHEET).param("season_id", "1").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("MISSING_PARAMETER"));
            mockMvc.perform(get(SHEET).param("week_id", "x").param("track", "ENGINEERING")
                            .with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            mockMvc.perform(get(SHEET).param("season_id", "x").param("track", "ENGINEERING")
                            .with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            verifyNoInteractions(baseSheetQueryService);
        }

        @Test
        @DisplayName("TC-020 season_id·week_id·track을 서비스에 넘기고(생략한 값은 null) 응답은 명세의 snake_case 필드")
        void serialization() throws Exception {
            BaseSheetResponse.Week week = new BaseSheetResponse.Week(101L, 1, 1, SeasonPeriod.Type.VACATION, 1,
                    LocalDate.of(2026, 7, 6), LocalDate.of(2026, 7, 12), false, false, true,
                    new BaseSheetResponse.Session(501L, LocalDate.of(2026, 7, 8)), true, null,
                    new BaseSheetResponse.Summary(2, 1, 1,
                            List.of(new BaseSheetResponse.StatusCount(AttendanceRecord.Status.LATE, 1))));
            BaseSheetResponse.Row row = new BaseSheetResponse.Row(201L, 1L, "김민수", null, 28, false, List.of(
                    new BaseSheetResponse.Cell(101L, new BaseSheetResponse.Record(601L, AttendanceRecord.Status.LATE,
                            AttendanceRecord.Source.DIRECT, 1L))));
            BaseSheetResponse.Row empty = new BaseSheetResponse.Row(202L, 2L, "정하늘", null, 28, true,
                    List.of(new BaseSheetResponse.Cell(101L, null)));
            when(baseSheetQueryService.getSheet(isNull(), eq(101L),
                    eq(Track.ENGINEERING))).thenReturn(new BaseSheetResponse(
                    new BaseSheetResponse.Season(1L, ActivitySeason.Status.ACTIVE), Track.ENGINEERING,
                    List.of(AttendanceRecord.Status.PRESENT, AttendanceRecord.Status.LATE), List.of(week),
                    List.of(row, empty)));

            mockMvc.perform(get(SHEET).param("week_id", "101").param("track", "ENGINEERING")
                            .with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.season.season_id").value(1))
                    .andExpect(jsonPath("$.data.season.status").value("ACTIVE"))
                    .andExpect(jsonPath("$.data.track").value("ENGINEERING"))
                    .andExpect(jsonPath("$.data.allowed_statuses[1]").value("LATE"))
                    .andExpect(jsonPath("$.data.weeks[0].week_id").value(101))
                    .andExpect(jsonPath("$.data.weeks[0].week_no").value(1))
                    .andExpect(jsonPath("$.data.weeks[0].activity_week_no").value(1))
                    .andExpect(jsonPath("$.data.weeks[0].period_type").value("VACATION"))
                    .andExpect(jsonPath("$.data.weeks[0].period_week_no").value(1))
                    .andExpect(jsonPath("$.data.weeks[0].start_date").value("2026-07-06"))
                    .andExpect(jsonPath("$.data.weeks[0].end_date").value("2026-07-12"))
                    .andExpect(jsonPath("$.data.weeks[0].is_void").value(false))
                    .andExpect(jsonPath("$.data.weeks[0].is_current").value(false))
                    .andExpect(jsonPath("$.data.weeks[0].is_closed").value(true))
                    .andExpect(jsonPath("$.data.weeks[0].session.session_id").value(501))
                    .andExpect(jsonPath("$.data.weeks[0].session.held_on").value("2026-07-08"))
                    .andExpect(jsonPath("$.data.weeks[0].can_edit").value(true))
                    .andExpect(jsonPath("$.data.weeks[0].edit_blocked_reason").value(nullValue()))
                    .andExpect(jsonPath("$.data.weeks[0].summary.total_count").value(2))
                    .andExpect(jsonPath("$.data.weeks[0].summary.recorded_count").value(1))
                    .andExpect(jsonPath("$.data.weeks[0].summary.unrecorded_count").value(1))
                    .andExpect(jsonPath("$.data.weeks[0].summary.status_counts[0].status").value("LATE"))
                    .andExpect(jsonPath("$.data.weeks[0].summary.status_counts[0].count").value(1))
                    .andExpect(jsonPath("$.data.rows[0].enrollment_id").value(201))
                    .andExpect(jsonPath("$.data.rows[0].member_id").value(1))
                    .andExpect(jsonPath("$.data.rows[0].name").value("김민수"))
                    .andExpect(jsonPath("$.data.rows[0].name_suffix").value(nullValue()))
                    .andExpect(jsonPath("$.data.rows[0].term").value(28))
                    .andExpect(jsonPath("$.data.rows[0].is_parallel").value(false))
                    .andExpect(jsonPath("$.data.rows[0].cells[0].week_id").value(101))
                    .andExpect(jsonPath("$.data.rows[0].cells[0].record.record_id").value(601))
                    .andExpect(jsonPath("$.data.rows[0].cells[0].record.status").value("LATE"))
                    .andExpect(jsonPath("$.data.rows[0].cells[0].record.source").value("DIRECT"))
                    .andExpect(jsonPath("$.data.rows[0].cells[0].record.version").value(1))
                    .andExpect(jsonPath("$.data.rows[1].is_parallel").value(true))
                    .andExpect(jsonPath("$.data.rows[1].cells[0].record").value(nullValue()));
            verify(baseSheetQueryService).getSheet(null, 101L, Track.ENGINEERING);
        }
    }
}
