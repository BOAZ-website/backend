package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.request.GroupCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupUpdateRequest;
import com.boaz.backend.domain.attendance.dto.request.PlannedSessionsUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.PlannedSessionsResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.EnrollmentKey;
import com.boaz.backend.domain.attendance.repository.SeasonPeriodRepository;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 그룹 생성·수정·삭제(ATT-26·27·28).
 *
 * <p>잠금 순서는 {@link SeasonWriteGuard}의 전역 순서를 따르되, 새 그룹 행은 등록을 잠그고 검사를 마친 뒤에 넣는다. 커밋 전의
 * 새 행은 다른 요청이 볼 수 없어 먼저 잡아도 막을 상대가 없고, 이름 UNIQUE 대기를 모든 행 잠금 뒤로 미루기 위해서다.
 */
@Service
@RequiredArgsConstructor
public class GroupCommandService {

    /** 이름 UNIQUE. V2.5.17에서 부문(track_key)을 넣어 다시 만들었지만 이름은 같다. 위반이면 409 DUPLICATE_GROUP_NAME이다. */
    static final String UK_LIVE_NAME = "uk_activity_group_live_name";
    private static final String NOT_ACTIVE_ON_PLAN = "진행 중인 반기에서만 바꿀 수 있습니다.";
    static final String IN_USE_ON_DELETE = "이미 출결이 있어 삭제할 수 없습니다.";

    private final SeasonWriteGuard seasonWriteGuard;
    private final SeasonPeriodRepository periodRepository;
    private final MemberRepository memberRepository;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final ActivityGroupRepository groupRepository;
    private final GroupMembershipRepository membershipRepository;
    private final AttendanceRecordRepository recordRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final GroupWriteGuard groupWriteGuard;
    private final GroupLeaderService groupLeaderService;
    private final GroupMembershipService membershipService;
    private final GroupAssembler groupAssembler;
    private final Clock clock;

    /**
     * READ COMMITTED로 실행한다. 같은 유형 소속은 등록을 배타 잠금한 뒤의 일반 읽기로 판정하므로, 그 읽기가 잠금을 기다리는
     * 동안 커밋된 소속까지 봐야 한다. REPEATABLE READ면 일반 읽기는 첫 읽기 시점 스냅숏을 봐 중복을 놓치고, 잠금 읽기로
     * 바꾸면 없는 키의 갭 잠금끼리 서로의 INSERT를 막아 교착된다. 격리 수준은 새 트랜잭션에서만 적용되므로 다른 트랜잭션
     * 안에서 부르지 않는다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GroupDetailResponse create(Long seasonId, GroupCreateRequest request) {
        ActivityGroup.Kind kind = validateRequest(request);
        Long leaderId = request.getLeaderEnrollmentId();
        List<Long> memberIds = request.memberEnrollmentIdsOrEmpty();
        // 그룹장은 구성원 중 한 명이라(validateRequest) 구성원 등록만 모으면 그룹장 등록도 들어 있다.
        SortedSet<Long> enrollmentIds = new TreeSet<>(memberIds);
        // 잠그기 전에는 값만 읽는다. 엔티티를 올리면 뒤의 잠금 읽기가 그 옛 엔티티를 돌려준다.
        Map<Long, EnrollmentKey> keys = enrollmentRepository.findKeysByIdIn(enrollmentIds).stream()
                .collect(Collectors.toMap(EnrollmentKey::getId, Function.identity()));

        seasonWriteGuard.lockForWrite(seasonId);
        if (kind.isStudy()) {
            checkPeriod(seasonId, request, kind);
        }
        if (!keys.keySet().containsAll(enrollmentIds)) {
            throw new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND);
        }

        Long leaderMemberId = keys.get(leaderId).getMemberId();
        Set<Long> lockedMemberIds = new HashSet<>(Set.of(leaderMemberId));
        if (kind == ActivityGroup.Kind.MENMEN) {
            memberIds.forEach(id -> lockedMemberIds.add(keys.get(id).getMemberId()));
        }
        Map<Long, Member> members = memberRepository.findAllLiveByIdInForShare(lockedMemberIds).stream()
                .collect(Collectors.toMap(Member::getId, Function.identity()));
        Map<Long, MemberEnrollment> enrollments = enrollmentRepository.lockForUpdateByIdIn(enrollmentIds).stream()
                .collect(Collectors.toMap(MemberEnrollment::getId, Function.identity()));

        checkEnrollments(seasonId, enrollmentIds, enrollments);
        for (Long id : enrollmentIds) {
            GroupMembershipService.checkAssignable(kind, enrollments.get(id));
        }
        Member leader = members.get(leaderMemberId);
        if (leader == null) {
            throw new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND);
        }
        groupLeaderService.checkEligible(leader);
        if (kind == ActivityGroup.Kind.MENMEN) {
            for (Long id : memberIds) {
                MemberEnrollment enrollment = enrollments.get(id);
                GroupMembershipService.checkTrack(request.getTrack(), enrollment, members.get(enrollment.getMemberId()));
            }
        }
        if (kind.isExclusive()) {
            membershipService.checkNoOtherGroup(kind, request.getTrack(), enrollments.values());
        }
        return groupAssembler.toDetail(insert(seasonId, request, enrollmentIds));
    }

    /**
     * ATT-27. 이름·부문만 바꾼다. 생략한 필드는 유지하고, 부문은 제출과 그룹 출석부의 공식 출결이 모두 없을 때만 바꾼다. ADV 팀
     * 부문은 바꾼 뒤에도 구성원이 배정 규칙(병행 회원은 두 팀 중 하나만 병행 부문)에 맞아야 한다
     * ({@link GroupMembershipService#checkAdvTrackChange}). 응답은 수정 뒤
     * 상세와 새 version이다. 바뀐 값이 없어도 version은 1 오른다. READ COMMITTED인 이유는 {@link GroupWriteGuard}에 있다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GroupDetailResponse update(Long groupId, GroupUpdateRequest request) {
        // 부문 ALL은 요청 enum에 있지만 그룹 부문이 아니다(ATT-27 필드 표). 그대로 두면 DB CHECK 위반이 500이 된다.
        if (isExplicitNull(request.getName()) || isExplicitNull(request.getTrack())
                || request.getTrack().isPresent() && request.getTrack().get() == Track.ALL) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        ActivityGroup group = groupWriteGuard.lock(groupId, request.getVersion());
        if (request.getTrack().isPresent() && !group.kind().requiresTrack()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        String name = valueOr(request.getName(), group.getName());
        Track track = valueOr(request.getTrack(), group.getTrack());
        boolean trackChanged = track != group.getTrack();
        // ADV 팀은 기록을 잠그기 전에 구성원 등록을 잠근다(그룹 → 등록 → 기록). 검사는 GROUP_IN_USE 다음이다.
        List<MemberEnrollment> advMembers = trackChanged && group.kind() == ActivityGroup.Kind.ADV_TEAM
                ? membershipService.lockAdvMembers(groupId) : List.of();
        if (trackChanged && (submissionRepository.existsByGroupId(groupId) || hasOfficialRecord(group))) {
            throw new CustomException(ErrorCode.GROUP_IN_USE);
        }
        membershipService.checkAdvTrackChange(groupId, track, advMembers);
        if (Objects.equals(name, group.getName()) && track == group.getTrack()) {
            groupWriteGuard.bumpVersion(group);
            return groupAssembler.toDetail(group);
        }
        group.rename(name);
        group.changeTrack(track);
        try {
            groupRepository.saveAndFlush(group);
        } catch (DataIntegrityViolationException e) {
            if (Objects.toString(e.getMostSpecificCause().getMessage()).contains(UK_LIVE_NAME)) {
                throw new CustomException(ErrorCode.DUPLICATE_GROUP_NAME);
            }
            throw e;
        }
        return groupAssembler.toDetail(group);
    }

    /**
     * ATT-32. 스터디의 계획 회차를 바꾼다. 기간 하한부터 상한 100까지이고, 이미 쓴 회차 번호보다 적게는 줄일 수 없다. 제출·회차를 만드는
     * 쪽도 그룹을 먼저 배타 잠금하므로 잠근 뒤 읽은 회차 번호가 최신이다. READ COMMITTED인 이유는 {@link GroupWriteGuard}에 있다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PlannedSessionsResponse changePlannedSessions(Long groupId, PlannedSessionsUpdateRequest request) {
        GroupWriteGuard.LockedGroup locked = groupWriteGuard.lock(groupId);
        ActivityGroup group = locked.group();
        if (locked.season().getStatus() != ActivitySeason.Status.ACTIVE) {
            throw CustomException.withMessage(ErrorCode.SEASON_NOT_ACTIVE, NOT_ACTIVE_ON_PLAN);
        }
        if (!Objects.equals(group.getVersion(), request.getVersion())) {
            throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }
        if (group.getGroupType() != ActivityGroup.GroupType.STUDY) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        SeasonPeriod.Type periodType = periodRepository.findById(group.getSeasonPeriodId()).orElseThrow()
                .getPeriodType();
        int plannedSessions = request.getPlannedSessions();
        int periodMin = ActivityGroup.minPlannedSessions(periodType);
        if (!ActivityGroup.isValidPlannedSessions(periodType, plannedSessions)) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        int maxUsedRoundNo = groupAssembler.maxUsedRoundNo(groupId);
        if (plannedSessions < maxUsedRoundNo) {
            throw new CustomException(ErrorCode.PLANNED_SESSIONS_BELOW_ROUNDS);
        }
        if (plannedSessions == group.getPlannedSessions()) {
            groupWriteGuard.bumpVersion(group);
        } else {
            group.changePlannedSessions(plannedSessions);
            groupRepository.saveAndFlush(group);
        }
        return new PlannedSessionsResponse(groupId, plannedSessions, periodType, periodMin, maxUsedRoundNo,
                GroupAssembler.minAllowed(periodType, maxUsedRoundNo), group.getVersion());
    }

    /**
     * ATT-28. 삭제 표시하고 현재 그룹장을 해임한다. 승인 대기 제출이 있으면 409 {@code GROUP_HAS_PENDING_SUBMISSIONS}, 승인한
     * 제출이나 그룹의 공식 출결이 있으면 409 {@code GROUP_IN_USE}다. 소속 행은 남기고, 그룹 기준 조회가 모두
     * {@code deleted_at IS NULL}을 붙여 뺀다. READ COMMITTED인 이유는 {@link GroupWriteGuard}에 있다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long groupId, Long version) {
        ActivityGroup group = groupWriteGuard.lock(groupId, version);
        if (submissionRepository.existsByGroupIdAndStatus(groupId, AttendanceSubmission.Status.PENDING)) {
            throw new CustomException(ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS);
        }
        if (submissionRepository.existsByGroupIdAndStatus(groupId, AttendanceSubmission.Status.CONFIRMED)
                || hasOfficialRecord(group)) {
            throw CustomException.withMessage(ErrorCode.GROUP_IN_USE, IN_USE_ON_DELETE);
        }
        group.markDeleted(LocalDateTime.now(clock));
        groupLeaderService.revokeOnDelete(groupId);
        groupRepository.flush();
    }

    /** 공식 출결이 있는지. ADV 팀은 그룹 출석부, 스터디는 회차 출석부를 본다. */
    private boolean hasOfficialRecord(ActivityGroup group) {
        return !(group.getGroupType() == ActivityGroup.GroupType.STUDY
                ? recordRepository.lockAnyByStudyGroupForShare(group.getId())
                : recordRepository.lockAnyByGroupForShare(group.getId())).isEmpty();
    }

    private static boolean isExplicitNull(JsonNullable<?> value) {
        return value.isPresent() && value.get() == null;
    }

    private static <T> T valueOr(JsonNullable<T> value, T current) {
        return value.isPresent() ? value.get() : current;
    }

    /**
     * 요청만으로 판정하는 400. 반기·기간·등록을 읽기 전에 본다. 그룹장은 구성원 중에서 고르므로 {@code member_enrollment_ids}에
     * 그룹장이 없으면 400이고, 스터디 인원(2명 이상)은 구성원 목록의 서로 다른 등록 수로만 센다. ADV 팀은 그룹장 한 명이면
     * 된다(출결 담당 결정 2026-12-19).
     */
    private static ActivityGroup.Kind validateRequest(GroupCreateRequest request) {
        ActivityGroup.Kind kind = ActivityGroup.Kind.of(request.getGroupType(), request.getStudyKind())
                .orElseThrow(() -> new CustomException(ErrorCode.INVALID_INPUT_VALUE));
        boolean periodFieldsOk = kind.isStudy()
                ? request.getSeasonPeriodId() != null && request.getPlannedSessions() != null
                : request.getSeasonPeriodId() == null && request.getPlannedSessions() == null;
        // 부문 ALL은 요청 enum에 있지만 그룹 부문이 아니다(ATT-26 필드 표는 세 부문만). DB CHECK 위반 500을 막는다.
        boolean trackOk = kind.requiresTrack() == (request.getTrack() != null) && request.getTrack() != Track.ALL;
        if (!periodFieldsOk || !trackOk) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        List<Long> memberIds = request.memberEnrollmentIdsOrEmpty();
        if (!memberIds.contains(request.getLeaderEnrollmentId())) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (kind.isStudy() && new HashSet<>(memberIds).size() < 2) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        return kind;
    }

    /** 기간이 이 반기의 것인지, 멘멘이면 방학인지, 계획 회차가 기간 하한과 상한 안인지. 반기를 잠근 뒤라 ATT-04 변경을 기다린 값이다. */
    private void checkPeriod(Long seasonId, GroupCreateRequest request, ActivityGroup.Kind kind) {
        SeasonPeriod period = periodRepository.findById(request.getSeasonPeriodId())
                .filter(p -> p.getActivitySeasonId().equals(seasonId))
                .orElseThrow(() -> new CustomException(ErrorCode.INVALID_INPUT_VALUE));
        if (kind == ActivityGroup.Kind.MENMEN && period.getPeriodType() != SeasonPeriod.Type.VACATION) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (!ActivityGroup.isValidPlannedSessions(period.getPeriodType(), request.getPlannedSessions())) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    /** 잠근 등록으로 판정한다: 취소면 404, 다른 반기면 400. */
    private static void checkEnrollments(Long seasonId, Set<Long> ids, Map<Long, MemberEnrollment> locked) {
        if (ids.stream().map(locked::get).anyMatch(e -> e == null || e.isCancelled())) {
            throw new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND);
        }
        if (ids.stream().map(locked::get).anyMatch(e -> !e.getActivitySeasonId().equals(seasonId))) {
            throw new CustomException(ErrorCode.ENROLLMENT_SEASON_MISMATCH);
        }
    }

    /**
     * 그룹 → 소속(등록 id 오름차순) → 그룹장 순서로 넣고 바로 내보낸다. 커밋 때 나는 제약 위반은 전역 처리기에 없어 500이
     * 되므로, 여기서 내보내고 제약 이름으로 409를 고른다.
     */
    private ActivityGroup insert(Long seasonId, GroupCreateRequest request, SortedSet<Long> enrollmentIds) {
        LocalDate today = LocalDate.now(clock);
        try {
            ActivityGroup group = groupRepository.saveAndFlush(ActivityGroup.builder()
                    .activitySeasonId(seasonId).seasonPeriodId(request.getSeasonPeriodId())
                    .groupType(request.getGroupType()).studyKind(request.getStudyKind())
                    .name(request.getName()).track(request.getTrack()).plannedSessions(request.getPlannedSessions())
                    .build());
            membershipRepository.saveAllAndFlush(enrollmentIds.stream()
                    .map(id -> GroupMembership.builder()
                            .groupId(group.getId()).enrollmentId(id).activitySeasonId(seasonId)
                            .assignedOn(today).build())
                    .toList());
            groupLeaderService.assign(group, request.getLeaderEnrollmentId());
            return group;
        } catch (DataIntegrityViolationException e) {
            String message = Objects.toString(e.getMostSpecificCause().getMessage());
            if (message.contains(UK_LIVE_NAME)) {
                throw new CustomException(ErrorCode.DUPLICATE_GROUP_NAME);
            }
            if (message.contains(GroupMembershipService.UK_MEMBERSHIP)) {
                throw new CustomException(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
            }
            throw e;
        }
    }
}
