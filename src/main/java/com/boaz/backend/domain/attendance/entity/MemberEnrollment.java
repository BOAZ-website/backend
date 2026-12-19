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
 * 반기 등록. 회원 ↔ 반기(N:M)를 잇는 중간 테이블이다({@code V2.5.3__create_member_enrollment.sql}).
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

    /** 본 부문 외에 같이 듣는 부문. {@link Track#ALL}과 본 부문은 서비스에서 막는다. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Track parallelTrack;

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
        this.parallelTrack = parallelTrack;
        this.note = note;
    }

    /** 등록 취소한 행을 되살리고 요청 값으로 덮어쓴다(ATT-19 재참여). */
    public void rejoin(SeasonRole seasonRole, Boolean menmenJoined, Track parallelTrack, String note) {
        this.deletedAt = null;
        change(seasonRole, menmenJoined, parallelTrack, note);
    }

    /** 구분·참여 속성을 고친다(ATT-21). 값 검사는 서비스가 한다. */
    public void change(SeasonRole seasonRole, Boolean menmenJoined, Track parallelTrack, String note) {
        this.seasonRole = seasonRole;
        this.menmenJoined = menmenJoined;
        this.parallelTrack = parallelTrack;
        this.note = note;
    }

    /** 등록 취소(ATT-22). 행은 지우지 않는다. */
    public void cancel(LocalDateTime now) {
        this.deletedAt = now;
    }

    public boolean isCancelled() {
        return deletedAt != null;
    }
}
