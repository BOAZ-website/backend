package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface SeasonWeekRepository extends JpaRepository<SeasonWeek, Long> {

    List<SeasonWeek> findByActivitySeasonIdOrderByWeekNoAsc(Long activitySeasonId);

    List<SeasonWeek> findByActivitySeasonIdInOrderByWeekNoAsc(List<Long> activitySeasonIds);

    /** 주차의 반기 id. 반기를 잠그기 전에 읽으므로 엔티티를 영속성 컨텍스트에 올리지 않게 값만 읽는다. */
    @Query("SELECT w.activitySeasonId FROM SeasonWeek w WHERE w.id = :id")
    Optional<Long> findSeasonIdById(@Param("id") Long id);

    /**
     * 휴강 변경(ATT-09)이 반기를 잠근 뒤 그 반기의 주차를 최신 커밋으로 읽는다({@code FOR UPDATE}). 잠금 읽기라
     * 반기 잠금을 기다리는 동안 다른 요청이 바꾼 휴강도 본다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM SeasonWeek w WHERE w.activitySeasonId = :seasonId ORDER BY w.weekNo")
    List<SeasonWeek> findBySeasonForUpdate(@Param("seasonId") Long seasonId);

    /** 반기 삭제(ATT-83). {@code SeasonCommandService#delete}가 반기를 배타 잠금한 뒤에만 부른다. */
    @Modifying
    @Query(value = "DELETE FROM season_week WHERE activity_season_id = :seasonId", nativeQuery = true)
    int deleteBySeasonId(@Param("seasonId") Long seasonId);
}
