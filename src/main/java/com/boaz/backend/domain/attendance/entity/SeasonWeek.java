package com.boaz.backend.domain.attendance.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * 반기 공통 주차({@code V2.5.9__create_season_week.sql}). 서버가 방학·학기 기간을 월~일로 나눠 만든다.
 *
 * <p>기간 안 번호와 활동별 주차 번호는 저장하지 않고 {@code SeasonSchedule}이 조회할 때 계산한다.
 * ERD에 생성·수정 시각이 없어 {@code BaseEntity}를 상속하지 않는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "season_week", uniqueConstraints = {
        // local 프로필(ddl-auto: create)에도 마이그레이션과 같은 이름·컬럼 순서로 만든다.
        @UniqueConstraint(name = "uk_season_week_season_week_no", columnNames = {"activity_season_id", "week_no"})
})
public class SeasonWeek {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code activity_season.id}. */
    @Column(nullable = false)
    private Long activitySeasonId;

    /** {@code season_period.id}. */
    @Column(nullable = false)
    private Long periodId;

    @Column(nullable = false)
    private Integer weekNo;

    @Column(nullable = false)
    private LocalDate startDate;

    @Column(nullable = false)
    private LocalDate endDate;

    /** 공통 무효 주차(휴강). */
    @Column(name = "is_void", nullable = false)
    private boolean voided;

    @Builder
    public SeasonWeek(Long activitySeasonId, Long periodId, Integer weekNo, LocalDate startDate, boolean voided) {
        this.activitySeasonId = activitySeasonId;
        this.periodId = periodId;
        this.weekNo = weekNo;
        this.startDate = startDate;
        this.endDate = startDate.plusDays(6);
        this.voided = voided;
    }

    public void changeVoid(boolean voided) {
        this.voided = voided;
    }

    /** 반기 수정(ATT-04)에서 같은 달력 주를 유지한 채 번호만 바꾼다. */
    public void renumber(int weekNo) {
        this.weekNo = weekNo;
    }
}
