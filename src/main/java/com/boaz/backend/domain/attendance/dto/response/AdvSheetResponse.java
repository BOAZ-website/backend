package com.boaz.backend.domain.attendance.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/** ADV 출석부(ATT-41). {@code week_id}를 보내면 주차 하나, 생략하면 반기 전체 주차 대시보드다. */
@Schema(oneOf = {AdvWeekSheetResponse.class, AdvDashboardResponse.class})
public sealed interface AdvSheetResponse permits AdvWeekSheetResponse, AdvDashboardResponse {
}
