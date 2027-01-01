package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.attendance.dto.request.SubmissionApproveRequest;
import com.boaz.backend.domain.attendance.dto.response.SubmissionApproveResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.StudyRoundRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionEvidenceRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Cell;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.CellResult;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.WriteContext;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.AccessAction;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 운영진의 제출 승인(ATT-46). 제출 항목을 공식 기록({@code source=SUBMISSION}, {@code recorded_by}=제출자)으로 반영하고 제출을
 * CONFIRMED로 바꾼다. 스터디 제출은 회차({@code study_round})를 찾거나 만들어 진행일을 정하고, 출결 행마다 출석부에 반영한다.
 *
 * <p><b>판정 순서.</b> 404 {@code SUBMISSION_NOT_FOUND} → 403(그룹 종류에 맞는 승인 권한, {@link ScopeGuard#checkSubmissionReview}) → 409 {@code SEASON_ARCHIVED} → 409
 * {@code SUBMISSION_NOT_PENDING} → 409 {@code OPTIMISTIC_LOCK_CONFLICT} → 400 {@code SUBMISSION_EVIDENCE_REQUIRED}(현재 사진
 * 없음) → 스터디 검사({@link #studyTarget}) → 409 {@code SESSION_HAS_DIRECT_RECORDS} → 400 {@code INVALID_INPUT_VALUE}(사유).
 * 지각 제출은 막지 않지만 스터디는 사유가 필수다. 휴강 주차는 멘멘만 막는다.
 *
 * <p><b>칸마다 처리.</b>
 * <ul>
 *     <li>기록 없음: 새로 넣는다</li>
 *     <li>직접 입력 기록과 상태가 같음: 그대로 둔다({@code source=DIRECT} 유지). 충돌로 보지 않는다. 승인으로 스터디 회차의
 *         진행일이 바뀌면 이력을 남기고 version을 올린다. 승인 전 화면에서 온 직접 입력(ATT-50)이 승인한 진행일을 덮어쓰지 않게
 *         하기 위해서다</li>
 *     <li>직접 입력 기록과 상태가 다름: {@code overwrite=true}가 아니면 409 {@code SESSION_HAS_DIRECT_RECORDS}. 덮어쓰면
 *         상태가 바뀌므로 사유가 필수다</li>
 *     <li>제출 기록: 제출 값으로 바꾼다. 상태가 바뀌면 사유가 필수다</li>
 * </ul>
 * 사유가 필요한 칸이 하나라도 있는데 사유가 없거나 형식에 맞지 않으면 아무것도 반영하지 않는다. 사유는 상태가 바뀐 칸의 이력에만
 * 남는다. 스터디 지각 제출은 칸의 상태와 관계없이 사유가 필수이고, 새로 넣거나 바꾼 칸의 이력에 모두 남는다.
 *
 * <p><b>잠금 순서.</b> 제출을 잠그지 않고 읽어 그룹을 찾은 뒤 반기 S → 그룹 X({@link GroupWriteGuard}) → 제출 X → 항목의 반기
 * 등록 S(id 오름차순) → 스터디 회차(없으면 INSERT) → 출석부(없으면 INSERT) → 기록. HOST 제출(ATT-69·71)과 직접 입력(ATT-42·50)도
 * 같은 그룹을 먼저 배타 잠금하므로 한 줄로 선다. 잠금을 기다리는 동안 커밋된 기록을 일반 읽기로 보려고 READ COMMITTED로 실행한다.
 */
@Service
@RequiredArgsConstructor
public class SubmissionApprovalService {

    private final AttendanceSubmissionRepository submissionRepository;
    private final SubmissionItemRepository itemRepository;
    private final SubmissionEvidenceRepository evidenceRepository;
    private final GroupWriteGuard groupWriteGuard;
    private final AdvRosterPolicy rosterPolicy;
    private final AttendanceSessionService sessionService;
    private final AttendanceRecordService recordService;
    private final AttendanceRecordRepository recordRepository;
    private final SeasonQueryService seasonQueryService;
    private final StudyBoardLoader boardLoader;
    private final StudyRoundRepository roundRepository;
    private final AdminRepository adminRepository;
    private final ScopeGuard scopeGuard;
    private final Clock clock;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SubmissionApproveResponse approve(Long submissionId, SubmissionApproveRequest request, Long adminId,
                                             Set<Permission> permissions) {
        AttendanceSubmissionRepository.Target target = submissionRepository.findTargetById(submissionId)
                .orElseThrow(() -> new CustomException(ErrorCode.SUBMISSION_NOT_FOUND));
        scopeGuard.checkSubmissionReview(permissions, target.getGroupType(), AccessAction.WRITE);

        GroupWriteGuard.LockedGroup locked = lockGroup(target.getGroupId());
        AttendanceSubmission submission = submissionRepository.findByIdForUpdate(submissionId).orElseThrow();
        if (submission.getStatus() != AttendanceSubmission.Status.PENDING) {
            throw new CustomException(ErrorCode.SUBMISSION_NOT_PENDING);
        }
        if (!Objects.equals(submission.getVersion(), request.getVersion())) {
            throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }
        checkCurrentEvidence(submissionId, SubmissionEvidence.EvidenceType.PHOTO);

        List<SubmissionItem> items = itemRepository.findBySubmissionId(submissionId).stream()
                .sorted(Comparator.comparing(SubmissionItem::getEnrollmentId)).toList();
        StudyTarget study = target.getGroupType() == ActivityGroup.GroupType.STUDY
                ? studyTarget(locked, submission, items) : null;
        lockMembers(submission.getGroupId(), items);
        StudyRound studyRound = study == null ? null : confirmRound(study, submission);
        List<Sheet> sheets = study == null ? List.of(advSheet(locked, submission, items))
                : studySheets(locked, study, studyRound, items);

        boolean late = study != null && study.late();
        Plan plan = plan(sheets, request, late);
        WriteContext context = late ? WriteContext.lateSubmission(adminId, submission.getSubmittedBy())
                : WriteContext.submissionCorrection(adminId, submission.getSubmittedBy());
        if (study != null) {
            context = context.withHeldOn(study.heldOnBefore(), study.heldOn());
        }
        for (SheetCells sheet : plan.sheets()) {
            write(sheet, context);
        }
        recordService.recordHeldOnChange(plan.kept(), context, late ? request.getReason() : null);

        LocalDateTime now = LocalDateTime.now(clock);
        submission.confirm(adminId, now);
        submissionRepository.flush();
        String reviewerName = adminRepository.findById(adminId).map(Admin::getName).orElseThrow();
        return new SubmissionApproveResponse(submission.getId(), submission.getStatus(), submission.getVersion(),
                new SubmissionDetailResponse.Account(adminId, reviewerName),
                now.atZone(clock.getZone()).toOffsetDateTime(),
                studyRound == null ? null : new SubmissionApproveResponse.StudyRound(studyRound.getId(),
                        studyRound.getRoundNo(), studyRound.getHeldOn()),
                sheets.stream().map(Sheet::session)
                        .map(session -> new SubmissionApproveResponse.Session(session.getId(), session.getStudyRow()))
                        .toList(),
                plan.sheets().stream().mapToInt(sheet -> sheet.cells().size()).sum(), plan.overwritten());
    }

    private void checkCurrentEvidence(Long submissionId, SubmissionEvidence.EvidenceType type) {
        if (!evidenceRepository.existsBySubmissionIdAndEvidenceTypeAndReplacedAtIsNull(submissionId, type)) {
            throw new CustomException(ErrorCode.SUBMISSION_EVIDENCE_REQUIRED);
        }
    }

    /**
     * 승인할 스터디 회차.
     *
     * @param round        승인 전 회차 상태
     * @param heldOnBefore 이미 정해진 진행일. 없으면 null
     * @param heldOn       승인으로 정하는 진행일
     * @param late         제출 주차의 마감 뒤에 낸 제출인지. ATT-44의 {@code is_late}와 같다
     */
    private record StudyTarget(StudyBoard board, StudyBoard.Round round, LocalDate heldOnBefore, LocalDate heldOn,
                               boolean late) {
    }

    /**
     * 회차가 계획 회차 밖이거나 항목의 회차·진행일이 제출과 맞지 않으면 400 {@code INVALID_INPUT_VALUE}. 그다음 멘멘은 409
     * {@code SEASON_WEEK_VOIDED}(제출 주차가 휴강) → 409 {@code MENMEN_WEEKLY_ROUND_EXCEEDED} → 400
     * {@code SUBMISSION_EVIDENCE_REQUIRED}(마지막 회차가 아닌데 현재 PDF 없음), 일반 스터디는 409
     * {@code STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED}다. 제출할 때(ATT-71) 본 조건을 그룹을 잠근 뒤 다시 본다.
     */
    private StudyTarget studyTarget(GroupWriteGuard.LockedGroup locked, AttendanceSubmission submission,
                                    List<SubmissionItem> items) {
        StudyBoard board = boardLoader.load(seasonQueryService.load(locked.season()), locked.group());
        int roundNo = submission.getRoundNo();
        StudyBoard.Round round = board.round(roundNo);
        if (!items.stream().allMatch(item -> Objects.equals(item.getRoundNo(), roundNo)
                && board.rows().contains(item.getStudyRow()))) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        Week week = board.calendar().weekById(submission.getWeekId());
        LocalDate heldOn;
        if (board.calendar().isMenmen()) {
            if (week.isVoid()) {
                throw new CustomException(ErrorCode.SEASON_WEEK_VOIDED);
            }
            if (board.hasOtherRoundInWeek(roundNo, week, false)) {
                throw new CustomException(ErrorCode.MENMEN_WEEKLY_ROUND_EXCEEDED);
            }
            if (board.isPdfRequired(roundNo)) {
                checkCurrentEvidence(submission.getId(), SubmissionEvidence.EvidenceType.PDF);
            }
            heldOn = board.calendar().menmenDate(week);
        } else {
            heldOn = submittedHeldOn(items, week);
            board.checkSameDay(roundNo, heldOn);
        }
        return new StudyTarget(board, round, round.studyRound() == null ? null : round.studyRound().getHeldOn(), heldOn,
                AdvWeekState.isLateSubmission(submission.getSubmittedAt(), week.endDate()));
    }

    /** 일반 스터디 항목의 진행일. 모든 항목이 같고 제출 주차 안이어야 한다. */
    private static LocalDate submittedHeldOn(List<SubmissionItem> items, Week week) {
        Set<LocalDate> dates = items.stream().map(SubmissionItem::getHeldOn).collect(Collectors.toSet());
        LocalDate heldOn = dates.size() == 1 ? dates.iterator().next() : null;
        if (heldOn == null || heldOn.isBefore(week.startDate()) || heldOn.isAfter(week.endDate())) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        return heldOn;
    }

    /** 회차 행을 찾거나 만들어 진행일을 정한다. 그룹을 잠갔으므로 같은 회차를 동시에 만들지 않는다. */
    private StudyRound confirmRound(StudyTarget study, AttendanceSubmission submission) {
        StudyRound round = study.round().studyRound();
        if (round == null) {
            return roundRepository.save(StudyRound.builder().groupId(submission.getGroupId())
                    .roundNo(submission.getRoundNo()).heldOn(study.heldOn()).build());
        }
        round.changeHeldOn(study.heldOn());
        return round;
    }

    /** 출석부 하나에 반영할 항목과 지금 있는 기록(등록 id → 기록). */
    private record Sheet(AttendanceSession session, List<SubmissionItem> items, Map<Long, AttendanceRecord> records) {
    }

    private Sheet advSheet(GroupWriteGuard.LockedGroup locked, AttendanceSubmission submission,
                           List<SubmissionItem> items) {
        AttendanceSession session = sessionService.getOrCreate(AttendanceSession.adv(
                locked.season().getId(), submission.getWeekId(), submission.getGroupId()));
        return new Sheet(session, items, recordRepository.findBySessionId(session.getId()).stream()
                .filter(record -> record.getEnrollmentId() != null)
                .collect(Collectors.toMap(AttendanceRecord::getEnrollmentId, Function.identity())));
    }

    /** 출결 행마다 하나. 화면 순서다. */
    private List<Sheet> studySheets(GroupWriteGuard.LockedGroup locked, StudyTarget study, StudyRound studyRound,
                                    List<SubmissionItem> items) {
        return study.board().rows().stream().map(row -> new Sheet(
                sessionService.getOrCreate(AttendanceSession.study(locked.season().getId(), studyRound.getId(), row)),
                items.stream().filter(item -> item.getStudyRow() == row).toList(),
                study.round().records().getOrDefault(row, Map.of()))).toList();
    }

    private void write(SheetCells sheet, WriteContext context) {
        if (sheet.cells().isEmpty()) {
            return;
        }
        List<CellResult> results = recordService.write(sheet.session(), context, sheet.cells());
        // 그룹을 잠가 다른 쓰기가 끼어들 수 없으므로 실패는 등록·사유 형식 문제뿐이다. 하나라도 실패하면 전체를 되돌린다.
        if (results.stream().anyMatch(result -> result.result() == Result.INVALID
                || result.result() == Result.CONFLICT)) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    /**
     * 그룹이 없으면 승인 대기 제출이 아니다. 승인 대기 제출이 있는 그룹은 삭제할 수 없다(ATT-28). 종료된 반기는 409
     * {@code SEASON_ARCHIVED} 그대로다.
     */
    private GroupWriteGuard.LockedGroup lockGroup(Long groupId) {
        try {
            return groupWriteGuard.lock(groupId);
        } catch (CustomException e) {
            if (e.getErrorCode() == ErrorCode.GROUP_NOT_FOUND) {
                throw new CustomException(ErrorCode.SUBMISSION_NOT_PENDING);
            }
            throw e;
        }
    }

    /**
     * 항목의 반기 등록을 공유 잠금하고 모두 지금 그룹 구성원인지 본다. 승인 대기 제출에 든 회원은 등록 취소(ATT-22)와 구성원
     * 해제(ATT-30)가 막혀 있어 구성원이 아닌 항목은 생기지 않는다.
     */
    private void lockMembers(Long groupId, List<SubmissionItem> items) {
        List<Long> enrollmentIds = items.stream().map(SubmissionItem::getEnrollmentId).distinct().toList();
        if (enrollmentIds.isEmpty()) {
            return;
        }
        Set<Long> members = rosterPolicy.lockMembers(groupId, enrollmentIds);
        if (!members.containsAll(enrollmentIds)) {
            throw new IllegalStateException("승인 대기 제출에 그룹 구성원이 아닌 항목이 있다: group " + groupId);
        }
    }

    /** 출석부 하나에 쓸 칸. */
    private record SheetCells(AttendanceSession session, List<Cell> cells) {
    }

    /**
     * 출석부마다 쓸 칸과 덮어쓴 직접 입력 기록 수.
     *
     * @param kept 제출과 상태가 같아 그대로 두는 직접 입력 기록
     */
    private record Plan(List<SheetCells> sheets, List<AttendanceRecord> kept, int overwritten) {
    }

    /**
     * 모든 출석부를 먼저 판정해, 거부할 때 일부 출석부만 쓰는 일이 없게 한다.
     *
     * @param lateStudy 스터디 지각 제출인지. 쓰는 칸마다 사유를 넣는다
     */
    private static Plan plan(List<Sheet> sheets, SubmissionApproveRequest request, boolean lateStudy) {
        List<SheetCells> planned = new ArrayList<>();
        List<AttendanceRecord> kept = new ArrayList<>();
        int overwritten = 0;
        boolean reasonRequired = lateStudy;
        for (Sheet sheet : sheets) {
            List<Cell> cells = new ArrayList<>();
            for (SubmissionItem item : sheet.items()) {
                AttendanceRecord record = sheet.records().get(item.getEnrollmentId());
                if (record == null) {
                    cells.add(Cell.ofEnrollment(item.getEnrollmentId(), item.getStatus(), null, null,
                            lateStudy ? request.getReason() : null));
                    continue;
                }
                boolean statusChanges = record.getStatus() != item.getStatus();
                if (record.getSource() == AttendanceRecord.Source.DIRECT) {
                    if (!statusChanges) {
                        kept.add(record);
                        continue;
                    }
                    overwritten++;
                }
                reasonRequired |= statusChanges;
                cells.add(Cell.ofEnrollment(item.getEnrollmentId(), item.getStatus(), record.getId(),
                        record.getVersion(), statusChanges || lateStudy ? request.getReason() : null));
            }
            planned.add(new SheetCells(sheet.session(), cells));
        }
        if (overwritten > 0 && !request.isOverwrite()) {
            throw new CustomException(ErrorCode.SESSION_HAS_DIRECT_RECORDS);
        }
        if (reasonRequired && !AttendanceRecordService.isValidReason(request.getReason())) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        return new Plan(planned, kept, overwritten);
    }
}
