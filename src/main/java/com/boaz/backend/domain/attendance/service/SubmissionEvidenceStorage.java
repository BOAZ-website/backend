package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.global.util.S3Service;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 제출 증빙 파일의 비공개 저장소(출결 증빙 버킷). DB에는 키만 두고, 파일은 짧게 유효한 조회 URL로만 보여 준다. */
@Component
@RequiredArgsConstructor
class SubmissionEvidenceStorage {

    /** 증빙 조회 URL의 유효 시간. */
    static final Duration URL_DURATION = Duration.ofMinutes(5);

    private final S3Service s3Service;

    @Value("${spring.cloud.aws.s3.attendance-bucket}")
    private String attendanceBucket;

    /** 브라우저에서 바로 열리는 조회 URL과 만료 시각. */
    S3Service.PresignedUrl presign(SubmissionEvidence evidence) {
        return s3Service.createPresignedGetUrl(attendanceBucket, evidence.getS3Key(), evidence.getContentType(),
                URL_DURATION);
    }
}
