package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

    /** 병행 수료 계산용. 회원들의 살아 있는 BASE·ADV 등록과 그 반기 상태. */
    @Query("""
            SELECT e.memberId AS memberId, e.seasonRole AS seasonRole, e.parallelTrack AS parallelTrack,
                   s.status AS seasonStatus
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

        ActivitySeason.Status getSeasonStatus();
    }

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

    /** 등록 행을 잠그고 최신 커밋 값을 읽는다. 취소된 행도 돌려준다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM MemberEnrollment e WHERE e.id = :id")
    Optional<MemberEnrollment> findByIdForUpdate(@Param("id") Long id);
}
