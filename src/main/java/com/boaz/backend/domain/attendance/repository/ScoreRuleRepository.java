package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.ScoreRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ScoreRuleRepository extends JpaRepository<ScoreRule, Long> {

    List<ScoreRule> findByRuleSetId(Long ruleSetId);
}
