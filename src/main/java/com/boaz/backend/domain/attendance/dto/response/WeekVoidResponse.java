package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/** 주차 휴강 설정·해제(ATT-09). */
public record WeekVoidResponse(
        @Schema(description = "공통 주차 id", example = "112") Long weekId,
        @Schema(description = "공통 주차 번호", example = "12") Integer weekNo,
        @Schema(description = "소속 기간", example = "SEMESTER") SeasonPeriod.Type periodType,
        @Schema(description = "기간 안 주차 번호", example = "5") Integer periodWeekNo,
        @Schema(description = "주차 시작일", example = "2026-09-28") LocalDate startDate,
        @Schema(description = "주차 종료일", example = "2026-10-04") LocalDate endDate,
        @Schema(description = "처리 뒤 상태. dry_run이면 요청한 목표 상태") boolean isVoid,
        @Schema(description = "실제로 바뀌었는지(dry_run이면 바뀔 예정인지)") boolean changed,
        @Schema(description = "저장하지 않은 계산인지") boolean dryRun,
        @Schema(description = "이 주차에 걸린 데이터 건수. 기록은 지우지 않는다") Impact impact
) {

    public record Impact(
            @Schema(description = "이 주차의 BASE·ADV 출석부 수", example = "3") Integer sessionCount,
            @Schema(description = "위 출석부의 출결 기록 수", example = "12") Integer recordCount,
            @Schema(description = "이 주차 PENDING 제출 수. 제출 테이블이 아직 없어 0", example = "0")
            Integer pendingSubmissionCount,
            @Schema(description = "이 주차 CONFIRMED 제출 수. 제출 테이블이 아직 없어 0", example = "0")
            Integer confirmedSubmissionCount,
            @Schema(description = "진행일이 이 주차 안인 스터디 회차 수. 회차 테이블이 아직 없어 0", example = "0")
            Integer studyRoundCount
    ) {
    }
}
