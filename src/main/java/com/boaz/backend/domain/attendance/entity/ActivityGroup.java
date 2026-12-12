package com.boaz.backend.domain.attendance.entity;

import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 그룹(ADV 팀·멘멘·일반 스터디)({@code V2.5.4__create_activity_group.sql}).
 *
 * <p>ADV 팀은 반기 단위라 {@link #seasonPeriodId}가 NULL이고, 스터디는 방학·학기 중 한 기간에 속한다.
 * 종류별 필수 칸은 DB CHECK가 막는다. 생성 컬럼 {@code period_key}·{@code live_name}은 이름 UNIQUE용이라
 * 매핑하지 않는다. ERD에 생성·수정 시각이 없어 {@code BaseEntity}를 상속하지 않는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "activity_group")
public class ActivityGroup {

    public enum GroupType {
        @Schema(description = "ADV 팀") ADV_TEAM,
        @Schema(description = "스터디") STUDY
    }

    public enum StudyKind {
        @Schema(description = "멘멘 스터디") MENMEN,
        @Schema(description = "일반 스터디") GENERAL
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code activity_season.id}. */
    @Column(nullable = false)
    private Long activitySeasonId;

    /** {@code season_period.id}. ADV 팀은 NULL. */
    private Long seasonPeriodId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private GroupType groupType;

    /** 스터디만 채운다. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private StudyKind studyKind;

    @Column(nullable = false, length = 100)
    private String name;

    /** ADV 팀·멘멘만 채운다. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Track track;

    private Integer plannedSessions;

    @Version
    @Column(nullable = false)
    private Long version;

    private LocalDateTime deletedAt;

    @Builder
    public ActivityGroup(Long activitySeasonId, Long seasonPeriodId, GroupType groupType, StudyKind studyKind,
                         String name, Track track, Integer plannedSessions) {
        this.activitySeasonId = activitySeasonId;
        this.seasonPeriodId = seasonPeriodId;
        this.groupType = groupType;
        this.studyKind = studyKind;
        this.name = name;
        this.track = track;
        this.plannedSessions = plannedSessions;
    }
}
