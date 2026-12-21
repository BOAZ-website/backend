package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;

import java.time.LocalDate;
import java.util.List;

/**
 * 반기 설정 미리보기(ATT-82)와 확정(ATT-03)의 공통 입력. 확정만 받는 {@code score_rule_set_id}는
 * {@link SeasonCreateRequest}에 있어, 미리보기에 보내면 DTO에 없는 필드로 400이다.
 *
 * <p>여기서는 필수·형식만 본다. 이름의 반기와 {@code half} 일치, 기간·요일·시작일·휴강 검사는 서비스와 주차 계산기가 한다.
 */
@Getter
public abstract class SeasonSettingRequest extends BaseRequest {

    /** {@code YY-N}. {@code N}은 1·2. */
    public static final String NAME_PATTERN = "\\d{2}-[12]";

    @NotNull(message = "name은 필수입니다.")
    @Pattern(regexp = NAME_PATTERN, message = "name은 YY-N 형식이어야 합니다.")
    @Schema(description = "반기 이름. YY-N(N은 1·2). 서버가 year를 파싱", example = "26-2")
    private String name;

    @NotNull(message = "half는 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "H1(상반기), H2(하반기). name의 N과 같아야 함", example = "H2")
    private ActivitySeason.Half half;

    @NotNull(message = "base_term은 필수입니다.")
    @Min(value = 1, message = "base_term은 1 이상이어야 합니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "BASE 기수. 1 이상, adv_term과 달라야 함", example = "28")
    private Integer baseTerm;

    @NotNull(message = "adv_term은 필수입니다.")
    @Min(value = 1, message = "adv_term은 1 이상이어야 합니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "ADV 기수. 1 이상", example = "27")
    private Integer advTerm;

    @NotNull(message = "periods는 필수입니다.")
    @Schema(description = "방학·학기 기간. VACATION·SEMESTER 하나씩")
    private List<SeasonPeriodItem> periods;

    @NotNull(message = "base_start_on은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "BASE 1주차 시작일. 반기 공통 주차 안", example = "2026-07-09")
    private LocalDate baseStartOn;

    @NotNull(message = "adv_start_on은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "ADV 1주차 시작일. 반기 공통 주차 안", example = "2026-07-09")
    private LocalDate advStartOn;

    @NotNull(message = "vacation_study_start_on은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "방학 스터디 1주차 시작일. 방학 기간 안", example = "2026-07-20")
    private LocalDate vacationStudyStartOn;

    @NotNull(message = "semester_study_start_on은 필수입니다.")
    @JsonDeserialize(using = AttendanceRequestValueDeserializer.class)
    @Schema(description = "학기 스터디 1주차 시작일. 학기 기간 안", example = "2026-09-07")
    private LocalDate semesterStudyStartOn;

    @NotNull(message = "base_weekdays는 필수입니다.")
    @Schema(description = "BASE 부문별 활동 요일. 세 부문을 한 번씩")
    private List<BaseWeekdayItem> baseWeekdays;

    @JsonDeserialize(contentUsing = AttendanceRequestValueDeserializer.class)
    @Schema(description = "휴강으로 둘 week_no. 최대 2개. 생략·[]이면 휴강 없음", example = "[12]")
    private List<Integer> voidWeekNos;
}
