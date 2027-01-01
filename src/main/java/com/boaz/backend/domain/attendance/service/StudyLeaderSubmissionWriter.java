package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.StudyLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.response.StudyLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyRoundsResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence.EvidenceType;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.domain.attendance.repository.SubmissionEvidenceRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.domain.attendance.service.SubmissionEvidenceStorage.UploadedEvidence;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.AccessAction;
import com.boaz.backend.global.security.authz.Permission;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * HOST 스터디 회차 제출(ATT-71)의 DB 쪽. 파일을 올리기 전 잠금 없는 사전 검사({@link #precheck})와, 올린 뒤 잠그고 다시 검사해
 * 저장하는 {@link #save}가 같은 판정({@link #verify})을 쓴다. 요청만 보는 400은 {@link StudyLeaderSubmissionService}가 먼저 본다.
 *
 * <p><b>판정 순서.</b> 403 {@code ACCESS_DENIED}(담당 스터디가 아님, 반기가 ACTIVE가 아님) → 400(회차 범위, 종류에 없는 출결 행,
 * 진행일, 놓일 주차가 없는 멘멘 회차) → 409 {@code SEASON_WEEK_VOIDED}(멘멘)·{@code WEEK_NOT_STARTED} → 409
 * {@code OPTIMISTIC_LOCK_CONFLICT} → 409(멘멘 주 1회, 일반 같은 날 제한) → 400 {@code SUBMISSION_ITEM_NOT_MEMBER} → 400(빠진
 * 항목) → 400 {@code SUBMISSION_EVIDENCE_REQUIRED}.
 *
 * <p><b>정정 제출.</b> 이미 공식 인정된 회차도 다시 낼 수 있다. 승인된 제출은 같은 행을 승인 대기로 되돌리고, 직접 입력으로 완료된 회차는
 * 제출을 새로 만든다. 공식 기록은 승인(ATT-46) 때 바뀌고, 그 전까지는 {@link StudyBoard}가 {@code reviewed_at}을 보고 계속 공식
 * 회차로 센다.
 *
 * <p><b>잠금 순서.</b> 반기 S → 그룹 X({@link LeaderGroupWriteGuard}) → 제출 X → 항목의 반기 등록 S(id 오름차순) → 항목·증빙. 그룹
 * X라 같은 그룹의 다른 회차 제출, 직접 입력(ATT-50), 구성원 변경, 그룹장 교체와 한 줄로 선다. 잠금을 기다리는 동안 커밋된 값을 일반 읽기로
 * 보려고 READ COMMITTED로 실행한다.
 */
@Component
@RequiredArgsConstructor
class StudyLeaderSubmissionWriter {

    static final String NOT_STUDY_MEMBER = "스터디 구성원이 아닌 회원이 있습니다.";
    static final String MENMEN_ONCE_A_WEEK = "멘멘은 한 주에 한 번만 제출할 수 있습니다.";

    private final LeaderGroupAccess leaderGroupAccess;
    private final LeaderGroupWriteGuard leaderGroupWriteGuard;
    private final SeasonQueryService seasonQueryService;
    private final StudyBoardLoader boardLoader;
    private final AdvRosterPolicy rosterPolicy;
    private final AttendanceSubmissionRepository submissionRepository;
    private final SubmissionItemRepository itemRepository;
    private final SubmissionEvidenceRepository evidenceRepository;
    private final SubmissionEvidenceStorage evidenceStorage;
    private final EntityManager entityManager;
    private final Clock clock;

    /** 제출할 회차의 진행일과 주차. */
    private record Target(LocalDate heldOn, Week week) {
    }

    /** 출석부 한 칸. */
    private record Slot(Long enrollmentId, StudyRow row) {
    }

    /** 파일을 올리기 전에 잠그지 않고 같은 판정을 한다. 통과해도 {@link #save}가 잠근 뒤 다시 본다. */
    @Transactional(readOnly = true)
    void precheck(Admin admin, Set<Permission> permissions, Long groupId, int roundNo,
                  StudyLeaderSubmissionRequest request, boolean photoSent, boolean pdfSent) {
        ActivityGroup study = leaderGroupAccess.study(admin, permissions, groupId, AccessAction.WRITE);
        StoredSeasonSchedule stored = seasonQueryService.load(seasonQueryService.findSeason(study.getActivitySeasonId()));
        verify(boardLoader.load(stored, study), roundNo, request, photoSent, pdfSent);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    StudyLeaderSubmissionResponse save(Admin admin, Set<Permission> permissions, Long groupId, int roundNo,
                                       StudyLeaderSubmissionRequest request, List<UploadedEvidence> uploaded) {
        // open-in-view라 사전 검사 때 읽은 엔티티가 남아 있다. 비워야 파일을 올리는 사이 끝난 승인·재제출·반기 종료를 본다.
        entityManager.clear();
        GroupWriteGuard.LockedGroup locked =
                leaderGroupWriteGuard.lock(admin, permissions, groupId, ActivityGroup.GroupType.STUDY);
        Optional<AttendanceSubmission> existing = submissionRepository.findStudyForUpdate(groupId, roundNo);
        // 지울 항목과 넣을 항목의 등록을 먼저 공유 잠금한다(SeasonWriteGuard 잠금 순서).
        Set<Long> touched = request.getItems().stream().map(StudyLeaderSubmissionRequest.Item::getEnrollmentId)
                .collect(Collectors.toCollection(TreeSet::new));
        existing.ifPresent(s -> touched.addAll(itemRepository.findEnrollmentIdsBySubmissionId(s.getId())));
        if (!touched.isEmpty()) {
            rosterPolicy.lockMembers(groupId, touched);
        }
        StudyBoard board = boardLoader.load(seasonQueryService.load(locked.season()), locked.group());
        Target target = verify(board, roundNo, request, sent(uploaded, EvidenceType.PHOTO),
                sent(uploaded, EvidenceType.PDF));

        LocalDateTime now = LocalDateTime.now(clock);
        Long weekId = board.calendar().weekId(target.week());
        AttendanceSubmission submission = existing.map(s -> resubmit(s, weekId, now)).orElseGet(() ->
                submissionRepository.save(AttendanceSubmission.builder()
                        .groupId(groupId).weekId(weekId).roundNo(roundNo).status(AttendanceSubmission.Status.PENDING)
                        .submittedBy(admin.getId()).submittedAt(now)
                        .build()));
        // UNIQUE가 걸린 항목은 등록 id 오름차순으로 넣는다. 멘멘의 진행일은 주차와 활동 요일로 정해져 저장하지 않는다.
        itemRepository.saveAll(request.getItems().stream()
                .sorted(Comparator.comparing(StudyLeaderSubmissionRequest.Item::getEnrollmentId)
                        .thenComparing(StudyLeaderSubmissionRequest.Item::getStudyRow))
                .map(item -> SubmissionItem.builder()
                        .submissionId(submission.getId())
                        .slotKey(SubmissionItem.studySlotKey(roundNo, item.getStudyRow()))
                        .roundNo(roundNo).heldOn(request.getHeldOn()).studyRow(item.getStudyRow())
                        .enrollmentId(item.getEnrollmentId()).status(item.getStatus())
                        .build())
                .toList());
        evidenceStorage.replaceCurrent(submission.getId(), uploaded, now);
        return new StudyLeaderSubmissionResponse(submission.getId(), submission.getStatus(), submission.getVersion(),
                roundNo, target.heldOn(), new StudyRoundsResponse.RoundWeek(weekId, target.week().weekNo(),
                board.calendar().activityWeekNo(target.week())),
                submission.getSubmittedAt().atZone(clock.getZone()).toOffsetDateTime(), request.getItems().size(),
                evidenceStorage.currentEvidences(submission.getId()));
    }

    /**
     * 같은 행을 승인 대기로 고친다. 제출 id와 {@code submitted_by}, 지난 승인({@code reviewed_*})은 그대로고 항목은 다시 넣는다.
     */
    private AttendanceSubmission resubmit(AttendanceSubmission submission, Long weekId, LocalDateTime now) {
        submissionRepository.resubmitStudy(submission.getId(), weekId, now);
        entityManager.refresh(submission);
        itemRepository.deleteBySubmissionId(submission.getId());
        return submission;
    }

    private Target verify(StudyBoard board, int roundNo, StudyLeaderSubmissionRequest request, boolean photoSent,
                          boolean pdfSent) {
        StudyBoard.Round round = board.round(roundNo);
        if (!request.getItems().stream().allMatch(item -> board.rows().contains(item.getStudyRow()))) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        Target target = target(board, round, request.getHeldOn());
        if (board.isVoided(round)) {
            throw new CustomException(ErrorCode.SEASON_WEEK_VOIDED);
        }
        if (board.calendar().isNotStarted(target.week())) {
            throw new CustomException(ErrorCode.WEEK_NOT_STARTED);
        }
        AttendanceSubmission submission = round.submission();
        if (!Objects.equals(request.getVersion().get(), submission == null ? null : submission.getVersion())) {
            throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }
        if (!board.calendar().isMenmen()) {
            board.checkSameDay(roundNo, target.heldOn());
        } else if (board.hasOtherRoundInWeek(roundNo, target.week(), true)) {
            throw CustomException.withMessage(ErrorCode.MENMEN_WEEKLY_ROUND_EXCEEDED, MENMEN_ONCE_A_WEEK);
        }
        verifyItems(board, request);
        verifyEvidences(submission, photoSent, pdfSent, board.isPdfRequired(roundNo));
        return target;
    }

    /** 일반 스터디는 운영 기간 안의 요청 진행일, 멘멘은 서버가 정한 날짜다. */
    private static Target target(StudyBoard board, StudyBoard.Round round, LocalDate requested) {
        if (board.calendar().isMenmen()) {
            if (requested != null || round.week() == null) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
            return new Target(round.heldOn(), round.week());
        }
        return Optional.ofNullable(requested).flatMap(board.calendar()::operatingWeekOf)
                .map(week -> new Target(requested, week))
                .orElseThrow(() -> new CustomException(ErrorCode.INVALID_INPUT_VALUE));
    }

    /** 현재 구성원 전원의 모든 출결 행이 있어야 한다. */
    private static void verifyItems(StudyBoard board, StudyLeaderSubmissionRequest request) {
        Set<Long> members = board.members().stream().map(TeamMemberRow::getEnrollmentId).collect(Collectors.toSet());
        Set<Slot> requested = request.getItems().stream()
                .map(item -> new Slot(item.getEnrollmentId(), item.getStudyRow())).collect(Collectors.toSet());
        if (!requested.stream().allMatch(slot -> members.contains(slot.enrollmentId()))) {
            throw CustomException.withMessage(ErrorCode.SUBMISSION_ITEM_NOT_MEMBER, NOT_STUDY_MEMBER);
        }
        if (requested.size() != members.size() * board.rows().size()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    /** 저장한 뒤 필수 증빙이 남아야 한다. 승인된 제출의 정정은 사진을 새로 올려야 한다. */
    private void verifyEvidences(AttendanceSubmission submission, boolean photoSent, boolean pdfSent,
                                 boolean pdfRequired) {
        boolean confirmed = submission != null && submission.getStatus() == AttendanceSubmission.Status.CONFIRMED;
        if (!photoSent && (confirmed || !hasCurrent(submission, EvidenceType.PHOTO))
                || pdfRequired && !pdfSent && !hasCurrent(submission, EvidenceType.PDF)) {
            throw new CustomException(ErrorCode.SUBMISSION_EVIDENCE_REQUIRED);
        }
    }

    private boolean hasCurrent(AttendanceSubmission submission, EvidenceType type) {
        return submission != null && evidenceRepository.existsBySubmissionIdAndEvidenceTypeAndReplacedAtIsNull(
                submission.getId(), type);
    }

    private static boolean sent(List<UploadedEvidence> uploaded, EvidenceType type) {
        return uploaded.stream().anyMatch(evidence -> evidence.type() == type);
    }
}
