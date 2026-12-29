package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** 제출 증빙 파일. */
public interface SubmissionEvidenceRepository extends JpaRepository<SubmissionEvidence, Long> {

    /** 제출의 현재 파일(교체되지 않은 행). 종류마다 하나다({@code current_evidence_type} UNIQUE). */
    List<SubmissionEvidence> findBySubmissionIdAndReplacedAtIsNull(Long submissionId);

    /** 증빙 URL 다시 받기(ATT-45). 교체된 파일도 그 제출의 것이면 찾는다. */
    Optional<SubmissionEvidence> findByIdAndSubmissionId(Long id, Long submissionId);

    /** HOST 재제출(ATT-69)이 사진 파트를 생략해도 되는지 본다. */
    boolean existsBySubmissionIdAndEvidenceTypeAndReplacedAtIsNull(Long submissionId,
                                                                   SubmissionEvidence.EvidenceType evidenceType);

    /**
     * HOST 재제출(ATT-69)이 같은 종류의 현재 파일을 교체한 파일로 바꾼다. 새 파일을 넣기 전에 불러 종류별 현재 파일 UNIQUE에
     * 걸리지 않게 한다. 행과 S3 객체는 지우지 않는다.
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE SubmissionEvidence e SET e.replacedAt = :now"
            + " WHERE e.submissionId = :submissionId AND e.evidenceType = :type AND e.replacedAt IS NULL")
    int markReplaced(@Param("submissionId") Long submissionId, @Param("type") SubmissionEvidence.EvidenceType type,
                     @Param("now") LocalDateTime now);
}
