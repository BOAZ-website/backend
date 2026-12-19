package com.boaz.backend.support;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.entity.ScoreRule;
import com.boaz.backend.domain.attendance.entity.ScoreRuleSet;
import com.boaz.backend.domain.attendance.service.RequiredScoreRuleKeys;
import com.boaz.backend.global.common.enums.Track;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 커밋하는 통합 테스트(@SpringBootTest)용 점수 규칙 버전. 반기는 점수 규칙 버전을 가리켜야 해서(FK) 반기보다 먼저 만들고,
 * 반기를 지운 뒤 {@link #delete}로 지운다.
 */
public record CommittedRuleSet(Long adminId, Long ruleSetId) {

    /** 트랜잭션 안에서 부른다. */
    public static CommittedRuleSet create(EntityManager em, Collection<RequiredScoreRuleKeys.RuleKey> rules) {
        Admin creator = Admin.builder()
                .username("rule_creator_" + System.nanoTime()).password("{noop}pw")
                .role(Admin.Role.MASTER).name("규칙 작성자").track(Track.ENGINEERING).term(20)
                .teamName(Admin.TeamName.서비스운영팀)
                .build();
        em.persist(creator);
        ScoreRuleSet ruleSet = ScoreRuleSet.builder()
                .name("테스트 규칙").calcVersion(1).unexcusedLateBundleSize(3).studyCompleteMaxAbsences(2)
                .createdAt(LocalDateTime.now()).createdBy(creator.getId())
                .build();
        em.persist(ruleSet);
        for (RequiredScoreRuleKeys.RuleKey rule : rules) {
            em.persist(ScoreRule.builder().ruleSetId(ruleSet.getId()).scope(rule.scope()).ruleKey(rule.ruleKey())
                    .points(BigDecimal.ONE).build());
        }
        return new CommittedRuleSet(creator.getId(), ruleSet.getId());
    }

    public static CommittedRuleSet create(EntityManager em) {
        return create(em, List.of());
    }

    public void delete(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM score_rule WHERE rule_set_id = ?", ruleSetId);
        jdbc.update("DELETE FROM score_rule_set WHERE id = ?", ruleSetId);
        jdbc.update("DELETE FROM admin WHERE id = ?", adminId);
    }
}
