package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import org.openapitools.jackson.nullable.JsonNullable;

import java.time.LocalDate;
import java.util.List;

/**
 * HOST 스터디 회차 제출(ATT-71)의 {@code data} 파트. 회차 번호는 경로로만 받는다. {@code version}은 필수(null 허용)라, 필드를 뺀 것과
 * {@code null}을 보낸 것을 구분하려고 {@link JsonNullable}로 받는다.
 */
@Getter
public class StudyLeaderSubmissionRequest extends BaseRequest {

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "조회한 제출 version. 첫 제출은 null. 필드를 빼면 400", nullable = true, example = "0")
    private JsonNullable<Long> version = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "실제 진행일. 일반 스터디는 필수. 멘멘은 서버가 정하므로 보내면 400", nullable = true,
            example = "2026-07-31")
    private LocalDate heldOn;

    @NotNull(message = "items는 필수입니다.")
    @Valid
    @Schema(description = "현재 구성원 전원의 출결 행별 항목. 같은 등록·출결 행 중복 불가")
    private List<@NotNull(message = "items에 null 항목을 넣을 수 없습니다.") Item> items;

    @Getter
    @Schema(name = "StudyLeaderSubmissionItem")
    public static class Item extends BaseRequest {

        @NotNull(message = "enrollment_id는 필수입니다.")
        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "현재 구성원의 등록 id", example = "204")
        private Long enrollmentId;

        @NotNull(message = "study_row는 필수입니다.")
        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "출결 행. 멘멘은 MENMEN·CHINBA, 일반 스터디는 GENERAL", example = "GENERAL")
        private AttendanceSession.StudyRow studyRow;

        @NotNull(message = "status는 필수입니다.")
        @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
        @Schema(description = "출결 상태. PRESENT 또는 ABSENT_STUDY", example = "PRESENT")
        private AttendanceRecord.Status status;
    }
}
