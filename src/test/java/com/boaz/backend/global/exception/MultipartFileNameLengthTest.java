package com.boaz.backend.global.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.web.embedded.EmbeddedWebServerFactoryCustomizerAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.MultipartAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 파일 이름은 multipart 파트 헤더에 들어가고, Tomcat의 파트 헤더 한도(기본 512B)를 넘으면 요청이 거부된다.
 * {@code server.tomcat.max-part-header-size}가 긴 한글 파일 이름을 받을 만큼 큰지 내장 Tomcat에 실제 요청을 보내 확인한다(#339).
 */
@ActiveProfiles("test")
@SpringBootTest(classes = MultipartFileNameLengthTest.WebOnly.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("긴 파일 이름 업로드")
class MultipartFileNameLengthTest {

    private static final String BOUNDARY = "boaz-filename-test";

    @SpringBootConfiguration
    @ImportAutoConfiguration({
            EmbeddedWebServerFactoryCustomizerAutoConfiguration.class,
            ServletWebServerFactoryAutoConfiguration.class,
            DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class,
            MultipartAutoConfiguration.class,
            HttpMessageConvertersAutoConfiguration.class
    })
    @Import(FileNameController.class)
    static class WebOnly {
    }

    @RestController
    static class FileNameController {

        @PostMapping("/test/file-name")
        String upload(@RequestPart("file") MultipartFile file) {
            return String.valueOf(file.getOriginalFilename().length());
        }
    }

    @Autowired TestRestTemplate restTemplate;

    @Test
    @DisplayName("한글 파일 이름이 255자여도 받는다")
    void korean_file_name_is_accepted() {
        assertAccepted("가".repeat(251) + ".png");
    }

    @Test
    @DisplayName("macOS처럼 자모가 풀린 한글 파일 이름도 받는다")
    void decomposed_korean_file_name_is_accepted() {
        // "한" 한 글자가 자모 3개(UTF-8 9바이트)로 풀린다
        assertAccepted(Normalizer.normalize("한".repeat(83), Normalizer.Form.NFD) + ".png");
    }

    private void assertAccepted(String fileName) {
        String body = "--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName
                + "\"\r\nContent-Type: image/png\r\n\r\nx\r\n--" + BOUNDARY + "--\r\n";
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "multipart/form-data; boundary=" + BOUNDARY);

        ResponseEntity<String> response = restTemplate.postForEntity("/test/file-name",
                new HttpEntity<>(body.getBytes(StandardCharsets.UTF_8), headers), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(String.valueOf(fileName.length()));
    }
}
