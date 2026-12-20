package com.boaz.backend.domain.attendance.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;

/**
 * 출결 변경 이력({@code V2.5.8__create_attendance_record_history.sql}). 출결 기록을 바꾼 트랜잭션에서 추가만 하고
 * 고치거나 지우지 않는다({@link Immutable}).
 *
 * <p>FK가 없어 원본 기록이 지워져도 남는다. 기록 값은 {@link #beforeJson}·{@link #afterJson}에 JSON 문자열로 남긴다.
 * {@link #reason}은 기존 기록을 정정·삭제할 때 받은 사유이고, 최초 입력·제출 승인 반영에서는 NULL이다. 단, 이미 공식 인정된
 * 회차의 정정 제출을 승인해 기존 기록의 상태가 바뀌면 승인한 운영지원팀의 사유를 남긴다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Immutable
@EntityListeners(AuditingEntityListener.class)
@Table(name = "attendance_record_history")
public class AttendanceRecordHistory {

    public enum Action {
        CREATE, UPDATE, DELETE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long recordId;

    @Column(nullable = false)
    private Long sessionId;

    private Long enrollmentId;

    private Long guestId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Action action;

    @Column(columnDefinition = "json")
    private String beforeJson;

    @Column(columnDefinition = "json")
    private String afterJson;

    @Column(columnDefinition = "TEXT")
    private String reason;

    /** {@code admin.id}. 변경을 수행한 계정. FK는 없다. */
    private Long actorAdminId;

    @CreatedDate
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    private AttendanceRecordHistory(AttendanceRecord record, Action action, String beforeJson, String afterJson,
                                    String reason, Long actorAdminId) {
        this.recordId = record.getId();
        this.sessionId = record.getSessionId();
        this.enrollmentId = record.getEnrollmentId();
        this.guestId = record.getGuestId();
        this.action = action;
        this.beforeJson = beforeJson;
        this.afterJson = afterJson;
        this.reason = reason;
        this.actorAdminId = actorAdminId;
    }

    public static AttendanceRecordHistory created(AttendanceRecord record, String afterJson, String reason,
                                                  Long actorAdminId) {
        return new AttendanceRecordHistory(record, Action.CREATE, null, afterJson, reason, actorAdminId);
    }

    public static AttendanceRecordHistory updated(AttendanceRecord record, String beforeJson, String afterJson,
                                                  String reason, Long actorAdminId) {
        return new AttendanceRecordHistory(record, Action.UPDATE, beforeJson, afterJson, reason, actorAdminId);
    }

    public static AttendanceRecordHistory deleted(AttendanceRecord record, String beforeJson, String reason,
                                                  Long actorAdminId) {
        return new AttendanceRecordHistory(record, Action.DELETE, beforeJson, null, reason, actorAdminId);
    }
}
