package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface GroupMembershipRepository extends JpaRepository<GroupMembership, Long> {

    /** 그룹별 구성원 수(ATT-24). 구성원이 없는 그룹은 결과에 없다. */
    @Query("""
            SELECT gm.groupId AS groupId, COUNT(gm) AS memberCount
            FROM GroupMembership gm
            WHERE gm.groupId IN :groupIds
            GROUP BY gm.groupId
            """)
    List<MemberCount> countByGroupIdIn(@Param("groupIds") Collection<Long> groupIds);

    interface MemberCount {
        Long getGroupId();

        Long getMemberCount();
    }

    /** 그룹 구성원과 회원 이름·기수·구분(ATT-25). 정렬은 호출하는 쪽이 한다. */
    @Query("""
            SELECT gm.id AS membershipId, e.id AS enrollmentId, m.id AS memberId, m.name AS name,
                   m.nameSuffix AS nameSuffix, m.term AS term, e.seasonRole AS seasonRole
            FROM GroupMembership gm
            JOIN MemberEnrollment e ON e.id = gm.enrollmentId
            JOIN Member m ON m.id = e.memberId
            WHERE gm.groupId = :groupId
            """)
    List<MemberRow> findMembers(@Param("groupId") Long groupId);

    interface MemberRow {
        Long getMembershipId();

        Long getEnrollmentId();

        Long getMemberId();

        String getName();

        String getNameSuffix();

        Integer getTerm();

        MemberEnrollment.SeasonRole getSeasonRole();
    }
}
