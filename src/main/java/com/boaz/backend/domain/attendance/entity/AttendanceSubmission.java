package com.boaz.backend.domain.attendance.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 리더 제출({@code V2.5.18__create_attendance_submission.sql}). 승인 전 제출의 상태이고, 공식 출결은
 * {@link AttendanceRecord}다. ADV는 그룹·주차마다, 스터디는 그룹·회차마다 하나다.
 *
 * <p>미제출은 상태값이 아니라 행이 없는 것이다. 재제출은 같은 행을 고치고, 제출을 지우는 기능은 없다.
 * {@link #roundNo}가 NULL이면 ADV 제출이다. 같은 {@code week_id}를 스터디 제출도 쓰므로, ADV 제출만 찾을 때는
 * {@code round_no IS NULL}을 함께 건다. ERD에 생성·수정 시각이 없어 {@code BaseEntity}를 상속하지 않는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "attendance_submission", uniqueConstraints = {
        // V2.5.18과 같은 이름. local 프로필(Flyway 없이 Hibernate가 테이블을 만듦)에서도 제출이 두 건 생기지 않게 한다.
        @UniqueConstraint(name = "uk_submission_key", columnNames = "submission_key")
}, indexes = {
        @Index(name = "ix_submission_group_week", columnList = "group_id, week_id"),
        @Index(name = "ix_submission_group_round", columnList = "group_id, round_no"),
        @Index(name = "ix_submission_week", columnList = "week_id"),
        @Index(name = "ix_submission_submitted_by", columnList = "submitted_by"),
        @Index(name = "ix_submission_reviewed_by", columnList = "reviewed_by")
})
public class AttendanceSubmission {

    public enum Status {
        @Schema(description = "검토 대기") PENDING,
        @Schema(description = "승인") CONFIRMED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code activity_group.id}. */
    @Column(nullable = false)
    private Long groupId;

    /** {@code season_week.id}. ADV는 출결 주차, 스터디는 회차가 속한 주차다. */
    @Column(nullable = false)
    private Long weekId;

    /** 스터디 회차. ADV는 NULL. */
    private Integer roundNo;

    /**
     * DB가 만드는 생성 컬럼. 생성식은 {@code V2.5.18}과 같다. local 프로필은 Hibernate가 테이블을 만들므로 여기에도 적는다.
     */
    @Column(nullable = false, insertable = false, updatable = false, columnDefinition = """
            varchar(191) GENERATED ALWAYS AS (
              IF(`round_no` IS NULL,
                CONCAT('ADV:', `group_id`, ':', `week_id`),
                CONCAT('STUDY:', `group_id`, ':', `round_no`))) STORED""")
    private String submissionKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    /** {@code admin.id}. 처음 제출한 계정. 재제출하거나 그룹장이 바뀌어도 바꾸지 않는다. */
    private Long submittedBy;

    /** 제출·재제출한 서버 시각. */
    private LocalDateTime submittedAt;

    /** {@code admin.id}. 승인한 계정. */
    private Long reviewedBy;

    private LocalDateTime reviewedAt;

    @Version
    @Column(nullable = false)
    private Long version;

    @Builder
    private AttendanceSubmission(Long groupId, Long weekId, Integer roundNo, Status status, Long submittedBy,
                                 LocalDateTime submittedAt, Long reviewedBy, LocalDateTime reviewedAt) {
        this.groupId = groupId;
        this.weekId = weekId;
        this.roundNo = roundNo;
        this.status = status;
        this.submittedBy = submittedBy;
        this.submittedAt = submittedAt;
        this.reviewedBy = reviewedBy;
        this.reviewedAt = reviewedAt;
    }

    /** 승인(ATT-46). 호출하는 쪽이 잠근 행이 PENDING인지 먼저 확인한다. version은 flush할 때 1 오른다. */
    public void confirm(Long reviewerId, LocalDateTime now) {
        this.status = Status.CONFIRMED;
        this.reviewedBy = reviewerId;
        this.reviewedAt = now;
    }
}
