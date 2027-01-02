package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ScoreRule.Scope;
import com.boaz.backend.domain.attendance.entity.ScoreRuleSet;
import com.boaz.backend.domain.attendance.service.RequiredScoreRuleKeys.RuleKey;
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
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 점수 규칙 버전 검사(ATT-03·04 공통)와 필수 키 상수({@link RequiredScoreRuleKeys}).
 * TC 번호는 {@code ScoreRuleSchemaTest}(ATT-03 TC-008~012)에 이어 매긴다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, ScoreRuleSetValidator.class})
@ActiveProfiles("test")
@DisplayName("ATT-03 반기 확정 — 점수 규칙 버전 검사")
class ScoreRuleSetValidatorTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired ScoreRuleSetValidator validator;

    private AttendanceFixtures fx;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
    }

    @Nested
    @DisplayName("필수 키 상수")
    class RequiredKeys {

        /** 명세 ATT-12 required_rule_keys 예시를 그대로 옮긴 기대값. 상수에서 만들지 않아야 키 누락·순서·오타를 잡는다. */
        private static final List<String> SESSION_KEYS = List.of("PRESENT", "LATE", "EARLY_LEAVE", "EXCUSED_ABSENCE",
                "APPROVED_ABSENCE", "REMOTE", "UNEXCUSED_LATE", "UNEXCUSED_ABSENCE", "FIRST_JOIN_BONUS",
                "PARALLEL_COMPLETE", "PARALLEL_QUIT", "PARALLEL_ABSENCE");
        private static final List<String> EVENT_KEYS = List.of("PRESENT", "LATE", "EARLY_LEAVE", "EXCUSED_ABSENCE",
                "APPROVED_ABSENCE", "UNEXCUSED_LATE", "UNEXCUSED_ABSENCE");
        private static final List<String> NEWBIE_EXTRA_KEYS = List.of("EXCUSED", "FORCE_MAJEURE", "FIRST_ONLY",
                "SECOND_ONLY");
        private static final List<String> CHECK_KEYS = List.of("PRESENT_FIRST", "PRESENT_SECOND", "LATE",
                "EARLY_LEAVE", "EXCUSED_ABSENCE", "APPROVED_ABSENCE", "UNEXCUSED_LATE", "UNEXCUSED_ABSENCE");
        private static final List<String> STUDY_KEYS = List.of("STUDY_PERFECT", "STUDY_COMPLETE", "STUDY_FAIL",
                "STUDY_NONE_COMPLETED", "STUDY_LEADER", "STUDY_CHINBA_PRESENT");

        @Test
        @DisplayName("TC-013 필수 키는 범위 순서(SESSION → … → STUDY) → 범위 안 키 순서로 44개이고, 명세 ATT-12 예시와 같다. "
                + "STUDY는 친바 키를 포함해 6개")
        void requiredKeys() {
            List<RuleKey> expected = new ArrayList<>();
            SESSION_KEYS.forEach(key -> expected.add(new RuleKey(Scope.SESSION, key)));
            EVENT_KEYS.forEach(key -> expected.add(new RuleKey(Scope.EVENT_GENERAL, key)));
            EVENT_KEYS.forEach(key -> expected.add(new RuleKey(Scope.EVENT_NEWBIE, key)));
            NEWBIE_EXTRA_KEYS.forEach(key -> expected.add(new RuleKey(Scope.EVENT_NEWBIE, key)));
            CHECK_KEYS.forEach(key -> expected.add(new RuleKey(Scope.EVENT_CHECK, key)));
            STUDY_KEYS.forEach(key -> expected.add(new RuleKey(Scope.STUDY, key)));

            assertThat(RequiredScoreRuleKeys.ALL).hasSize(44).containsExactlyElementsOf(expected);
        }
    }

    @Nested
    @DisplayName("버전 검사")
    class RequireComplete {

        @Test
        @DisplayName("TC-015 필수 키를 모두 가진 버전은 통과한다. 필수 키 밖의 키가 더 있어도 된다")
        void complete() {
            List<RuleKey> rules = new ArrayList<>(RequiredScoreRuleKeys.ALL);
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
        @DisplayName("TC-017 [예외] 필수 키가 빠진 버전 → 409 SCORE_RULE_SET_INCOMPLETE, data.missing_rule_keys에 범위 순서 → 범위 안 키 순서로")
        void incomplete() {
            List<RuleKey> rules = new ArrayList<>(RequiredScoreRuleKeys.ALL);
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
        @DisplayName("TC-030 [예외] 병행 키 3개만 없는 버전(키를 늘리기 전에 만든 버전) → 409 SCORE_RULE_SET_INCOMPLETE, "
                + "data.missing_rule_keys에 3개를 명세 순서로")
        void missingParallelKeys() {
            List<String> added = List.of("PARALLEL_COMPLETE", "PARALLEL_QUIT", "PARALLEL_ABSENCE");
            ScoreRuleSet ruleSet = fx.scoreRuleSet("이전 버전", RequiredScoreRuleKeys.ALL.stream()
                    .filter(key -> !added.contains(key.ruleKey())).toList());

            assertThatThrownBy(() -> validator.requireComplete(ruleSet.getId()))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SCORE_RULE_SET_INCOMPLETE);
                        assertThat(e.getData()).isEqualTo(Map.of("missing_rule_keys", added.stream()
                                .map(key -> Map.of("scope", Scope.SESSION, "rule_key", key)).toList()));
                    });
        }

        @Test
        @DisplayName("TC-035 [예외] 컨퍼런스 출석 키가 차수로 나뉘기 전 버전(EVENT_CHECK PRESENT 하나) → 409 SCORE_RULE_SET_INCOMPLETE, "
                + "1차·2차 출석 키가 빠졌다고 준다. 필수에서 뺀 ADV_DUTY_UNMET이 남아 있는 것은 문제없다")
        void singleCheckPresentKey() {
            List<RuleKey> rules = new ArrayList<>(RequiredScoreRuleKeys.ALL);
            rules.remove(new RuleKey(Scope.EVENT_CHECK, "PRESENT_FIRST"));
            rules.remove(new RuleKey(Scope.EVENT_CHECK, "PRESENT_SECOND"));
            rules.add(new RuleKey(Scope.EVENT_CHECK, "PRESENT"));
            rules.add(new RuleKey(Scope.SESSION, "ADV_DUTY_UNMET"));
            ScoreRuleSet ruleSet = fx.scoreRuleSet("차수 구분 전 버전", rules);

            assertThatThrownBy(() -> validator.requireComplete(ruleSet.getId()))
                    .isInstanceOfSatisfying(CustomException.class, e -> assertThat(e.getData())
                            .isEqualTo(Map.of("missing_rule_keys", List.of(
                                    Map.of("scope", Scope.EVENT_CHECK, "rule_key", "PRESENT_FIRST"),
                                    Map.of("scope", Scope.EVENT_CHECK, "rule_key", "PRESENT_SECOND")))));
        }

        @Test
        @DisplayName("TC-018 [예외] 규칙 행이 하나도 없는 버전 → 필수 키 44개가 모두 빠짐")
        void empty() {
            assertThatThrownBy(() -> validator.requireComplete(fx.ruleSetId()))
                    .isInstanceOfSatisfying(CustomException.class, e -> assertThat(
                            (List<?>) ((Map<?, ?>) e.getData()).get("missing_rule_keys")).hasSize(44));
        }
    }
}
