package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SeasonBaseWeekdayRepository extends JpaRepository<SeasonBaseWeekday, Long> {

    List<SeasonBaseWeekday> findByActivitySeasonId(Long activitySeasonId);
}
