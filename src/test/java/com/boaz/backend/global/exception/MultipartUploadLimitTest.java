package com.boaz.backend.global.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.MultipartAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 업로드 한도는 실제 서블릿 컨테이너가 요청을 읽을 때 적용되고 MockMvc에서는 적용되지 않는다.
 * 그래서 DB 없이 웹 계층만 띄운 내장 Tomcat에 실제 HTTP 요청을 보낸다. 한도 값은 test 프로필 설정을 쓴다.
 */
@ActiveProfiles("test")
@SpringBootTest(classes = MultipartUploadLimitTest.WebOnly.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("업로드 한도 초과 응답")
class MultipartUploadLimitTest {

    private static final int MB = 1024 * 1024;

    @SpringBootConfiguration
    @ImportAutoConfiguration({
            ServletWebServerFactoryAutoConfiguration.class,
            DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class,
            MultipartAutoConfiguration.class,
            HttpMessageConvertersAutoConfiguration.class,
            JacksonAutoConfiguration.class
    })
    @Import({GlobalExceptionHandler.class, UploadController.class})
    static class WebOnly {
    }

    @RestController
    static class UploadController {

        @PostMapping("/test/upload")
        String upload(@RequestPart("first") MultipartFile first,
                      @RequestPart(value = "second", required = false) MultipartFile second) {
            return "ok";
        }
    }

    @Autowired TestRestTemplate restTemplate;

    @Test
    @DisplayName("한도 안이면 그대로 처리한다")
    void within_limit_passes() {
        ResponseEntity<String> response = post(Map.of("first", 5 * MB - 1024));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("파일 하나가 5MB를 넘으면 400 FILE_SIZE_EXCEEDED")
    void file_over_limit_is_400() {
        ResponseEntity<String> response = post(Map.of("first", 5 * MB + 1));

        assertFileSizeExceeded(response);
    }

    @Test
    @DisplayName("파일은 각각 5MB 이하여도 요청 전체가 6MB를 넘으면 400 FILE_SIZE_EXCEEDED")
    void request_over_limit_is_400() {
        ResponseEntity<String> response = post(Map.of("first", 4 * MB, "second", 3 * MB));

        assertFileSizeExceeded(response);
    }

    private ResponseEntity<String> post(Map<String, Integer> partSizes) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        partSizes.forEach((name, size) -> body.add(name, new ByteArrayResource(new byte[size]) {
            @Override
            public String getFilename() {
                return name + ".bin";
            }
        }));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return restTemplate.postForEntity("/test/upload", new HttpEntity<>(body, headers), String.class);
    }

    private static void assertFileSizeExceeded(ResponseEntity<String> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody())
                .contains("\"error_code\":\"FILE_SIZE_EXCEEDED\"")
                .contains(ErrorCode.FILE_SIZE_EXCEEDED.getMessage());
    }
}
