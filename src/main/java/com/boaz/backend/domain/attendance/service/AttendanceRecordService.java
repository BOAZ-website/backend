package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecordHistory;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordHistoryRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 공식 출결 기록 쓰기. BASE·ADV·스터디·행사의 직접 입력과 제출 승인 반영이 모두 이 서비스로 기록을 바꾼다.
 * 기록을 바꾼 셀마다 같은 트랜잭션에서 {@code attendance_record_history}를 한 행 남긴다.
 *
 * <p><b>셀 판정 순서</b>(ATT-38). 앞 단계에 걸리면 뒤 단계는 보지 않는다.
 * <ol>
 *     <li>형식: 활동에 허용되지 않은 상태, 행사가 아닌데 {@code modifier}, 사유 200자 초과 → {@link Result#INVALID}</li>
 *     <li>버전: 저장된 기록의 {@code version}과 요청 {@code version}이 다름 → {@link Result#CONFLICT}.
 *         요청이 {@code null}(새 셀)인데 기록이 있거나, 값을 보냈는데 기록이 없는 경우도 포함한다</li>
 *     <li>같은 값: 저장값과 같음(기록 없음에 미기록 요청 포함) → {@link Result#UNCHANGED}. 사유를 보지 않는다</li>
 *     <li>사유: 기존 기록을 정정·삭제하는데 사유가 없거나, 공백·특수기호·이모지를 뺀 글자가 5자 미만 → {@link Result#INVALID}</li>
 *     <li>저장 → {@link Result#CREATED}·{@link Result#UPDATED}·{@link Result#DELETED}</li>
 * </ol>
 *
 * <p><b>최초 입력과 정정.</b> 기록이 없는 칸에 처음 넣으면 사유를 받지 않고, 요청에 와도 저장하지 않는다. 기존 기록의
 * 상태를 바꾸거나 지우면(미기록) 사유가 필수다({@link ReasonPolicy#REQUIRED_ON_CORRECTION}).
 *
 * <p><b>동시 수정.</b> 조회 때 받은 {@code version}이 저장값과 다르면 그 셀만 {@link Result#CONFLICT}로 돌려주고
 * 나머지 셀은 저장한다. 같은 칸을 정확히 같은 순간에 고쳐 판정 뒤 저장 사이에 버전이 바뀌면 JPA {@code @Version}이
 * 막는다. 이때는 트랜잭션을 이어 갈 수 없어 요청 전체를 409 {@code OPTIMISTIC_LOCK_CONFLICT}로 실패시킨다.
 *
 * <p>호출하는 쪽이 할 일: 권한, 주차·그룹·회차 정합성, 셀의 회원이 그 출석부 명단에 있는지 확인한다.
 * 명단에 없는 셀은 이 서비스에 넘기지 말고 {@link Result#INVALID}로 처리한다.
 */
@Service
@RequiredArgsConstructor
public class AttendanceRecordService {

    static final int REASON_MAX_LENGTH = 200;
    static final int REASON_MIN_MEANINGFUL_LENGTH = 5;

    /** 이력 JSON 직렬화용. 앱 설정(이름 규칙 등)에 따라 이력 모양이 바뀌지 않도록 따로 둔다. */
    private static final ObjectMapper HISTORY_JSON = new ObjectMapper();

    private final AttendanceRecordRepository attendanceRecordRepository;
    private final AttendanceRecordHistoryRepository attendanceRecordHistoryRepository;
    private final SeasonWriteGuard seasonWriteGuard;

    public enum Result {
        CREATED, UPDATED, DELETED, UNCHANGED, CONFLICT, INVALID
    }

    /** 정정 사유를 어떻게 다룰지. 입력 경로마다 다르다. */
    public enum ReasonPolicy {
        /** 운영지원팀 직접 입력(BASE·ADV·스터디). 기존 기록을 정정·삭제하면 사유 필수. */
        REQUIRED_ON_CORRECTION,
        /** 행사 직접 입력(ATT-59). 사유 선택. 오면 정정·삭제 이력에 남긴다. */
        OPTIONAL,
        /** 제출 승인 반영. 사유를 받지 않고 이력의 사유는 NULL이다. */
        NONE
    }

    /**
     * 한 요청의 공통 값.
     *
     * @param actorAdminId 변경을 수행한 계정. 이력의 {@code actor_admin_id}
     * @param recordedBy   기록에 남길 계정. 직접 입력이면 수행 계정, 제출 승인이면 제출한 리더
     */
    public record WriteContext(AttendanceRecord.Source source, ReasonPolicy reasonPolicy, Long actorAdminId,
                               Long recordedBy) {

        public WriteContext {
            Objects.requireNonNull(source);
            Objects.requireNonNull(reasonPolicy);
        }

        /** BASE·ADV·스터디 운영지원팀 직접 입력. */
        public static WriteContext direct(Long actorAdminId) {
            return new WriteContext(AttendanceRecord.Source.DIRECT, ReasonPolicy.REQUIRED_ON_CORRECTION,
                    actorAdminId, actorAdminId);
        }

        /** 행사 직접 입력. 사유는 선택이다. */
        public static WriteContext directReasonOptional(Long actorAdminId) {
            return new WriteContext(AttendanceRecord.Source.DIRECT, ReasonPolicy.OPTIONAL, actorAdminId, actorAdminId);
        }

        /** 리더 제출 승인 반영. 기록에는 제출한 리더를, 이력에는 승인한 계정을 남긴다. */
        public static WriteContext submission(Long approverAdminId, Long submitterAdminId) {
            return new WriteContext(AttendanceRecord.Source.SUBMISSION, ReasonPolicy.NONE, approverAdminId,
                    submitterAdminId);
        }
    }

    /**
     * 셀 하나의 요청. 회원({@code enrollmentId})과 외부 참가자({@code guestId}) 중 하나만 채운다.
     *
     * @param status  {@code null}이면 미기록(기록 삭제)
     * @param version 조회 때 받은 기록 {@code version}. 기록이 없던 칸이면 {@code null}
     */
    public record Cell(Long enrollmentId, Long guestId, AttendanceRecord.Status status,
                       AttendanceRecord.Modifier modifier, Long version, String reason) {

        public static Cell ofEnrollment(Long enrollmentId, AttendanceRecord.Status status, Long version, String reason) {
            return new Cell(enrollmentId, null, status, null, version, reason);
        }

        public static Cell ofGuest(Long guestId, AttendanceRecord.Status status, AttendanceRecord.Modifier modifier,
                                   Long version, String reason) {
            return new Cell(null, guestId, status, modifier, version, reason);
        }

        private boolean hasOneSubject() {
            return (enrollmentId == null) != (guestId == null);
        }

        private Object subjectKey() {
            return enrollmentId != null ? "E" + enrollmentId : "G" + guestId;
        }
    }

    /**
     * 셀 하나의 결과.
     *
     * @param errorCode {@link Result#INVALID}면 {@code INVALID_INPUT_VALUE}, {@link Result#CONFLICT}면
     *                  {@code OPTIMISTIC_LOCK_CONFLICT}. 성공이면 {@code null}
     * @param record    저장 결과, 또는 충돌이면 최신 기록. 미기록이면 {@code null}
     */
    public record CellResult(Long enrollmentId, Long guestId, Result result, ErrorCode errorCode,
                             AttendanceRecord record) {

        private static CellResult of(Cell cell, Result result, AttendanceRecord record) {
            ErrorCode errorCode = switch (result) {
                case INVALID -> ErrorCode.INVALID_INPUT_VALUE;
                case CONFLICT -> ErrorCode.OPTIMISTIC_LOCK_CONFLICT;
                default -> null;
            };
            return new CellResult(cell.enrollmentId(), cell.guestId(), result, errorCode, record);
        }
    }

    /**
     * 한 출석부의 셀들을 판정하고 저장한다. 반기 쓰기 검사를 먼저 거치므로 {@code ARCHIVED} 반기면 아무것도 쓰지 않고
     * 409 {@code SEASON_ARCHIVED}다. 셀 목록이 비었거나 같은 회원·참가자가 두 번 나오면 400 {@code INVALID_INPUT_VALUE}로
     * 전체를 거부한다.
     *
     * @return 요청 셀 순서대로의 결과
     */
    @Transactional
    public List<CellResult> write(AttendanceSession session, WriteContext context, List<Cell> cells) {
        Objects.requireNonNull(session.getId(), "저장된 출석부여야 한다");
        seasonWriteGuard.lockForWrite(session.getActivitySeasonId());
        validateRequest(cells);

        List<CellResult> results = new ArrayList<>(cells.size());
        for (Cell cell : cells) {
            results.add(writeCell(session, context, cell));
        }
        return results;
    }

    private static void validateRequest(List<Cell> cells) {
        if (cells == null || cells.isEmpty()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        Set<Object> seen = new HashSet<>();
        for (Cell cell : cells) {
            if (cell == null || !cell.hasOneSubject() || !seen.add(cell.subjectKey())) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }
    }

    private CellResult writeCell(AttendanceSession session, WriteContext context, Cell cell) {
        // ① 형식
        if (!isValidFormat(session, cell)) {
            return CellResult.of(cell, Result.INVALID, null);
        }

        // ② 버전
        AttendanceRecord existing = findExisting(session.getId(), cell).orElse(null);
        if (existing == null ? cell.version() != null : !existing.getVersion().equals(cell.version())) {
            return CellResult.of(cell, Result.CONFLICT, existing);
        }

        // ③ 같은 값
        if (existing == null ? cell.status() == null : existing.hasSameValue(cell.status(), cell.modifier())) {
            return CellResult.of(cell, Result.UNCHANGED, existing);
        }

        // ④ 정정·삭제 사유
        if (existing != null && context.reasonPolicy() == ReasonPolicy.REQUIRED_ON_CORRECTION
                && !hasEnoughReason(cell.reason())) {
            return CellResult.of(cell, Result.INVALID, existing);
        }

        // ⑤ 저장
        if (existing == null) {
            return CellResult.of(cell, Result.CREATED, create(session, context, cell));
        }
        String reason = correctionReason(context, cell.reason());
        if (cell.status() == null) {
            delete(existing, context, reason);
            return CellResult.of(cell, Result.DELETED, null);
        }
        return CellResult.of(cell, Result.UPDATED, update(existing, context, cell, reason));
    }

    private static boolean isValidFormat(AttendanceSession session, Cell cell) {
        if (cell.status() != null && !session.getActivityType().allows(cell.status())) {
            return false;
        }
        if (cell.modifier() != null
                && (cell.status() == null || session.getActivityType() != AttendanceSession.ActivityType.EVENT)) {
            return false;
        }
        if (cell.guestId() != null && session.getActivityType() != AttendanceSession.ActivityType.EVENT) {
            return false;
        }
        return cell.reason() == null
                || cell.reason().codePointCount(0, cell.reason().length()) <= REASON_MAX_LENGTH;
    }

    /** 공백·특수기호·이모지를 빼고 남은 글자(문자·숫자)가 5자 이상인지. */
    static boolean hasEnoughReason(String reason) {
        if (reason == null) {
            return false;
        }
        return reason.codePoints().filter(Character::isLetterOrDigit).count() >= REASON_MIN_MEANINGFUL_LENGTH;
    }

    private static String correctionReason(WriteContext context, String reason) {
        if (context.reasonPolicy() == ReasonPolicy.NONE || reason == null || reason.isBlank()) {
            return null;
        }
        return reason.strip();
    }

    private Optional<AttendanceRecord> findExisting(Long sessionId, Cell cell) {
        return cell.enrollmentId() != null
                ? attendanceRecordRepository.findBySessionIdAndEnrollmentId(sessionId, cell.enrollmentId())
                : attendanceRecordRepository.findBySessionIdAndGuestId(sessionId, cell.guestId());
    }

    /** 최초 입력. 사유는 받지 않으므로 이력의 사유는 NULL이다. */
    private AttendanceRecord create(AttendanceSession session, WriteContext context, Cell cell) {
        AttendanceRecord record = AttendanceRecord.builder()
                .sessionId(session.getId()).enrollmentId(cell.enrollmentId()).guestId(cell.guestId())
                .status(cell.status()).modifier(cell.modifier())
                .source(context.source()).recordedBy(context.recordedBy())
                .build();
        try {
            attendanceRecordRepository.saveAndFlush(record);
        } catch (DataIntegrityViolationException e) {
            // 판정 뒤 다른 요청이 같은 칸을 먼저 만들었다(UNIQUE(session_id, enrollment_id/guest_id)).
            // FK·CHECK 위반은 호출하는 쪽의 잘못이라 그대로 던진다.
            if (isDuplicateKey(e)) {
                throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            }
            throw e;
        }
        attendanceRecordHistoryRepository.save(
                AttendanceRecordHistory.created(record, snapshot(record), null, context.actorAdminId()));
        return record;
    }

    private AttendanceRecord update(AttendanceRecord record, WriteContext context, Cell cell, String reason) {
        String before = snapshot(record);
        record.change(cell.status(), cell.modifier(), context.source(), context.recordedBy());
        flush();
        attendanceRecordHistoryRepository.save(
                AttendanceRecordHistory.updated(record, before, snapshot(record), reason, context.actorAdminId()));
        return record;
    }

    private void delete(AttendanceRecord record, WriteContext context, String reason) {
        String before = snapshot(record);
        attendanceRecordRepository.delete(record);
        flush();
        attendanceRecordHistoryRepository.save(
                AttendanceRecordHistory.deleted(record, before, reason, context.actorAdminId()));
    }

    /** 버전 검사를 이 셀에서 바로 하려고 셀마다 flush한다. 실패하면 요청 전체를 409로 끝낸다. */
    private void flush() {
        try {
            attendanceRecordRepository.flush();
        } catch (OptimisticLockingFailureException e) {
            throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }
    }

    private static boolean isDuplicateKey(DataIntegrityViolationException e) {
        String message = e.getMostSpecificCause().getMessage();
        return message != null && message.contains("Duplicate entry");
    }

    private static String snapshot(AttendanceRecord record) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("status", record.getStatus().name());
        values.put("modifier", record.getModifier() == null ? null : record.getModifier().name());
        values.put("source", record.getSource().name());
        values.put("recorded_by", record.getRecordedBy());
        values.put("version", record.getVersion());
        try {
            return HISTORY_JSON.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("출결 이력 JSON을 만들지 못했다", e);
        }
    }
}
