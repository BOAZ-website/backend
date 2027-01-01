package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService;
import com.boaz.backend.domain.attendance.service.BaseRecordCommandService;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
    @MockitoBean BaseRecordCommandService baseRecordCommandService;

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
            BaseSheetResponse.Row row = new BaseSheetResponse.Row(201L, 1L, "김민수", null, 28, false, true, null, List.of(
                    new BaseSheetResponse.Cell(101L, new BaseSheetResponse.Record(601L, AttendanceRecord.Status.LATE,
                            AttendanceRecord.Source.DIRECT, 1L))));
            BaseSheetResponse.Row empty = new BaseSheetResponse.Row(202L, 2L, "정하늘", null, 28, true, false,
                    LocalDate.of(2026, 7, 20),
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
                    .andExpect(jsonPath("$.data.rows[0].is_on_leave").value(true))
                    .andExpect(jsonPath("$.data.rows[0].parallel_quit_on").value(nullValue()))
                    .andExpect(jsonPath("$.data.rows[0].cells[0].week_id").value(101))
                    .andExpect(jsonPath("$.data.rows[0].cells[0].record.record_id").value(601))
                    .andExpect(jsonPath("$.data.rows[0].cells[0].record.status").value("LATE"))
                    .andExpect(jsonPath("$.data.rows[0].cells[0].record.source").value("DIRECT"))
                    .andExpect(jsonPath("$.data.rows[0].cells[0].record.version").value(1))
                    .andExpect(jsonPath("$.data.rows[1].is_parallel").value(true))
                    .andExpect(jsonPath("$.data.rows[1].is_on_leave").value(false))
                    .andExpect(jsonPath("$.data.rows[1].parallel_quit_on").value("2026-07-20"))
                    .andExpect(jsonPath("$.data.rows[1].cells[0].record").value(nullValue()));
            verify(baseSheetQueryService).getSheet(null, 101L, Track.ENGINEERING);
        }
    }

    @Nested
    @DisplayName("ATT-38 PUT /base/records")
    class Records {

        private static final String RECORDS = "/api/v1/admin/attendance/base/records";

        private void expectBadRequest(String body) throws Exception {
            mockMvc.perform(put(RECORDS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        }

        private static String body(String cell) {
            return "{\"week_id\": 101, \"track\": \"ENGINEERING\", \"cells\": [" + cell + "]}";
        }

        @Test
        @DisplayName("TC-011 [예외] 본문 형식 오류 → 400 INVALID_INPUT_VALUE, 서비스는 부르지 않는다: week_id·track·cells·"
                + "enrollment_id 누락, 문자열 숫자, enum이 아니거나 숫자 순번인 track·status, cells의 null 항목, 모르는 필드(셀의 note 포함)")
        void invalidBody() throws Exception {
            String ok = "{\"enrollment_id\": 201, \"status\": \"PRESENT\", \"record_id\": null, \"version\": null}";
            expectBadRequest("{\"track\": \"ENGINEERING\", \"cells\": [" + ok + "]}");
            expectBadRequest("{\"week_id\": \"101\", \"track\": \"ENGINEERING\", \"cells\": [" + ok + "]}");
            expectBadRequest("{\"week_id\": 101, \"cells\": [" + ok + "]}");
            expectBadRequest("{\"week_id\": 101, \"track\": \"AI\", \"cells\": [" + ok + "]}");
            expectBadRequest("{\"week_id\": 101, \"track\": 2, \"cells\": [" + ok + "]}");
            expectBadRequest("{\"week_id\": 101, \"track\": \"ENGINEERING\"}");
            expectBadRequest(body("null"));
            expectBadRequest(body("{\"status\": \"PRESENT\"}"));
            expectBadRequest(body("{\"enrollment_id\": \"201\", \"status\": \"PRESENT\"}"));
            expectBadRequest(body("{\"enrollment_id\": 201, \"status\": \"PRESENT\", \"record_id\": \"601\", "
                    + "\"version\": 1}"));
            expectBadRequest(body("{\"enrollment_id\": 201, \"status\": \"PRESENT\", \"record_id\": 601, "
                    + "\"version\": \"1\"}"));
            expectBadRequest(body("{\"enrollment_id\": 201, \"status\": \"HERE\"}"));
            expectBadRequest(body("{\"enrollment_id\": 201, \"status\": 0}"));
            expectBadRequest(body("{\"enrollment_id\": 201, \"status\": \"PRESENT\", \"note\": \"비고\"}"));
            expectBadRequest("{\"week_id\": 101, \"track\": \"ENGINEERING\", \"color\": 1, \"cells\": [" + ok + "]}");
            verifyNoInteractions(baseRecordCommandService);
        }

        @Test
        @DisplayName("TC-012 status·record_id·version 누락은 400이 아니라 서비스로 넘겨 셀 INVALID로 판정하게 하고(undefined), "
                + "세 필드의 null은 null로 넘긴다(누락과 구분). 빈 cells는 서비스가 400으로 거부한다. 요청 계정 id를 넘긴다")
        void binding() throws Exception {
            when(baseRecordCommandService.save(any(), eq(7L))).thenReturn(null);

            mockMvc.perform(put(RECORDS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"week_id\": 101, \"track\": \"ENGINEERING\", \"cells\": ["
                                    + "{\"enrollment_id\": 201, \"reason\": \"지각 사유 증빙\"},"
                                    + "{\"enrollment_id\": 202, \"status\": null, \"record_id\": 602, \"version\": 0},"
                                    + "{\"enrollment_id\": 203, \"status\": \"LATE\", \"record_id\": null, "
                                    + "\"version\": null},"
                                    + "{\"enrollment_id\": 204, \"status\": \"LATE\", \"version\": null},"
                                    + "{\"enrollment_id\": 205, \"status\": \"LATE\", \"record_id\": 605}]}"))
                    .andExpect(status().isOk());

            ArgumentCaptor<BaseRecordsRequest> captor = ArgumentCaptor.forClass(BaseRecordsRequest.class);
            verify(baseRecordCommandService).save(captor.capture(), eq(7L));
            BaseRecordsRequest request = captor.getValue();
            assertThat(request.getWeekId()).isEqualTo(101L);
            assertThat(request.getTrack()).isEqualTo(Track.ENGINEERING);
            List<BaseRecordsRequest.Cell> cells = request.getCells();
            assertThat(cells.get(0).getStatus()).isEqualTo(JsonNullable.undefined());
            assertThat(cells.get(0).getRecordId()).isEqualTo(JsonNullable.undefined());
            assertThat(cells.get(0).getVersion()).isEqualTo(JsonNullable.undefined());
            assertThat(cells.get(0).getReason()).isEqualTo("지각 사유 증빙");
            assertThat(cells.get(1).getStatus()).isEqualTo(JsonNullable.of(null));
            assertThat(cells.get(1).getRecordId()).isEqualTo(JsonNullable.of(602L));
            assertThat(cells.get(1).getVersion()).isEqualTo(JsonNullable.of(0L));
            assertThat(cells.get(2).getStatus()).isEqualTo(JsonNullable.of(AttendanceRecord.Status.LATE));
            assertThat(cells.get(2).getRecordId()).isEqualTo(JsonNullable.of(null));
            assertThat(cells.get(2).getVersion()).isEqualTo(JsonNullable.of(null));
            assertThat(cells.get(3).getRecordId()).isEqualTo(JsonNullable.undefined());
            assertThat(cells.get(3).getVersion()).isEqualTo(JsonNullable.of(null));
            assertThat(cells.get(4).getRecordId()).isEqualTo(JsonNullable.of(605L));
            assertThat(cells.get(4).getVersion()).isEqualTo(JsonNullable.undefined());

            mockMvc.perform(put(RECORDS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"week_id\": 101, \"track\": \"ENGINEERING\", \"cells\": []}"))
                    .andExpect(status().isOk());
            verify(baseRecordCommandService, times(2)).save(any(), eq(7L));
        }

        @Test
        @DisplayName("TC-013 응답은 명세의 snake_case 필드다(셀 결과, 오류 코드, 최신 기록, 집계)")
        void serialization() throws Exception {
            when(baseRecordCommandService.save(any(), eq(7L))).thenReturn(new BaseRecordsResponse(
                    new BaseRecordsResponse.Session(501L, LocalDate.of(2026, 7, 8)),
                    new BaseSheetResponse.Summary(2, 1, 1,
                            List.of(new BaseSheetResponse.StatusCount(AttendanceRecord.Status.PRESENT, 1))),
                    List.of(new BaseRecordsResponse.Result(201L, AttendanceRecordService.Result.UPDATED, null,
                                    new BaseSheetResponse.Record(601L, AttendanceRecord.Status.PRESENT,
                                            AttendanceRecord.Source.DIRECT, 2L)),
                            new BaseRecordsResponse.Result(202L, AttendanceRecordService.Result.CONFLICT,
                                    "OPTIMISTIC_LOCK_CONFLICT", null))));

            mockMvc.perform(put(RECORDS).with(authentication(auth())).contentType(MediaType.APPLICATION_JSON)
                            .content(body("{\"enrollment_id\": 201, \"status\": \"PRESENT\", \"record_id\": 601, "
                                    + "\"version\": 1, \"reason\": \"지각 사유 증빙 확인\"}")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.session.session_id").value(501))
                    .andExpect(jsonPath("$.data.session.held_on").value("2026-07-08"))
                    .andExpect(jsonPath("$.data.summary.total_count").value(2))
                    .andExpect(jsonPath("$.data.summary.recorded_count").value(1))
                    .andExpect(jsonPath("$.data.summary.unrecorded_count").value(1))
                    .andExpect(jsonPath("$.data.summary.status_counts[0].status").value("PRESENT"))
                    .andExpect(jsonPath("$.data.summary.status_counts[0].count").value(1))
                    .andExpect(jsonPath("$.data.results[0].enrollment_id").value(201))
                    .andExpect(jsonPath("$.data.results[0].result").value("UPDATED"))
                    .andExpect(jsonPath("$.data.results[0].error_code").value(nullValue()))
                    .andExpect(jsonPath("$.data.results[0].record.record_id").value(601))
                    .andExpect(jsonPath("$.data.results[0].record.status").value("PRESENT"))
                    .andExpect(jsonPath("$.data.results[0].record.source").value("DIRECT"))
                    .andExpect(jsonPath("$.data.results[0].record.version").value(2))
                    .andExpect(jsonPath("$.data.results[1].result").value("CONFLICT"))
                    .andExpect(jsonPath("$.data.results[1].error_code").value("OPTIMISTIC_LOCK_CONFLICT"))
                    .andExpect(jsonPath("$.data.results[1].record").value(nullValue()));
        }
    }
}
