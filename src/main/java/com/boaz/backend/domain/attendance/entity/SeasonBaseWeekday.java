package com.boaz.backend.domain.attendance.entity;

import com.boaz.backend.global.common.enums.Track;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.DayOfWeek;

/**
 * 반기의 BASE 부문별 활동 요일({@code V2.5.10__create_season_base_weekday.sql}). 반기마다 세 부문이 한 행씩이다.
 * BASE·멘멘 진행일을 공통 주차와 이 요일로 계산한다. {@link Track#ALL}은 서비스가 막는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "season_base_weekday", uniqueConstraints = {
        // local 프로필(ddl-auto: create)에도 마이그레이션과 같은 이름·컬럼 순서로 만든다.
        @UniqueConstraint(name = "uk_season_base_weekday_season_track", columnNames = {"activity_season_id", "track"})
})
public class SeasonBaseWeekday {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code activity_season.id}. */
    @Column(nullable = false)
    private Long activitySeasonId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Track track;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private DayOfWeek dayOfWeek;

    @Builder
    public SeasonBaseWeekday(Long activitySeasonId, Track track, DayOfWeek dayOfWeek) {
        this.activitySeasonId = activitySeasonId;
        this.track = track;
        this.dayOfWeek = dayOfWeek;
    }

    public void changeDay(DayOfWeek dayOfWeek) {
        this.dayOfWeek = dayOfWeek;
    }
}
