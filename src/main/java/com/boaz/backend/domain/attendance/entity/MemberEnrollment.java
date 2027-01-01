package com.boaz.backend.domain.attendance.entity;

import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 반기 등록. 회원 ↔ 반기(N:M)를 잇는 중간 테이블이다({@code V2.5.3__create_member_enrollment.sql},
 * {@code V2.5.21__add_member_enrollment_activity_columns.sql}).
 *
 * <p>반기마다 회원 1행이다. 취소는 {@link #deletedAt}으로 표시하고, 다시 등록하면 새 행을 만들지 않고
 * 같은 행을 되살린다(UNIQUE(반기, 회원)에 deleted_at이 없다).
 * ERD에 생성·수정 시각이 없어 {@code BaseEntity}를 상속하지 않는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "member_enrollment", uniqueConstraints = {
        // local 프로필(ddl-auto: create)에도 마이그레이션과 같은 이름·컬럼 순서로 만든다.
        @UniqueConstraint(name = "uk_member_enrollment_season_member", columnNames = {"activity_season_id", "member_id"}),
        @UniqueConstraint(name = "uk_member_enrollment_id_season", columnNames = {"id", "activity_season_id"})
})
public class MemberEnrollment {

    public enum SeasonRole {
        @Schema(description = "베이스") BASE,
        @Schema(description = "ADV") ADV,
        @Schema(description = "수료자") COMPLETED
    }

    public enum ParallelQuitType {
        @Schema(description = "포기(감점)") GIVE_UP,
        @Schema(description = "운영진 회의에서 불가항력으로 인정(감점 없음)") FORCE_MAJEURE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code member.id}. */
    @Column(nullable = false)
    private Long memberId;

    /** {@code activity_season.id}. */
    @Column(nullable = false)
    private Long activitySeasonId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SeasonRole seasonRole;

    @Column(nullable = false)
    private Boolean menmenJoined;

    /** ADV가 방학에 BASE 세션에서 발표했는지. ADV 등록만 true가 된다. */
    @Column(nullable = false)
    private Boolean baseSessionPresented;

    /** 휴동 여부. COMPLETED 등록은 true가 되지 않는다. */
    @Column(nullable = false)
    private Boolean isOnLeave;

    /** 본 부문 외에 같이 듣는 부문. {@link Track#ALL}과 본 부문은 서비스에서 막는다. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Track parallelTrack;

    /** 병행 포기일. 포기해도 {@link #parallelTrack}은 지우지 않는다. 아래 종류·사유와 함께 모두 있거나 모두 null이다. */
    private LocalDate parallelQuitOn;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private ParallelQuitType parallelQuitType;

    @Column(length = 200)
    private String parallelQuitReason;

    @Column(columnDefinition = "TEXT")
    private String note;

    @Version
    @Column(nullable = false)
    private Long version;

    private LocalDateTime deletedAt;

    @Builder
    public MemberEnrollment(Long memberId, Long activitySeasonId, SeasonRole seasonRole, Boolean menmenJoined,
                            Track parallelTrack, String note) {
        this.memberId = memberId;
        this.activitySeasonId = activitySeasonId;
        this.seasonRole = seasonRole;
        this.menmenJoined = menmenJoined;
        this.baseSessionPresented = false;
        this.isOnLeave = false;
        this.parallelTrack = parallelTrack;
        this.note = note;
    }

    /** 등록 취소한 행을 되살리고 요청 값으로 덮어쓴다(ATT-19 재참여). 발표·휴동·병행 포기 정보는 새 등록처럼 비운다. */
    public void rejoin(SeasonRole seasonRole, Boolean menmenJoined, Track parallelTrack, String note) {
        this.deletedAt = null;
        change(seasonRole, menmenJoined, parallelTrack, note);
        changeActivity(false, false, null, null, null);
    }

    /** 구분·참여 속성을 고친다(ATT-21). 값 검사는 서비스가 한다. */
    public void change(SeasonRole seasonRole, Boolean menmenJoined, Track parallelTrack, String note) {
        this.seasonRole = seasonRole;
        this.menmenJoined = menmenJoined;
        this.parallelTrack = parallelTrack;
        this.note = note;
    }

    /** 발표·휴동·병행 포기 정보를 고친다(ATT-21). 값 검사는 서비스가 한다. */
    public void changeActivity(Boolean baseSessionPresented, Boolean isOnLeave, LocalDate parallelQuitOn,
                               ParallelQuitType parallelQuitType, String parallelQuitReason) {
        this.baseSessionPresented = baseSessionPresented;
        this.isOnLeave = isOnLeave;
        this.parallelQuitOn = parallelQuitOn;
        this.parallelQuitType = parallelQuitType;
        this.parallelQuitReason = parallelQuitReason;
    }

    /** 등록 취소(ATT-22). 행은 지우지 않는다. */
    public void cancel(LocalDateTime now) {
        this.deletedAt = now;
    }

    public boolean isCancelled() {
        return deletedAt != null;
    }
}
