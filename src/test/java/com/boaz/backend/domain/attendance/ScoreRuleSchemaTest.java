package com.boaz.backend.domain.attendance;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.ScoreRule;
import com.boaz.backend.domain.attendance.entity.ScoreRuleSet;
import com.boaz.backend.domain.attendance.repository.ScoreRuleRepository;
import com.boaz.backend.domain.attendance.service.RequiredScoreRuleKeys.RuleKey;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import jakarta.persistence.PersistenceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 점수 규칙 버전 테이블과 반기의 점수 규칙 버전 컬럼(V2.5.12~V2.5.14)이 Flyway로 만들어지고 엔티티 매핑과 DB 제약이
 * 동작하는지 실제 MySQL에서 확인한다. TC 번호는 {@code SeasonWeekSchemaTest}(ATT-03 TC-001~007)에 이어 매긴다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("ATT-03 반기 확정 — 점수 규칙 버전 테이블 마이그레이션과 제약")
class ScoreRuleSchemaTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired ScoreRuleRepository ruleRepository;

    private AttendanceFixtures fx;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
    }

    private void sql(String sql) {
        em.getEntityManager().createNativeQuery(sql).executeUpdate();
    }

    private Object single(String sql) {
        return em.getEntityManager().createNativeQuery(sql).getSingleResult();
    }

    @Test
    @DisplayName("TC-008 버전·규칙을 JPA로 저장 → 버전별 규칙 조회, 점수는 소수 둘째 자리까지 그대로")
    void saveAndLoad() {
        ScoreRuleSet ruleSet = fx.scoreRuleSet("Version 3", new RuleKey(ScoreRule.Scope.STUDY, "STUDY_CHINBA_PRESENT"));
        em.persistAndFlush(ScoreRule.builder().ruleSetId(ruleSet.getId()).scope(ScoreRule.Scope.SESSION)
                .ruleKey("LATE").points(new BigDecimal("-0.50")).build());
        em.clear();

        assertThat(ruleRepository.findByRuleSetId(ruleSet.getId()))
                .extracting(ScoreRule::getScope, ScoreRule::getRuleKey, r -> r.getPoints().toPlainString())
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(ScoreRule.Scope.STUDY, "STUDY_CHINBA_PRESENT", "1.00"),
                        org.assertj.core.groups.Tuple.tuple(ScoreRule.Scope.SESSION, "LATE", "-0.50"));
    }

    @Test
    @DisplayName("TC-009 SQL로 기준값을 생략하면 무단지각 묶음 수 3, 종전 결석 한도 2, 생성 시각이 채워진다")
    void defaults() {
        sql("INSERT INTO score_rule_set (name, calc_version, created_by) VALUES ('기본값', 1, " + fx.ruleCreatorId() + ")");

        Object[] row = (Object[]) single("SELECT unexcused_late_bundle_size, study_complete_max_absences, created_at"
                + " FROM score_rule_set WHERE name = '기본값'");
        assertThat(((Number) row[0]).intValue()).isEqualTo(3);
        assertThat(((Number) row[1]).intValue()).isEqualTo(2);
        assertThat(row[2]).isNotNull();
    }

    @Test
    @DisplayName("TC-010 [예외] 없는 계정이 만든 버전, 무단지각 묶음 수 0, 종전 결석 한도 -1 → FK·CHECK 위반")
    void ruleSetConstraints() {
        Long creator = fx.ruleCreatorId();
        assertThatThrownBy(() -> sql("INSERT INTO score_rule_set (name, calc_version, created_by) VALUES ('x', 1, "
                + (creator + 1000) + ")"))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("fk_score_rule_set_created_by");
        assertThatThrownBy(() -> sql("INSERT INTO score_rule_set (name, calc_version, unexcused_late_bundle_size,"
                + " created_by) VALUES ('x', 1, 0, " + creator + ")"))
                .rootCause().hasMessageContaining("ck_score_rule_set_late_bundle");
        assertThatThrownBy(() -> sql("INSERT INTO score_rule_set (name, calc_version, study_complete_max_absences,"
                + " created_by) VALUES ('x', 1, -1, " + creator + ")"))
                .rootCause().hasMessageContaining("ck_score_rule_set_max_absences");
    }

    @Test
    @DisplayName("TC-011 [예외] 한 버전에 같은 범위·키 두 번, 범위 밖 scope, 없는 버전 → UNIQUE·CHECK·FK 위반")
    void ruleConstraints() {
        Long ruleSet = fx.scoreRuleSet("v", new RuleKey(ScoreRule.Scope.SESSION, "LATE")).getId();

        assertThatThrownBy(() -> sql("INSERT INTO score_rule (rule_set_id, scope, rule_key, points) VALUES ("
                + ruleSet + ", 'SESSION', 'LATE', 0)"))
                .rootCause().hasMessageContaining("uk_score_rule_set_scope_key");
        assertThatThrownBy(() -> sql("INSERT INTO score_rule (rule_set_id, scope, rule_key, points) VALUES ("
                + ruleSet + ", 'BONUS', 'LATE', 0)"))
                .rootCause().hasMessageContaining("ck_score_rule_scope");
        assertThatThrownBy(() -> sql("INSERT INTO score_rule (rule_set_id, scope, rule_key, points) VALUES ("
                + (ruleSet + 1000) + ", 'SESSION', 'PRESENT', 0)"))
                .rootCause().hasMessageContaining("fk_score_rule_set");
        // 같은 키라도 범위가 다르면 따로 둔다.
        sql("INSERT INTO score_rule (rule_set_id, scope, rule_key, points) VALUES (" + ruleSet + ", 'EVENT_GENERAL', 'LATE', 0)");
    }

    @Test
    @DisplayName("TC-012 [예외] 반기가 없는 점수 규칙 버전을 가리킴 → fk_activity_season_score_rule_set 위반, 버전 없이 저장 불가")
    void seasonForeignKey() {
        ActivitySeason season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.DRAFT);
        assertThat(season.getScoreRuleSetId()).isEqualTo(fx.ruleSetId());

        assertThatThrownBy(() -> sql("UPDATE activity_season SET score_rule_set_id = " + (fx.ruleSetId() + 1000)
                + " WHERE id = " + season.getId()))
                .rootCause().hasMessageContaining("fk_activity_season_score_rule_set");
        assertThatThrownBy(() -> sql("UPDATE activity_season SET score_rule_set_id = NULL WHERE id = " + season.getId()))
                .isInstanceOf(PersistenceException.class);
    }
}
