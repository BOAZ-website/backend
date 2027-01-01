package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** 스터디 출결 입력 응답(ATT-50). 저장한 칸이 없으면 회차와 출석부를 만들지 않아 두 id가 null일 수 있다. */
public record StudyRecordsResponse(
        @Schema(description = "만들거나 다시 쓴 회차") Round studyRound,
        @Schema(description = "이 출결 행의 출석부") Session session,
        @Schema(description = "판정 행(멘멘은 MENMEN, 일반은 GENERAL)이 현재 구성원 전원에게 채워졌는지") boolean isDirectCompleted,
        @Schema(description = "현재 구성원 수", example = "1") int requiredCount,
        @Schema(description = "그중 판정 행에 기록이 있는 인원", example = "1") int recordedCount,
        @Schema(description = "셀별 결과. 요청 cells 순서") List<BaseRecordsResponse.Result> results
) {

    @Schema(name = "StudyRecordsRound")
    public record Round(
            @Schema(description = "회차 행 id. 저장한 칸이 없어 만들지 않았으면 null", nullable = true, example = "555")
            Long studyRoundId,
            @Schema(description = "회차 번호", example = "5") int roundNo,
            @Schema(description = "진행일. 회차 행이 없는 일반 스터디면 null", nullable = true, example = "2026-08-05")
            LocalDate heldOn
    ) {
    }

    @Schema(name = "StudyRecordsSession")
    public record Session(
            @Schema(description = "출석부 id. 저장한 칸이 없어 만들지 않았으면 null", nullable = true, example = "535")
            Long sessionId,
            @Schema(description = "출결 행", example = "GENERAL") AttendanceSession.StudyRow studyRow
    ) {
    }
}
