package com.boaz.backend.domain.attendance.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 제출 증빙 파일의 위치({@code V2.5.20__create_submission_evidence.sql}). 파일은 비공개 S3에 있고 여기에는 키만 둔다.
 *
 * <p>{@link #replacedAt}이 NULL이면 현재 파일이다. 새 파일을 받으면 옛 행에 이 값을 채우고 행과 파일은 지우지 않는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "submission_evidence", uniqueConstraints = {
        // V2.5.20과 같은 이름. local 프로필(Flyway 없이 Hibernate가 테이블을 만듦)에서도 종류별 현재 파일을 하나로 막는다.
        @UniqueConstraint(name = "uk_submission_evidence_current",
                columnNames = {"submission_id", "current_evidence_type"})
})
public class SubmissionEvidence {

    public enum EvidenceType {
        @Schema(description = "사진(jpg·jpeg·png·webp)") PHOTO,
        @Schema(description = "PDF") PDF
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code attendance_submission.id}. */
    @Column(nullable = false)
    private Long submissionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private EvidenceType evidenceType;

    /** 스터디 출결 행. 증빙 검증에는 쓰지 않는다(ERD). */
    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private AttendanceSession.StudyRow studyRow;

    /** 비공개 파일 키. 공개 URL은 저장하지 않는다. 이름 규칙은 숫자 뒤를 나누지 않아({@code s3key}) 컬럼 이름을 적는다. */
    @Column(name = "s3_key", nullable = false, length = 500)
    private String s3Key;

    @Column(nullable = false, length = 100)
    private String contentType;

    /** 바이트. */
    @Column(nullable = false)
    private Long fileSize;

    private LocalDateTime replacedAt;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    /** DB가 만드는 생성 컬럼. 생성식은 {@code V2.5.20}과 같다. 교체한 파일은 NULL이라 UNIQUE에 걸리지 않는다. */
    @Enumerated(EnumType.STRING)
    @Column(insertable = false, updatable = false, columnDefinition =
            "varchar(10) GENERATED ALWAYS AS (IF(`replaced_at` IS NULL, `evidence_type`, NULL)) STORED")
    private EvidenceType currentEvidenceType;

    @Builder
    private SubmissionEvidence(Long submissionId, EvidenceType evidenceType, AttendanceSession.StudyRow studyRow,
                               String s3Key, String contentType, Long fileSize, LocalDateTime replacedAt,
                               LocalDateTime createdAt) {
        this.submissionId = submissionId;
        this.evidenceType = evidenceType;
        this.studyRow = studyRow;
        this.s3Key = s3Key;
        this.contentType = contentType;
        this.fileSize = fileSize;
        this.replacedAt = replacedAt;
        this.createdAt = createdAt;
    }
}
