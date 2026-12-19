package com.boaz.backend.domain.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.openapitools.jackson.nullable.JsonNullableModule;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 반기 설정 요청(ATT-82·03·04) 본문. 앱과 같은 설정(snake_case, JsonNullable)의 ObjectMapper로 DTO를 만들어, 서비스 테스트도
 * 요청 DTO의 엄격한 타입 검사를 거친다.
 *
 * <p>기본 본문은 명세 예시(26-2)다: 방학 2026-07-06~08-23(7주), 빈 주, 학기 08-31~12-13(15주) → 22주.
 * BASE·ADV 1주차는 1주차, 방학 스터디는 3주차, 학기 스터디는 9주차, 휴강은 12주차(학기 5주차, 09-28)다.
 */
public final class SeasonRequests {

    public static final ObjectMapper MAPPER = new ObjectMapper()
            .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .registerModule(new JavaTimeModule())
            .registerModule(new JsonNullableModule());

    private SeasonRequests() {
    }

    /** 미리보기 본문(명세 예시). 확정 본문은 여기에 {@code score_rule_set_id}를 더한다. */
    public static Map<String, Object> previewBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "26-2");
        body.put("half", "H2");
        body.put("base_term", 28);
        body.put("adv_term", 27);
        body.put("periods", new ArrayList<>(List.of(
                period("VACATION", "2026-07-06", "2026-08-23"),
                period("SEMESTER", "2026-08-31", "2026-12-13"))));
        body.put("base_start_on", "2026-07-09");
        body.put("adv_start_on", "2026-07-09");
        body.put("vacation_study_start_on", "2026-07-20");
        body.put("semester_study_start_on", "2026-09-07");
        body.put("base_weekdays", new ArrayList<>(List.of(
                weekday("VISUALIZATION", "MONDAY"),
                weekday("ENGINEERING", "WEDNESDAY"),
                weekday("ANALYSIS", "THURSDAY"))));
        body.put("void_week_nos", new ArrayList<>(List.of(12)));
        return body;
    }

    public static Map<String, Object> createBody(Long scoreRuleSetId) {
        Map<String, Object> body = previewBody();
        body.put("score_rule_set_id", scoreRuleSetId);
        return body;
    }

    public static Map<String, Object> period(String type, String start, String end) {
        Map<String, Object> period = new LinkedHashMap<>();
        period.put("period_type", type);
        period.put("start_date", start);
        period.put("end_date", end);
        return period;
    }

    public static Map<String, Object> weekday(String track, String day) {
        Map<String, Object> weekday = new LinkedHashMap<>();
        weekday.put("track", track);
        weekday.put("day_of_week", day);
        return weekday;
    }

    /** 본문을 JSON으로 바꾼 뒤 DTO로 읽는다. */
    public static <T> T read(Map<String, Object> body, Class<T> type) {
        try {
            return MAPPER.readValue(MAPPER.writeValueAsString(body), type);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    public static String json(Object body) {
        try {
            return MAPPER.writeValueAsString(body);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }
}
