package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

import java.time.LocalDate;
import java.util.List;

/**
 * 스터디 출결 입력(ATT-50). 바꾼 칸만 보낸다. 셀의 형식과 검증 방식은 BASE 입력(ATT-38)과 같아 {@link BaseRecordsRequest.Cell}을
 * 그대로 쓴다. 증빙 파일은 받지 않는다.
 */
@Getter
public class StudyRecordsRequest extends BaseRequest {

    @NotNull(message = "group_id는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "스터디 그룹 id", example = "22")
    private Long groupId;

    @NotNull(message = "round_no는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "회차 번호. 1부터 계획 회차까지", example = "5")
    private Integer roundNo;

    @NotNull(message = "study_row는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "출결 행. 멘멘은 MENMEN·CHINBA, 일반 스터디는 GENERAL", example = "GENERAL")
    private AttendanceSession.StudyRow studyRow;

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "일반 스터디의 실제 진행일. 처음 입력할 때 필수이고, 정해진 뒤 생략하면 유지한다. 다른 날짜를 보내면 진행일 "
            + "변경이라 기록이 있는 구성원의 칸을 모두 담고 모든 칸에 reason을 보낸다. 멘멘에 보내면 400", nullable = true,
            example = "2026-08-05")
    private LocalDate heldOn;

    @NotNull(message = "cells는 필수입니다.")
    @Valid
    @Schema(description = "바꾼 칸. 1개 이상, 같은 등록 중복 불가")
    private List<BaseRecordsRequest.@NotNull(message = "cells에 null 항목을 넣을 수 없습니다.") Cell> cells;
}
