package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ActivityGroupRepository extends JpaRepository<ActivityGroup, Long> {

    /** 반기의 살아 있는 그룹(ATT-24). 정렬은 호출하는 쪽이 한다. */
    @Query("SELECT g FROM ActivityGroup g WHERE g.activitySeasonId = :seasonId AND g.deletedAt IS NULL")
    List<ActivityGroup> findLiveBySeason(@Param("seasonId") Long seasonId);

    /**
     * 그룹 쓰기(ATT-27~31)가 반기를 잠그기 전에 그룹의 반기를 찾는 읽기. 엔티티를 올리지 않아, 뒤의 잠금 읽기가 옛 엔티티를
     * 돌려주지 않는다. 삭제한 그룹은 없는 것으로 본다.
     */
    @Query("SELECT g.activitySeasonId FROM ActivityGroup g WHERE g.id = :id AND g.deletedAt IS NULL")
    Optional<Long> findLiveSeasonIdById(@Param("id") Long id);

    /** 그룹 행을 배타 잠금하고 최신 커밋 값을 읽는다. 삭제한 행도 돌려준다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT g FROM ActivityGroup g WHERE g.id = :id")
    Optional<ActivityGroup> findByIdForUpdate(@Param("id") Long id);

    /**
     * 그룹 행을 공유 잠금한다(HOST 계정 발급 ATT-81). 그룹장 교체(ATT-31)·그룹 삭제(ATT-28)는 그룹 행을 배타 잠금하므로,
     * 발급이 현재 그룹장을 읽고 계정을 넣는 동안 그룹장이 바뀌지 않는다. 호출하는 쪽은 반기 행을 먼저 잠근다.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT g FROM ActivityGroup g WHERE g.id = :id")
    Optional<ActivityGroup> findByIdForShare(@Param("id") Long id);

    /** version만 1 올린다. 그룹 행을 배타 잠금한 쓰기만 부른다({@code GroupWriteGuard#bumpVersion}). */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE ActivityGroup g SET g.version = g.version + 1 WHERE g.id = :id")
    int incrementVersion(@Param("id") Long id);

    /** 반기 삭제(ATT-83). {@code SeasonCommandService#delete}가 반기를 배타 잠금한 뒤에만 부른다. */
    @Modifying
    @Query(value = "DELETE FROM activity_group WHERE activity_season_id = :seasonId", nativeQuery = true)
    int deleteBySeasonId(@Param("seasonId") Long seasonId);

    /** 반기 삭제(ATT-83)가 그룹장 이력을 지울 때 쓴다. 취소한 그룹도 포함한다. */
    @Query(value = "SELECT id FROM activity_group WHERE activity_season_id = :seasonId ORDER BY id", nativeQuery = true)
    List<Long> findIdsBySeasonId(@Param("seasonId") Long seasonId);
}
