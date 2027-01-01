package com.boaz.backend.domain.attendance.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * 제출 항목({@code V2.5.19__create_submission_item.sql}). 리더가 낸 승인 전 개인 출결이다.
 *
 * <p>등록을 가리키므로, 항목이 있는 등록은 취소하거나 구분을 바꿀 수 없다(ATT-21·22). 항목을 넣고 지우는 쪽은 등록을
 * 먼저 잠근다({@code SeasonWriteGuard} 잠금 순서).
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "submission_item", uniqueConstraints = {
        // V2.5.19와 같은 이름. local 프로필(Flyway 없이 Hibernate가 테이블을 만듦)에서도 같은 칸 중복을 막는다.
        @UniqueConstraint(name = "uk_submission_item_slot_enrollment",
                columnNames = {"submission_id", "slot_key", "enrollment_id"})
}, indexes = @Index(name = "ix_submission_item_enrollment", columnList = "enrollment_id"))
public class SubmissionItem {

    /** ADV 제출 항목의 {@link #slotKey}. */
    public static final String ADV_SLOT_KEY = "ADV";

    /** 스터디 제출 항목의 {@link #slotKey}. */
    public static String studySlotKey(int roundNo, AttendanceSession.StudyRow row) {
        return "R" + roundNo + ":" + row.name();
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code attendance_submission.id}. */
    @Column(nullable = false)
    private Long submissionId;

    @Column(nullable = false, length = 50)
    private String slotKey;

    /** 스터디 회차. 제출의 {@code round_no}와 같다. ADV는 NULL. */
    private Integer roundNo;

    /** 일반 스터디의 실제 진행일. 멘멘과 ADV는 NULL. */
    private LocalDate heldOn;

    /** 스터디 출결 행. ADV는 NULL. */
    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private AttendanceSession.StudyRow studyRow;

    /** {@code member_enrollment.id}. */
    @Column(nullable = false)
    private Long enrollmentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AttendanceRecord.Status status;

    @Builder
    private SubmissionItem(Long submissionId, String slotKey, Integer roundNo, LocalDate heldOn,
                           AttendanceSession.StudyRow studyRow, Long enrollmentId, AttendanceRecord.Status status) {
        this.submissionId = submissionId;
        this.slotKey = slotKey;
        this.roundNo = roundNo;
        this.heldOn = heldOn;
        this.studyRow = studyRow;
        this.enrollmentId = enrollmentId;
        this.status = status;
    }
}
