package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.AdvLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionEvidenceRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.domain.attendance.service.SubmissionEvidenceStorage.UploadedEvidence;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.AccessAction;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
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
 * HOST ADV 주차 제출(ATT-69)의 DB 쪽. 파일을 올리기 전 잠금 없는 사전 검사({@link #precheck})와, 올린 뒤 잠그고 다시 검사해
 * 저장하는 {@link #save}가 같은 판정({@link #verify})을 쓴다. 요청만 보는 400은 {@link AdvLeaderSubmissionService}가 먼저 본다.
 *
 * <p><b>판정 순서.</b> 403 {@code ACCESS_DENIED}(담당 ADV 팀이 아님, 반기가 ACTIVE가 아님) → 404 {@code WEEK_NOT_FOUND} → 409
 * 막는 이유({@link AdvWeekState#leaderSubmitBlockedReason}) → 409 {@code OPTIMISTIC_LOCK_CONFLICT} → 400
 * {@code SUBMISSION_ITEM_NOT_MEMBER} → 400 {@code INVALID_INPUT_VALUE}(빠진 팀원) → 400 {@code SUBMISSION_EVIDENCE_REQUIRED}.
 *
 * <p><b>잠금 순서.</b> 반기 S → 그룹 X({@link GroupWriteGuard}) → 제출 X → 항목의 반기 등록 S(id 오름차순) → 항목·증빙. 그룹 X라
 * 같은 팀의 제출, 직접 입력(ATT-42), 구성원 변경(ATT-29·30), 그룹장 교체(ATT-31)와 한 줄로 선다. 잠금을 기다리는 동안 커밋된
 * 값을 일반 읽기로 보려고 READ COMMITTED로 실행한다.
 */
@Component
@RequiredArgsConstructor
class AdvLeaderSubmissionWriter {

    private final LeaderGroupAccess leaderGroupAccess;
    private final ScopeGuard scopeGuard;
    private final GroupWriteGuard groupWriteGuard;
    private final SeasonQueryService seasonQueryService;
    private final SeasonWeekRepository weekRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final SubmissionItemRepository itemRepository;
    private final SubmissionEvidenceRepository evidenceRepository;
    private final AdvRosterPolicy rosterPolicy;
    private final SubmissionEvidenceStorage evidenceStorage;
    private final EntityManager entityManager;
    private final Clock clock;

    /** 파일을 올리기 전에 잠그지 않고 같은 판정을 한다. 통과해도 {@link #save}가 잠근 뒤 다시 본다. */
    @Transactional(readOnly = true)
    void precheck(Admin admin, Set<Permission> permissions, Long groupId, Long weekId,
                  AdvLeaderSubmissionRequest request, boolean photoSent) {
        ActivityGroup team = leaderGroupAccess.advTeam(admin, permissions, groupId, AccessAction.WRITE);
        ActivitySeason season = seasonQueryService.findSeason(team.getActivitySeasonId());
        AttendanceSubmission submission =
                submissionRepository.findByGroupIdAndWeekIdAndRoundNoIsNull(groupId, weekId).orElse(null);
        Set<Long> members = rosterPolicy.membersOf(List.of(groupId)).getOrDefault(groupId, List.of()).stream()
                .map(TeamMemberRow::getEnrollmentId).collect(Collectors.toSet());
        verify(admin, permissions, team, season, weekId, request, submission, members, photoSent);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    AdvLeaderSubmissionResponse save(Admin admin, Set<Permission> permissions, Long groupId, Long weekId,
                                     AdvLeaderSubmissionRequest request, List<UploadedEvidence> uploaded) {
        // 요청 하나가 영속성 컨텍스트를 계속 쓰므로(open-in-view) 사전 검사 때 읽은 엔티티가 남아 있다. 비우지 않으면 잠금 읽기가 그
        // 옛 엔티티를 돌려줘, 파일을 올리는 사이 끝난 승인·재제출·반기 종료를 놓친다.
        entityManager.clear();
        GroupWriteGuard.LockedGroup locked = lockOwnTeam(admin, permissions, groupId);
        ActivitySeason season = locked.season();
        Optional<AttendanceSubmission> existing = submissionRepository.findAdvForUpdate(groupId, weekId);
        // 지울 항목과 넣을 항목의 등록을 먼저 공유 잠금한다(SeasonWriteGuard 잠금 순서).
        Set<Long> touched = new TreeSet<>(enrollmentIds(request));
        existing.ifPresent(s -> touched.addAll(itemRepository.findEnrollmentIdsBySubmissionId(s.getId())));
        Set<Long> members = touched.isEmpty()
                ? rosterPolicy.membersOf(List.of(groupId)).getOrDefault(groupId, List.of()).stream()
                        .map(TeamMemberRow::getEnrollmentId).collect(Collectors.toSet())
                : rosterPolicy.lockMembers(groupId, touched);
        boolean photoSent = uploaded.stream().anyMatch(u -> u.type() == SubmissionEvidence.EvidenceType.PHOTO);
        verify(admin, permissions, locked.group(), season, weekId, request, existing.orElse(null), members, photoSent);

        LocalDateTime now = LocalDateTime.now(clock);
        AttendanceSubmission submission = existing.map(s -> resubmit(s, now)).orElseGet(() ->
                submissionRepository.save(AttendanceSubmission.builder()
                        .groupId(groupId).weekId(weekId).status(AttendanceSubmission.Status.PENDING)
                        .submittedBy(admin.getId()).submittedAt(now)
                        .build()));
        // UNIQUE가 걸린 항목은 등록 id 오름차순으로 넣는다.
        itemRepository.saveAll(request.getItems().stream()
                .sorted(Comparator.comparing(AdvLeaderSubmissionRequest.Item::getEnrollmentId))
                .map(item -> SubmissionItem.builder()
                        .submissionId(submission.getId()).slotKey(SubmissionItem.ADV_SLOT_KEY)
                        .enrollmentId(item.getEnrollmentId()).status(item.getStatus())
                        .build())
                .toList());
        for (UploadedEvidence evidence : uploaded) {
            evidenceRepository.markReplaced(submission.getId(), evidence.type(), now);
            evidenceRepository.save(SubmissionEvidence.builder()
                    .submissionId(submission.getId()).evidenceType(evidence.type()).s3Key(evidence.s3Key())
                    .contentType(evidence.contentType()).fileSize(evidence.fileSize()).createdAt(now)
                    .build());
        }
        return new AdvLeaderSubmissionResponse(submission.getId(), submission.getStatus(), submission.getVersion(),
                submission.getSubmittedAt().atZone(clock.getZone()).toOffsetDateTime(), null,
                request.getItems().size(), evidenceStorage.currentEvidences(submission.getId()));
    }

    /**
     * 반기 S → 그룹 X로 잠그고 담당 ADV 팀인지 잠근 값으로 다시 본다({@link LeaderGroupAccess#checkLockedAdvTeam}). 그룹이
     * 없거나 삭제됐거나 반기가 종료됐으면 다른 그룹이 있는지 알려 주지 않도록 404·409가 아니라 403이다.
     */
    private GroupWriteGuard.LockedGroup lockOwnTeam(Admin admin, Set<Permission> permissions, Long groupId) {
        GroupWriteGuard.LockedGroup locked;
        try {
            locked = groupWriteGuard.lock(groupId);
        } catch (CustomException e) {
            if (e.getErrorCode() == ErrorCode.GROUP_NOT_FOUND || e.getErrorCode() == ErrorCode.SEASON_ARCHIVED) {
                throw new CustomException(ErrorCode.ACCESS_DENIED);
            }
            throw e;
        }
        leaderGroupAccess.checkLockedAdvTeam(admin, permissions, locked);
        return locked;
    }

    /** 같은 행을 고친다. 제출 id와 {@code submitted_by}는 그대로고 {@code submitted_at}과 version이 바뀐다. 항목은 다시 넣는다. */
    private AttendanceSubmission resubmit(AttendanceSubmission submission, LocalDateTime now) {
        submissionRepository.resubmit(submission.getId(), now);
        entityManager.refresh(submission);
        itemRepository.deleteBySubmissionId(submission.getId());
        return submission;
    }

    /**
     * <p>주차를 찾은 뒤 담당 그룹 판정을 쓰기 동작으로 한 번 더 한다({@link ScopeGuard#checkGroupEntry}). 담당 그룹 쓰기 권한과
     * 리더 입력 시작 주차(409 {@code LEADER_ENTRY_NOT_OPEN})를 여기서 보고, 미래 주차·승인된 제출은 {@link AdvWeekState}가
     * 본다. 리더 입력 시작 주차가 {@link AdvWeekState#leaderSubmitBlockedReason}의 첫 판정과 같은 자리라 응답 순서는 그대로다.
     *
     * @param team       담당 ADV 팀
     * @param submission 이 팀·주차의 제출. 미제출이면 null
     * @param members    팀 현재 구성원의 등록 id
     * @param photoSent  이 요청에 사진 파트가 있는지
     */
    private void verify(Admin admin, Set<Permission> permissions, ActivityGroup team, ActivitySeason season,
                        Long weekId, AdvLeaderSubmissionRequest request, AttendanceSubmission submission,
                        Set<Long> members, boolean photoSent) {
        SeasonWeek stored = weekRepository.findById(weekId)
                .filter(week -> week.getActivitySeasonId().equals(season.getId()))
                .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));
        SeasonSchedule schedule = seasonQueryService.load(season).schedule();
        Week week = schedule.weeks().stream().filter(w -> w.weekNo() == stored.getWeekNo()).findFirst()
                .orElseThrow();
        scopeGuard.checkGroupEntry(admin, permissions, team, season, AccessAction.WRITE, schedule, week.weekNo());
        LocalDate today = LocalDate.now(clock);
        ErrorCode blocked = AdvWeekState.of(season, schedule, week, today)
                .leaderSubmitBlockedReason(week.startDate().isAfter(today),
                        submission == null ? null : submission.getStatus());
        if (blocked != null) {
            throw new CustomException(blocked);
        }
        if (!Objects.equals(request.getVersion().get(), submission == null ? null : submission.getVersion())) {
            throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }
        Set<Long> requested = enrollmentIds(request);
        if (!members.containsAll(requested)) {
            throw new CustomException(ErrorCode.SUBMISSION_ITEM_NOT_MEMBER);
        }
        if (!requested.containsAll(members)) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (!photoSent && (submission == null || !evidenceRepository.existsBySubmissionIdAndEvidenceTypeAndReplacedAtIsNull(
                submission.getId(), SubmissionEvidence.EvidenceType.PHOTO))) {
            throw CustomException.withMessage(ErrorCode.SUBMISSION_EVIDENCE_REQUIRED, "사진 증빙이 필요합니다.");
        }
    }

    private static Set<Long> enrollmentIds(AdvLeaderSubmissionRequest request) {
        return request.getItems().stream().map(AdvLeaderSubmissionRequest.Item::getEnrollmentId)
                .collect(Collectors.toSet());
    }
}
