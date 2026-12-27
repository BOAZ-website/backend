package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.SubmissionEvidence.EvidenceType;
import com.boaz.backend.domain.attendance.service.EvidenceFilePolicy.EvidenceFile;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("제출 증빙 파일 검사")
class EvidenceFilePolicyTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F'};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 36, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};
    private static final byte[] PDF = "%PDF-1.7 test".getBytes();
    private static final String TYPE_MESSAGE = "허용되지 않는 파일 형식입니다. (jpg, jpeg, png, webp, pdf)";

    private static List<MultipartFile> file(String name, String contentType, byte[] content) {
        return List.of(new MockMultipartFile("photo", name, contentType, content));
    }

    private static EvidenceFile photo(byte[] content) {
        return EvidenceFilePolicy.single(file("a.bin", "application/octet-stream", content), EvidenceType.PHOTO)
                .orElseThrow();
    }

    private static void assertError(ThrowingCallable call, ErrorCode code, String message) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo(code);
            assertThat(e.getMessage()).isEqualTo(message);
        });
    }

    @Test
    @DisplayName("TC-014 사진은 jpg·png·webp, PDF는 pdf를 파일 앞부분으로 판단하고 저장할 형식·확장자를 정한다. 보낸 Content-Type은 보지 않는다")
    void accepted() {
        assertThat(photo(JPEG)).extracting(EvidenceFile::contentType, EvidenceFile::extension)
                .containsExactly("image/jpeg", "jpg");
        assertThat(photo(PNG)).extracting(EvidenceFile::contentType, EvidenceFile::extension)
                .containsExactly("image/png", "png");
        assertThat(photo(WEBP)).extracting(EvidenceFile::contentType, EvidenceFile::extension)
                .containsExactly("image/webp", "webp");
        assertThat(EvidenceFilePolicy.single(file("r.pdf", "image/png", PDF), EvidenceType.PDF).orElseThrow())
                .extracting(EvidenceFile::type, EvidenceFile::contentType, EvidenceFile::extension)
                .containsExactly(EvidenceType.PDF, "application/pdf", "pdf");
    }

    @Test
    @DisplayName("TC-015 파트가 없으면 비어 있다")
    void absent() {
        assertThat(EvidenceFilePolicy.single(null, EvidenceType.PHOTO)).isEmpty();
        assertThat(EvidenceFilePolicy.single(List.of(), EvidenceType.PDF)).isEmpty();
    }

    @Test
    @DisplayName("TC-016 [예외] 형식이 다름(사진 파트에 PDF, PDF 파트에 사진, 그 밖의 형식)·빈 파일 → 400 INVALID_FILE_TYPE, 5MB 초과 → "
            + "400 FILE_SIZE_EXCEEDED, 같은 종류 2개 → 400 INVALID_INPUT_VALUE")
    void rejected() {
        assertError(() -> photo(PDF), ErrorCode.INVALID_FILE_TYPE, TYPE_MESSAGE);
        assertError(() -> EvidenceFilePolicy.single(file("a.png", "application/pdf", PNG), EvidenceType.PDF),
                ErrorCode.INVALID_FILE_TYPE, TYPE_MESSAGE);
        assertError(() -> photo("GIF89a......".getBytes()), ErrorCode.INVALID_FILE_TYPE, TYPE_MESSAGE);
        assertError(() -> photo(new byte[0]), ErrorCode.INVALID_FILE_TYPE, TYPE_MESSAGE);

        byte[] large = new byte[(int) EvidenceFilePolicy.MAX_FILE_SIZE + 1];
        System.arraycopy(PNG, 0, large, 0, PNG.length);
        assertError(() -> photo(large), ErrorCode.FILE_SIZE_EXCEEDED, "파일 크기는 5MB를 초과할 수 없습니다.");
        byte[] limit = new byte[(int) EvidenceFilePolicy.MAX_FILE_SIZE];
        System.arraycopy(PNG, 0, limit, 0, PNG.length);
        assertThat(photo(limit).contentType()).isEqualTo("image/png");

        MultipartFile png = new MockMultipartFile("photo", "a.png", "image/png", PNG);
        assertThatThrownBy(() -> EvidenceFilePolicy.single(List.of(png, png), EvidenceType.PHOTO))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE));
    }

    @Test
    @DisplayName("TC-037 [예외] 시그니처 일부만 맞는 파일(RIFF지만 WEBP가 아님, 시그니처보다 짧음)은 400 INVALID_FILE_TYPE")
    void partialSignature() {
        byte[] wav = {'R', 'I', 'F', 'F', 36, 0, 0, 0, 'W', 'A', 'V', 'E', 'f', 'm', 't', ' '};
        assertError(() -> photo(wav), ErrorCode.INVALID_FILE_TYPE, TYPE_MESSAGE);
        assertError(() -> photo("RIFF".getBytes()), ErrorCode.INVALID_FILE_TYPE, TYPE_MESSAGE);
        assertError(() -> photo(new byte[]{(byte) 0xFF, (byte) 0xD8}), ErrorCode.INVALID_FILE_TYPE, TYPE_MESSAGE);
        assertError(() -> EvidenceFilePolicy.single(file("r.pdf", "application/pdf", "%PDF".getBytes()),
                EvidenceType.PDF), ErrorCode.INVALID_FILE_TYPE, TYPE_MESSAGE);
    }
}
