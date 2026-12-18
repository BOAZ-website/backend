package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import org.openapitools.jackson.nullable.JsonNullable;

import java.time.LocalDate;
import java.util.List;

/**
 * 반기 수정(ATT-04). 생략한 필드는 유지한다. {@code adv_leader_entry_from_week_no}에 null을 보내면 지정을 해제한다.
 * 나머지 필드에 보낸 null은 서비스에서 400으로 거부한다. {@code base_term}·{@code adv_term}은 받지 않는다(DTO에 없는 필드라 400).
 */
@Getter
public class SeasonUpdateRequest extends BaseRequest {

    @Pattern(regexp = SeasonSettingRequest.NAME_PATTERN, message = "name은 YY-N 형식이어야 합니다.")
    @Schema(description = "반기 이름. YY-N. 생략=유지, null 불가", example = "26-2")
    private JsonNullable<String> name = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "H1, H2. 수정 뒤 name의 N과 같아야 함. 생략=유지, null 불가", example = "H2")
    private JsonNullable<ActivitySeason.Half> half = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "BASE 1주차 시작일. 생략=유지, null 불가", example = "2026-07-09")
    private JsonNullable<LocalDate> baseStartOn = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "ADV 1주차 시작일. 생략=유지, null 불가", example = "2026-07-09")
    private JsonNullable<LocalDate> advStartOn = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "방학 스터디 1주차 시작일. 생략=유지, null 불가", example = "2026-07-20")
    private JsonNullable<LocalDate> vacationStudyStartOn = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "학기 스터디 1주차 시작일. 생략=유지, null 불가", example = "2026-09-07")
    private JsonNullable<LocalDate> semesterStudyStartOn = JsonNullable.undefined();

    @Schema(description = "BASE 부문별 활동 요일. 보내면 세 부문 모두 보내고 통째로 바꾼다. 생략=유지, null 불가")
    private JsonNullable<List<BaseWeekdayItem>> baseWeekdays = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "ADV 리더 입력 시작 주차(ADV 활동 주차 번호). 1 이상, 수정 뒤 ADV 활동 주차 수 이하. "
            + "생략=유지, null=해제", example = "4", nullable = true)
    private JsonNullable<Integer> advLeaderEntryFromWeekNo = JsonNullable.undefined();

    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "점수 규칙 버전 id. 바꿀 때만 필수 점수 키를 검사한다. 생략=유지, null 불가", example = "801")
    private JsonNullable<Long> scoreRuleSetId = JsonNullable.undefined();

    @Schema(description = "바꿀 기간만. 보내지 않은 기간은 유지. 보내면 주차를 다시 계산한다. 생략=유지, null 불가")
    private JsonNullable<List<SeasonPeriodItem>> periods = JsonNullable.undefined();
}
