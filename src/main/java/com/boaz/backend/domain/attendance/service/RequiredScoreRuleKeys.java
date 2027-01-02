package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ScoreRule.Scope;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 점수 규칙 버전이 범위별로 반드시 가져야 하는 점수 키(ERD {@code score_rule}의 "코드 enum으로 검증"). 반기 확정·수정
 * (ATT-03·04)이 고른 버전에 이 키가 모두 있는지 {@link ScoreRuleSetValidator}가 본다.
 *
 * <p>환경과 상관없는 도메인 규칙이라 설정이 아니라 코드 상수로 둔다({@code DefaultPermissions}와 같은 관례). 출결 규정이
 * 바뀌면 이 표를 고쳐 배포한다. 범위마다 같은 키 이름(PRESENT 등)이 겹쳐서 enum이 아니라 범위별 문자열 목록으로 둔다.
 */
public final class RequiredScoreRuleKeys {

    private static final Map<Scope, List<String>> BY_SCOPE = byScope();

    /** 범위 선언 순서(SESSION → … → STUDY) → 범위 안 키 순서. {@code data.missing_rule_keys}도 이 순서다. */
    public static final List<RuleKey> ALL = all();

    private RequiredScoreRuleKeys() {
    }

    public record RuleKey(Scope scope, String ruleKey) {
    }

    private static Map<Scope, List<String>> byScope() {
        Map<Scope, List<String>> keys = new EnumMap<>(Scope.class);
        keys.put(Scope.SESSION, List.of("PRESENT", "LATE", "EARLY_LEAVE", "EXCUSED_ABSENCE", "APPROVED_ABSENCE",
                "REMOTE", "UNEXCUSED_LATE", "UNEXCUSED_ABSENCE", "FIRST_JOIN_BONUS",
                "PARALLEL_COMPLETE", "PARALLEL_QUIT", "PARALLEL_ABSENCE"));
        keys.put(Scope.EVENT_GENERAL, List.of("PRESENT", "LATE", "EARLY_LEAVE", "EXCUSED_ABSENCE", "APPROVED_ABSENCE",
                "UNEXCUSED_LATE", "UNEXCUSED_ABSENCE"));
        keys.put(Scope.EVENT_NEWBIE, List.of("PRESENT", "LATE", "EARLY_LEAVE", "EXCUSED_ABSENCE", "APPROVED_ABSENCE",
                "UNEXCUSED_LATE", "UNEXCUSED_ABSENCE", "EXCUSED", "FORCE_MAJEURE", "FIRST_ONLY", "SECOND_ONLY"));
        keys.put(Scope.EVENT_CHECK, List.of("PRESENT_FIRST", "PRESENT_SECOND", "LATE", "EARLY_LEAVE",
                "EXCUSED_ABSENCE", "APPROVED_ABSENCE", "UNEXCUSED_LATE", "UNEXCUSED_ABSENCE"));
        keys.put(Scope.STUDY, List.of("STUDY_PERFECT", "STUDY_COMPLETE", "STUDY_FAIL", "STUDY_NONE_COMPLETED",
                "STUDY_LEADER", "STUDY_CHINBA_PRESENT"));
        return Collections.unmodifiableMap(keys);
    }

    private static List<RuleKey> all() {
        List<RuleKey> result = new ArrayList<>();
        for (Scope scope : Scope.values()) {
            BY_SCOPE.get(scope).forEach(key -> result.add(new RuleKey(scope, key)));
        }
        return List.copyOf(result);
    }
}
