package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.ScoreRuleSet;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScoreRuleSetRepository extends JpaRepository<ScoreRuleSet, Long> {
}
