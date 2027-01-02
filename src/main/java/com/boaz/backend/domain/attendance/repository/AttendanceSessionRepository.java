package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.global.common.enums.Track;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AttendanceSessionRepository extends JpaRepository<AttendanceSession, Long> {

    Optional<AttendanceSession> findBySessionKey(String sessionKey);

    /** BASE 출석부 조회(ATT-37)가 한 부문의 여러 주차 출석부를 한 번에 찾는다. */
    List<AttendanceSession> findByActivityTypeAndTrackAndWeekIdIn(AttendanceSession.ActivityType activityType,
                                                                   Track track, Collection<Long> weekIds);

    /** ADV 조회(ATT-41·85)가 부문 출석부를 한 번에 찾는다. ADV 팀 출석부에는 부문이 없어 들어오지 않는다. */
    List<AttendanceSession> findByActivityTypeAndTrackInAndWeekIdIn(AttendanceSession.ActivityType activityType,
                                                                     Collection<Track> tracks,
                                                                     Collection<Long> weekIds);

    /** ADV 출석부 조회(ATT-41)가 팀들의 출석부를 한 번에 찾는다. {@code group_id}는 ADV 출석부에만 있다. */
    List<AttendanceSession> findByGroupIdInAndWeekIdIn(Collection<Long> groupIds, Collection<Long> weekIds);

    /** 스터디 회차들의 출석부. 회차마다 출결 행 수만큼 있다. */
    List<AttendanceSession> findByStudyRoundIdIn(Collection<Long> studyRoundIds);

    /**
     * 반기 수정(ATT-04)이 지울 주차를 출석부가 가리키는지 본다. 출석부를 만드는 쪽은 반기를 먼저 공유 잠금하므로
     * ({@code SeasonWriteGuard#lockForWrite}), 반기를 배타 잠금한 뒤의 일반 읽기로 충분하다.
     */
    boolean existsByWeekIdIn(Collection<Long> weekIds);

    /** 휴강 변경(ATT-09)의 영향 건수. */
    long countByWeekId(Long weekId);

    /**
     * {@link #insertIfAbsent} 뒤에 다시 읽을 때 쓴다. 잠금 읽기라 REPEATABLE READ 스냅숏이 아니라 최신 커밋을 본다.
     * 다른 요청이 먼저 만든 출석부도 이 읽기로 찾는다.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT s FROM AttendanceSession s WHERE s.sessionKey = :sessionKey")
    Optional<AttendanceSession> findBySessionKeyForShare(@Param("sessionKey") String sessionKey);

    /**
     * 출석부가 없을 때만 넣는다. 같은 {@code session_key}가 이미 있으면(동시에 먼저 만든 요청 포함) 기존 행을 그대로 둔다.
     * 중복 키 예외를 내지 않으므로 호출한 트랜잭션이 롤백 대상이 되지 않는다. 넣은 뒤에는 {@link #findBySessionKeyForShare}로 다시 읽는다.
     * 활동별 필수 칸이 빠지면 CHECK 위반으로 실패한다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query(value = """
            INSERT INTO attendance_session
                (activity_season_id, activity_type, week_id, group_id, event_id, event_column_id,
                 study_round_id, track, study_row, held_on)
            VALUES (:seasonId, :activityType, :weekId, :groupId, :eventId, :eventColumnId,
                    :studyRoundId, :track, :studyRow, :heldOn)
            ON DUPLICATE KEY UPDATE id = id
            """, nativeQuery = true)
    int insertIfAbsent(@Param("seasonId") Long seasonId,
                       @Param("activityType") String activityType,
                       @Param("weekId") Long weekId,
                       @Param("groupId") Long groupId,
                       @Param("eventId") Long eventId,
                       @Param("eventColumnId") Long eventColumnId,
                       @Param("studyRoundId") Long studyRoundId,
                       @Param("track") String track,
                       @Param("studyRow") String studyRow,
                       @Param("heldOn") LocalDate heldOn);

    /**
     * 반기 삭제(ATT-83)의 방어 검사. 출결 기록은 출석부를 가리켜야 하므로(NOT NULL FK) 출석부가 없으면 기록도 없다.
     * 출석부를 만드는 쪽은 반기를 먼저 공유 잠금하므로, 반기를 배타 잠금한 뒤의 일반 읽기(READ COMMITTED)로 충분하다.
     */
    boolean existsByActivitySeasonId(Long activitySeasonId);
}
