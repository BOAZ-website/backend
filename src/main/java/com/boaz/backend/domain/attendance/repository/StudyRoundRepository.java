package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.StudyRound;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** 스터디 회차. 만들고 고치는 쪽은 반기를 공유 잠금하고 그룹을 배타 잠금한다({@code GroupWriteGuard}). */
public interface StudyRoundRepository extends JpaRepository<StudyRound, Long> {

    List<StudyRound> findByGroupId(Long groupId);

    Optional<StudyRound> findByGroupIdAndRoundNo(Long groupId, Integer roundNo);

    /** 그룹이 만든 회차 행의 가장 큰 번호. 없으면 0(ATT-25·32의 계획 회차 하한). */
    @Query("SELECT COALESCE(MAX(r.roundNo), 0) FROM StudyRound r WHERE r.groupId = :groupId")
    int findMaxRoundNo(@Param("groupId") Long groupId);

    /** 휴강 변경(ATT-09)의 영향 건수. 진행일이 두 날짜 사이(양 끝 포함)인 회차 수. */
    @Query("""
            SELECT COUNT(r) FROM StudyRound r JOIN ActivityGroup g ON g.id = r.groupId
            WHERE g.activitySeasonId = :seasonId AND g.deletedAt IS NULL AND r.heldOn BETWEEN :from AND :to
            """)
    long countHeldBetween(@Param("seasonId") Long seasonId, @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** 휴강 변경(ATT-09)이 회차 순번을 밀 수 있는지 본다. 진행일이 {@code from} 이후인 멘멘 회차에 출결 기록이 있는지. */
    @Query("""
            SELECT COUNT(a) > 0 FROM AttendanceRecord a
            JOIN AttendanceSession s ON s.id = a.sessionId
            JOIN StudyRound r ON r.id = s.studyRoundId
            JOIN ActivityGroup g ON g.id = r.groupId
            WHERE g.activitySeasonId = :seasonId AND g.deletedAt IS NULL
              AND g.studyKind = com.boaz.backend.domain.attendance.entity.ActivityGroup.StudyKind.MENMEN
              AND r.heldOn >= :from
            """)
    boolean existsMenmenRecordFrom(@Param("seasonId") Long seasonId, @Param("from") LocalDate from);

    /** 반기 회차의 진행일과 그룹 기간(ATT-04 날짜 범위 검사). 진행일이 없는 회차는 뺀다. */
    @Query("""
            SELECT DISTINCT r.heldOn AS heldOn, g.seasonPeriodId AS seasonPeriodId
            FROM StudyRound r JOIN ActivityGroup g ON g.id = r.groupId
            WHERE g.activitySeasonId = :seasonId AND g.deletedAt IS NULL AND r.heldOn IS NOT NULL
            """)
    List<SubmissionItemRepository.HeldDate> findHeldDates(@Param("seasonId") Long seasonId);
}
