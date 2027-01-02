package com.boaz.backend.domain.attendance.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** ADV 부문 출결 입력 결과(ATT-86). 셀 충돌·검증 실패가 있어도 HTTP 200이고, 셀마다 {@code results}로 알린다. */
public record AdvTrackRecordsResponse(
        @Schema(description = "저장 뒤 이 주차·부문의 명단 기준 집계") BaseSheetResponse.Summary summary,
        @Schema(description = "셀별 결과. 요청 cells 순서") List<BaseRecordsResponse.Result> results
) {
}
