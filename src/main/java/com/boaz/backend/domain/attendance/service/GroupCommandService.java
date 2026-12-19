package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.request.GroupCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.MembershipOwner;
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

    static final String UK_LIVE_NAME = "uk_activity_group_live_name";
    static final String UK_MEMBERSHIP = "uk_group_membership_group_enrollment";
    static final String OTHER_GROUP_MESSAGE = "%s 회원은 이미 같은 종류의 다른 그룹에 속해 있습니다.";
    static final String IN_USE_ON_DELETE = "이미 출결이 있어 삭제할 수 없습니다.";

    private final SeasonWriteGuard seasonWriteGuard;
    private final SeasonPeriodRepository periodRepository;
    private final MemberRepository memberRepository;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final ActivityGroupRepository groupRepository;
    private final GroupMembershipRepository membershipRepository;
    private final AttendanceRecordRepository recordRepository;
    private final GroupWriteGuard groupWriteGuard;
    private final GroupLeaderService groupLeaderService;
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
        SortedSet<Long> enrollmentIds = new TreeSet<>(memberIds);
        enrollmentIds.add(leaderId);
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
        Member leader = members.get(leaderMemberId);
        if (leader == null) {
            throw new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND);
        }
        groupLeaderService.checkEligible(leader);
        if (kind == ActivityGroup.Kind.MENMEN) {
            checkTracks(request.getTrack(), memberIds, enrollments, members);
        }
        if (kind.isExclusive() && !memberIds.isEmpty()) {
            checkNoOtherGroup(kind, memberIds);
        }
        return groupAssembler.toDetail(insert(seasonId, request, enrollmentIds, memberIds));
    }

    /**
     * ATT-27. 이름·부문만 바꾼다. 생략한 필드는 유지하고, 부문은 그룹 출석부에 공식 출결이 없을 때만 바꾼다. 응답은 수정 뒤
     * 상세와 새 version이다. 바뀐 값이 없어도 version은 1 오른다. READ COMMITTED인 이유는 {@link GroupWriteGuard}에 있다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GroupDetailResponse update(Long groupId, GroupUpdateRequest request) {
        if (isExplicitNull(request.getName()) || isExplicitNull(request.getTrack())) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        ActivityGroup group = groupWriteGuard.lock(groupId, request.getVersion());
        if (request.getTrack().isPresent() && !group.kind().requiresTrack()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        String name = valueOr(request.getName(), group.getName());
        Track track = valueOr(request.getTrack(), group.getTrack());
        if (track != group.getTrack() && !recordRepository.lockAnyByGroupForShare(groupId).isEmpty()) {
            throw new CustomException(ErrorCode.GROUP_IN_USE);
        }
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
     * ATT-28. 삭제 표시하고 현재 그룹장을 해임한다. 그룹 출석부에 공식 출결이 있으면 거부한다. 소속 행은 남기고, 그룹 기준
     * 조회가 모두 {@code deleted_at IS NULL}을 붙여 뺀다. 승인 대기 제출 검사는 제출 표가 생기는 출결-05에서 더한다.
     * READ COMMITTED인 이유는 {@link GroupWriteGuard}에 있다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long groupId, Long version) {
        ActivityGroup group = groupWriteGuard.lock(groupId, version);
        if (!recordRepository.lockAnyByGroupForShare(groupId).isEmpty()) {
            throw CustomException.withMessage(ErrorCode.GROUP_IN_USE, IN_USE_ON_DELETE);
        }
        group.markDeleted(LocalDateTime.now(clock));
        groupLeaderService.revokeOnDelete(groupId);
        groupRepository.flush();
    }

    private static boolean isExplicitNull(JsonNullable<?> value) {
        return value.isPresent() && value.get() == null;
    }

    private static <T> T valueOr(JsonNullable<T> value, T current) {
        return value.isPresent() ? value.get() : current;
    }

    /** 요청만으로 판정하는 400. 반기·기간·등록을 읽기 전에 본다. */
    private static ActivityGroup.Kind validateRequest(GroupCreateRequest request) {
        ActivityGroup.Kind kind = ActivityGroup.Kind.of(request.getGroupType(), request.getStudyKind())
                .orElseThrow(() -> new CustomException(ErrorCode.INVALID_INPUT_VALUE));
        boolean periodFieldsOk = kind.isStudy()
                ? request.getSeasonPeriodId() != null && request.getPlannedSessions() != null
                : request.getSeasonPeriodId() == null && request.getPlannedSessions() == null;
        boolean trackOk = kind.requiresTrack() == (request.getTrack() != null);
        if (!periodFieldsOk || !trackOk) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (kind.isStudy()) {
            Set<Long> people = new HashSet<>(request.memberEnrollmentIdsOrEmpty());
            people.add(request.getLeaderEnrollmentId());
            if (people.size() < 2) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }
        return kind;
    }

    /** 기간이 이 반기의 것인지, 멘멘이면 방학인지, 계획 회차가 기간 하한 이상인지. 반기를 잠근 뒤라 ATT-04 변경을 기다린 값이다. */
    private void checkPeriod(Long seasonId, GroupCreateRequest request, ActivityGroup.Kind kind) {
        SeasonPeriod period = periodRepository.findById(request.getSeasonPeriodId())
                .filter(p -> p.getActivitySeasonId().equals(seasonId))
                .orElseThrow(() -> new CustomException(ErrorCode.INVALID_INPUT_VALUE));
        if (kind == ActivityGroup.Kind.MENMEN && period.getPeriodType() != SeasonPeriod.Type.VACATION) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (request.getPlannedSessions() < ActivityGroup.minPlannedSessions(period.getPeriodType())) {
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

    /** 멘멘 구성원은 본래 부문이나 병행 부문 중 하나가 그룹 부문과 같아야 한다. */
    private static void checkTracks(Track track, List<Long> memberIds,
                                    Map<Long, MemberEnrollment> enrollments, Map<Long, Member> members) {
        for (Long id : memberIds) {
            MemberEnrollment enrollment = enrollments.get(id);
            Member member = members.get(enrollment.getMemberId());
            if (member == null) {
                throw new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND);
            }
            if (member.getTrack() != track && enrollment.getParallelTrack() != track) {
                throw new CustomException(ErrorCode.MEMBER_TRACK_MISMATCH);
            }
        }
    }

    /**
     * ADV 팀·멘멘은 한 회원이 반기에 같은 유형 그룹 하나에만 속한다. 등록을 배타 잠금한 뒤의 일반 읽기(READ COMMITTED)라
     * 같은 등록을 배정하는 다른 요청의 커밋까지 본다. 충돌한 회원이 여럿이면 등록 id가 가장 작은 회원 이름을 메시지에 넣는다.
     */
    private void checkNoOtherGroup(ActivityGroup.Kind kind, List<Long> memberIds) {
        List<MembershipOwner> owners = membershipRepository.findSameKind(memberIds, kind);
        if (!owners.isEmpty()) {
            throw CustomException.withMessage(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP,
                    OTHER_GROUP_MESSAGE.formatted(owners.get(0).displayName()));
        }
    }

    /**
     * 그룹 → 소속(등록 id 오름차순) → 그룹장 순서로 넣고 바로 내보낸다. 커밋 때 나는 제약 위반은 전역 처리기에 없어 500이
     * 되므로, 여기서 내보내고 제약 이름으로 409를 고른다.
     */
    private ActivityGroup insert(Long seasonId, GroupCreateRequest request, SortedSet<Long> enrollmentIds,
                                 List<Long> memberIds) {
        try {
            ActivityGroup group = groupRepository.saveAndFlush(ActivityGroup.builder()
                    .activitySeasonId(seasonId).seasonPeriodId(request.getSeasonPeriodId())
                    .groupType(request.getGroupType()).studyKind(request.getStudyKind())
                    .name(request.getName()).track(request.getTrack()).plannedSessions(request.getPlannedSessions())
                    .build());
            Set<Long> memberSet = Set.copyOf(memberIds);
            membershipRepository.saveAllAndFlush(enrollmentIds.stream().filter(memberSet::contains)
                    .map(id -> GroupMembership.builder()
                            .groupId(group.getId()).enrollmentId(id).activitySeasonId(seasonId).build())
                    .toList());
            groupLeaderService.assignFirst(group, request.getLeaderEnrollmentId());
            return group;
        } catch (DataIntegrityViolationException e) {
            String message = Objects.toString(e.getMostSpecificCause().getMessage());
            if (message.contains(UK_LIVE_NAME)) {
                throw new CustomException(ErrorCode.DUPLICATE_GROUP_NAME);
            }
            if (message.contains(UK_MEMBERSHIP)) {
                throw new CustomException(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
            }
            throw e;
        }
    }
}
