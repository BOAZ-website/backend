package com.boaz.backend.global.util;

import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class S3ServiceTest {

    private static final String BUCKET = "test-attendance-bucket";
    private static final String KEY = "attendance/submissions/1/photo.png";

    @Mock S3Client s3Client;

    // presigned URL 서명은 네트워크 없이 로컬에서 끝나므로 실제 S3Presigner를 가짜 자격증명으로 쓴다
    private S3Presigner s3Presigner;
    private S3Service s3Service;

    @BeforeEach
    void setUp() {
        s3Presigner = S3Presigner.builder()
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create("test-access-key", "test-secret-key")))
                .build();
        s3Service = new S3Service(s3Client, s3Presigner, Clock.system(ZoneId.of("Asia/Seoul")));
    }

    @AfterEach
    void tearDown() {
        s3Presigner.close();
    }

    @Nested
    @DisplayName("비공개 업로드")
    class UploadFile {

        @Test
        @DisplayName("버킷·key·Content-Type과 파일 내용을 그대로 올린다")
        void uploads_with_given_content_type() {
            MockMultipartFile file = new MockMultipartFile("pdf", "a.pdf", "application/octet-stream",
                    "pdf-bytes".getBytes(StandardCharsets.UTF_8));

            s3Service.uploadFile(BUCKET, KEY, file, "application/pdf");

            ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
            ArgumentCaptor<RequestBody> body = ArgumentCaptor.forClass(RequestBody.class);
            verify(s3Client).putObject(request.capture(), body.capture());
            assertThat(request.getValue().bucket()).isEqualTo(BUCKET);
            assertThat(request.getValue().key()).isEqualTo(KEY);
            assertThat(request.getValue().contentType()).isEqualTo("application/pdf");
            assertThat(body.getValue().optionalContentLength()).contains((long) "pdf-bytes".length());
        }

        @Test
        @DisplayName("S3 오류 → S3_UPLOAD_FAILED")
        void s3_error_becomes_upload_failed() {
            MockMultipartFile file = new MockMultipartFile("photo", "a.png", "image/png", new byte[]{1});
            when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                    .thenThrow(S3Exception.builder().statusCode(500).build());

            assertThatThrownBy(() -> s3Service.uploadFile(BUCKET, KEY, file, "image/png"))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.S3_UPLOAD_FAILED);
        }
    }

    @Nested
    @DisplayName("key로 삭제")
    class DeleteFile {

        @Test
        @DisplayName("버킷·key로 지운다")
        @SuppressWarnings("unchecked")
        void deletes_by_key() {
            s3Service.deleteFile(BUCKET, KEY);

            ArgumentCaptor<Consumer<DeleteObjectRequest.Builder>> captor = ArgumentCaptor.forClass(Consumer.class);
            verify(s3Client).deleteObject(captor.capture());
            DeleteObjectRequest.Builder builder = DeleteObjectRequest.builder();
            captor.getValue().accept(builder);
            DeleteObjectRequest request = builder.build();
            assertThat(request.bucket()).isEqualTo(BUCKET);
            assertThat(request.key()).isEqualTo(KEY);
        }

        @Test
        @DisplayName("S3 오류 → S3_DELETE_FAILED")
        @SuppressWarnings("unchecked")
        void s3_error_becomes_delete_failed() {
            when(s3Client.deleteObject(any(Consumer.class))).thenThrow(S3Exception.builder().statusCode(500).build());

            assertThatThrownBy(() -> s3Service.deleteFile(BUCKET, KEY))
                    .isInstanceOf(CustomException.class)
                    .extracting("errorCode").isEqualTo(ErrorCode.S3_DELETE_FAILED);
        }
    }

    @Nested
    @DisplayName("파일 존재 확인")
    @SuppressWarnings("unchecked")
    class Exists {

        @Test
        @DisplayName("파일이 있으면 true")
        void returns_true_when_found() {
            when(s3Client.headObject(any(Consumer.class))).thenReturn(HeadObjectResponse.builder().build());

            assertThat(s3Service.exists(BUCKET, KEY)).isTrue();

            ArgumentCaptor<Consumer<HeadObjectRequest.Builder>> captor = ArgumentCaptor.forClass(Consumer.class);
            verify(s3Client).headObject(captor.capture());
            HeadObjectRequest.Builder builder = HeadObjectRequest.builder();
            captor.getValue().accept(builder);
            assertThat(builder.build().key()).isEqualTo(KEY);
        }

        @Test
        @DisplayName("404면 false")
        void returns_false_when_not_found() {
            when(s3Client.headObject(any(Consumer.class)))
                    .thenThrow(NoSuchKeyException.builder().statusCode(404).build());

            assertThat(s3Service.exists(BUCKET, KEY)).isFalse();
        }

        @Test
        @DisplayName("404가 아닌 S3 오류는 그대로 던진다")
        void rethrows_other_errors() {
            when(s3Client.headObject(any(Consumer.class))).thenThrow(S3Exception.builder().statusCode(403).build());

            assertThatThrownBy(() -> s3Service.exists(BUCKET, KEY))
                    .isInstanceOf(S3Exception.class);
        }
    }

    @Nested
    @DisplayName("임시 조회 URL")
    class PresignedGetUrl {

        @Test
        @DisplayName("요청한 유효 시간, inline, Content-Type을 담아 서명한다")
        void signs_with_duration_inline_and_content_type() {
            S3Service.PresignedUrl presigned =
                    s3Service.createPresignedGetUrl(BUCKET, KEY, "application/pdf", Duration.ofMinutes(5));

            String url = URLDecoder.decode(presigned.url(), StandardCharsets.UTF_8);
            assertThat(url).startsWith("https://" + BUCKET + ".s3.ap-northeast-2.amazonaws.com/" + KEY + "?");
            assertThat(url).contains("X-Amz-Expires=300");
            assertThat(url).contains("response-content-disposition=inline");
            assertThat(url).contains("response-content-type=application/pdf");
        }

        @Test
        @DisplayName("만료 시각은 발급 시각 + 유효 시간이고 Asia/Seoul 오프셋(+09:00)이다")
        void expires_at_in_seoul_offset() {
            Instant before = Instant.now();

            S3Service.PresignedUrl presigned =
                    s3Service.createPresignedGetUrl(BUCKET, KEY, "image/png", Duration.ofMinutes(5));

            Instant after = Instant.now();
            assertThat(presigned.expiresAt().getOffset()).isEqualTo(ZoneOffset.ofHours(9));
            // 서명 시각은 초 단위로 잘리므로 앞쪽 1초를 둔다
            assertThat(presigned.expiresAt().toInstant())
                    .isBetween(before.plus(Duration.ofMinutes(5)).minusSeconds(1), after.plus(Duration.ofMinutes(5)));
        }
    }
}
