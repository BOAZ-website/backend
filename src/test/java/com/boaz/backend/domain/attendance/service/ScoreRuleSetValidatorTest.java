package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.config.ScoreRuleConfig;
import com.boaz.backend.domain.attendance.config.ScoreRuleProperties;
import com.boaz.backend.domain.attendance.config.ScoreRuleProperties.RuleKey;
import com.boaz.backend.domain.attendance.entity.ScoreRule.Scope;
import com.boaz.backend.domain.attendance.entity.ScoreRuleSet;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.TestcontainersBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 점수 규칙 버전 검사(ATT-03·04 공통)와 필수 키 설정. 필수 키는 {@code application.yml}에서 읽는다.
 * TC 번호는 {@code ScoreRuleSchemaTest}(ATT-03 TC-008~012)에 이어 매긴다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, ScoreRuleConfig.class, ScoreRuleSetValidator.class})
@ActiveProfiles("test")
@DisplayName("ATT-03 반기 확정 — 점수 규칙 버전 검사")
class ScoreRuleSetValidatorTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired ScoreRuleSetValidator validator;
    @Autowired ScoreRuleProperties properties;

    private AttendanceFixtures fx;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
    }

    @Nested
    @DisplayName("필수 키 설정")
    class Properties {

        @Test
        @DisplayName("TC-013 application.yml의 필수 키를 범위 순서(SESSION → … → STUDY)로 읽는다. STUDY는 친바 키를 포함해 6개")
        void loadedFromYaml() {
            assertThat(properties.requiredRuleKeys().keySet()).containsExactly(Scope.values());
            assertThat(properties.requiredRuleKeys().get(Scope.SESSION)).hasSize(8);
            assertThat(properties.requiredRuleKeys().get(Scope.EVENT_GENERAL)).hasSize(7);
            assertThat(properties.requiredRuleKeys().get(Scope.EVENT_NEWBIE)).hasSize(11);
            assertThat(properties.requiredRuleKeys().get(Scope.EVENT_CHECK)).hasSize(7);
            assertThat(properties.requiredRuleKeys().get(Scope.STUDY)).containsExactly("STUDY_PERFECT",
                    "STUDY_COMPLETE", "STUDY_FAIL", "STUDY_NONE_COMPLETED", "STUDY_LEADER", "STUDY_CHINBA_PRESENT");
            assertThat(properties.requiredKeys()).hasSize(39).first()
                    .isEqualTo(new RuleKey(Scope.SESSION, "PRESENT"));
        }

        @Test
        @DisplayName("TC-014 [예외] 범위가 빠졌거나, 키가 비었거나, 빈 키·중복 키가 있으면 설정을 만들 수 없다(앱이 뜨지 않음)")
        void invalidConfig() {
            Map<Scope, List<String>> missingScope = full();
            missingScope.remove(Scope.EVENT_CHECK);
            Map<Scope, List<String>> emptyKeys = full();
            emptyKeys.put(Scope.STUDY, List.of());
            Map<Scope, List<String>> blankKey = full();
            blankKey.put(Scope.STUDY, List.of(" "));
            Map<Scope, List<String>> duplicateKey = full();
            duplicateKey.put(Scope.SESSION, List.of("LATE", "LATE"));

            for (Map<Scope, List<String>> config : List.of(missingScope, emptyKeys, blankKey, duplicateKey)) {
                assertThatThrownBy(() -> new ScoreRuleProperties(config)).isInstanceOf(IllegalArgumentException.class);
            }
            assertThatThrownBy(() -> new ScoreRuleProperties(null)).isInstanceOf(IllegalArgumentException.class);
        }

        private Map<Scope, List<String>> full() {
            Map<Scope, List<String>> config = new EnumMap<>(Scope.class);
            for (Scope scope : Scope.values()) {
                config.put(scope, List.of("KEY"));
            }
            return config;
        }
    }

    @Nested
    @DisplayName("버전 검사")
    class RequireComplete {

        @Test
        @DisplayName("TC-015 필수 키를 모두 가진 버전은 통과한다. 필수 키 밖의 키가 더 있어도 된다")
        void complete() {
            List<RuleKey> rules = new ArrayList<>(properties.requiredKeys());
            rules.add(new RuleKey(Scope.SESSION, "EXTRA"));
            ScoreRuleSet ruleSet = fx.scoreRuleSet("완전한 버전", rules);

            assertThat(validator.requireComplete(ruleSet.getId()).getId()).isEqualTo(ruleSet.getId());
        }

        @Test
        @DisplayName("TC-016 [예외] 없는 버전 → 404 SCORE_RULE_SET_NOT_FOUND")
        void notFound() {
            assertThatThrownBy(() -> validator.requireComplete(fx.ruleSetId() + 1000))
                    .extracting(e -> ((CustomException) e).getErrorCode())
                    .isEqualTo(ErrorCode.SCORE_RULE_SET_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-017 [예외] 필수 키가 빠진 버전 → 409 SCORE_RULE_SET_INCOMPLETE, data.missing_rule_keys에 범위·설정 순서로")
        void incomplete() {
            List<RuleKey> rules = new ArrayList<>(properties.requiredKeys());
            rules.remove(new RuleKey(Scope.STUDY, "STUDY_CHINBA_PRESENT"));
            rules.remove(new RuleKey(Scope.SESSION, "REMOTE"));
            // 같은 키라도 다른 범위에 있으면 채운 것이 아니다.
            rules.remove(new RuleKey(Scope.EVENT_CHECK, "LATE"));
            ScoreRuleSet ruleSet = fx.scoreRuleSet("빠진 버전", rules);

            assertThatThrownBy(() -> validator.requireComplete(ruleSet.getId()))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SCORE_RULE_SET_INCOMPLETE);
                        assertThat(e.getMessage()).isEqualTo("필수 점수 규칙이 빠진 버전입니다.");
                        assertThat(e.getData()).isEqualTo(Map.of("missing_rule_keys", List.of(
                                Map.of("scope", Scope.SESSION, "rule_key", "REMOTE"),
                                Map.of("scope", Scope.EVENT_CHECK, "rule_key", "LATE"),
                                Map.of("scope", Scope.STUDY, "rule_key", "STUDY_CHINBA_PRESENT"))));
                    });
        }

        @Test
        @DisplayName("TC-018 [예외] 규칙 행이 하나도 없는 버전 → 필수 키 39개가 모두 빠짐")
        void empty() {
            assertThatThrownBy(() -> validator.requireComplete(fx.ruleSetId()))
                    .isInstanceOfSatisfying(CustomException.class, e -> assertThat(
                            (List<?>) ((Map<?, ?>) e.getData()).get("missing_rule_keys")).hasSize(39));
        }
    }
}
