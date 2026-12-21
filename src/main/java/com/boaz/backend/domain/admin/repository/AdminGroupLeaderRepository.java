package com.boaz.backend.domain.admin.repository;

import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 리더십 파생과 {@code ScopeGuard} 축 ②가 쓸 리포지토리.
 *
 * <p>"현재 그룹장"은 {@code revoked_at}이 NULL인 행이다. 그룹장을 교체하면 이전 행에 {@code revoked_at}이 채워지므로,
 * 아래 두 조회 모두 이전 그룹장을 돌려주지 않는다.
 */
public interface AdminGroupLeaderRepository extends JpaRepository<AdminGroupLeader, Long> {

    /**
     * 그룹의 현재 그룹장을 그룹장 → 반기 등록 → 동아리원 → 관리자 계정 순서로 찾는다.
     * 관리자 계정이 없는 그룹장도 돌려주며, 그때 {@link CurrentGroupLeader#getAdminId()}는 NULL이다.
     * 취소된 반기 등록은 그룹장으로 보지 않는다.
     */
    @Query("""
            SELECT l.groupId AS groupId, l.enrollmentId AS enrollmentId,
                   m.id AS memberId, a.id AS adminId
            FROM AdminGroupLeader l
            JOIN MemberEnrollment e ON e.id = l.enrollmentId AND e.deletedAt IS NULL
            JOIN Member m ON m.id = e.memberId
            LEFT JOIN Admin a ON a.memberId = m.id AND a.deletedAt IS NULL
            WHERE l.groupId = :groupId AND l.revokedAt IS NULL
            """)
    Optional<CurrentGroupLeader> findCurrentLeader(@Param("groupId") Long groupId);

    interface CurrentGroupLeader {
        Long getGroupId();

        Long getEnrollmentId();

        Long getMemberId();

        /** 관리자 계정이 없으면 NULL. 삭제된 계정은 없는 것으로 본다. */
        Long getAdminId();
    }

    /**
     * 로그인한 관리자 계정이 ACTIVE 반기에서 지금 맡고 있는 그룹들. 겸임이면 여러 개다.
     * 관리자 계정 → 동아리원 → 반기 등록 → 현재 그룹장 → 그룹 순서로 찾고, 삭제된 그룹은 뺀다.
     */
    default List<ActivityGroup> findCurrentGroupsByAdminId(Long adminId) {
        return findCurrentGroupsByAdminIdAndSeasonStatus(adminId, ActivitySeason.Status.ACTIVE);
    }

    @Query("""
            SELECT g
            FROM Admin a
            JOIN MemberEnrollment e ON e.memberId = a.memberId AND e.deletedAt IS NULL
            JOIN ActivitySeason s ON s.id = e.activitySeasonId AND s.status = :seasonStatus
            JOIN AdminGroupLeader l ON l.enrollmentId = e.id AND l.revokedAt IS NULL
            JOIN ActivityGroup g ON g.id = l.groupId AND g.deletedAt IS NULL
            WHERE a.id = :adminId AND a.deletedAt IS NULL
            ORDER BY g.id
            """)
    List<ActivityGroup> findCurrentGroupsByAdminIdAndSeasonStatus(@Param("adminId") Long adminId,
                                                                  @Param("seasonStatus") ActivitySeason.Status seasonStatus);

    /**
     * 반기 등록이 그룹장 이력(현재·과거)에 있는지 잠금 읽기로 본다(ATT-22). 행이 없으면 그 범위에 갭 잠금이 걸려 확인한
     * 뒤 커밋할 때까지 이 등록을 그룹장으로 넣지 못한다. 호출하는 쪽은 반기 등록 행을 먼저 잠근다(전역 잠금 순서).
     */
    @Query(value = "SELECT id FROM admin_group_leader WHERE enrollment_id = :enrollmentId LIMIT 1 FOR SHARE",
            nativeQuery = true)
    List<Long> lockAnyByEnrollmentForShare(@Param("enrollmentId") Long enrollmentId);

    /**
     * 반기 삭제(ATT-83). 그룹의 현재·해임 그룹장 행을 모두 지운다. 이 표에는 반기로 시작하는 인덱스가 없어
     * {@code activity_season_id} 조건으로 지우면 표 전체를 훑으며 다른 반기 행까지 잠그므로, 그룹 id로 지운다.
     */
    @Modifying
    @Query(value = "DELETE FROM admin_group_leader WHERE group_id IN (:groupIds)", nativeQuery = true)
    int deleteByGroupIdIn(@Param("groupIds") Collection<Long> groupIds);
}
