package com.boaz.backend.domain.attendance.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** ADV 출결 입력 결과(ATT-42). 셀 충돌·검증 실패가 있어도 HTTP 200이고, 셀마다 {@code results}로 알린다. */
public record AdvRecordsResponse(
        @Schema(description = "팀·주차 출석부(없었으면 이번에 만듦)") AdvWeekSheetResponse.Session session,
        @Schema(description = "저장 뒤 팀 비대면 여부(REMOTE 기록이 한 명 이상)") boolean isTeamRemote,
        @Schema(description = "저장 뒤 팀원 기준 집계") BaseSheetResponse.Summary summary,
        @Schema(description = "셀별 결과. 요청 cells 순서") List<BaseRecordsResponse.Result> results
) {
}
