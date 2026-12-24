package com.boaz.backend.domain.admin.repository;

import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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
 * 아래 현재 그룹장 조회는 모두 이전 그룹장을 돌려주지 않는다.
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

    /**
     * 그룹들의 현재 그룹장과 회원 이름(ATT-24·25 {@code leader}). {@link #findCurrentLeader}와 달리 등록 취소 여부로
     * 거르지 않는다. 그룹장으로 지정할 때 취소된 등록을 받지 않고(ATT-26·31), 그룹장 이력이 있는 등록은 취소할 수
     * 없어(ATT-22) 현재 그룹장의 등록은 늘 살아 있다.
     */
    @Query("""
            SELECT l.groupId AS groupId, e.id AS enrollmentId, m.id AS memberId, m.name AS name,
                   m.nameSuffix AS nameSuffix
            FROM AdminGroupLeader l
            JOIN MemberEnrollment e ON e.id = l.enrollmentId
            JOIN Member m ON m.id = e.memberId
            WHERE l.groupId IN :groupIds AND l.revokedAt IS NULL
            """)
    List<LeaderName> findCurrentLeaderNames(@Param("groupIds") Collection<Long> groupIds);

    interface LeaderName {
        Long getGroupId();

        Long getEnrollmentId();

        Long getMemberId();

        String getName();

        String getNameSuffix();
    }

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
     * 회원이 HOST 계정을 유지할 그룹을 맡고 있는지(HOST 계정 정리). 삭제되지 않은 그룹의 현재 그룹장이고 그 그룹의 반기가
     * DRAFT 또는 ACTIVE이면 유지한다. 스터디 운영 기간이 끝나도 반기가 ACTIVE면 HOST가 제출할 수 있어(ATT-70·71, 출결 담당
     * 결정 2026-12-19) 운영 기간으로 거르지 않는다(#285 오너 결정 2026-12-24). 시작 전 반기의 그룹장도 유지한다.
     *
     * @param excludedGroupId 방금 해임한 그룹. 없으면 null
     */
    @Query("""
            SELECT CASE WHEN COUNT(l) > 0 THEN true ELSE false END
            FROM AdminGroupLeader l
            JOIN MemberEnrollment e ON e.id = l.enrollmentId AND e.deletedAt IS NULL
            JOIN ActivityGroup g ON g.id = l.groupId AND g.deletedAt IS NULL
            JOIN ActivitySeason s ON s.id = g.activitySeasonId
            WHERE e.memberId = :memberId AND l.revokedAt IS NULL
              AND (:excludedGroupId IS NULL OR l.groupId <> :excludedGroupId)
              AND s.status IN (com.boaz.backend.domain.attendance.entity.ActivitySeason.Status.DRAFT,
                               com.boaz.backend.domain.attendance.entity.ActivitySeason.Status.ACTIVE)
            """)
    boolean existsAccountKeepingGroup(@Param("memberId") Long memberId,
                                      @Param("excludedGroupId") Long excludedGroupId);

    /**
     * 반기 종료 정리({@code cleanupHostAccounts}) 대상 후보. 그 반기에 그룹장 행(현재·해임)이 있는 회원의 삭제되지 않은 HOST
     * 계정 id를 오름차순으로 돌려준다. 유지 여부는 잠근 뒤 {@link #existsAccountKeepingGroup}으로 다시 본다.
     */
    @Query("""
            SELECT DISTINCT a.id
            FROM AdminGroupLeader l
            JOIN MemberEnrollment e ON e.id = l.enrollmentId
            JOIN Admin a ON a.memberId = e.memberId AND a.deletedAt IS NULL
            WHERE l.activitySeasonId = :seasonId
              AND a.role = com.boaz.backend.domain.admin.entity.Admin.Role.HOST
            ORDER BY a.id
            """)
    List<Long> findLiveHostAdminIdsLedInSeason(@Param("seasonId") Long seasonId);

    /**
     * 반기 등록이 그룹장 이력(현재·과거)에 있는지 잠금 읽기로 본다(ATT-22). 행이 없으면 그 범위에 갭 잠금이 걸려 확인한
     * 뒤 커밋할 때까지 이 등록을 그룹장으로 넣지 못한다. 호출하는 쪽은 반기 등록 행을 먼저 잠근다(전역 잠금 순서).
     */
    @Query(value = "SELECT id FROM admin_group_leader WHERE enrollment_id = :enrollmentId LIMIT 1 FOR SHARE",
            nativeQuery = true)
    List<Long> lockAnyByEnrollmentForShare(@Param("enrollmentId") Long enrollmentId);

    /**
     * 그룹의 현재 그룹장 행을 배타 잠금한다(ATT-28 해임). {@code uk_current_group_leader} 등호로 찾아 그 행만 잠근다.
     * 호출하는 쪽은 그룹 행을 먼저 배타 잠금한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM AdminGroupLeader l WHERE l.currentGroupId = :groupId")
    Optional<AdminGroupLeader> lockCurrentByGroupId(@Param("groupId") Long groupId);

    /**
     * 반기 삭제(ATT-83). 그룹의 현재·해임 그룹장 행을 모두 지운다. 이 표에는 반기로 시작하는 인덱스가 없어
     * {@code activity_season_id} 조건으로 지우면 표 전체를 훑으며 다른 반기 행까지 잠그므로, 그룹 id로 지운다.
     */
    @Modifying
    @Query(value = "DELETE FROM admin_group_leader WHERE group_id IN (:groupIds)", nativeQuery = true)
    int deleteByGroupIdIn(@Param("groupIds") Collection<Long> groupIds);
}
