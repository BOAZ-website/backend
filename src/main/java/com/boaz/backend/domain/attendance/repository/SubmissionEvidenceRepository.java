package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import org.springframework.data.jpa.repository.JpaRepository;

/** 제출 증빙 파일. 쓰는 API는 출결-05(#283)에서 만든다. */
public interface SubmissionEvidenceRepository extends JpaRepository<SubmissionEvidence, Long> {
}
