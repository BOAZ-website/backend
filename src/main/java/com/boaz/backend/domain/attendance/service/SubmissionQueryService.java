package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.attendance.dto.response.EvidenceUrlResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.repository.StudyRoundRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionEvidenceRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository.ItemRow;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.AccessAction;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import com.boaz.backend.global.util.S3Service;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 운영진의 제출 확인: 상세(ATT-44)와 증빙 URL 다시 받기(ATT-45). 판정 순서는 404 {@code SUBMISSION_NOT_FOUND} → 403(그룹 종류에
 * 맞는 조회 권한, {@link ScopeGuard#checkSubmissionReview})이다. 그룹을 알아야 권한을 볼 수 있어 404가 먼저다.
 *
 * <p>직접 입력 충돌(ATT-44 {@code existing_record})은 같은 위치의 공식 기록과 비교한다. ADV는 팀·주차, 스터디는 회차·출결 행이
 * 같은 칸이다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SubmissionQueryService {

    /** 스터디 항목 정렬. 출결 행(멘멘 → 친바 → 일반) → 이름 → 동명이인 표시 → 등록 id. ADV는 출결 행이 없어 이름부터 본다. */
    private static final Comparator<ItemRow> ITEM_ORDER = Comparator
            .comparing(ItemRow::getStudyRow, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(ItemRow::getName)
            .thenComparing(ItemRow::getNameSuffix, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(ItemRow::getEnrollmentId);

    private final AttendanceSubmissionRepository submissionRepository;
    private final SubmissionItemRepository itemRepository;
    private final SubmissionEvidenceRepository evidenceRepository;
    private final ActivityGroupRepository groupRepository;
    private final SeasonWeekRepository weekRepository;
    private final SeasonQueryService seasonQueryService;
    private final AttendanceSessionRepository sessionRepository;
    private final AttendanceRecordRepository recordRepository;
    private final StudyRoundRepository roundRepository;
    private final StudyBoardLoader boardLoader;
    private final AdminRepository adminRepository;
    private final SubmissionEvidenceStorage evidenceStorage;
    private final ScopeGuard scopeGuard;
    private final Clock clock;

    public SubmissionDetailResponse getDetail(Long submissionId, Set<Permission> permissions) {
        AttendanceSubmission submission = findSubmission(submissionId);
        ActivityGroup group = checkedGroup(submission, permissions);
        SeasonWeek week = weekRepository.findById(submission.getWeekId()).orElseThrow();
        StoredSeasonSchedule stored = seasonQueryService.load(seasonQueryService.findSeason(group.getActivitySeasonId()));
        boolean adv = group.getGroupType() == ActivityGroup.GroupType.ADV_TEAM;
        StudyCalendar calendar = adv ? null : boardLoader.calendar(stored, group);
        Integer activityWeekNo = adv ? stored.schedule().activityWeekNos(week.getWeekNo()).adv()
                : calendar.activityWeekNo(calendar.weekById(week.getId()));

        List<ItemRow> rows = itemRepository.findRowsBySubmissionId(submissionId).stream().sorted(ITEM_ORDER).toList();
        Map<Slot, AttendanceRecord> records = existingRecords(submission, adv);
        List<SubmissionDetailResponse.Item> items = rows.stream()
                .map(row -> toItem(row, records.get(new Slot(row.getStudyRow(), row.getEnrollmentId())))).toList();
        // 정정 제출은 승인 대기로 돌아가도 지난 승인 정보가 남아 있다. 이번 제출의 승인이 아니므로 주지 않는다.
        boolean pending = submission.getStatus() == AttendanceSubmission.Status.PENDING;
        Long reviewedBy = pending ? null : submission.getReviewedBy();
        Map<Long, String> names = adminRepository.findAllById(Stream.of(submission.getSubmittedBy(),
                        reviewedBy).filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Admin::getId, Admin::getName));

        return new SubmissionDetailResponse(submission.getId(), submission.getStatus(),
                pending, submission.getVersion(),
                new SubmissionDetailResponse.Group(group.getId(), group.getName(), group.getGroupType(),
                        group.getStudyKind()),
                new SubmissionDetailResponse.Week(week.getId(), week.getWeekNo(), activityWeekNo, week.getStartDate(),
                        week.getEndDate()),
                submission.getRoundNo(),
                adv ? null : heldOn(calendar, week, rows),
                account(submission.getSubmittedBy(), names), withOffset(submission.getSubmittedAt()),
                AdvWeekState.isLateSubmission(submission.getSubmittedAt(), week.getEndDate()),
                account(reviewedBy, names), withOffset(pending ? null : submission.getReviewedAt()),
                (int) items.stream().filter(SubmissionDetailResponse.Item::hasDirectConflict).count(), items,
                currentEvidences(submissionId));
    }

    /**
     * 404 {@code SUBMISSION_NOT_FOUND} → 403 → 404 {@code EVIDENCE_NOT_FOUND}(없거나 다른 제출의 증빙) → 410
     * {@code EVIDENCE_EXPIRED}(보관 기간이 지나 파일이 없음). 교체된 파일도 준다.
     */
    public EvidenceUrlResponse getEvidenceUrl(Long submissionId, Long evidenceId, Set<Permission> permissions) {
        AttendanceSubmission submission = findSubmission(submissionId);
        checkedGroup(submission, permissions);
        SubmissionEvidence evidence = evidenceRepository.findByIdAndSubmissionId(evidenceId, submissionId)
                .orElseThrow(() -> new CustomException(ErrorCode.EVIDENCE_NOT_FOUND));
        if (!evidenceStorage.exists(evidence)) {
            throw new CustomException(ErrorCode.EVIDENCE_EXPIRED);
        }
        S3Service.PresignedUrl url = evidenceStorage.presign(evidence);
        return new EvidenceUrlResponse(evidence.getId(), submissionId, evidence.getEvidenceType(),
                evidence.getContentType(), evidence.getFileSize(), evidence.getReplacedAt() == null, url.url(),
                url.expiresAt());
    }

    private AttendanceSubmission findSubmission(Long submissionId) {
        return submissionRepository.findById(submissionId)
                .orElseThrow(() -> new CustomException(ErrorCode.SUBMISSION_NOT_FOUND));
    }

    /** 제출 그룹. 삭제된 그룹의 제출도 보여 준다. */
    private ActivityGroup checkedGroup(AttendanceSubmission submission, Set<Permission> permissions) {
        ActivityGroup group = groupRepository.findById(submission.getGroupId()).orElseThrow();
        scopeGuard.checkSubmissionReview(permissions, group.getGroupType(), AccessAction.READ);
        return group;
    }

    /** 멘멘은 제출 주차의 활동 날짜, 일반 스터디는 제출한 날짜다. */
    private static LocalDate heldOn(StudyCalendar calendar, SeasonWeek week, List<ItemRow> rows) {
        return calendar.isMenmen() ? calendar.menmenDate(calendar.weekById(week.getId()))
                : rows.stream().map(ItemRow::getHeldOn).filter(Objects::nonNull).findFirst().orElse(null);
    }

    /** 출석부 안의 위치. ADV는 출결 행이 null이다. */
    private record Slot(AttendanceSession.StudyRow row, Long enrollmentId) {
    }

    /** 제출이 반영될 출석부들의 기록. 출석부가 없으면 비어 있다. */
    private Map<Slot, AttendanceRecord> existingRecords(AttendanceSubmission submission, boolean adv) {
        List<AttendanceSession> sessions = adv ? advSessions(submission) : studySessions(submission);
        if (sessions.isEmpty()) {
            return Map.of();
        }
        Map<Long, AttendanceSession> byId = sessions.stream()
                .collect(Collectors.toMap(AttendanceSession::getId, Function.identity()));
        return recordRepository.findBySessionIdIn(byId.keySet()).stream()
                .filter(record -> record.getEnrollmentId() != null)
                .collect(Collectors.toMap(record -> new Slot(byId.get(record.getSessionId()).getStudyRow(),
                        record.getEnrollmentId()), Function.identity()));
    }

    private List<AttendanceSession> advSessions(AttendanceSubmission submission) {
        return sessionRepository.findByGroupIdInAndWeekIdIn(List.of(submission.getGroupId()),
                        List.of(submission.getWeekId())).stream()
                .filter(session -> session.getActivityType() == AttendanceSession.ActivityType.ADV).toList();
    }

    private List<AttendanceSession> studySessions(AttendanceSubmission submission) {
        return roundRepository.findByGroupIdAndRoundNo(submission.getGroupId(), submission.getRoundNo())
                .map(round -> sessionRepository.findByStudyRoundIdIn(List.of(round.getId()))).orElse(List.of());
    }

    private static SubmissionDetailResponse.Item toItem(ItemRow row, AttendanceRecord record) {
        SubmissionDetailResponse.ExistingRecord existing = record == null ? null
                : new SubmissionDetailResponse.ExistingRecord(record.getId(), record.getStatus(), record.getSource(),
                record.getVersion());
        boolean conflict = record != null && record.getSource() == AttendanceRecord.Source.DIRECT
                && record.getStatus() != row.getStatus();
        return new SubmissionDetailResponse.Item(row.getItemId(), row.getSlotKey(), row.getStudyRow(),
                row.getEnrollmentId(), row.getMemberId(), row.getName(), row.getNameSuffix(), row.getStatus(),
                existing, conflict);
    }

    private static SubmissionDetailResponse.Account account(Long adminId, Map<Long, String> names) {
        return adminId == null ? null : new SubmissionDetailResponse.Account(adminId, names.get(adminId));
    }

    /** 현재 파일마다 파일이 남아 있으면 5분 조회 URL을 주고, 없으면 URL 없이 {@code is_expired=true}다. */
    private SubmissionDetailResponse.Evidences currentEvidences(Long submissionId) {
        Map<SubmissionEvidence.EvidenceType, SubmissionEvidence> current = evidenceRepository
                .findBySubmissionIdAndReplacedAtIsNull(submissionId).stream()
                .collect(Collectors.toMap(SubmissionEvidence::getEvidenceType, Function.identity()));
        return new SubmissionDetailResponse.Evidences(toEvidence(current.get(SubmissionEvidence.EvidenceType.PHOTO)),
                toEvidence(current.get(SubmissionEvidence.EvidenceType.PDF)));
    }

    private SubmissionDetailResponse.Evidence toEvidence(SubmissionEvidence evidence) {
        if (evidence == null) {
            return null;
        }
        OffsetDateTime uploadedAt = withOffset(evidence.getCreatedAt());
        if (!evidenceStorage.exists(evidence)) {
            return new SubmissionDetailResponse.Evidence(evidence.getId(), evidence.getContentType(),
                    evidence.getFileSize(), uploadedAt, null, null, true);
        }
        S3Service.PresignedUrl url = evidenceStorage.presign(evidence);
        return new SubmissionDetailResponse.Evidence(evidence.getId(), evidence.getContentType(),
                evidence.getFileSize(), uploadedAt, url.url(), url.expiresAt(), false);
    }

    /** 저장된 시각은 Asia/Seoul 기준이다. 오프셋을 붙여 준다. */
    private OffsetDateTime withOffset(LocalDateTime dateTime) {
        return dateTime == null ? null : dateTime.atZone(clock.getZone()).toOffsetDateTime();
    }
}
