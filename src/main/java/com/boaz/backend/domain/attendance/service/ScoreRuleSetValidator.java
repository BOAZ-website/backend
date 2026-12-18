package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.config.ScoreRuleProperties;
import com.boaz.backend.domain.attendance.config.ScoreRuleProperties.RuleKey;
import com.boaz.backend.domain.attendance.entity.ScoreRuleSet;
import com.boaz.backend.domain.attendance.repository.ScoreRuleRepository;
import com.boaz.backend.domain.attendance.repository.ScoreRuleSetRepository;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 반기가 고를 점수 규칙 버전 검사(ATT-03·04).
 *
 * <p>잠그지 않는다. 규칙 행은 만든 뒤 고치지 않고, 반기 행을 저장할 때 FK 검사가 버전 행을 공유 잠금하므로 그사이
 * 버전이 지워지지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ScoreRuleSetValidator {

    static final String MISSING_RULE_KEYS = "missing_rule_keys";

    private final ScoreRuleSetRepository ruleSetRepository;
    private final ScoreRuleRepository ruleRepository;
    private final ScoreRuleProperties properties;

    /**
     * 없는 버전이면 404 {@code SCORE_RULE_SET_NOT_FOUND}, 필수 키가 빠졌으면 409 {@code SCORE_RULE_SET_INCOMPLETE}다.
     * 빠진 키는 {@code data.missing_rule_keys}에 범위 순서 → 설정의 키 순서로 담는다.
     */
    public ScoreRuleSet requireComplete(Long ruleSetId) {
        ScoreRuleSet ruleSet = ruleSetRepository.findById(ruleSetId)
                .orElseThrow(() -> new CustomException(ErrorCode.SCORE_RULE_SET_NOT_FOUND));
        Set<RuleKey> present = ruleRepository.findByRuleSetId(ruleSetId).stream()
                .map(rule -> new RuleKey(rule.getScope(), rule.getRuleKey()))
                .collect(Collectors.toSet());
        List<Map<String, Object>> missing = properties.requiredKeys().stream()
                .filter(key -> !present.contains(key))
                .map(ScoreRuleSetValidator::toData)
                .toList();
        if (!missing.isEmpty()) {
            throw CustomException.withData(ErrorCode.SCORE_RULE_SET_INCOMPLETE, Map.of(MISSING_RULE_KEYS, missing));
        }
        return ruleSet;
    }

    private static Map<String, Object> toData(RuleKey key) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("scope", key.scope());
        item.put("rule_key", key.ruleKey());
        return item;
    }
}
