package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 리더 제출. 제출을 만들고 고치는 쪽(출결-05 #283)은 반기를 공유 잠금하고 그룹을 배타 잠금한 뒤 쓴다
 * ({@code SeasonWriteGuard} 잠금 순서). 그래서 반기나 그룹을 배타 잠금한 쪽은 READ COMMITTED 일반 읽기로 참조를 본다.
 */
public interface AttendanceSubmissionRepository extends JpaRepository<AttendanceSubmission, Long> {

    /** ADV 출석부 조회(ATT-41)가 팀들의 ADV 제출을 한 번에 찾는다. 스터디 제출({@code round_no} 있음)은 뺀다. */
    List<AttendanceSubmission> findByGroupIdInAndWeekIdInAndRoundNoIsNull(Collection<Long> groupIds,
                                                                          Collection<Long> weekIds);

    /** 스터디 그룹의 회차 제출 전부. */
    List<AttendanceSubmission> findByGroupIdAndRoundNoIsNotNull(Long groupId);

    /** 그룹 제출이 쓴 가장 큰 회차 번호. 없으면 0(ATT-25·32의 계획 회차 하한). */
    @Query("SELECT COALESCE(MAX(s.roundNo), 0) FROM AttendanceSubmission s WHERE s.groupId = :groupId")
    int findMaxRoundNo(@Param("groupId") Long groupId);

    /** 휴강 변경(ATT-09)이 회차 순번을 밀 수 있는지 본다. {@code from} 이후 시작한 주차에 멘멘 제출이 있는지. 상태는 보지 않는다. */
    @Query("""
            SELECT COUNT(s) > 0 FROM AttendanceSubmission s
            JOIN SeasonWeek w ON w.id = s.weekId
            JOIN ActivityGroup g ON g.id = s.groupId
            WHERE g.activitySeasonId = :seasonId AND g.deletedAt IS NULL
              AND g.studyKind = com.boaz.backend.domain.attendance.entity.ActivityGroup.StudyKind.MENMEN
              AND w.startDate >= :from
            """)
    boolean existsMenmenFrom(@Param("seasonId") Long seasonId, @Param("from") LocalDate from);

    /** HOST 주차 입력 화면(ATT-68)이 팀·주차의 ADV 제출을 찾는다. */
    Optional<AttendanceSubmission> findByGroupIdAndWeekIdAndRoundNoIsNull(Long groupId, Long weekId);

    /**
     * HOST 제출(ATT-69)이 그룹을 배타 잠금한 뒤 팀·주차의 ADV 제출을 배타 잠금한다. UNIQUE인 {@code submission_key}로 찾아
     * 그 행만 잠근다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM AttendanceSubmission s WHERE s.submissionKey = :key")
    Optional<AttendanceSubmission> findBySubmissionKeyForUpdate(@Param("key") String key);

    default Optional<AttendanceSubmission> findAdvForUpdate(Long groupId, Long weekId) {
        return findBySubmissionKeyForUpdate("ADV:" + groupId + ":" + weekId);
    }

    /** HOST 제출(ATT-71)이 스터디 회차의 제출을 배타 잠금한다. */
    default Optional<AttendanceSubmission> findStudyForUpdate(Long groupId, int roundNo) {
        return findBySubmissionKeyForUpdate("STUDY:" + groupId + ":" + roundNo);
    }

    /**
     * 제출 승인(ATT-46)이 잠그기 전에 제출의 그룹과 그룹 종류를 찾는다. 엔티티를 읽지 않아, 잠근 뒤 다시 읽을 때 영속성
     * 컨텍스트에 남은 옛 값을 받지 않는다.
     */
    @Query("""
            SELECT s.groupId AS groupId, g.groupType AS groupType
            FROM AttendanceSubmission s JOIN ActivityGroup g ON g.id = s.groupId
            WHERE s.id = :id
            """)
    Optional<Target> findTargetById(@Param("id") Long id);

    interface Target {
        Long getGroupId();

        ActivityGroup.GroupType getGroupType();
    }

    /** 제출 승인(ATT-46)이 그룹을 배타 잠금한 뒤 제출을 배타 잠금해 다시 읽는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM AttendanceSubmission s WHERE s.id = :id")
    Optional<AttendanceSubmission> findByIdForUpdate(@Param("id") Long id);

    /**
     * HOST 재제출(ATT-69). 제출 시각을 바꾸고 version을 1 올린다. 시각이 같아도 version이 오르도록 직접 UPDATE한다. 제출 행을
     * 배타 잠금한 쓰기만 부르고, 부른 뒤 엔티티를 다시 읽는다.
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE AttendanceSubmission s SET s.submittedAt = :now, s.version = s.version + 1 WHERE s.id = :id")
    int resubmit(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** HOST 스터디 재제출(ATT-71). 승인된 제출이어도 승인 대기로 되돌리고 진행일의 주차로 바꾼다. 부르는 조건은 {@link #resubmit}과 같다. */
    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE AttendanceSubmission s
            SET s.status = com.boaz.backend.domain.attendance.entity.AttendanceSubmission.Status.PENDING,
                s.weekId = :weekId, s.submittedAt = :now, s.version = s.version + 1
            WHERE s.id = :id
            """)
    int resubmitStudy(@Param("id") Long id, @Param("weekId") Long weekId, @Param("now") LocalDateTime now);

    /** 직접 입력(ATT-42)이 그룹을 배타 잠금한 뒤 같은 팀·주차의 ADV 제출이 승인 대기인지 본다. */
    boolean existsByGroupIdAndWeekIdAndRoundNoIsNullAndStatus(Long groupId, Long weekId,
                                                              AttendanceSubmission.Status status);

    /** 그룹 수정(ATT-27)의 부문 변경 제한. 상태와 관계없이 제출이 있는지 본다. */
    boolean existsByGroupId(Long groupId);

    /** 그룹 삭제(ATT-28)의 제한. */
    boolean existsByGroupIdAndStatus(Long groupId, AttendanceSubmission.Status status);

    /** 반기 수정(ATT-04)이 지울 주차를 제출이 가리키는지 본다. */
    boolean existsByWeekIdIn(Collection<Long> weekIds);

    /** 휴강 변경(ATT-09)의 영향 건수. */
    long countByWeekIdAndStatus(Long weekId, AttendanceSubmission.Status status);

    /** 반기 삭제(ATT-83)의 방어 검사. 삭제 표시한 그룹의 제출도 본다. */
    @Query("SELECT COUNT(s) > 0 FROM AttendanceSubmission s"
            + " WHERE s.groupId IN (SELECT g.id FROM ActivityGroup g WHERE g.activitySeasonId = :seasonId)")
    boolean existsBySeasonId(@Param("seasonId") Long seasonId);
}
