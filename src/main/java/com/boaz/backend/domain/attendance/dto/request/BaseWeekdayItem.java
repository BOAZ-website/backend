package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.global.common.BaseRequest;
import com.boaz.backend.global.common.enums.Track;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.DayOfWeek;

/** BASE 부문별 활동 요일 하나(ATT-82·03·04). 세 부문을 한 번씩 보내는지는 서비스가 검사한다. */
@Getter
public class BaseWeekdayItem extends BaseRequest {

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "BASE 부문", example = "VISUALIZATION")
    private Track track;

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "활동 요일", example = "MONDAY")
    private DayOfWeek dayOfWeek;
}
