package com.boaz.backend.domain.admin.entity;

import com.boaz.backend.global.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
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
 * 현재 그룹장이고, 그룹당 1명은 생성 컬럼 {@code current_group_id}의 UNIQUE가 막는다(매핑하지 않음).
 * 두 FK는 {@link #activitySeasonId}를 같이 쓰는 복합 FK라, 등록과 그룹이 같은 반기여야 저장된다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "admin_group_leader")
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
