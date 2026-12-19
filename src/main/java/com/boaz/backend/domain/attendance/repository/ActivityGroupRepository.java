package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ActivityGroupRepository extends JpaRepository<ActivityGroup, Long> {

    /** 반기의 살아 있는 그룹(ATT-24). 정렬은 호출하는 쪽이 한다. */
    @Query("SELECT g FROM ActivityGroup g WHERE g.activitySeasonId = :seasonId AND g.deletedAt IS NULL")
    List<ActivityGroup> findLiveBySeason(@Param("seasonId") Long seasonId);

    /** 반기 삭제(ATT-83). {@code SeasonCommandService#delete}가 반기를 배타 잠금한 뒤에만 부른다. */
    @Modifying
    @Query(value = "DELETE FROM activity_group WHERE activity_season_id = :seasonId", nativeQuery = true)
    int deleteBySeasonId(@Param("seasonId") Long seasonId);

    /** 반기 삭제(ATT-83)가 그룹장 이력을 지울 때 쓴다. 취소한 그룹도 포함한다. */
    @Query(value = "SELECT id FROM activity_group WHERE activity_season_id = :seasonId ORDER BY id", nativeQuery = true)
    List<Long> findIdsBySeasonId(@Param("seasonId") Long seasonId);
}
