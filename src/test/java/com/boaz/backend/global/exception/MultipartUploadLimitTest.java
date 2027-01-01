package com.boaz.backend.global.exception;

import com.boaz.backend.domain.archive.controller.ArchiveAdminController;
import com.boaz.backend.domain.archive.service.ArchiveAdminService;
import com.boaz.backend.domain.attendance.controller.LeaderAttendanceController;
import com.boaz.backend.domain.attendance.service.AdvLeaderSubmissionService;
import com.boaz.backend.domain.attendance.service.AdvLeaderWeekQueryService;
import com.boaz.backend.domain.attendance.service.LeaderGroupQueryService;
import com.boaz.backend.domain.attendance.service.StudyLeaderRoundQueryService;
import com.boaz.backend.domain.attendance.service.StudyLeaderSubmissionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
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
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 업로드 한도는 실제 서블릿 컨테이너가 요청을 읽을 때 적용되고 MockMvc에서는 적용되지 않는다.
 * 그래서 DB 없이 웹 계층만 띄운 내장 Tomcat에 실제 HTTP 요청을 보낸다. 한도와 {@code max-swallow-size}는 test 프로필 설정을 쓴다.
 *
 * <p>실제 업로드 API(ATT-69 증빙, archive 이미지)도 같은 응답인지 본다. 한도는 핸들러를 찾기 전 multipart를 읽을 때 걸리므로,
 * 보안 필터와 서비스 없이 컨트롤러만 등록한다(서비스는 목). 한도 안의 요청은 이 구성에서 인증 정보가 없어 처리되지 않으므로
 * 보지 않는다.
 */
@ActiveProfiles("test")
@SpringBootTest(classes = MultipartUploadLimitTest.WebOnly.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("업로드 한도 초과 응답")
class MultipartUploadLimitTest {

    private static final int MB = 1024 * 1024;
    private static final String BOUNDARY = "boaz-upload-test";
    private static final String EVIDENCE_PATH = "/api/v1/admin/attendance/leader/groups/1/weeks/1/submission";
    private static final String ARCHIVE_PATH = "/api/v1/admin/archiving/projects";

    @SpringBootConfiguration
    @ImportAutoConfiguration({
            EmbeddedWebServerFactoryCustomizerAutoConfiguration.class,
            ServletWebServerFactoryAutoConfiguration.class,
            DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class,
            MultipartAutoConfiguration.class,
            HttpMessageConvertersAutoConfiguration.class,
            JacksonAutoConfiguration.class
    })
    @Import({GlobalExceptionHandler.class, UploadController.class, LeaderAttendanceController.class,
            ArchiveAdminController.class})
    static class WebOnly {
    }

    @MockitoBean LeaderGroupQueryService leaderGroupQueryService;
    @MockitoBean AdvLeaderWeekQueryService advLeaderWeekQueryService;
    @MockitoBean AdvLeaderSubmissionService advLeaderSubmissionService;
    @MockitoBean StudyLeaderRoundQueryService studyLeaderRoundQueryService;
    @MockitoBean StudyLeaderSubmissionService studyLeaderSubmissionService;
    @MockitoBean ArchiveAdminService archiveAdminService;

    @RestController
    static class UploadController {

        @PostMapping("/test/upload")
        String upload(@RequestPart("first") MultipartFile first,
                      @RequestPart(value = "second", required = false) MultipartFile second) {
            return "ok";
        }
    }

    @Autowired TestRestTemplate restTemplate;
    @Autowired RequestMappingHandlerMapping handlerMapping;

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

    @Test
    @DisplayName("ATT-69 증빙 제출(PUT)에서 사진 하나가 5MB를 넘으면 400 FILE_SIZE_EXCEEDED")
    void evidence_file_over_limit_is_400() {
        assertFileSizeExceeded(exchange(HttpMethod.PUT, EVIDENCE_PATH, Map.of("photo", 5 * MB + 1)));
        verifyNoInteractions(advLeaderSubmissionService);
    }

    @Test
    @DisplayName("ATT-69 증빙 제출(PUT)에서 사진·PDF가 각각 5MB 이하여도 요청 전체가 6MB를 넘으면 400 FILE_SIZE_EXCEEDED")
    void evidence_request_over_limit_is_400() {
        assertFileSizeExceeded(exchange(HttpMethod.PUT, EVIDENCE_PATH, Map.of("photo", 4 * MB, "pdf", 3 * MB)));
        verifyNoInteractions(advLeaderSubmissionService);
    }

    @Test
    @DisplayName("archive 이미지 업로드(POST)에서 이미지가 5MB를 넘으면 400 FILE_SIZE_EXCEEDED")
    void archive_file_over_limit_is_400() {
        assertFileSizeExceeded(exchange(HttpMethod.POST, ARCHIVE_PATH, Map.of("image", 5 * MB + 1)));
        verifyNoInteractions(archiveAdminService);
    }

    @Test
    @DisplayName("archive 이미지 업로드(POST)에서 파일은 5MB 이하여도 요청 전체가 6MB를 넘으면 400 FILE_SIZE_EXCEEDED")
    void archive_request_over_limit_is_400() {
        assertFileSizeExceeded(exchange(HttpMethod.POST, ARCHIVE_PATH, Map.of("image", 4 * MB, "extra", 3 * MB)));
        verifyNoInteractions(archiveAdminService);
    }

    @Test
    @DisplayName("한도 검사는 핸들러를 찾기 전에 걸리므로, 위 경로가 실제 업로드 API에 연결돼 있는지 따로 확인한다")
    void upload_paths_map_to_real_handlers() throws Exception {
        assertThat(handlerOf(HttpMethod.PUT, EVIDENCE_PATH)).isEqualTo("LeaderAttendanceController#submitAdvWeek");
        assertThat(handlerOf(HttpMethod.POST, ARCHIVE_PATH)).startsWith("ArchiveAdminController#");
    }

    private String handlerOf(HttpMethod method, String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method.name(), path);
        request.setContentType(MediaType.MULTIPART_FORM_DATA_VALUE);
        HandlerExecutionChain chain = handlerMapping.getHandler(request);
        assertThat(chain).as(method + " " + path).isNotNull();
        HandlerMethod handler = (HandlerMethod) chain.getHandler();
        return handler.getBeanType().getSimpleName() + "#" + handler.getMethod().getName();
    }

    private ResponseEntity<String> post(Map<String, Integer> partSizes) {
        return exchange(HttpMethod.POST, "/test/upload", partSizes);
    }

    /**
     * 파트 크기대로 만든 multipart 요청. 브라우저처럼 요청 전체 길이는 {@code Content-Length}로 보내고 파트마다 길이는 보내지 않는다.
     * 실제 API에는 {@code data} JSON 파트를 함께 넣는다.
     */
    private ResponseEntity<String> exchange(HttpMethod method, String path, Map<String, Integer> partSizes) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (!path.startsWith("/test/")) {
            body.writeBytes(("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"data\"\r\n"
                    + "Content-Type: application/json\r\n\r\n{}\r\n").getBytes(StandardCharsets.UTF_8));
        }
        partSizes.forEach((name, size) -> {
            body.writeBytes(("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"" + name + "\"; filename=\""
                    + name + ".bin\"\r\nContent-Type: application/octet-stream\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            body.writeBytes(new byte[size]);
            body.writeBytes("\r\n".getBytes(StandardCharsets.UTF_8));
        });
        body.writeBytes(("--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.CONTENT_TYPE, "multipart/form-data; boundary=" + BOUNDARY);
        return restTemplate.exchange(path, method, new HttpEntity<>(body.toByteArray(), headers), String.class);
    }

    private static void assertFileSizeExceeded(ResponseEntity<String> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody())
                .contains("\"error_code\":\"FILE_SIZE_EXCEEDED\"")
                .contains("\"message\":\"파일 크기는 5MB를 초과할 수 없습니다.\"");
    }
}
