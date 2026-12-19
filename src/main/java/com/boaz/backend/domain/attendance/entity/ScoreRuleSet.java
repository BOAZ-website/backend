package com.boaz.backend.domain.attendance.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 점수 규칙 버전({@code V2.5.12__create_score_rule_set.sql}). 반기에 속하지 않고 버전으로 쌓으며, 반기가 하나를 고른다.
 * 만든 뒤에는 이름만 고친다. ERD에 수정 시각이 없어 {@code BaseEntity}를 상속하지 않는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "score_rule_set")
public class ScoreRuleSet {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    /** 계산기 버전. 메타데이터다. */
    @Column(nullable = false)
    private Integer calcVersion;

    /** 무단지각 n회 = 무단결석 1회. */
    @Column(nullable = false)
    private Integer unexcusedLateBundleSize;

    /** 종전 스터디 이수 결석 한도(호환용). 계획 회차 기준 이수·개근 계산에는 쓰지 않는다. */
    @Column(nullable = false)
    private Integer studyCompleteMaxAbsences;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    /** {@code admin.id}. */
    @Column(nullable = false)
    private Long createdBy;

    @Builder
    public ScoreRuleSet(String name, Integer calcVersion, Integer unexcusedLateBundleSize,
                        Integer studyCompleteMaxAbsences, LocalDateTime createdAt, Long createdBy) {
        this.name = name;
        this.calcVersion = calcVersion;
        this.unexcusedLateBundleSize = unexcusedLateBundleSize;
        this.studyCompleteMaxAbsences = studyCompleteMaxAbsences;
        this.createdAt = createdAt;
        this.createdBy = createdBy;
    }
}
