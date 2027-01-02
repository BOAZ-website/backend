package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AttendanceRecordRepository extends JpaRepository<AttendanceRecord, Long> {

    /** 휴강 변경(ATT-09)의 영향 건수. 그 주차 출석부들의 출결 기록 수. */
    @Query("SELECT COUNT(r) FROM AttendanceRecord r WHERE r.sessionId IN"
            + " (SELECT s.id FROM AttendanceSession s WHERE s.weekId = :weekId)")
    long countByWeekId(@Param("weekId") Long weekId);

    Optional<AttendanceRecord> findBySessionIdAndEnrollmentId(Long sessionId, Long enrollmentId);

    Optional<AttendanceRecord> findBySessionIdAndGuestId(Long sessionId, Long guestId);

    List<AttendanceRecord> findBySessionId(Long sessionId);

    List<AttendanceRecord> findBySessionIdIn(Collection<Long> sessionIds);

    /**
     * 잠금 읽기로 찾은 칸 기록의 id와 version. 잠금 읽기는 REPEATABLE READ 스냅숏이 아니라 최신 커밋을 본다.
     *
     * <p>엔티티가 아니라 두 값만 읽는다. 영속성 컨텍스트에 같은 기록의 옛 엔티티가 있으면 엔티티 잠금 조회는 버전이
     * 다르다며 예외를 내고 트랜잭션을 롤백 전용으로 만든다. 값만 읽으면 그런 일 없이 최신 version을 알 수 있다.
     */
    interface LockedRecord {
        Long getId();

        Long getVersion();
    }

    /** 고치거나 지울 칸을 잠근다({@code FOR UPDATE}). 트랜잭션이 끝날 때까지 다른 요청은 이 칸을 고치지 못한다. */
    @Query(value = "SELECT `id`, `version` FROM attendance_record"
            + " WHERE session_id = :sessionId AND enrollment_id = :enrollmentId FOR UPDATE", nativeQuery = true)
    Optional<LockedRecord> lockForUpdateByEnrollment(@Param("sessionId") Long sessionId,
                                                     @Param("enrollmentId") Long enrollmentId);

    @Query(value = "SELECT `id`, `version` FROM attendance_record"
            + " WHERE session_id = :sessionId AND guest_id = :guestId FOR UPDATE", nativeQuery = true)
    Optional<LockedRecord> lockForUpdateByGuest(@Param("sessionId") Long sessionId, @Param("guestId") Long guestId);

    /**
     * 읽기만 할 칸을 공유 잠금한다({@code FOR SHARE}). 충돌을 알려 줄 최신 기록을 읽을 때 쓴다. 같은 칸을 동시에 처음
     * 입력한 요청 여럿이 함께 읽어도 서로 막지 않는다.
     */
    @Query(value = "SELECT `id`, `version` FROM attendance_record"
            + " WHERE session_id = :sessionId AND enrollment_id = :enrollmentId FOR SHARE", nativeQuery = true)
    Optional<LockedRecord> lockForShareByEnrollment(@Param("sessionId") Long sessionId,
                                                    @Param("enrollmentId") Long enrollmentId);

    @Query(value = "SELECT `id`, `version` FROM attendance_record"
            + " WHERE session_id = :sessionId AND guest_id = :guestId FOR SHARE", nativeQuery = true)
    Optional<LockedRecord> lockForShareByGuest(@Param("sessionId") Long sessionId, @Param("guestId") Long guestId);

    /**
     * 기록이 없던 칸에 처음 넣는다. 같은 칸(UNIQUE {@code (session_id, enrollment_id)}·{@code (session_id, guest_id)})에
     * 이미 기록이 있으면 넣지 않고 0을 돌려준다. 다른 요청이 같은 칸을 넣는 중이면 그 요청이 끝날 때까지 기다린다.
     *
     * <p>중복 키 예외를 내지 않으므로 호출한 트랜잭션이 롤백 전용이 되지 않는다. {@code IGNORE}는 FK·CHECK 위반도
     * 경고로 바꿔 0을 돌려주므로, 0이면 호출하는 쪽이 기록을 다시 읽어 중복인지 확인한다.
     * local 프로필(Flyway 없이 Hibernate가 테이블을 만듦)에는 {@code version}·{@code updated_at} 기본값이 없어 직접 넣는다.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT IGNORE INTO attendance_record
                (session_id, enrollment_id, guest_id, status, modifier, source, recorded_by, `version`, updated_at)
            VALUES (:sessionId, :enrollmentId, :guestId, :status, :modifier, :source, :recordedBy, 0, :updatedAt)
            """, nativeQuery = true)
    int insertIfAbsent(@Param("sessionId") Long sessionId,
                       @Param("enrollmentId") Long enrollmentId,
                       @Param("guestId") Long guestId,
                       @Param("status") String status,
                       @Param("modifier") String modifier,
                       @Param("source") String source,
                       @Param("recordedBy") Long recordedBy,
                       @Param("updatedAt") LocalDateTime updatedAt);

    /**
     * 컬럼 값은 그대로 두고 version만 올린다. 스터디 진행일처럼 기록 밖의 값이 바뀌었을 때 쓴다. 호출하는 쪽은 기록을 배타 잠금한 뒤
     * 부르고, 엔티티를 다시 읽는다. 이미 배타 잠금한 엔티티에는 {@code PESSIMISTIC_FORCE_INCREMENT}가 version을 올리지 않는다.
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE AttendanceRecord r SET r.version = r.version + 1, r.updatedAt = :updatedAt WHERE r.id = :id")
    int bumpVersion(@Param("id") Long id, @Param("updatedAt") LocalDateTime updatedAt);

    /**
     * 반기 등록에 출결 기록이 있는지 잠금 읽기로 본다(ATT-21 구분 변경, ATT-22 취소). 호출하는 쪽은 반기 등록 행을 먼저
     * 배타 잠금한다(전역 잠금 순서). 확인한 뒤 커밋할 때까지 이 등록의 기록이 생기지 않는 것은, 기록 쓰기가 등록을 먼저
     * 공유 잠금해 그 배타 잠금 뒤에 줄 서기 때문이다. REPEATABLE READ인 ATT-22는 행이 없으면 그 범위에 갭 잠금도 걸리고,
     * READ COMMITTED인 ATT-21은 갭 잠금 없이 이 순서에만 기댄다.
     */
    @Query(value = "SELECT id FROM attendance_record WHERE enrollment_id = :enrollmentId LIMIT 1 FOR SHARE",
            nativeQuery = true)
    List<Long> lockAnyByEnrollmentForShare(@Param("enrollmentId") Long enrollmentId);

    /**
     * 등록에 그 부문의 출결 기록(BASE와 ADV 부문 출석부는 출석부 부문, ADV 팀 출석부는 팀 부문)이 있는지 잠금 읽기로 본다
     * (ATT-21 병행 부문 변경).
     * 출석부와 그룹은 일반 읽기이므로 호출하는 쪽은 READ COMMITTED로 등록 행을 먼저 배타 잠금한다.
     */
    @Query(value = "SELECT r.id FROM attendance_record r JOIN attendance_session s ON s.id = r.session_id"
            + " LEFT JOIN activity_group g ON g.id = s.group_id"
            + " WHERE r.enrollment_id = :enrollmentId AND (s.track = :track OR g.track = :track)"
            + " LIMIT 1 FOR SHARE OF r", nativeQuery = true)
    List<Long> lockAnyByEnrollmentAndTrackForShare(@Param("enrollmentId") Long enrollmentId,
                                                   @Param("track") String track);

    /**
     * 팀들이 비대면({@code REMOTE} 기록이 한 명 이상)이었던 주차(ATT-41 {@code team_remote_count}). 지금은 팀원이 아닌
     * 회원의 기록도 그 주차의 팀 활동이므로 센다. 배정일이 든 주차보다 앞 주차에 적은 그 팀원의 기록은 세지 않는다.
     */
    @Query("""
            SELECT DISTINCT s.groupId AS groupId, s.weekId AS weekId
            FROM AttendanceRecord r
            JOIN AttendanceSession s ON s.id = r.sessionId
            JOIN SeasonWeek w ON w.id = s.weekId
            LEFT JOIN GroupMembership gm ON gm.groupId = s.groupId AND gm.enrollmentId = r.enrollmentId
            WHERE s.groupId IN :groupIds
              AND r.status = com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status.REMOTE
              AND (gm.assignedOn IS NULL OR gm.assignedOn <= w.endDate)
            """)
    List<TeamWeek> findRemoteTeamWeeks(@Param("groupIds") Collection<Long> groupIds);

    /**
     * {@link #findRemoteTeamWeeks}를 부문 출석부에서 한다. 부문 출석부에는 다른 팀과 팀이 없는 회원의 기록도 있어 지금 팀원의
     * 기록만 본다. 배정일이 든 주차보다 앞 주차의 기록은 같은 이유로 세지 않는다.
     */
    @Query("""
            SELECT DISTINCT gm.groupId AS groupId, s.weekId AS weekId
            FROM AttendanceRecord r
            JOIN AttendanceSession s ON s.id = r.sessionId
            JOIN SeasonWeek w ON w.id = s.weekId
            JOIN GroupMembership gm ON gm.enrollmentId = r.enrollmentId
            JOIN ActivityGroup g ON g.id = gm.groupId
            WHERE g.id IN :groupIds AND s.groupId IS NULL AND s.track = g.track
              AND s.activityType = com.boaz.backend.domain.attendance.entity.AttendanceSession.ActivityType.ADV
              AND r.status = com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status.REMOTE
              AND (gm.assignedOn IS NULL OR gm.assignedOn <= w.endDate)
            """)
    List<TeamWeek> findRemoteTeamWeeksInTrackSessions(@Param("groupIds") Collection<Long> groupIds);

    interface TeamWeek {
        Long getGroupId();

        Long getWeekId();
    }

    /**
     * 등록들의 병행 부문 공식 기록({@code ParallelAbsenceCalculator}). BASE와 ADV 부문 출석부는 출석부 부문, ADV 팀 출석부는 팀
     * 부문이 등록의 병행 부문과 같은 기록이다. 스터디·행사 출석부에는 부문과 그룹이 없어 들어오지 않는다. 소속을 해제한 팀의 기록도 준다.
     */
    @Query("""
            SELECT r.enrollmentId AS enrollmentId, s.groupId AS groupId, s.weekId AS weekId, s.heldOn AS heldOn,
                   r.status AS status
            FROM AttendanceRecord r
            JOIN AttendanceSession s ON s.id = r.sessionId
            JOIN MemberEnrollment e ON e.id = r.enrollmentId
            LEFT JOIN ActivityGroup g ON g.id = s.groupId
            WHERE r.enrollmentId IN :enrollmentIds AND (s.track = e.parallelTrack OR g.track = e.parallelTrack)
            """)
    List<ParallelRecord> findParallelRecords(@Param("enrollmentIds") Collection<Long> enrollmentIds);

    interface ParallelRecord {
        Long getEnrollmentId();

        /** ADV 팀 출석부의 팀. BASE와 ADV 부문 출석부면 null. */
        Long getGroupId();

        Long getWeekId();

        /** BASE 진행일. ADV면 null. */
        LocalDate getHeldOn();

        AttendanceRecord.Status getStatus();
    }

    /**
     * 그룹 출석부에 공식 출결 기록이 있는지 잠금 읽기로 본다(ATT-27 부문 변경, ATT-28 삭제). 출석부는 잠그지 않고 기록만
     * 잠근다. 출석부는 일반 읽기이므로 호출하는 쪽은 READ COMMITTED로 그룹 행을 먼저 배타 잠금한다. 그룹 출석부에 기록을
     * 쓰는 경로(ADV 직접 입력 ATT-42)도 그룹을 먼저 배타 잠금하므로 이 확인이 유효하다.
     */
    @Query(value = "SELECT r.id FROM attendance_session s JOIN attendance_record r ON r.session_id = s.id"
            + " WHERE s.group_id = :groupId LIMIT 1 FOR SHARE OF r", nativeQuery = true)
    List<Long> lockAnyByGroupForShare(@Param("groupId") Long groupId);

    /** {@link #lockAnyByGroupForShare}와 같은 확인을 스터디 회차 출석부에서 한다. 회차 출석부는 그룹이 아니라 회차를 가리킨다. */
    @Query(value = "SELECT r.id FROM study_round sr JOIN attendance_session s ON s.study_round_id = sr.id"
            + " JOIN attendance_record r ON r.session_id = s.id"
            + " WHERE sr.group_id = :groupId LIMIT 1 FOR SHARE OF r", nativeQuery = true)
    List<Long> lockAnyByStudyGroupForShare(@Param("groupId") Long groupId);
}
