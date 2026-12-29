package com.boaz.backend.domain.attendance.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * 그룹 구성원({@code V2.5.16__create_group_membership.sql}). 그룹장({@code admin_group_leader})과는 별개 관계다.
 *
 * <p>해제하면 행을 지운다(soft delete 없음). 두 FK는 {@link #activitySeasonId}를 같이 쓰는 복합 FK라 그룹과 등록이
 * 같은 반기여야 저장된다. ERD에 생성·수정 시각이 없어 {@code BaseEntity}를 상속하지 않는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "group_membership", uniqueConstraints = {
        // V2.5.16과 같은 이름. local 프로필(Flyway 없이 Hibernate가 테이블을 만듦)에서도 같은 그룹 중복 배정을 막는다.
        @UniqueConstraint(name = "uk_group_membership_group_enrollment", columnNames = {"group_id", "enrollment_id"})
}, indexes = {
        @Index(name = "ix_group_membership_group", columnList = "group_id, activity_season_id"),
        @Index(name = "ix_group_membership_enrollment", columnList = "enrollment_id, activity_season_id")
})
public class GroupMembership {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code activity_group.id}. */
    @Column(nullable = false)
    private Long groupId;

    /** {@code member_enrollment.id}. */
    @Column(nullable = false)
    private Long enrollmentId;

    /** {@code activity_season.id}. 그룹·등록과 같은 반기다. */
    @Column(nullable = false)
    private Long activitySeasonId;

    /** 배정일(Asia/Seoul). V2.5.24 전에 만든 행은 null이다. */
    private LocalDate assignedOn;

    @Builder
    public GroupMembership(Long groupId, Long enrollmentId, Long activitySeasonId, LocalDate assignedOn) {
        this.groupId = groupId;
        this.enrollmentId = enrollmentId;
        this.activitySeasonId = activitySeasonId;
        this.assignedOn = assignedOn;
    }
}
