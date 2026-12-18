package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDate;

/** 방학·학기 기간 하나(ATT-82·03·04). 요일·순서·겹침은 주차 계산기({@code SeasonSchedule})가 검사한다. */
@Getter
public class SeasonPeriodItem extends BaseRequest {

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "기간 종류", example = "VACATION")
    private SeasonPeriod.Type periodType;

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "기간 시작일. 월요일", example = "2026-07-06")
    private LocalDate startDate;

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "기간 종료일. 일요일", example = "2026-08-23")
    private LocalDate endDate;
}
