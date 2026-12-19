package com.boaz.backend.domain.attendance.entity;

import com.boaz.backend.global.common.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * 반기(Season). 출결·그룹·반기 등록은 모두 반기에 속한다({@code V2.5.1__create_activity_season.sql}).
 *
 * <p>ACTIVE 반기는 최대 1개지만 DB 제약이 없다. 활성화 트랜잭션이 잠금 후 서비스에서 검사한다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "activity_season", uniqueConstraints = {
        // local 프로필(ddl-auto: create)에도 마이그레이션과 같은 이름·컬럼 순서로 만든다.
        @UniqueConstraint(name = "uk_activity_season_year_half", columnNames = {"year", "half"}),
        @UniqueConstraint(name = "uk_activity_season_base_term", columnNames = {"base_term"}),
        @UniqueConstraint(name = "uk_activity_season_adv_term", columnNames = {"adv_term"})
})
public class ActivitySeason extends BaseEntity {

    public enum Half {
        @Schema(description = "상반기") H1,
        @Schema(description = "하반기") H2
    }

    public enum Status {
        @Schema(description = "준비 중") DRAFT,
        @Schema(description = "진행 중") ACTIVE,
        @Schema(description = "종료") ARCHIVED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 20)
    private String name;

    @Column(nullable = false)
    private Integer baseTerm;

    @Column(nullable = false)
    private Integer advTerm;

    @Column(nullable = false)
    private LocalDate baseStartOn;

    @Column(nullable = false)
    private LocalDate advStartOn;

    @Column(nullable = false)
    private LocalDate vacationStudyStartOn;

    @Column(nullable = false)
    private LocalDate semesterStudyStartOn;

    @Column(nullable = false)
    private Integer year;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 2)
    private Half half;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    /** ADV 리더가 출결을 입력할 수 있는 첫 활동 주차. NULL이면 HOST 제출을 열지 않는다. */
    private Integer advLeaderEntryFromWeekNo;

    /** {@code score_rule_set.id}. 반기 확정 때 고르고 DRAFT 동안만 바꾼다. */
    @Column(nullable = false)
    private Long scoreRuleSetId;

    @Builder
    public ActivitySeason(String name, Integer baseTerm, Integer advTerm, LocalDate baseStartOn,
                          LocalDate advStartOn, LocalDate vacationStudyStartOn, LocalDate semesterStudyStartOn,
                          Integer year, Half half, Status status, Integer advLeaderEntryFromWeekNo,
                          Long scoreRuleSetId) {
        this.name = name;
        this.baseTerm = baseTerm;
        this.advTerm = advTerm;
        this.baseStartOn = baseStartOn;
        this.advStartOn = advStartOn;
        this.vacationStudyStartOn = vacationStudyStartOn;
        this.semesterStudyStartOn = semesterStudyStartOn;
        this.year = year;
        this.half = half;
        this.status = status;
        this.advLeaderEntryFromWeekNo = advLeaderEntryFromWeekNo;
        this.scoreRuleSetId = scoreRuleSetId;
    }

    /** 반기 수정(ATT-04). DRAFT 반기만 부른다. {@code year}는 {@code name}에서 파싱한 값이다. */
    public void changeSettings(String name, Integer year, Half half, LocalDate baseStartOn, LocalDate advStartOn,
                               LocalDate vacationStudyStartOn, LocalDate semesterStudyStartOn,
                               Integer advLeaderEntryFromWeekNo, Long scoreRuleSetId) {
        this.name = name;
        this.year = year;
        this.half = half;
        this.baseStartOn = baseStartOn;
        this.advStartOn = advStartOn;
        this.vacationStudyStartOn = vacationStudyStartOn;
        this.semesterStudyStartOn = semesterStudyStartOn;
        this.advLeaderEntryFromWeekNo = advLeaderEntryFromWeekNo;
        this.scoreRuleSetId = scoreRuleSetId;
    }

    /** 반기 활성화(ATT-05). DRAFT 반기만 부른다. */
    public void activate() {
        this.status = Status.ACTIVE;
    }
}
