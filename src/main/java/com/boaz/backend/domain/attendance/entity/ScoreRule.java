package com.boaz.backend.domain.attendance.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 점수 규칙 버전의 점수값({@code V2.5.13__create_score_rule.sql}). 만든 뒤에는 고치지 않는다.
 *
 * <p>{@link #ruleKey}는 문자열이다. 범위마다 같은 키 이름이 겹쳐서 enum으로 두지 않고, 범위별 필수 키 목록은 코드 상수
 * ({@code RequiredScoreRuleKeys})로 검사한다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "score_rule", uniqueConstraints = {
        // local 프로필(ddl-auto: create)에도 마이그레이션과 같은 이름·컬럼 순서로 만든다.
        @UniqueConstraint(name = "uk_score_rule_set_scope_key", columnNames = {"rule_set_id", "scope", "rule_key"})
})
public class ScoreRule {

    /** 적용 범위. 선언 순서가 응답·검사의 범위 순서다. */
    public enum Scope {
        @Schema(description = "BASE·ADV 세션") SESSION,
        @Schema(description = "일반 행사") EVENT_GENERAL,
        @Schema(description = "신입 행사") EVENT_NEWBIE,
        @Schema(description = "컨퍼런스 출결 열") EVENT_CHECK,
        @Schema(description = "스터디") STUDY
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code score_rule_set.id}. */
    @Column(nullable = false)
    private Long ruleSetId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Scope scope;

    @Column(nullable = false, length = 50)
    private String ruleKey;

    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal points;

    @Builder
    public ScoreRule(Long ruleSetId, Scope scope, String ruleKey, BigDecimal points) {
        this.ruleSetId = ruleSetId;
        this.scope = scope;
        this.ruleKey = ruleKey;
        this.points = points;
    }
}
