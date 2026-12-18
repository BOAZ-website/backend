package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SeasonWeekRepository extends JpaRepository<SeasonWeek, Long> {

    List<SeasonWeek> findByActivitySeasonIdOrderByWeekNoAsc(Long activitySeasonId);

    List<SeasonWeek> findByActivitySeasonIdInOrderByWeekNoAsc(List<Long> activitySeasonIds);
}
