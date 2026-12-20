package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.AttendanceRecordHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 이력은 추가만 한다. 수정·삭제 메서드를 쓰지 않는다. */
public interface AttendanceRecordHistoryRepository extends JpaRepository<AttendanceRecordHistory, Long> {

    List<AttendanceRecordHistory> findByRecordIdOrderByIdAsc(Long recordId);

    List<AttendanceRecordHistory> findByEnrollmentIdOrderByCreatedAtAscIdAsc(Long enrollmentId);
}
