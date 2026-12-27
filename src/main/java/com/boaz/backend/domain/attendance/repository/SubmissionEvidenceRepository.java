package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 제출 증빙 파일. */
public interface SubmissionEvidenceRepository extends JpaRepository<SubmissionEvidence, Long> {

    /** 제출의 현재 파일(교체되지 않은 행). 종류마다 하나다({@code current_evidence_type} UNIQUE). */
    List<SubmissionEvidence> findBySubmissionIdAndReplacedAtIsNull(Long submissionId);
}
