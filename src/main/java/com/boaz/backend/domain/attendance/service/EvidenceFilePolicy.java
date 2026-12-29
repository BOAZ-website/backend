package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.exception.GlobalExceptionHandler;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 제출 증빙 파일 검사(ATT-69). 종류마다 파일은 하나다. 형식은 클라이언트가 보낸 Content-Type이 아니라 파일 앞부분의 시그니처로
 * 판단하고, 저장하는 {@code content_type}도 판단한 형식으로 정한다. 조회 URL은 이 값으로 응답 형식을 고정한다.
 */
final class EvidenceFilePolicy {

    /** 파일당 한도. 요청 전체 한도(6MB)는 multipart 설정이 막는다. */
    static final long MAX_FILE_SIZE = 5L * 1024 * 1024;

    static final String INVALID_FILE_TYPE_MESSAGE = "허용되지 않는 파일 형식입니다. (jpg, jpeg, png, webp, pdf)";

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] PDF = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private EvidenceFilePolicy() {
    }

    /** 검사를 통과한 파일. {@code extension}은 S3 키에 붙인다. */
    record EvidenceFile(SubmissionEvidence.EvidenceType type, MultipartFile file, String contentType,
                        String extension) {
    }

    /**
     * 한 종류의 파트. 없으면 비어 있고, 둘 이상이면 400 {@code INVALID_INPUT_VALUE}, 빈 파일이나 허용하지 않는 형식이면 400
     * {@code INVALID_FILE_TYPE}, 5MB를 넘으면 400 {@code FILE_SIZE_EXCEEDED}다.
     */
    static Optional<EvidenceFile> single(List<MultipartFile> parts, SubmissionEvidence.EvidenceType type) {
        if (parts == null || parts.isEmpty()) {
            return Optional.empty();
        }
        if (parts.size() > 1) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        return Optional.of(check(parts.get(0), type));
    }

    private static EvidenceFile check(MultipartFile file, SubmissionEvidence.EvidenceType type) {
        if (file.isEmpty()) {
            throw invalidType();
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw CustomException.withMessage(ErrorCode.FILE_SIZE_EXCEEDED,
                    GlobalExceptionHandler.UPLOAD_SIZE_EXCEEDED_MESSAGE);
        }
        byte[] head = head(file);
        return switch (type) {
            case PHOTO -> {
                if (startsWith(head, JPEG)) {
                    yield new EvidenceFile(type, file, "image/jpeg", "jpg");
                }
                if (startsWith(head, PNG)) {
                    yield new EvidenceFile(type, file, "image/png", "png");
                }
                if (isWebp(head)) {
                    yield new EvidenceFile(type, file, "image/webp", "webp");
                }
                throw invalidType();
            }
            case PDF -> {
                if (startsWith(head, PDF)) {
                    yield new EvidenceFile(type, file, "application/pdf", "pdf");
                }
                throw invalidType();
            }
        };
    }

    private static CustomException invalidType() {
        return CustomException.withMessage(ErrorCode.INVALID_FILE_TYPE, INVALID_FILE_TYPE_MESSAGE);
    }

    private static byte[] head(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            return in.readNBytes(12);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** {@code RIFF????WEBP}. */
    private static boolean isWebp(byte[] head) {
        return head.length >= 12
                && Arrays.equals(head, 0, 4, "RIFF".getBytes(StandardCharsets.US_ASCII), 0, 4)
                && Arrays.equals(head, 8, 12, "WEBP".getBytes(StandardCharsets.US_ASCII), 0, 4);
    }

    private static boolean startsWith(byte[] head, byte[] prefix) {
        return head.length >= prefix.length && Arrays.equals(head, 0, prefix.length, prefix, 0, prefix.length);
    }
}
