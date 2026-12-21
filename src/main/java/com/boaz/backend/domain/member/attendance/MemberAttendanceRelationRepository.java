package com.boaz.backend.domain.member.attendance;

import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.service.GroupProgressPolicy;
import com.boaz.backend.global.common.enums.Track;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/**
 * {@link AttendanceTableRelations}가 쓰는 조회 전용 쿼리. 모두 잠금 없는 일반 읽기다. {@code MemberService}는 member를
 * {@code FOR UPDATE}로 잠근 뒤 이 쿼리를 부른다. 반기 등록·그룹장 지정 쪽은 같은 member를 먼저 잠가야 상태 변경·삭제와
 * 순서대로 처리된다(MEM-03 "상태 변경 제한", MEM-04 "동시 수정").
 */
public interface MemberAttendanceRelationRepository extends Repository<MemberEnrollment, Long> {

    /** 취소되지 않은 반기 등록이 있는지. 반기 상태는 보지 않는다. */
    boolean existsByMemberIdAndDeletedAtIsNull(Long memberId);

    /** ACTIVE 반기의 취소되지 않은 등록 중 병행 부문이 있는 것. ACTIVE 반기가 여럿이면 최근 반기가 앞이다. */
    @Query("""
            SELECT e.memberId AS memberId, e.parallelTrack AS parallelTrack
            FROM MemberEnrollment e
            JOIN ActivitySeason s ON s.id = e.activitySeasonId
            WHERE e.memberId IN :memberIds AND e.deletedAt IS NULL AND e.parallelTrack IS NOT NULL
              AND s.status = com.boaz.backend.domain.attendance.entity.ActivitySeason.Status.ACTIVE
            ORDER BY s.id DESC
            """)
    List<ParallelTrackRow> findCurrentParallelTracks(@Param("memberIds") Collection<Long> memberIds);

    interface ParallelTrackRow {
        Long getMemberId();

        Track getParallelTrack();
    }

    /**
     * 회원이 시작 전·진행 중 그룹의 현재 그룹장인 행 수. 해임된 그룹장, 취소된 반기 등록, 삭제된 그룹은 세지 않는다.
     * 진행 상태 조건은 {@link GroupProgressPolicy#NOT_ENDED_JPQL}이다.
     */
    @Query("SELECT COUNT(l) FROM AdminGroupLeader l"
            + " JOIN MemberEnrollment e ON e.id = l.enrollmentId AND e.deletedAt IS NULL"
            + " JOIN ActivityGroup g ON g.id = l.groupId AND g.deletedAt IS NULL"
            + " JOIN ActivitySeason s ON s.id = g.activitySeasonId"
            + " LEFT JOIN SeasonPeriod p ON p.id = g.seasonPeriodId"
            + " WHERE e.memberId = :memberId AND l.revokedAt IS NULL"
            + " AND " + GroupProgressPolicy.NOT_ENDED_JPQL)
    long countNotEndedLeaderships(@Param("memberId") Long memberId, @Param("today") LocalDate today);
}
