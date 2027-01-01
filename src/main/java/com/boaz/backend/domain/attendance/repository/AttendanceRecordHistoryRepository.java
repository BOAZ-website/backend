package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.AttendanceRecordHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/** 이력은 추가만 한다. 수정·삭제 메서드를 쓰지 않는다. */
public interface AttendanceRecordHistoryRepository extends JpaRepository<AttendanceRecordHistory, Long> {

    List<AttendanceRecordHistory> findByRecordIdOrderByIdAsc(Long recordId);

    List<AttendanceRecordHistory> findByEnrollmentIdOrderByCreatedAtAscIdAsc(Long enrollmentId);

    /** 출석부·등록 칸마다 가장 최근 이력의 사유. 사유가 없으면 null이다. 등록 조건은 인덱스를 타기 위해 함께 건다. */
    @Query("""
            SELECT h.sessionId AS sessionId, h.enrollmentId AS enrollmentId, h.reason AS reason
            FROM AttendanceRecordHistory h
            WHERE h.id IN (SELECT MAX(l.id) FROM AttendanceRecordHistory l
                           WHERE l.sessionId IN :sessionIds AND l.enrollmentId IN :enrollmentIds
                           GROUP BY l.sessionId, l.enrollmentId)
            """)
    List<CellReason> findLatestReasons(@Param("sessionIds") Collection<Long> sessionIds,
                                       @Param("enrollmentIds") Collection<Long> enrollmentIds);

    interface CellReason {
        Long getSessionId();

        Long getEnrollmentId();

        String getReason();
    }
}
