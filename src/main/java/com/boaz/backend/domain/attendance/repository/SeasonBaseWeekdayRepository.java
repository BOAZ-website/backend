package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface SeasonBaseWeekdayRepository extends JpaRepository<SeasonBaseWeekday, Long> {

    List<SeasonBaseWeekday> findByActivitySeasonId(Long activitySeasonId);

    /** 반기 삭제(ATT-83). {@code SeasonCommandService#delete}가 반기를 배타 잠금한 뒤에만 부른다. */
    @Modifying
    @Query(value = "DELETE FROM season_base_weekday WHERE activity_season_id = :seasonId", nativeQuery = true)
    int deleteBySeasonId(@Param("seasonId") Long seasonId);
}
