package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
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

public interface MemberEnrollmentRepository extends JpaRepository<MemberEnrollment, Long> {

    /** 반기의 살아 있는 등록을 회원 기수·구분별로 센다. 정렬은 서비스가 한다. */
    @Query("""
            SELECT m.term AS term, e.seasonRole AS seasonRole, COUNT(e) AS count
            FROM MemberEnrollment e
            JOIN Member m ON m.id = e.memberId
            WHERE e.activitySeasonId = :seasonId AND e.deletedAt IS NULL
            GROUP BY m.term, e.seasonRole
            """)
    List<TermRoleCount> countLiveByTermAndRole(@Param("seasonId") Long seasonId);

    interface TermRoleCount {
        Integer getTerm();

        MemberEnrollment.SeasonRole getSeasonRole();

        Long getCount();
    }

    /** 반기 명단 행(등록 + 회원). 등록 취소 행도 넣는다. 필터·정렬은 서비스가 한다. */
    @Query("""
            SELECT new com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository$RosterRow(e, m)
            FROM MemberEnrollment e
            JOIN Member m ON m.id = e.memberId
            WHERE e.activitySeasonId = :seasonId
            """)
    List<RosterRow> findRoster(@Param("seasonId") Long seasonId);

    record RosterRow(MemberEnrollment enrollment, Member member) {
    }

    /**
     * 부문 출석부 명단(BASE ATT-37, ADV ATT-85). 취소하지 않은 {@code role} 등록 가운데 회원 부문이 {@code track}이거나 병행
     * 부문이 {@code track}인 행. 정렬은 서비스가 한다.
     */
    @Query("""
            SELECT new com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository$RosterRow(e, m)
            FROM MemberEnrollment e
            JOIN Member m ON m.id = e.memberId
            WHERE e.activitySeasonId = :seasonId AND e.deletedAt IS NULL
              AND e.seasonRole = :role
              AND (m.track = :track OR e.parallelTrack = :track)
            """)
    List<RosterRow> findTrackRoster(@Param("seasonId") Long seasonId, @Param("role") MemberEnrollment.SeasonRole role,
                                    @Param("track") Track track);

    /** 병행 수료 계산용. 회원들의 살아 있는 BASE·ADV 등록과 그 반기 상태. */
    @Query("""
            SELECT e.memberId AS memberId, e.seasonRole AS seasonRole, e.parallelTrack AS parallelTrack,
                   e.parallelQuitOn AS parallelQuitOn, s.status AS seasonStatus
            FROM MemberEnrollment e
            JOIN ActivitySeason s ON s.id = e.activitySeasonId
            WHERE e.memberId IN :memberIds AND e.deletedAt IS NULL
              AND e.seasonRole IN (com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole.BASE,
                                   com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole.ADV)
            """)
    List<TermEnrollment> findLiveTermEnrollments(@Param("memberIds") Collection<Long> memberIds);

    interface TermEnrollment {
        Long getMemberId();

        MemberEnrollment.SeasonRole getSeasonRole();

        Track getParallelTrack();

        LocalDate getParallelQuitOn();

        ActivitySeason.Status getSeasonStatus();
    }

    /** 재병행 금지(ATT-19·21) 확인용. 회원들의 다른 반기 병행 등록. 취소한 등록은 뺀다. 이전 반기인지는 호출하는 쪽이 본다. */
    @Query("""
            SELECT e FROM MemberEnrollment e
            WHERE e.memberId IN :memberIds AND e.activitySeasonId <> :seasonId AND e.deletedAt IS NULL
              AND e.parallelTrack IS NOT NULL
            """)
    List<MemberEnrollment> findLiveParallelEnrollmentsInOtherSeasons(@Param("memberIds") Collection<Long> memberIds,
                                                                     @Param("seasonId") Long seasonId);

    /**
     * 명단 추가(ATT-19)가 회원별 기존 등록(살아 있음·취소됨)을 고르는 잠금 없는 읽기. 없는 행을 잠그면 갭 잠금이 걸려
     * 동시 INSERT끼리 교착 상태가 되므로 여기서는 잠그지 않는다. 엔티티가 아니라 값만 읽어, 뒤의 잠금 읽기가 영속성
     * 컨텍스트에 남은 옛 값을 돌려주지 않게 한다.
     */
    @Query("""
            SELECT e.id AS id, e.memberId AS memberId, e.deletedAt AS deletedAt
            FROM MemberEnrollment e
            WHERE e.activitySeasonId = :seasonId AND e.memberId IN :memberIds
            """)
    List<EnrollmentState> findStates(@Param("seasonId") Long seasonId, @Param("memberIds") Collection<Long> memberIds);

    interface EnrollmentState {
        Long getId();

        Long getMemberId();

        LocalDateTime getDeletedAt();
    }

    /** 등록 수정·취소(ATT-21·22)가 잠그기 전에 반기·회원을 찾는 읽기. 엔티티를 읽지 않는 이유는 {@link #findStates}와 같다. */
    @Query("""
            SELECT e.id AS id, e.activitySeasonId AS activitySeasonId, e.memberId AS memberId
            FROM MemberEnrollment e
            WHERE e.id = :id AND e.deletedAt IS NULL
            """)
    Optional<EnrollmentKey> findLiveKey(@Param("id") Long id);

    interface EnrollmentKey {
        Long getId();

        Long getActivitySeasonId();

        Long getMemberId();
    }

    /**
     * 그룹 생성(ATT-26)·구성원 배정(ATT-29)이 잠그기 전에 등록의 반기·회원을 찾는 읽기. 취소된 등록도 돌려준다(잠근 뒤 판정).
     * 엔티티를 읽지 않는 이유는 {@link #findStates}와 같다.
     */
    @Query("""
            SELECT e.id AS id, e.activitySeasonId AS activitySeasonId, e.memberId AS memberId
            FROM MemberEnrollment e
            WHERE e.id IN :ids
            """)
    List<EnrollmentKey> findKeysByIdIn(@Param("ids") Collection<Long> ids);

    /**
     * 그룹 생성(ATT-26)·구성원 배정(ATT-29)이 등록을 기본 키 오름차순으로 배타 잠금하고 최신 커밋 값을 읽는다. 취소된 행도
     * 돌려준다. 있는 id만 넘긴다({@link #findKeysByIdIn}).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM MemberEnrollment e WHERE e.id IN :ids ORDER BY e.id")
    List<MemberEnrollment> lockForUpdateByIdIn(@Param("ids") Collection<Long> ids);

    /** 등록 행을 잠그고 최신 커밋 값을 읽는다. 취소된 행도 돌려준다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM MemberEnrollment e WHERE e.id = :id")
    Optional<MemberEnrollment> findByIdForUpdate(@Param("id") Long id);

    /**
     * 출결 기록 쓰기가 잠그기 전에 있는 등록 id만 고르는 잠금 없는 읽기. 없는 키를 잠금 읽기하면 갭 잠금이 걸려
     * 명단 추가(ATT-19)의 INSERT와 교착될 수 있어서, 있는 행만 {@link #lockForShareByIdIn}으로 잠근다.
     * 등록 행은 지우지 않고 취소 표시만 하므로(ATT-22) 여기서 본 행은 잠글 때도 있다.
     */
    @Query("SELECT e.id FROM MemberEnrollment e WHERE e.id IN :ids")
    List<Long> findExistingIds(@Param("ids") Collection<Long> ids);

    /**
     * 출결 기록 쓰기·그룹장 교체(ATT-31)·구성원 해제(ATT-30)가 등록을 공유 잠금({@code FOR SHARE})하고 최신 커밋 값으로
     * 취소 여부와 반기를 읽는다(해제는 줄 세우기에만 쓰고 결과는 버린다). 공유 잠금끼리는 서로 막지 않고, 등록을 배타 잠금하는 쪽(재참여 ATT-19, 수정·취소
     * ATT-21·22, 그룹 생성·배정 ATT-26·29)과만 순서가 정해진다. 기본 키 오름차순으로 잠근다. REPEATABLE READ인 출결 기록
     * 쓰기는 있는 id만 넘긴다({@link #findExistingIds}). READ COMMITTED인 그룹 쓰기는 없는 id에 갭 잠금이 걸리지 않는다.
     */
    @Query(value = "SELECT id, activity_season_id AS activitySeasonId, deleted_at IS NOT NULL AS cancelledFlag"
            + " FROM member_enrollment WHERE id IN (:ids) ORDER BY id FOR SHARE", nativeQuery = true)
    List<LockedEnrollment> lockForShareByIdIn(@Param("ids") Collection<Long> ids);

    /**
     * 부문 출결 입력(ATT-38·86)이 셀의 등록을 공유 잠금({@code FOR SHARE})하고 최신 커밋 값으로 그 부문 명단인지 가릴 값을
     * 읽는다. 명단 수정(ATT-21)의 구분·병행 부문·휴동 변경, 취소(ATT-22)는 등록을 배타 잠금하므로 그 앞뒤로 줄 선다. 기본 키
     * 오름차순으로 잠그고, REPEATABLE READ라 있는 id만 넘긴다({@link #findExistingIds}). 회원 행은 잠그지 않는다.
     */
    @Query(value = "SELECT id, activity_season_id AS activitySeasonId, member_id AS memberId,"
            + " season_role AS seasonRole, parallel_track AS parallelTrack, deleted_at IS NOT NULL AS cancelledFlag,"
            + " is_on_leave = TRUE AS onLeaveFlag"
            + " FROM member_enrollment WHERE id IN (:ids) ORDER BY id FOR SHARE", nativeQuery = true)
    List<LockedRosterEnrollment> lockRosterForShareByIdIn(@Param("ids") Collection<Long> ids);

    interface LockedRosterEnrollment extends LockedEnrollment {
        Long getMemberId();

        String getSeasonRole();

        String getParallelTrack();

        /** {@link LockedEnrollment#getCancelledFlag()}와 같은 이유로 정수로 받는다. */
        Number getOnLeaveFlag();

        default boolean isOnLeave() {
            return getOnLeaveFlag().intValue() != 0;
        }
    }

    interface LockedEnrollment {
        Long getId();

        Long getActivitySeasonId();

        /**
         * MySQL 불리언 식은 정수(1·0)로 온다. 이름을 {@code cancelled}로 두면 아래 {@link #isCancelled()}와 같은 속성이 되어,
         * 리플렉션 메서드 순서에 따라 projection이 이 메서드를 접근자로 못 찾는다("no accessor method").
         */
        Number getCancelledFlag();

        default boolean isCancelled() {
            return getCancelledFlag().intValue() != 0;
        }
    }

    /** 반기 삭제(ATT-83). {@code SeasonCommandService#delete}가 반기를 배타 잠금한 뒤에만 부른다. */
    @Modifying
    @Query(value = "DELETE FROM member_enrollment WHERE activity_season_id = :seasonId", nativeQuery = true)
    int deleteBySeasonId(@Param("seasonId") Long seasonId);
}
