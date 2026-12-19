package com.boaz.backend.domain.admin.entity;

import com.boaz.backend.global.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 그룹장 지정 이력. 반기 등록 ↔ 그룹(N:M)을 잇는 중간 테이블이다({@code V2.5.5__create_admin_group_leader.sql}).
 *
 * <p>그룹장은 관리자 계정이 아니라 반기 등록({@link #enrollmentId})으로 가리킨다. 관리자 계정은
 * {@code member_enrollment.member_id → admin.member_id}로 찾으며, 계정이 없는 그룹장도 있을 수 있다.
 *
 * <p>교체하면 기존 행을 {@link #revoke(LocalDateTime)}하고 새 행을 넣는다. {@link #revokedAt}이 NULL인 행이
 * 현재 그룹장이고, 그룹당 1명은 생성 컬럼 {@link #currentGroupId}의 UNIQUE가 막는다. V2.5.5 주석은 "엔티티에
 * 매핑하지 않는다"고 적었지만, local 프로필에도 같은 UNIQUE가 생기도록 출결-04(#282)에서 생성식과 함께 읽기 전용으로 매핑했다.
 * 두 FK는 {@link #activitySeasonId}를 같이 쓰는 복합 FK라, 등록과 그룹이 같은 반기여야 저장된다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "admin_group_leader", uniqueConstraints = {
        // V2.5.5와 같은 이름. 해임된 행은 current_group_id가 NULL이라 빠진다.
        @UniqueConstraint(name = "uk_current_group_leader", columnNames = "current_group_id")
})
public class AdminGroupLeader extends BaseEntity {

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

    @Column(nullable = false)
    private LocalDateTime assignedAt;

    private LocalDateTime revokedAt;

    /** DB가 만드는 생성 컬럼. 생성식은 {@code V2.5.5}와 같다. 현재 그룹장이면 {@link #groupId}, 해임됐으면 NULL. */
    @Column(insertable = false, updatable = false,
            columnDefinition = "bigint GENERATED ALWAYS AS (IF(`revoked_at` IS NULL, `group_id`, NULL)) STORED")
    private Long currentGroupId;

    @Builder
    public AdminGroupLeader(Long groupId, Long enrollmentId, Long activitySeasonId, LocalDateTime assignedAt) {
        this.groupId = groupId;
        this.enrollmentId = enrollmentId;
        this.activitySeasonId = activitySeasonId;
        this.assignedAt = assignedAt;
    }

    public void revoke(LocalDateTime revokedAt) {
        this.revokedAt = revokedAt;
    }
}
