package com.boaz.backend.domain.attendance.entity;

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

import java.time.LocalDate;

/**
 * 스터디 회차({@code V2.5.22__create_study_round.sql}). 승인하거나 직접 입력할 때 생긴다. 행이 있다고 공식 회차인 것은 아니며,
 * 공식 인정은 {@code StudyBoard}가 제출과 기록으로 계산한다. 만들고 고치는 쪽은 그룹을 배타 잠금한다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "study_round", uniqueConstraints = {
        // V2.5.22와 같은 이름. local 프로필(Flyway 없이 Hibernate가 테이블을 만듦)에서도 같은 회차 중복을 막는다.
        @UniqueConstraint(name = "uk_study_round_group_round", columnNames = {"group_id", "round_no"})
})
public class StudyRound {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code activity_group.id}. 스터디 그룹. */
    @Column(nullable = false)
    private Long groupId;

    /** 회차 번호. 1부터 그룹의 계획 회차까지다. */
    @Column(nullable = false)
    private Integer roundNo;

    /** 실제 진행일. */
    private LocalDate heldOn;

    @Builder
    private StudyRound(Long groupId, Integer roundNo, LocalDate heldOn) {
        this.groupId = groupId;
        this.roundNo = roundNo;
        this.heldOn = heldOn;
    }

    public void changeHeldOn(LocalDate heldOn) {
        this.heldOn = heldOn;
    }
}
