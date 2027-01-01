package com.boaz.backend.domain.attendance.entity;

import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 그룹(ADV 팀·멘멘·일반 스터디)({@code V2.5.4__create_activity_group.sql}).
 *
 * <p>ADV 팀은 반기 단위라 {@link #seasonPeriodId}가 NULL이고, 스터디는 방학·학기 중 한 기간에 속한다.
 * 종류별 필수 칸은 DB CHECK가 막는다. 생성 컬럼 {@link #periodKey}·{@link #liveName}·{@link #trackKey}는 이름 UNIQUE용이고 DB가 만들어
 * 읽기만 한다. V2.5.4 주석은 "엔티티에 매핑하지 않는다"고 적었지만, local 프로필(Flyway 없이 Hibernate가 테이블을 만듦)에도
 * 같은 UNIQUE가 생기도록 출결-04(#282)에서 생성식과 함께 매핑했다. ERD에 생성·수정 시각이 없어 {@code BaseEntity}를
 * 상속하지 않는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "activity_group", uniqueConstraints = {
        // V2.5.17과 같은 이름·컬럼 순서. 살아 있는 그룹끼리만 같은 반기·종류·기간·부문 안에서 이름이 겹치지 않는다.
        @UniqueConstraint(name = "uk_activity_group_live_name",
                columnNames = {"activity_season_id", "group_type", "period_key", "track_key", "live_name"}),
        // group_membership·admin_group_leader의 복합 FK 대상.
        @UniqueConstraint(name = "uk_activity_group_id_season", columnNames = {"id", "activity_season_id"})
})
public class ActivityGroup {

    public enum GroupType {
        @Schema(description = "ADV 팀") ADV_TEAM,
        @Schema(description = "스터디") STUDY
    }

    public enum StudyKind {
        @Schema(description = "멘멘 스터디") MENMEN,
        @Schema(description = "일반 스터디") GENERAL
    }

    /**
     * 종류·스터디 종류 조합으로 정해지는 그룹 유형. 기간·계획 회차·부문 필수 여부와 "반기당 하나" 규칙이 유형마다 다르다.
     * 판정은 그룹 생성 서비스가 이 값으로 한다. 서비스 규칙은 DB CHECK를 포함하고 더 엄격하다(ADV 팀의 스터디 종류·계획
     * 회차도 거부). "반기당 하나"는 DB 제약이 없어 서비스만 검사한다.
     */
    public enum Kind {
        ADV_TEAM, MENMEN, GENERAL;

        /** ADV 팀에 스터디 종류가 있거나 스터디에 스터디 종류가 없으면 빈 값. */
        public static Optional<Kind> of(GroupType groupType, StudyKind studyKind) {
            if (groupType == GroupType.ADV_TEAM) {
                return studyKind == null ? Optional.of(ADV_TEAM) : Optional.empty();
            }
            if (groupType == GroupType.STUDY && studyKind != null) {
                return Optional.of(studyKind == StudyKind.MENMEN ? MENMEN : GENERAL);
            }
            return Optional.empty();
        }

        /** 스터디는 기간·계획 회차가 필수이고, ADV 팀은 둘 다 없다. */
        public boolean isStudy() {
            return this != ADV_TEAM;
        }

        /** ADV 팀·멘멘은 부문이 필수이고, 일반 스터디는 부문이 없다. */
        public boolean requiresTrack() {
            return this != GENERAL;
        }

        /** ADV 팀·멘멘은 한 회원이 반기에 이 유형 그룹 하나에만 속한다. 일반 스터디는 여러 개에 속할 수 있다. */
        public boolean isExclusive() {
            return this != GENERAL;
        }
    }

    /** 방학 스터디 계획 회차 하한(ATT-26·32). */
    public static final int MIN_VACATION_PLANNED_SESSIONS = 7;

    /** 학기 스터디 계획 회차 하한(ATT-26·32). */
    public static final int MIN_SEMESTER_PLANNED_SESSIONS = 10;

    /** 스터디 계획 회차 상한(ATT-26·32). 조회가 계획 회차만큼 칸을 만들므로 잘못 넣은 큰 값을 막는다. */
    public static final int MAX_PLANNED_SESSIONS = 100;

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

    /** DB가 만드는 생성 컬럼. 생성식은 {@code V2.5.4}와 같다. ADV 팀의 NULL 기간을 0으로 바꿔 이름 UNIQUE에서 비교한다. */
    @Column(insertable = false, updatable = false,
            columnDefinition = "bigint GENERATED ALWAYS AS (IFNULL(`season_period_id`, 0)) STORED")
    private Long periodKey;

    /** DB가 만드는 생성 컬럼. 생성식은 {@code V2.5.4}와 같다. 삭제한 그룹은 NULL이라 이름을 다시 쓸 수 있다. */
    @Column(insertable = false, updatable = false,
            columnDefinition = "varchar(100) GENERATED ALWAYS AS (IF(`deleted_at` IS NULL, `name`, NULL)) STORED")
    private String liveName;

    /**
     * DB가 만드는 생성 컬럼. 생성식은 {@code V2.5.17}과 같다. 부문이 없는 일반 스터디를 빈 문자열로 바꿔 이름 UNIQUE에서
     * 비교한다. 부문이 다르면 같은 이름을 쓸 수 있다(멘멘 조 이름, 출결 담당 결정 2026-12-19).
     */
    @Column(insertable = false, updatable = false,
            columnDefinition = "varchar(20) GENERATED ALWAYS AS (IFNULL(`track`, '')) STORED")
    private String trackKey;

    /** 계획 회차가 기간 종류별 하한 이상, 상한 이하인지. */
    public static boolean isValidPlannedSessions(SeasonPeriod.Type periodType, int plannedSessions) {
        return plannedSessions >= minPlannedSessions(periodType) && plannedSessions <= MAX_PLANNED_SESSIONS;
    }

    /** 스터디 기간 종류별 계획 회차 하한. */
    public static int minPlannedSessions(SeasonPeriod.Type periodType) {
        return periodType == SeasonPeriod.Type.VACATION
                ? MIN_VACATION_PLANNED_SESSIONS : MIN_SEMESTER_PLANNED_SESSIONS;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public Kind kind() {
        return Kind.of(groupType, studyKind).orElseThrow();
    }

    /** 이름 변경(ATT-27). 바뀌면 {@code @Version}이 오른다. */
    public void rename(String name) {
        this.name = name;
    }

    /** 계획 회차 변경(ATT-32). 바뀌면 {@code @Version}이 오른다. 하한과 이미 쓴 회차는 호출하는 쪽이 먼저 본다. */
    public void changePlannedSessions(int plannedSessions) {
        this.plannedSessions = plannedSessions;
    }

    /** 부문 변경(ATT-27). 바뀌면 {@code @Version}이 오른다. 종류별 부문 규칙과 출결 유무는 호출하는 쪽이 먼저 본다. */
    public void changeTrack(Track track) {
        this.track = track;
    }

    /** 삭제 표시(ATT-28). 행은 남고 생성 컬럼 {@code live_name}이 NULL이 되어 이름을 다시 쓸 수 있다. */
    public void markDeleted(LocalDateTime now) {
        this.deletedAt = now;
    }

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
