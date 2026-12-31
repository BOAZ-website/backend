package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Modifier;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Source;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceRecordHistory;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordHistoryRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository.LockedRecord;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.LockedEnrollment;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * 공식 출결 기록 쓰기. BASE·ADV·스터디·행사의 직접 입력과 제출 승인 반영이 모두 이 서비스로 기록을 바꾼다.
 * 기록을 바꾼 셀마다 같은 트랜잭션에서 {@code attendance_record_history}를 한 행 남긴다.
 *
 * <p><b>셀 판정 순서</b>(ATT-38). 앞 단계에 걸리면 뒤 단계는 보지 않는다.
 * <ol>
 *     <li>형식·명단: 활동에 허용되지 않은 상태, 행사가 아닌데 {@code modifier}, 사유 200자 초과, {@code record_id}와
 *         {@code version} 중 하나만 옴, 명단에 없는 등록(없음·취소됨·다른 반기) → {@link Result#INVALID}.
 *         명단 판정은 기록이 없던 칸에 미기록 요청에도 한다. 화면 전체를 저장하면 취소된 회원의 칸은 손대지 않았어도
 *         {@code INVALID}다</li>
 *     <li>버전: 저장된 기록의 {@code record_id}·{@code version}과 요청 값이 다름 → {@link Result#CONFLICT}.
 *         요청이 {@code null}(새 셀)인데 기록이 있거나, 값을 보냈는데 기록이 없는 경우도 포함한다. 기록을 지우고 다시
 *         만들면 새 기록의 {@code version}도 0이라, {@code record_id}까지 봐야 예전 화면의 요청을 가려낸다</li>
 *     <li>같은 값: 저장값과 같음(기록 없음에 미기록 요청 포함) → {@link Result#UNCHANGED}. 사유를 보지 않는다.
 *         무엇을 같은 값으로 보는지는 {@link CellValue#sameAs}에 있다</li>
 *     <li>스터디 증빙: 직접 입력으로 결석 기록을 출석으로 바꿈 → {@link Result#INVALID}({@code SUBMISSION_EVIDENCE_REQUIRED}).
 *         증빙 사진이 필요해 리더의 정정 제출(ATT-71)로만 바꾼다</li>
 *     <li>사유: 기존 기록을 정정·삭제하는데 사유가 없거나, 공백·특수기호·이모지를 뺀 글자가 5자 미만 → {@link Result#INVALID}.
 *         정정 승인({@link ReasonPolicy#REQUIRED_ON_STATUS_CHANGE})은 상태가 바뀌거나 지울 때만 본다</li>
 *     <li>저장 → {@link Result#CREATED}·{@link Result#UPDATED}·{@link Result#DELETED}</li>
 * </ol>
 *
 * <p><b>최초 입력과 정정.</b> 기록이 없는 칸에 처음 넣으면 사유를 받지 않고, 요청에 와도 저장하지 않는다. 기존 기록의
 * 상태를 바꾸거나 지우면(미기록) 사유가 필수다({@link ReasonPolicy#REQUIRED_ON_CORRECTION}). 이미 공식 인정된 회차의
 * HOST 정정 제출을 승인할 때(ATT-46)는 상태가 바뀌거나 지워지는 칸에만 운영지원팀 사유가 필수다
 * ({@link ReasonPolicy#REQUIRED_ON_STATUS_CHANGE}). 스터디 지각 제출의 승인은 최초 입력까지 쓰는 칸마다 사유가 필수이고 이력에 남긴다
 * ({@link ReasonPolicy#REQUIRED_ON_WRITE}).
 *
 * <p><b>동시 수정.</b> 충돌한 칸만 {@link Result#CONFLICT}(최신 기록 포함)로 돌려주고 나머지 칸은 저장한다.
 * <ul>
 *     <li>정정·삭제: 기존 기록을 잠금 읽기({@code FOR UPDATE})로 읽어 최신 커밋 값으로 버전을 판정한다. 호출하는 쪽이 같은
 *         트랜잭션에서 기록을 먼저 읽어 두었어도 옛 값으로 판정하지 않는다. 잠근 칸은 이 트랜잭션이 끝날 때까지 다른 요청이
 *         고치지 못하므로, 같은 칸을 동시에 고치면 나중 요청이 기다렸다가 판정 단계에서 CONFLICT를 받는다</li>
 *     <li>최초 입력: 중복이면 넣지 않는 INSERT로 넣는다. 그사이 다른 요청이 같은 칸을 먼저 넣었으면 그 기록을 읽어
 *         CONFLICT로 돌려준다</li>
 *     <li>기록이 없던 칸에 미기록 요청({@code version}·{@code status} 모두 {@code null}): 쓰는 셀을 모두 처리한 뒤
 *         마지막에 잠금 읽기({@code FOR SHARE})로 확인한다. 그사이 기록이 생겼으면 CONFLICT다. 없는 행을 잠그면 InnoDB가
 *         갭 잠금을 거는데, 이를 쥔 채 다른 칸을 INSERT하면 화면 전체를 저장하는 요청끼리 서로의 갭 잠금을 기다려 교착
 *         상태가 된다. 마지막에 확인하면 갭 잠금을 쥔 채 INSERT하는 순서가 생기지 않는다</li>
 *     <li>요청끼리 칸을 잠그는 순서가 엇갈리지 않도록 셀을 회원 id → 외부 참가자 id 순서로 처리한다(결과는 요청 순서).
 *         그래도 교착 상태나 잠금 대기 시간 초과가 나면 요청 전체를 409 {@code CONCURRENT_REQUEST_CONFLICT}로 실패시킨다</li>
 * </ul>
 *
 * <p><b>반기 등록 잠금.</b> 반기 행 공유 잠금 다음, 기록을 잠그거나 넣기 전에 회원 셀의 반기 등록을 id 오름차순으로
 * 공유 잠금({@code FOR SHARE})하고, 같은 잠금 읽기로 취소되지 않았는지와 이 출석부의 반기 등록인지 다시 본다. 그래서
 * 등록 취소(ATT-22)가 먼저 커밋되면 그 셀은 {@link Result#INVALID}이고, 기록 쓰기가 먼저면 취소가 이 트랜잭션을 기다린
 * 뒤 기록을 보고 409 {@code ENROLLMENT_IN_USE}로 거부된다. 호출하는 쪽이 명단을 일반 읽기로 먼저 확인했어도 그 사이의
 * 취소를 놓치지 않는다. 공유 잠금이라 같은 등록의 기록 쓰기끼리는 서로 막지 않는다. 없는 등록 id는 잠금 없는 읽기로
 * 걸러 잠그지 않는다(갭 잠금 방지, {@link MemberEnrollmentRepository#findExistingIds}).
 *
 * <p>호출하는 쪽이 할 일: 권한, 주차·그룹·회차 정합성, 셀의 회원이 그 출석부에 맞는 구분·그룹의 명단인지 확인한다.
 * 그런 셀은 이 서비스에 넘기지 말고 {@link Result#INVALID}로 처리한다. 등록이 살아 있고 이 반기 것인지는 이 서비스가
 * 잠금 읽기로 다시 확인한다.
 */
@Service
@RequiredArgsConstructor
public class AttendanceRecordService {

    static final int REASON_MAX_LENGTH = 200;
    static final int REASON_MIN_MEANINGFUL_LENGTH = 5;

    /** 이력 JSON 직렬화용. 앱 설정(이름 규칙 등)에 따라 이력 모양이 바뀌지 않도록 따로 둔다. */
    private static final ObjectMapper HISTORY_JSON = new ObjectMapper();

    /** 처리 순서: 회원 셀을 id 순서로 먼저, 외부 참가자 셀을 id 순서로 나중에. */
    private static final Comparator<Cell> LOCK_ORDER = Comparator
            .comparing((Cell cell) -> cell.enrollmentId() == null)
            .thenComparing(cell -> cell.enrollmentId() != null ? cell.enrollmentId() : cell.guestId());

    private final AttendanceRecordRepository attendanceRecordRepository;
    private final AttendanceRecordHistoryRepository attendanceRecordHistoryRepository;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final SeasonWriteGuard seasonWriteGuard;
    private final EntityManager entityManager;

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
        NONE,
        /**
         * 이미 공식 인정된 회차의 정정 제출 승인(ATT-46). 기존 기록의 상태를 바꾸거나 지우면 운영지원팀 사유 필수.
         * 상태가 같고 입력 경로·제출자만 바뀌면 사유를 보지 않고 이력의 사유도 NULL이다.
         */
        REQUIRED_ON_STATUS_CHANGE,
        /** 스터디 지각 제출 승인(ATT-46). 새로 넣거나 바꾸는 칸마다 운영지원팀 사유 필수이고 모두 이력에 남긴다. */
        REQUIRED_ON_WRITE
    }

    /**
     * 한 요청의 공통 값.
     *
     * @param actorAdminId 변경을 수행한 계정. 이력의 {@code actor_admin_id}
     * @param recordedBy   기록에 남길 계정. 직접 입력이면 수행 계정, 제출 승인이면 제출한 리더
     * @param heldOn       스터디 회차의 진행일. 스터디가 아니면 {@code null}
     */
    public record WriteContext(Source source, ReasonPolicy reasonPolicy, Long actorAdminId, Long recordedBy,
                               HeldOnChange heldOn) {

        public WriteContext {
            Objects.requireNonNull(source);
            Objects.requireNonNull(reasonPolicy);
        }

        /** BASE·ADV 운영지원팀 직접 입력. */
        public static WriteContext direct(Long actorAdminId) {
            return new WriteContext(Source.DIRECT, ReasonPolicy.REQUIRED_ON_CORRECTION, actorAdminId, actorAdminId,
                    null);
        }

        /** 스터디 운영지원팀 직접 입력(ATT-50). 진행일이 바뀌면 상태가 같은 칸도 정정이다. */
        public static WriteContext studyDirect(Long actorAdminId, LocalDate heldOnBefore, LocalDate heldOnAfter) {
            return direct(actorAdminId).withHeldOn(heldOnBefore, heldOnAfter);
        }

        /** 행사 직접 입력. 사유는 선택이다. */
        public static WriteContext directReasonOptional(Long actorAdminId) {
            return new WriteContext(Source.DIRECT, ReasonPolicy.OPTIONAL, actorAdminId, actorAdminId, null);
        }

        /** 리더 제출 승인 반영. 기록에는 제출한 리더를, 이력에는 승인한 계정을 남긴다. */
        public static WriteContext submission(Long approverAdminId, Long submitterAdminId) {
            return new WriteContext(Source.SUBMISSION, ReasonPolicy.NONE, approverAdminId, submitterAdminId, null);
        }

        /**
         * 이미 공식 인정된 회차의 정정 제출 승인(ATT-46). 결석을 출석으로 바꾸는 것처럼 기존 기록의 상태가 바뀌는 칸에는
         * 승인하는 운영지원팀의 사유를 셀마다 넣어 보낸다. 사유가 없는 칸은 {@link Result#INVALID}로 돌아오므로, 요청 전체를
         * 거부해야 하는 호출하는 쪽은 결과에 INVALID가 있으면 예외를 던져 롤백한다.
         */
        public static WriteContext submissionCorrection(Long approverAdminId, Long submitterAdminId) {
            return new WriteContext(Source.SUBMISSION, ReasonPolicy.REQUIRED_ON_STATUS_CHANGE, approverAdminId,
                    submitterAdminId, null);
        }

        /** 스터디 지각 제출 승인(ATT-46). 쓰는 칸마다 사유를 넣어 보낸다. */
        public static WriteContext lateSubmission(Long approverAdminId, Long submitterAdminId) {
            return new WriteContext(Source.SUBMISSION, ReasonPolicy.REQUIRED_ON_WRITE, approverAdminId,
                    submitterAdminId, null);
        }

        /** 스터디 회차의 진행일을 더한다. 처음 정하는 회차면 {@code before}가 {@code null}이다. */
        public WriteContext withHeldOn(LocalDate before, LocalDate after) {
            return new WriteContext(source, reasonPolicy, actorAdminId, recordedBy, new HeldOnChange(before, after));
        }

        private LocalDate heldOnBefore() {
            return heldOn == null ? null : heldOn.before();
        }

        private LocalDate heldOnAfter() {
            return heldOn == null ? null : heldOn.after();
        }
    }

    /** 이 요청 앞뒤의 회차 진행일. */
    public record HeldOnChange(LocalDate before, LocalDate after) {
    }

    /**
     * 셀 하나의 요청. 회원({@code enrollmentId})과 외부 참가자({@code guestId}) 중 하나만 채운다.
     *
     * @param status   {@code null}이면 미기록(기록 삭제)
     * @param recordId 조회 때 받은 기록 {@code record_id}. 기록이 없던 칸이면 {@code null}
     * @param version  조회 때 받은 기록 {@code version}. 기록이 없던 칸이면 {@code null}.
     *                 {@code recordId}와 둘 다 {@code null}이거나 둘 다 값이 있어야 한다
     */
    public record Cell(Long enrollmentId, Long guestId, Status status, Modifier modifier, Long recordId,
                       Long version, String reason) {

        public static Cell ofEnrollment(Long enrollmentId, Status status, Long recordId, Long version,
                                        String reason) {
            return new Cell(enrollmentId, null, status, null, recordId, version, reason);
        }

        public static Cell ofGuest(Long guestId, Status status, Modifier modifier, Long recordId, Long version,
                                   String reason) {
            return new Cell(null, guestId, status, modifier, recordId, version, reason);
        }

        /** 기록이 없던 칸에 미기록 요청. 아무것도 쓰지 않는다. */
        private boolean isEmptyToEmpty() {
            return recordId == null && version == null && status == null;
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
     * @param errorCode {@link Result#INVALID}면 {@code INVALID_INPUT_VALUE}(스터디 결석 → 출석은
     *                  {@code SUBMISSION_EVIDENCE_REQUIRED}), {@link Result#CONFLICT}면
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

        private static CellResult invalid(Cell cell, ErrorCode errorCode, AttendanceRecord record) {
            return new CellResult(cell.enrollmentId(), cell.guestId(), Result.INVALID, errorCode, record);
        }
    }

    /**
     * 같은 값 판정과 이력 JSON이 함께 보는 칸의 값. 두 곳이 서로 다른 값을 보지 않도록 한곳에 모았다.
     *
     * <p>판정·이력에 넣을 값이 늘면 이 레코드에 필드를 더하고 {@link #of}·{@link #requested}·{@link #sameAs}를 함께
     * 고친다. {@code heldOn}은 스터디 회차의 진행일이다. 기록이 아니라 회차에 저장하지만, 진행일만 바꿔도(ATT-50) 정정이라
     * 상태가 같은 칸도 {@code UPDATED}이고 이력에 앞뒤 진행일이 남는다. 스터디가 아니면 {@code null}이다.
     */
    record CellValue(Status status, Modifier modifier, Source source, Long recordedBy, LocalDate heldOn) {

        static CellValue of(AttendanceRecord record, LocalDate heldOn) {
            return new CellValue(record.getStatus(), record.getModifier(), record.getSource(), record.getRecordedBy(),
                    heldOn);
        }

        static CellValue requested(Cell cell, WriteContext context) {
            return new CellValue(cell.status(), cell.modifier(), context.source(), context.recordedBy(),
                    context.heldOnAfter());
        }

        /**
         * 저장값({@code this})과 요청값이 같은가. 직접 입력은 상태·신입 특칙과 진행일만 본다. 제출 승인 반영은 입력 경로와 기록
         * 계정도 본다. 승인하면 기록이 {@code source=SUBMISSION}, {@code recorded_by=제출자}로 바뀌고 이력이 남아야 하므로
         * (ATT-46), 상태가 같아도 직접 입력 기록이나 다른 제출자의 기록이면 {@code UPDATED}다.
         */
        boolean sameAs(CellValue requested) {
            boolean sameStatus = status == requested.status && modifier == requested.modifier
                    && Objects.equals(heldOn, requested.heldOn);
            if (requested.source != Source.SUBMISSION) {
                return sameStatus;
            }
            return sameStatus && source == requested.source && Objects.equals(recordedBy, requested.recordedBy);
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

        CellResult[] results = new CellResult[cells.size()];
        int[] order = IntStream.range(0, cells.size()).boxed()
                .sorted(Comparator.comparing(cells::get, LOCK_ORDER))
                .mapToInt(Integer::intValue)
                .toArray();
        try {
            Set<Long> roster = lockRoster(session, cells);
            // 쓰는 셀을 먼저, 기록이 없던 칸에 미기록 요청은 마지막에 처리한다(클래스 설명 "동시 수정").
            for (int i : order) {
                if (!cells.get(i).isEmptyToEmpty()) {
                    results[i] = writeCell(session, context, roster, cells.get(i));
                }
            }
            for (int i : order) {
                if (cells.get(i).isEmptyToEmpty()) {
                    results[i] = writeCell(session, context, roster, cells.get(i));
                }
            }
        } catch (PessimisticLockingFailureException e) {
            // 교착 상태나 잠금 대기 시간 초과. MySQL이 트랜잭션을 이미 되돌렸을 수 있어 이어 가지 않는다.
            throw new CustomException(ErrorCode.CONCURRENT_REQUEST_CONFLICT);
        }
        return Arrays.asList(results);
    }

    /**
     * 제출 승인(ATT-46)이 값을 그대로 두는 직접 입력 기록에 회차 진행일 변경을 남긴다. 상태·출처·입력한 계정은 바꾸지 않고
     * version을 올려 이력을 남긴다. 진행일이 그대로면 아무것도 하지 않는다. 호출하는 쪽은 그룹을 배타 잠금하고 이 기록들의 반기 등록을
     * 공유 잠금한 상태여야 한다.
     *
     * @param reason 이력에 남길 사유. 없으면 {@code null}
     */
    @Transactional
    public void recordHeldOnChange(List<AttendanceRecord> records, WriteContext context, String reason) {
        if (Objects.equals(context.heldOnBefore(), context.heldOnAfter())) {
            return;
        }
        try {
            for (AttendanceRecord record : records) {
                String before = snapshot(record, context.heldOn(), context.heldOnBefore());
                bumpVersion(record);
                attendanceRecordHistoryRepository.save(AttendanceRecordHistory.updated(record, before,
                        snapshot(record, context.heldOn(), context.heldOnAfter()), reason, context.actorAdminId()));
            }
        } catch (PessimisticLockingFailureException e) {
            throw new CustomException(ErrorCode.CONCURRENT_REQUEST_CONFLICT);
        }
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

    /**
     * 셀의 반기 등록을 공유 잠금하고, 이 출석부의 반기에 속하며 취소되지 않은 등록 id를 돌려준다(클래스 설명 "반기 등록
     * 잠금"). 외부 참가자 셀은 대상이 아니다. 없는 id는 잠그지 않고 결과에서 빠지므로 그 셀은 명단에 없는 등록이다.
     */
    private Set<Long> lockRoster(AttendanceSession session, List<Cell> cells) {
        List<Long> requested = cells.stream()
                .map(Cell::enrollmentId)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
        if (requested.isEmpty()) {
            return Set.of();
        }
        List<Long> existing = enrollmentRepository.findExistingIds(requested);
        if (existing.isEmpty()) {
            return Set.of();
        }
        Set<Long> roster = new HashSet<>();
        for (LockedEnrollment enrollment : enrollmentRepository.lockForShareByIdIn(existing)) {
            if (!enrollment.isCancelled() && session.getActivitySeasonId().equals(enrollment.getActivitySeasonId())) {
                roster.add(enrollment.getId());
            }
        }
        return roster;
    }

    private CellResult writeCell(AttendanceSession session, WriteContext context, Set<Long> roster, Cell cell) {
        // ① 형식·명단
        if (!isValidFormat(session, cell)
                || (cell.enrollmentId() != null && !roster.contains(cell.enrollmentId()))) {
            return CellResult.of(cell, Result.INVALID, null);
        }

        // 기록이 없던 칸에 처음 넣는 요청. 넣어 보고, 그사이 생긴 기록이 있으면 ② 버전 불일치다.
        if (cell.version() == null && cell.status() != null) {
            if (context.reasonPolicy() == ReasonPolicy.REQUIRED_ON_WRITE && !hasEnoughReason(cell.reason())) {
                return CellResult.of(cell, Result.INVALID, null);
            }
            return createOrConflict(session, context, cell);
        }

        // 기록이 없던 칸에 미기록 요청. 아무것도 쓰지 않는다. 그사이 기록이 생겼으면 ② 버전 불일치다.
        if (cell.isEmptyToEmpty()) {
            return lockRecord(session.getId(), cell, LockModeType.PESSIMISTIC_READ)
                    .map(record -> CellResult.of(cell, Result.CONFLICT, record))
                    .orElseGet(() -> CellResult.of(cell, Result.UNCHANGED, null));
        }

        // ② 버전. 고칠 칸을 잠금 읽기해 최신 커밋 값으로 판정한다.
        AttendanceRecord existing = lockRecord(session.getId(), cell, LockModeType.PESSIMISTIC_WRITE).orElse(null);
        if (existing == null || !existing.getId().equals(cell.recordId())
                || !existing.getVersion().equals(cell.version())) {
            return CellResult.of(cell, Result.CONFLICT, existing);
        }

        // ③ 같은 값
        if (CellValue.of(existing, context.heldOnBefore()).sameAs(CellValue.requested(cell, context))) {
            return CellResult.of(cell, Result.UNCHANGED, existing);
        }

        // ④ 스터디 증빙
        if (needsEvidence(session, context, existing, cell)) {
            return CellResult.invalid(cell, ErrorCode.SUBMISSION_EVIDENCE_REQUIRED, existing);
        }

        // ⑤ 정정·삭제 사유
        if (requiresReason(context, existing, cell) && !hasEnoughReason(cell.reason())) {
            return CellResult.of(cell, Result.INVALID, existing);
        }

        // ⑥ 저장
        String reason = correctionReason(context, existing, cell);
        if (cell.status() == null) {
            delete(existing, context, reason);
            return CellResult.of(cell, Result.DELETED, null);
        }
        return CellResult.of(cell, Result.UPDATED, update(existing, context, cell, reason));
    }

    private static boolean needsEvidence(AttendanceSession session, WriteContext context, AttendanceRecord existing,
                                         Cell cell) {
        return session.getActivityType() == AttendanceSession.ActivityType.STUDY && context.source() == Source.DIRECT
                && existing.getStatus() == Status.ABSENT_STUDY && cell.status() == Status.PRESENT;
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
        if ((cell.recordId() == null) != (cell.version() == null)) {
            return false;
        }
        return cell.reason() == null || fitsReasonLength(cell.reason());
    }

    private static boolean fitsReasonLength(String reason) {
        return reason.codePointCount(0, reason.length()) <= REASON_MAX_LENGTH;
    }

    /** 사유 형식: 200자 이하이고 {@link #hasEnoughReason}. 병행 포기 사유(ATT-21)도 정정 사유와 같은 형식을 쓴다. */
    static boolean isValidReason(String reason) {
        return hasEnoughReason(reason) && fitsReasonLength(reason);
    }

    /** 공백·특수기호·이모지를 빼고 남은 글자(문자·숫자)가 5자 이상인지. */
    static boolean hasEnoughReason(String reason) {
        if (reason == null) {
            return false;
        }
        return reason.codePoints().filter(Character::isLetterOrDigit).count() >= REASON_MIN_MEANINGFUL_LENGTH;
    }

    private static boolean requiresReason(WriteContext context, AttendanceRecord existing, Cell cell) {
        return switch (context.reasonPolicy()) {
            case REQUIRED_ON_CORRECTION, REQUIRED_ON_WRITE -> true;
            case REQUIRED_ON_STATUS_CHANGE -> changesStatus(existing, cell);
            case OPTIONAL, NONE -> false;
        };
    }

    /** 기존 기록을 지우거나 다른 상태로 바꾸는지. */
    private static boolean changesStatus(AttendanceRecord existing, Cell cell) {
        return cell.status() == null || cell.status() != existing.getStatus();
    }

    private static String correctionReason(WriteContext context, AttendanceRecord existing, Cell cell) {
        String reason = cell.reason();
        if (context.reasonPolicy() == ReasonPolicy.NONE || reason == null || reason.isBlank()) {
            return null;
        }
        if (context.reasonPolicy() == ReasonPolicy.REQUIRED_ON_STATUS_CHANGE && !changesStatus(existing, cell)) {
            return null;
        }
        return reason.strip();
    }

    /**
     * 최초 입력. 중복이면 넣지 않는 INSERT로 넣고, 넣지 못했으면 그사이 다른 요청이 만든 기록을 CONFLICT로 돌려준다.
     * 이력의 사유는 {@link ReasonPolicy#REQUIRED_ON_WRITE}만 남기고 나머지는 NULL이다.
     */
    private CellResult createOrConflict(AttendanceSession session, WriteContext context, Cell cell) {
        int inserted = attendanceRecordRepository.insertIfAbsent(session.getId(), cell.enrollmentId(), cell.guestId(),
                cell.status().name(), cell.modifier() == null ? null : cell.modifier().name(),
                context.source().name(), context.recordedBy(), LocalDateTime.now());
        LockModeType lock = inserted == 1 ? LockModeType.PESSIMISTIC_WRITE : LockModeType.PESSIMISTIC_READ;
        AttendanceRecord record = lockRecord(session.getId(), cell, lock).orElseThrow(() ->
                // INSERT IGNORE가 중복 말고 다른 이유(FK·CHECK 위반)로 넣지 않았다. 호출하는 쪽의 잘못이다.
                new DataIntegrityViolationException("출결 기록을 넣지 못했다. 출석부·회원·외부 참가자·기록 계정을 확인한다: "
                        + cell.subjectKey()));
        if (inserted == 0) {
            return CellResult.of(cell, Result.CONFLICT, record);
        }
        String reason = context.reasonPolicy() == ReasonPolicy.REQUIRED_ON_WRITE ? cell.reason().strip() : null;
        attendanceRecordHistoryRepository.save(
                AttendanceRecordHistory.created(record, snapshot(record, context.heldOn(), context.heldOnAfter()), reason,
                        context.actorAdminId()));
        return CellResult.of(cell, Result.CREATED, record);
    }

    /**
     * 칸의 기록을 잠금 읽기로 찾아 최신 커밋 값의 엔티티로 돌려준다.
     *
     * <p>먼저 id·version만 잠금 읽기로 얻는다({@link LockedRecord}). 영속성 컨텍스트나 트랜잭션 스냅숏에 남은 엔티티가
     * 그보다 옛 값이거나 스냅숏에 아예 없으면, 같은 잠금으로 다시 읽어 최신 값으로 바꾼다. 이 칸은 이미 잠겨 있어 다시
     * 읽는 동안 다른 요청이 바꾸지 못한다.
     */
    private Optional<AttendanceRecord> lockRecord(Long sessionId, Cell cell, LockModeType lock) {
        boolean forUpdate = lock == LockModeType.PESSIMISTIC_WRITE;
        Optional<LockedRecord> locked = cell.enrollmentId() != null
                ? (forUpdate
                        ? attendanceRecordRepository.lockForUpdateByEnrollment(sessionId, cell.enrollmentId())
                        : attendanceRecordRepository.lockForShareByEnrollment(sessionId, cell.enrollmentId()))
                : (forUpdate
                        ? attendanceRecordRepository.lockForUpdateByGuest(sessionId, cell.guestId())
                        : attendanceRecordRepository.lockForShareByGuest(sessionId, cell.guestId()));
        return locked.map(row -> {
            AttendanceRecord record = entityManager.find(AttendanceRecord.class, row.getId());
            if (record == null) {
                // 트랜잭션 스냅숏 뒤에 다른 요청이 만든 기록이다. 잠금 읽기는 최신 커밋을 본다.
                return entityManager.find(AttendanceRecord.class, row.getId(), lock);
            }
            if (!record.getVersion().equals(row.getVersion())) {
                entityManager.refresh(record, lock);
            }
            return record;
        });
    }

    private AttendanceRecord update(AttendanceRecord record, WriteContext context, Cell cell, String reason) {
        String before = snapshot(record, context.heldOn(), context.heldOnBefore());
        Long versionBefore = record.getVersion();
        record.change(cell.status(), cell.modifier(), context.source(), context.recordedBy());
        flush();
        if (record.getVersion().equals(versionBefore)) {
            bumpVersion(record);
        }
        attendanceRecordHistoryRepository.save(
                AttendanceRecordHistory.updated(record, before,
                        snapshot(record, context.heldOn(), context.heldOnAfter()), reason, context.actorAdminId()));
        return record;
    }

    /** 스터디 진행일만 바뀌면 이 행에는 바뀐 컬럼이 없다. 바꾸기 전 화면에서 온 요청이 충돌하도록 version을 올린다. */
    private void bumpVersion(AttendanceRecord record) {
        attendanceRecordRepository.bumpVersion(record.getId(), LocalDateTime.now());
        entityManager.refresh(record);
    }

    private void delete(AttendanceRecord record, WriteContext context, String reason) {
        String before = snapshot(record, context.heldOn(), context.heldOnBefore());
        attendanceRecordRepository.delete(record);
        flush();
        attendanceRecordHistoryRepository.save(
                AttendanceRecordHistory.deleted(record, before, reason, context.actorAdminId()));
    }

    /**
     * 셀마다 바로 저장해 version을 올린다. 칸을 잠근 뒤 최신 값으로 판정했으므로 정상 흐름에서는 버전 검사에 걸리지
     * 않는다. 그래도 걸리면(잠금 없이 기록을 바꾼 코드가 있는 경우 등) 트랜잭션을 이어 갈 수 없어 요청 전체를 409로 끝낸다.
     */
    private void flush() {
        try {
            attendanceRecordRepository.flush();
        } catch (OptimisticLockingFailureException e) {
            throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }
    }

    /** {@code held_on}은 스터디({@code change}가 있을 때)만 넣는다. */
    private static String snapshot(AttendanceRecord record, HeldOnChange change, LocalDate heldOn) {
        CellValue value = CellValue.of(record, heldOn);
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("status", value.status().name());
        values.put("modifier", value.modifier() == null ? null : value.modifier().name());
        values.put("source", value.source().name());
        values.put("recorded_by", value.recordedBy());
        values.put("version", record.getVersion());
        if (change != null) {
            values.put("held_on", heldOn == null ? null : heldOn.toString());
        }
        try {
            return HISTORY_JSON.writeValueAsString(values);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("출결 이력 JSON을 만들지 못했다", e);
        }
    }
}
