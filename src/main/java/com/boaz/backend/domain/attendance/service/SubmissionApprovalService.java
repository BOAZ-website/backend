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
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionEvidenceRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Cell;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.CellResult;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.WriteContext;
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
 * CONFIRMED로 바꾼다. 지금은 ADV 제출만 승인한다. 스터디 제출의 회차·진행일 처리는 출결-06(#284)에서 더한다.
 *
 * <p><b>판정 순서.</b> 404 {@code SUBMISSION_NOT_FOUND} → 403(그룹 종류에 맞는 승인 권한, {@link ScopeGuard#checkSubmissionReview}) → 409 {@code SEASON_ARCHIVED} → 409
 * {@code SUBMISSION_NOT_PENDING} → 409 {@code OPTIMISTIC_LOCK_CONFLICT} → 400 {@code SUBMISSION_EVIDENCE_REQUIRED}(현재 사진
 * 없음) → 409 {@code SESSION_HAS_DIRECT_RECORDS} → 400 {@code INVALID_INPUT_VALUE}(사유). 지각 제출과 휴강 주차는 막지 않는다.
 *
 * <p><b>칸마다 처리.</b>
 * <ul>
 *     <li>기록 없음: 새로 넣는다</li>
 *     <li>직접 입력 기록과 상태가 같음: 그대로 둔다({@code source=DIRECT} 유지, 이력 없음). 충돌로 보지 않는다</li>
 *     <li>직접 입력 기록과 상태가 다름: {@code overwrite=true}가 아니면 409 {@code SESSION_HAS_DIRECT_RECORDS}. 덮어쓰면
 *         상태가 바뀌므로 사유가 필수다</li>
 *     <li>제출 기록: 제출 값으로 바꾼다. 상태가 바뀌면 사유가 필수다</li>
 * </ul>
 * 사유가 필요한 칸이 하나라도 있는데 사유가 없거나 형식에 맞지 않으면 아무것도 반영하지 않는다. 사유는 상태가 바뀐 칸의 이력에만
 * 남는다.
 *
 * <p><b>잠금 순서.</b> 제출을 잠그지 않고 읽어 그룹을 찾은 뒤 반기 S → 그룹 X({@link GroupWriteGuard}) → 제출 X → 항목의 반기
 * 등록 S(id 오름차순) → 출석부(없으면 INSERT) → 기록. HOST 제출(ATT-69)과 직접 입력(ATT-42)도 같은 그룹을 먼저 배타 잠금하므로
 * 한 줄로 선다. 잠금을 기다리는 동안 커밋된 기록을 일반 읽기로 보려고 READ COMMITTED로 실행한다.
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
    private final AdminRepository adminRepository;
    private final ScopeGuard scopeGuard;
    private final Clock clock;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SubmissionApproveResponse approve(Long submissionId, SubmissionApproveRequest request, Long adminId,
                                             Set<Permission> permissions) {
        AttendanceSubmissionRepository.Target target = submissionRepository.findTargetById(submissionId)
                .orElseThrow(() -> new CustomException(ErrorCode.SUBMISSION_NOT_FOUND));
        scopeGuard.checkSubmissionReview(permissions, target.getGroupType(), AccessAction.WRITE);
        if (target.getGroupType() != ActivityGroup.GroupType.ADV_TEAM) {
            throw new IllegalStateException("스터디 제출 승인은 아직 없다: " + submissionId);
        }

        GroupWriteGuard.LockedGroup locked = lockGroup(target.getGroupId());
        AttendanceSubmission submission = submissionRepository.findByIdForUpdate(submissionId).orElseThrow();
        if (submission.getStatus() != AttendanceSubmission.Status.PENDING) {
            throw new CustomException(ErrorCode.SUBMISSION_NOT_PENDING);
        }
        if (!Objects.equals(submission.getVersion(), request.getVersion())) {
            throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }
        if (!evidenceRepository.existsBySubmissionIdAndEvidenceTypeAndReplacedAtIsNull(submissionId,
                SubmissionEvidence.EvidenceType.PHOTO)) {
            throw new CustomException(ErrorCode.SUBMISSION_EVIDENCE_REQUIRED);
        }

        List<SubmissionItem> items = itemRepository.findBySubmissionId(submissionId).stream()
                .sorted(Comparator.comparing(SubmissionItem::getEnrollmentId)).toList();
        lockTeamMembers(submission.getGroupId(), items);
        AttendanceSession session = sessionService.getOrCreate(AttendanceSession.adv(
                locked.season().getId(), submission.getWeekId(), submission.getGroupId()));
        Map<Long, AttendanceRecord> records = recordRepository.findBySessionId(session.getId()).stream()
                .filter(record -> record.getEnrollmentId() != null)
                .collect(Collectors.toMap(AttendanceRecord::getEnrollmentId, Function.identity()));

        Plan plan = plan(items, records, request);
        if (!plan.cells().isEmpty()) {
            List<CellResult> results = recordService.write(session,
                    WriteContext.submissionCorrection(adminId, submission.getSubmittedBy()), plan.cells());
            // 그룹을 잠가 다른 쓰기가 끼어들 수 없으므로 실패는 등록·사유 형식 문제뿐이다. 하나라도 실패하면 전체를 되돌린다.
            if (results.stream().anyMatch(result -> result.result() == Result.INVALID
                    || result.result() == Result.CONFLICT)) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }

        LocalDateTime now = LocalDateTime.now(clock);
        submission.confirm(adminId, now);
        submissionRepository.flush();
        String reviewerName = adminRepository.findById(adminId).map(Admin::getName).orElseThrow();
        return new SubmissionApproveResponse(submission.getId(), submission.getStatus(), submission.getVersion(),
                new SubmissionDetailResponse.Account(adminId, reviewerName),
                now.atZone(clock.getZone()).toOffsetDateTime(), null,
                List.of(new SubmissionApproveResponse.Session(session.getId(), null)),
                plan.cells().size(), plan.overwritten());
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
     * 항목의 반기 등록을 공유 잠금하고 모두 지금 팀원인지 본다. 승인 대기 제출에 든 회원은 등록 취소(ATT-22)·팀 해제(ATT-30)가
     * 막혀 있어 팀원이 아닌 항목은 생기지 않는다.
     */
    private void lockTeamMembers(Long groupId, List<SubmissionItem> items) {
        List<Long> enrollmentIds = items.stream().map(SubmissionItem::getEnrollmentId).toList();
        if (enrollmentIds.isEmpty()) {
            return;
        }
        Set<Long> members = rosterPolicy.lockMembers(groupId, enrollmentIds);
        if (!members.containsAll(enrollmentIds)) {
            throw new IllegalStateException("승인 대기 제출에 팀원이 아닌 항목이 있다: group " + groupId);
        }
    }

    /** 쓸 칸과 덮어쓴 직접 입력 기록 수. */
    private record Plan(List<Cell> cells, int overwritten) {
    }

    private static Plan plan(List<SubmissionItem> items, Map<Long, AttendanceRecord> records,
                             SubmissionApproveRequest request) {
        List<Cell> cells = new ArrayList<>();
        int overwritten = 0;
        boolean directConflict = false;
        boolean reasonRequired = false;
        for (SubmissionItem item : items) {
            AttendanceRecord record = records.get(item.getEnrollmentId());
            if (record == null) {
                cells.add(Cell.ofEnrollment(item.getEnrollmentId(), item.getStatus(), null, null, null));
                continue;
            }
            boolean statusChanges = record.getStatus() != item.getStatus();
            if (record.getSource() == AttendanceRecord.Source.DIRECT) {
                if (!statusChanges) {
                    continue;
                }
                directConflict = true;
                overwritten++;
            }
            reasonRequired |= statusChanges;
            cells.add(Cell.ofEnrollment(item.getEnrollmentId(), item.getStatus(), record.getId(),
                    record.getVersion(), statusChanges ? request.getReason() : null));
        }
        if (directConflict && !request.isOverwrite()) {
            throw new CustomException(ErrorCode.SESSION_HAS_DIRECT_RECORDS);
        }
        if (reasonRequired && !AttendanceRecordService.isValidReason(request.getReason())) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        return new Plan(cells, overwritten);
    }
}
