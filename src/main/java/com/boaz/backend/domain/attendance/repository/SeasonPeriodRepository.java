package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface SeasonPeriodRepository extends JpaRepository<SeasonPeriod, Long> {

    List<SeasonPeriod> findByActivitySeasonIdOrderByStartDateAsc(Long activitySeasonId);

    List<SeasonPeriod> findByActivitySeasonIdIn(Collection<Long> activitySeasonIds);
}
