package com.boaz.backend.global.common;

import com.boaz.backend.global.exception.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("요청 DTO 공통 부모 클래스(BaseRequest)")
class BaseRequestTest {

    private MockMvc mockMvc;

    @RestController
    static class TestController {

        @PostMapping("/test/strict")
        String strict(@RequestBody StrictPayload payload) {
            return payload.getTeamName() + "/" + payload.getTerm();
        }

        @PostMapping("/test/strict-nested")
        String strictNested(@RequestBody NestedPayload payload) {
            return payload.getInner().getName();
        }

        @PostMapping("/test/lenient")
        String lenient(@RequestBody LenientPayload payload) {
            return payload.getTeamName();
        }
    }

    static class StrictPayload extends BaseRequest {
        private String teamName;
        private Integer term;

        public String getTeamName() { return teamName; }
        public Integer getTerm() { return term; }
    }

    static class NestedPayload extends BaseRequest {
        private Inner inner;

        public Inner getInner() { return inner; }
    }

    static class Inner extends BaseRequest {
        private String name;

        public String getName() { return name; }
    }

    static class LenientPayload {
        private String teamName;

        public String getTeamName() { return teamName; }
    }

    @BeforeEach
    void setUp() {
        // 실제 설정(application-*.yml)과 같게 snake_case로 읽고, DTO에 없는 필드는 무시하는 Spring 기본값을 쓴다.
        MappingJackson2HttpMessageConverter converter = new MappingJackson2HttpMessageConverter(
                Jackson2ObjectMapperBuilder.json()
                        .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                        .build());
        mockMvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new StringHttpMessageConverter(StandardCharsets.UTF_8), converter)
                .build();
    }

    @Test
    @DisplayName("TC-001 DTO에 있는 필드만 보냄 → 정상 처리")
    void known_fields_only() throws Exception {
        mockMvc.perform(post("/test/strict")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"team_name\":\"기획팀\",\"term\":25}"))
                .andExpect(status().isOk())
                .andExpect(content().string("기획팀/25"));
    }

    @Test
    @DisplayName("TC-002 [예외] DTO에 없는 필드를 보냄 → 400 INVALID_INPUT_VALUE, message에 필드 이름")
    void unknown_field_rejected() throws Exception {
        mockMvc.perform(post("/test/strict")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"team_name\":\"기획팀\",\"is_leadr\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"))
                .andExpect(jsonPath("$.message").value("'is_leadr'는 요청에 없는 필드입니다."));
    }

    @Test
    @DisplayName("TC-003 [예외] snake_case 대신 camelCase 이름으로 보냄 → 400 INVALID_INPUT_VALUE")
    void camel_case_name_rejected() throws Exception {
        mockMvc.perform(post("/test/strict")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teamName\":\"기획팀\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"))
                .andExpect(jsonPath("$.message").value("'teamName'는 요청에 없는 필드입니다."));
    }

    @Test
    @DisplayName("TC-004 [예외] 중첩 객체 안에 DTO에 없는 필드를 보냄 → 400 INVALID_INPUT_VALUE")
    void unknown_field_in_nested_object_rejected() throws Exception {
        mockMvc.perform(post("/test/strict-nested")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inner\":{\"name\":\"김보아즈\",\"nickname\":\"보아즈\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"))
                .andExpect(jsonPath("$.message").value("'nickname'는 요청에 없는 필드입니다."));
    }

    @Test
    @DisplayName("TC-005 상속하지 않은 DTO는 DTO에 없는 필드를 지금처럼 무시한다")
    void non_inheriting_dto_ignores_unknown_field() throws Exception {
        mockMvc.perform(post("/test/lenient")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"team_name\":\"기획팀\",\"is_leadr\":true}"))
                .andExpect(status().isOk())
                .andExpect(content().string("기획팀"));
    }
}
