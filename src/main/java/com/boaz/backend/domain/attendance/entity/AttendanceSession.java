package com.boaz.backend.domain.attendance.entity;

import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status.*;

/**
 * 출석부. 출결 화면마다 하나씩 있다({@code V2.5.6__create_attendance_session.sql}).
 * BASE는 주차·부문, ADV는 주차·팀(부문 입력 주차는 주차·부문), 스터디는 회차·출결 행, 행사는 출결 열마다 하나다.
 *
 * <p>{@link #sessionKey}는 DB가 만드는 생성 컬럼이라 읽기만 한다. 같은 키를 Java에서 만들 때는 {@link #key()}를 쓴다.
 * 출석부는 {@code AttendanceSessionService#getOrCreate}로만 만든다. 동시에 같은 출석부를 만들어도 한 행만 남는다.
 * ERD에 생성·수정 시각이 없어 {@code BaseEntity}를 상속하지 않는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "attendance_session", uniqueConstraints = {
        // V2.5.6과 같은 이름. local 프로필(Flyway 없이 Hibernate가 테이블을 만듦)에도 같은 출석부 중복을 막는다.
        @UniqueConstraint(name = "uk_attendance_session_key", columnNames = "session_key"),
        @UniqueConstraint(name = "uk_attendance_session_event_column", columnNames = "event_column_id")
})
public class AttendanceSession {

    public enum ActivityType {
        @Schema(description = "베이스") BASE(EnumSet.of(PRESENT, LATE, EARLY_LEAVE, EXCUSED_ABSENCE, APPROVED_ABSENCE,
                UNEXCUSED_LATE, UNEXCUSED_ABSENCE)),
        @Schema(description = "ADV") ADV(EnumSet.of(PRESENT, LATE, EARLY_LEAVE, EXCUSED_ABSENCE, APPROVED_ABSENCE,
                REMOTE, UNEXCUSED_LATE, UNEXCUSED_ABSENCE)),
        @Schema(description = "스터디") STUDY(EnumSet.of(PRESENT, ABSENT_STUDY)),
        @Schema(description = "행사") EVENT(EnumSet.of(PRESENT, LATE, EARLY_LEAVE, EXCUSED_ABSENCE, APPROVED_ABSENCE,
                UNEXCUSED_LATE, UNEXCUSED_ABSENCE));

        private final Set<AttendanceRecord.Status> allowedStatuses;

        ActivityType(Set<AttendanceRecord.Status> allowedStatuses) {
            this.allowedStatuses = allowedStatuses;
        }

        /** ERD "활동별 허용 상태". 행사는 일반 행사 기준이다. 신입 특칙형 행사의 규칙은 행사 이슈에서 정한다. */
        public boolean allows(AttendanceRecord.Status status) {
            return allowedStatuses.contains(status);
        }

        /** 허용 상태를 상태 enum 선언 순서로 준다(화면의 {@code allowed_statuses}). */
        public List<AttendanceRecord.Status> allowedStatuses() {
            return List.copyOf(allowedStatuses);
        }
    }

    public enum StudyRow {
        @Schema(description = "멘멘") MENMEN,
        @Schema(description = "친바(멘멘 스터디 내부 이벤트)") CHINBA,
        @Schema(description = "일반 스터디") GENERAL
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code activity_season.id}. 요청값을 받지 않고 주차·그룹·회차·행사의 반기를 따라 넣는다. */
    @Column(nullable = false)
    private Long activitySeasonId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private ActivityType activityType;

    /** {@code season_week.id}. BASE·ADV. FK는 출결-03(#281)에서 건다. */
    private Long weekId;

    /** {@code activity_group.id}. ADV 팀 출석부. ADV 부문 출석부면 null이다. */
    private Long groupId;

    /** {@code event.id}. 행사. FK는 행사 이슈에서 건다. */
    private Long eventId;

    /** {@code event_column.id}. 행사 출결 열. FK는 행사 이슈에서 {@code (event_column_id, event_id)} 복합 FK로 건다. */
    private Long eventColumnId;

    /** {@code study_round.id}. 스터디. */
    private Long studyRoundId;

    /** BASE 출석부와 ADV 부문 출석부의 부문. ADV 팀 출석부면 null이다. {@link Track#ALL}은 쓰지 않는다. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Track track;

    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private StudyRow studyRow;

    /** BASE 진행일. 출석부를 처음 만들 때 서버가 계산한 값이다. 다른 활동은 NULL. */
    private LocalDate heldOn;

    /**
     * DB가 만드는 생성 컬럼. 생성식은 {@code V2.5.27}과 같다. local 프로필은 Flyway 없이 Hibernate가 테이블을 만들므로
     * 여기에도 생성식을 적어 둔다. 적지 않으면 기본값 없는 일반 NOT NULL 컬럼이 되어 출석부를 넣을 수 없다.
     */
    @Column(nullable = false, insertable = false, updatable = false, columnDefinition = """
            varchar(100) GENERATED ALWAYS AS (
              CASE `activity_type`
                WHEN 'BASE' THEN CONCAT('BASE:', `week_id`, ':', `track`)
                WHEN 'ADV' THEN CONCAT('ADV:', `week_id`, ':', IFNULL(`group_id`, `track`))
                WHEN 'STUDY' THEN CONCAT('STUDY:', `study_round_id`, ':', `study_row`)
                WHEN 'EVENT' THEN CONCAT('EVENT:', `event_id`, ':', `event_column_id`)
              END) STORED""")
    private String sessionKey;

    private AttendanceSession(Long activitySeasonId, ActivityType activityType, Long weekId, Long groupId,
                              Long eventId, Long eventColumnId, Long studyRoundId, Track track, StudyRow studyRow,
                              LocalDate heldOn) {
        this.activitySeasonId = Objects.requireNonNull(activitySeasonId);
        this.activityType = activityType;
        this.weekId = weekId;
        this.groupId = groupId;
        this.eventId = eventId;
        this.eventColumnId = eventColumnId;
        this.studyRoundId = studyRoundId;
        this.track = track;
        this.studyRow = studyRow;
        this.heldOn = heldOn;
    }

    public static AttendanceSession base(Long seasonId, Long weekId, Track track, LocalDate heldOn) {
        return new AttendanceSession(seasonId, ActivityType.BASE, Objects.requireNonNull(weekId), null, null, null,
                null, requireOneTrack(track), null, Objects.requireNonNull(heldOn));
    }

    /** ADV 팀 출석부(팀 입력 주차). */
    public static AttendanceSession adv(Long seasonId, Long weekId, Long groupId) {
        return new AttendanceSession(seasonId, ActivityType.ADV, Objects.requireNonNull(weekId),
                Objects.requireNonNull(groupId), null, null, null, null, null, null);
    }

    /** ADV 부문 출석부(부문 입력 주차, ATT-86). 팀 정보를 저장하지 않는다. */
    public static AttendanceSession advTrack(Long seasonId, Long weekId, Track track) {
        return new AttendanceSession(seasonId, ActivityType.ADV, Objects.requireNonNull(weekId), null, null, null,
                null, requireOneTrack(track), null, null);
    }

    private static Track requireOneTrack(Track track) {
        if (track == null || track == Track.ALL) {
            throw new IllegalArgumentException("출석부의 부문은 ALL이 아닌 한 부문이어야 한다: " + track);
        }
        return track;
    }

    public static AttendanceSession study(Long seasonId, Long studyRoundId, StudyRow studyRow) {
        return new AttendanceSession(seasonId, ActivityType.STUDY, null, null, null, null,
                Objects.requireNonNull(studyRoundId), null, Objects.requireNonNull(studyRow), null);
    }

    public static AttendanceSession event(Long seasonId, Long eventId, Long eventColumnId) {
        return new AttendanceSession(seasonId, ActivityType.EVENT, null, null, Objects.requireNonNull(eventId),
                Objects.requireNonNull(eventColumnId), null, null, null, null);
    }

    /** DB 생성 컬럼 {@code session_key}와 같은 값. 저장 전에도 쓸 수 있다. */
    public String key() {
        return switch (activityType) {
            case BASE -> "BASE:" + weekId + ":" + track.name();
            case ADV -> "ADV:" + weekId + ":" + (groupId == null ? track.name() : groupId);
            case STUDY -> "STUDY:" + studyRoundId + ":" + studyRow.name();
            case EVENT -> "EVENT:" + eventId + ":" + eventColumnId;
        };
    }
}
