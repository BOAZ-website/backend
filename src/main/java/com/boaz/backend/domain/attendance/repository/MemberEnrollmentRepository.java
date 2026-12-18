package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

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
}
