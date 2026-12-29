package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.AdvLeaderWeekResponse;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.repository.SubmissionEvidenceRepository;
import com.boaz.backend.global.util.S3Service;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 제출 증빙 파일의 비공개 저장소(출결 증빙 버킷). DB에는 키만 두고, 파일은 짧게 유효한 조회 URL로만 보여 준다. */
@Slf4j
@Component
@RequiredArgsConstructor
class SubmissionEvidenceStorage {

    /** 증빙 조회 URL의 유효 시간. */
    static final Duration URL_DURATION = Duration.ofMinutes(5);

    private final S3Service s3Service;
    private final SubmissionEvidenceRepository evidenceRepository;

    @Value("${spring.cloud.aws.s3.attendance-bucket}")
    private String attendanceBucket;

    /** 올린 파일. DB에 넣기 전이다. */
    record UploadedEvidence(SubmissionEvidence.EvidenceType type, String s3Key, String contentType, long fileSize) {
    }

    /** ADV 팀·주차 증빙을 올린다. 키는 {@code adv/{group_id}/{week_id}/{UUID}.{확장자}}다. 실패하면 500 {@code S3_UPLOAD_FAILED}. */
    UploadedEvidence uploadAdv(Long groupId, Long weekId, EvidenceFilePolicy.EvidenceFile file) {
        String key = "adv/" + groupId + "/" + weekId + "/" + UUID.randomUUID() + "." + file.extension();
        s3Service.uploadFile(attendanceBucket, key, file.file(), file.contentType());
        return new UploadedEvidence(file.type(), key, file.contentType(), file.file().getSize());
    }

    /**
     * DB에 저장하지 못한 요청이 올린 파일을 지운다. 지우지 못해도 원래 실패를 가리지 않도록 예외를 던지지 않는다. 남은 객체는
     * 어떤 행도 가리키지 않으므로 따로 정리한다.
     */
    void deleteQuietly(Collection<UploadedEvidence> uploaded) {
        for (UploadedEvidence evidence : uploaded) {
            try {
                s3Service.deleteFile(attendanceBucket, evidence.s3Key());
            } catch (RuntimeException e) {
                log.warn("저장하지 못한 증빙 파일을 지우지 못함: key={}, cause={}", evidence.s3Key(),
                        e.getClass().getSimpleName());
            }
        }
    }

    /** 제출의 현재 증빙(사진·PDF)과 조회 URL. 제출이 없으면 둘 다 null이다. */
    AdvLeaderWeekResponse.Evidences currentEvidences(Long submissionId) {
        if (submissionId == null) {
            return new AdvLeaderWeekResponse.Evidences(null, null);
        }
        Map<SubmissionEvidence.EvidenceType, SubmissionEvidence> current = evidenceRepository
                .findBySubmissionIdAndReplacedAtIsNull(submissionId).stream()
                .collect(Collectors.toMap(SubmissionEvidence::getEvidenceType, Function.identity()));
        return new AdvLeaderWeekResponse.Evidences(toEvidence(current.get(SubmissionEvidence.EvidenceType.PHOTO)),
                toEvidence(current.get(SubmissionEvidence.EvidenceType.PDF)));
    }

    private AdvLeaderWeekResponse.Evidence toEvidence(SubmissionEvidence evidence) {
        if (evidence == null) {
            return null;
        }
        S3Service.PresignedUrl url = presign(evidence);
        return new AdvLeaderWeekResponse.Evidence(evidence.getId(), evidence.getContentType(), evidence.getFileSize(),
                url.url(), url.expiresAt());
    }

    /** 파일 객체가 남아 있는지. 보관 기간이 지나 정리됐으면 false다. 버킷 목록 조회 권한이 없으면 S3가 403을 줘 예외가 난다. */
    boolean exists(SubmissionEvidence evidence) {
        return s3Service.exists(attendanceBucket, evidence.getS3Key());
    }

    /** 브라우저에서 바로 열리는 조회 URL과 만료 시각. */
    S3Service.PresignedUrl presign(SubmissionEvidence evidence) {
        return s3Service.createPresignedGetUrl(attendanceBucket, evidence.getS3Key(), evidence.getContentType(),
                URL_DURATION);
    }
}
