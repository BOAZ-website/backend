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
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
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

    /**
     * 증빙을 올린 뒤 {@code save}로 저장한다. 키는 {@code {keyPrefix}/{UUID}.{확장자}}다. 올리지 못하면 500
     * {@code S3_UPLOAD_FAILED}다. 올리거나 저장하다 실패하면 이번에 올린 파일을 지운다. 트랜잭션 밖에서 부른다.
     *
     * @param keyPrefix ADV는 {@code adv/{group_id}/{week_id}}, 스터디는 {@code study/{group_id}/{round_no}}
     */
    <T> T uploadAndSave(String keyPrefix, List<EvidenceFilePolicy.EvidenceFile> files,
                        Function<List<UploadedEvidence>, T> save) {
        List<UploadedEvidence> uploaded = new ArrayList<>();
        try {
            for (EvidenceFilePolicy.EvidenceFile file : files) {
                UploadedEvidence evidence = new UploadedEvidence(file.type(),
                        keyPrefix + "/" + UUID.randomUUID() + "." + file.extension(), file.contentType(),
                        file.file().getSize());
                // S3가 저장한 뒤 응답만 잃어도 실패로 보인다. 그 파일도 지우도록 올리기 전에 넣는다.
                uploaded.add(evidence);
                s3Service.uploadFile(attendanceBucket, evidence.s3Key(), file.file(), evidence.contentType());
            }
            return save.apply(uploaded);
        } catch (RuntimeException e) {
            deleteQuietly(uploaded);
            throw e;
        }
    }

    /**
     * DB에 저장하지 못한 요청이 올린 파일을 지운다. 지우지 못해도 원래 실패를 가리지 않도록 예외를 던지지 않는다. 남은 객체는
     * 어떤 행도 가리키지 않으므로 따로 정리한다.
     */
    private void deleteQuietly(Collection<UploadedEvidence> uploaded) {
        for (UploadedEvidence evidence : uploaded) {
            try {
                s3Service.deleteFile(attendanceBucket, evidence.s3Key());
            } catch (RuntimeException e) {
                log.warn("저장하지 못한 증빙 파일을 지우지 못함: key={}, cause={}", evidence.s3Key(),
                        e.getClass().getSimpleName());
            }
        }
    }

    /** 올린 파일을 제출의 현재 증빙으로 넣는다. 같은 종류의 옛 증빙은 {@code replaced_at}만 채우고 파일은 지우지 않는다. */
    void replaceCurrent(Long submissionId, List<UploadedEvidence> uploaded, LocalDateTime now) {
        for (UploadedEvidence evidence : uploaded) {
            evidenceRepository.markReplaced(submissionId, evidence.type(), now);
            evidenceRepository.save(SubmissionEvidence.builder()
                    .submissionId(submissionId).evidenceType(evidence.type()).s3Key(evidence.s3Key())
                    .contentType(evidence.contentType()).fileSize(evidence.fileSize()).createdAt(now)
                    .build());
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
