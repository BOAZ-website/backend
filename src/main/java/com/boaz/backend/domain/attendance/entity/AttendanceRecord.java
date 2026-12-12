package com.boaz.backend.domain.attendance.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;

/**
 * 출결 기록. 출석부({@link AttendanceSession})의 한 칸이다({@code V2.5.7__create_attendance_record.sql}).
 *
 * <p>미기록은 상태값이 아니라 행이 없는 것이다. 회원({@link #enrollmentId})과 외부 참가자({@link #guestId}) 중
 * 정확히 하나를 채운다. 직접 만들거나 고치지 말고 {@code AttendanceRecordService}를 거친다. 그래야 정정 사유 검사와
 * 변경 이력이 빠지지 않는다.
 *
 * <p>{@link #version}은 같은 칸의 동시 수정을 막는 낙관적 잠금 값이다. 서비스는 칸을 잠금 읽기한 뒤 요청의 version과
 * 비교해 충돌을 판정한다. 최초 입력은 서비스가 중복이면 넣지 않는 INSERT로 넣으므로 version 0과 수정 시각도 서비스가
 * 넣는다. ERD에 생성 시각이 없어 {@code BaseEntity}를 상속하지 않고 수정 시각만 둔다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@EntityListeners(AuditingEntityListener.class)
@Table(name = "attendance_record", uniqueConstraints = {
        // V2.5.7과 같은 이름. local 프로필(Flyway 없이 Hibernate가 테이블을 만듦)에도 같은 칸 중복을 막는다.
        @UniqueConstraint(name = "uk_attendance_record_session_enrollment", columnNames = {"session_id", "enrollment_id"}),
        @UniqueConstraint(name = "uk_attendance_record_session_guest", columnNames = {"session_id", "guest_id"})
})
public class AttendanceRecord {

    public enum Status {
        @Schema(description = "출석") PRESENT,
        @Schema(description = "지각(미리 말하고 지각)") LATE,
        @Schema(description = "조퇴") EARLY_LEAVE,
        @Schema(description = "사유결석(미리 연락한 결석, 감점 있음)") EXCUSED_ABSENCE,
        @Schema(description = "인정결석(운영진이 인정한 결석, 감점 없음)") APPROVED_ABSENCE,
        @Schema(description = "비대면") REMOTE,
        @Schema(description = "무단지각") UNEXCUSED_LATE,
        @Schema(description = "무단결석") UNEXCUSED_ABSENCE,
        @Schema(description = "스터디 결석") ABSENT_STUDY
    }

    /** 신입 특칙형(NEWBIE_SPECIAL) 행사 전용 표시. 값의 뜻과 o/x와의 관계는 행사 이슈에서 정한다(ERD 확인 필요 항목). */
    public enum Modifier {
        EXCUSED, FORCE_MAJEURE, FIRST_ONLY, SECOND_ONLY
    }

    public enum Source {
        @Schema(description = "운영진 직접 입력") DIRECT,
        @Schema(description = "리더 제출 승인") SUBMISSION
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** {@code attendance_session.id}. */
    @Column(nullable = false)
    private Long sessionId;

    /** {@code member_enrollment.id}. */
    private Long enrollmentId;

    /** {@code event_guest.id}. FK는 행사 이슈에서 건다. */
    private Long guestId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Modifier modifier;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Source source;

    /** {@code admin.id}. 직접 입력이면 입력한 운영진, 제출 승인이면 제출한 리더다. */
    private Long recordedBy;

    @Version
    @Column(nullable = false)
    private Long version;

    @LastModifiedDate
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    private AttendanceRecord(Long sessionId, Long enrollmentId, Long guestId, Status status, Modifier modifier,
                             Source source, Long recordedBy) {
        this.sessionId = sessionId;
        this.enrollmentId = enrollmentId;
        this.guestId = guestId;
        this.status = status;
        this.modifier = modifier;
        this.source = source;
        this.recordedBy = recordedBy;
    }

    public void change(Status status, Modifier modifier, Source source, Long recordedBy) {
        this.status = status;
        this.modifier = modifier;
        this.source = source;
        this.recordedBy = recordedBy;
    }
}
