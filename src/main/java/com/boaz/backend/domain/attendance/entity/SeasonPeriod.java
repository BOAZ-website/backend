package com.boaz.backend.domain.attendance.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * 반기 안의 방학·학기 기간({@code V2.5.2__create_season_period.sql}). 반기마다 종류별 1개다.
 * ERD에 생성·수정 시각이 없어 {@code BaseEntity}를 상속하지 않는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "season_period", uniqueConstraints = {
        // local 프로필(ddl-auto: create)에도 마이그레이션과 같은 이름·컬럼 순서로 만든다.
        @UniqueConstraint(name = "uk_season_period_season_type", columnNames = {"activity_season_id", "period_type"}),
        @UniqueConstraint(name = "uk_season_period_id_season", columnNames = {"id", "activity_season_id"})
})
public class SeasonPeriod {

    public enum Type {
        @Schema(description = "방학") VACATION,
        @Schema(description = "학기") SEMESTER
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code activity_season.id}. */
    @Column(nullable = false)
    private Long activitySeasonId;

    @Enumerated(EnumType.STRING)
    @Column(name = "period_type", nullable = false, length = 20)
    private Type periodType;

    @Column(nullable = false)
    private LocalDate startDate;

    @Column(nullable = false)
    private LocalDate endDate;

    @Builder
    public SeasonPeriod(Long activitySeasonId, Type periodType, LocalDate startDate, LocalDate endDate) {
        this.activitySeasonId = activitySeasonId;
        this.periodType = periodType;
        this.startDate = startDate;
        this.endDate = endDate;
    }

    /** 반기 수정(ATT-04). */
    public void changeDates(LocalDate startDate, LocalDate endDate) {
        this.startDate = startDate;
        this.endDate = endDate;
    }
}
