package com.boaz.backend.domain.attendance.config;

import com.boaz.backend.domain.attendance.entity.ScoreRule;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 점수 규칙 설정({@code application.yml}의 {@code attendance.score}).
 *
 * <p>범위별 필수 점수 키를 코드에 고정하지 않고 설정으로 둔다. 출결 규정 관리 명세가 확정되면 값만 바꾼다(이슈 #281).
 * 모든 범위에 키가 하나 이상 있어야 하고, 빈 키·중복 키가 있으면 앱이 뜨지 않는다.
 *
 * @param requiredRuleKeys 범위별 필수 점수 키. 반기 확정·수정(ATT-03·04)이 고른 버전에 이 키가 모두 있는지 본다
 */
@ConfigurationProperties(prefix = "attendance.score")
public record ScoreRuleProperties(Map<ScoreRule.Scope, List<String>> requiredRuleKeys) {

    public ScoreRuleProperties {
        if (requiredRuleKeys == null) {
            throw new IllegalArgumentException("attendance.score.required-rule-keys가 없습니다.");
        }
        Map<ScoreRule.Scope, List<String>> copy = new EnumMap<>(ScoreRule.Scope.class);
        for (ScoreRule.Scope scope : ScoreRule.Scope.values()) {
            List<String> keys = requiredRuleKeys.get(scope);
            if (keys == null || keys.isEmpty()) {
                throw new IllegalArgumentException("attendance.score.required-rule-keys." + scope + "가 비었습니다.");
            }
            Set<String> seen = new HashSet<>();
            for (String key : keys) {
                if (key == null || key.isBlank() || !seen.add(key)) {
                    throw new IllegalArgumentException(
                            "attendance.score.required-rule-keys." + scope + "에 빈 키나 중복 키가 있습니다: " + key);
                }
            }
            copy.put(scope, List.copyOf(keys));
        }
        requiredRuleKeys = Collections.unmodifiableMap(copy);
    }

    /** 범위 순서(SESSION → … → STUDY) → 설정에 적은 키 순서. */
    public List<RuleKey> requiredKeys() {
        List<RuleKey> result = new ArrayList<>();
        requiredRuleKeys.forEach((scope, keys) -> keys.forEach(key -> result.add(new RuleKey(scope, key))));
        return result;
    }

    public record RuleKey(ScoreRule.Scope scope, String ruleKey) {
    }
}
