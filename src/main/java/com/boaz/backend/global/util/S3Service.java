package com.boaz.backend.global.util;

import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;

@Service
@RequiredArgsConstructor
public class S3Service {

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;
    private final Clock clock;

    @Value("${spring.cloud.aws.region.static:}")
    private String region;

    public void uploadCsv(String bucket, String key, byte[] content) {
        try {
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .contentType("text/csv")
                    .build();
            s3Client.putObject(request, RequestBody.fromBytes(content));
        } catch (Exception e) {
            throw new CustomException(ErrorCode.S3_UPLOAD_FAILED);
        }
    }

    // 이미지 업로드 후 URL 반환
    public String uploadImage(String bucket, String key, MultipartFile image) {
        try {
            String contentType = image.getContentType();
            if (contentType == null) {
                String filename = image.getOriginalFilename();
                String ext = filename != null ? filename.substring(filename.lastIndexOf(".") + 1).toLowerCase() : "";
                contentType = switch (ext) {
                    case "jpg", "jpeg" -> "image/jpeg";
                    case "png" -> "image/png";
                    case "webp" -> "image/webp";
                    default -> "application/octet-stream";
                };
            }
            PutObjectRequest request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(contentType)
                .build();
            s3Client.putObject(request, RequestBody.fromBytes(image.getBytes()));
            return "https://" + bucket + ".s3." + region + ".amazonaws.com/" + key;
        } catch (Exception e) {
            throw new CustomException(ErrorCode.S3_UPLOAD_FAILED);
        }
    }

    // 이미지 삭제
    public void deleteImage(String bucket, String imageUrl) {
        try {
            // URL에서 key 추출
            URI uri = new URI(imageUrl);
            String key = uri.getPath().substring(1);
            
            s3Client.deleteObject(builder -> builder
                .bucket(bucket)
                .key(key)
                .build());
        } catch (Exception e) {
            throw new CustomException(ErrorCode.S3_DELETE_FAILED);
        }
    }

    // 비공개 파일 업로드. 공개 URL을 만들지 않는다. 조회는 createPresignedGetUrl로 한다
    public void uploadFile(String bucket, String key, MultipartFile file, String contentType) {
        try {
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .contentType(contentType)
                    .build();
            s3Client.putObject(request, RequestBody.fromBytes(file.getBytes()));
        } catch (Exception e) {
            throw new CustomException(ErrorCode.S3_UPLOAD_FAILED);
        }
    }

    // key로 파일 삭제
    public void deleteFile(String bucket, String key) {
        try {
            s3Client.deleteObject(builder -> builder
                    .bucket(bucket)
                    .key(key)
                    .build());
        } catch (Exception e) {
            throw new CustomException(ErrorCode.S3_DELETE_FAILED);
        }
    }

    // 파일이 있으면 true, 없으면(404) false. 그 밖의 S3 오류는 그대로 던진다
    // 버킷에 ListBucket 권한이 없으면 S3는 없는 파일에도 404 대신 403을 준다
    public boolean exists(String bucket, String key) {
        try {
            s3Client.headObject(builder -> builder
                    .bucket(bucket)
                    .key(key)
                    .build());
            return true;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }

    // 비공개 파일의 임시 조회 URL. 다운로드하지 않고 브라우저에서 바로 열리도록 Content-Disposition을 inline으로 준다
    public PresignedUrl createPresignedGetUrl(String bucket, String key, String contentType, Duration duration) {
        GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .responseContentType(contentType)
                .responseContentDisposition("inline")
                .build();
        PresignedGetObjectRequest presigned = s3Presigner.presignGetObject(builder -> builder
                .signatureDuration(duration)
                .getObjectRequest(getObjectRequest));
        return new PresignedUrl(presigned.url().toString(),
                presigned.expiration().atZone(clock.getZone()).toOffsetDateTime());
    }

    // 임시 조회 URL과 만료 시각(Asia/Seoul 오프셋)
    public record PresignedUrl(String url, OffsetDateTime expiresAt) {
    }
}