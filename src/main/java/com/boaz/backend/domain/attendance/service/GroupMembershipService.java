package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.attendance.dto.request.GroupMembershipRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupMembershipResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.MembershipOwner;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.EnrollmentKey;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 구성원 배정·해제(ATT-29·30)와, 그룹 생성(ATT-26)도 쓰는 소속 검사(ADV 팀·멘멘은 반기에 같은 유형 그룹 하나. ADV 병행
 * 회원만 두 팀, 멘멘 부문).
 *
 * <p>잠금 순서는 반기 S → 그룹 X({@link GroupWriteGuard}) → 멘멘이면 회원 S → 등록 X다. 해제는 등록을 S로 잠근다.
 * {@code assign}·{@code release}는 READ COMMITTED로 실행한다. 배정은 소속을 그룹·등록을 배타 잠금한 뒤의 일반 읽기로
 * 판정하므로 잠금을 기다리는 동안 커밋된 소속까지 봐야 하고, 해제는 지운 행 수로 판정한다. 격리 수준은 새 트랜잭션에서만 적용되므로 두 메서드는 다른 트랜잭션 안에서
 * 부르지 않는다. 두 검사 메서드({@code checkTrack}·{@code checkNoOtherGroup})는 호출하는 쪽이 READ COMMITTED로 등록을
 * 배타 잠금한 뒤 부른다.
 */
@Service
@RequiredArgsConstructor
public class GroupMembershipService {

    static final String UK_MEMBERSHIP = "uk_group_membership_group_enrollment";
    static final String OTHER_GROUP_MESSAGE = "%s 회원은 이미 같은 종류의 다른 그룹에 속해 있습니다.";
    static final String THIS_GROUP_MESSAGE = "%s 회원은 이미 이 그룹의 구성원입니다.";

    static final String IN_PENDING_SUBMISSION = "승인 대기 중인 제출에 포함된 회원입니다. 먼저 검토해 주세요.";
    static final String PENDING_ON_ASSIGN = "승인 대기 중인 제출이 있어 구성원을 추가할 수 없습니다. 먼저 검토해 주세요.";

    private final GroupWriteGuard groupWriteGuard;
    private final MemberRepository memberRepository;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final GroupMembershipRepository membershipRepository;
    private final SubmissionItemRepository submissionItemRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final AdminGroupLeaderRepository leaderRepository;
    private final GroupAssembler groupAssembler;
    private final Clock clock;

    /**
     * ATT-29. 한 명을 오늘({@link Clock}, Asia/Seoul) 배정한 것으로 저장하고 version을 1 올린다. 판정 순서는 이 그룹
     * 구성원 409가 다른 그룹 소속 409보다 먼저다.
     *
     * <p>그룹에 승인 대기 제출이 있으면 409 {@code GROUP_HAS_PENDING_SUBMISSIONS}(배정 문구)로 거부한다. 새 구성원은 그 제출에 없어
     * 승인해도 그 칸이 비기 때문이다(출결 담당 결정 2026-12-27). 제출(ATT-69)과 승인(ATT-46)도 그룹을 먼저 배타 잠금하므로 그룹 잠금
     * 뒤의 일반 읽기(READ COMMITTED)로 본다. 판정은 version 409 뒤, 등록 판정 앞이다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GroupMembershipResponse assign(Long groupId, GroupMembershipRequest request) {
        ActivityGroup group = groupWriteGuard.lock(groupId, request.getVersion());
        if (submissionRepository.existsByGroupIdAndStatus(groupId, AttendanceSubmission.Status.PENDING)) {
            throw CustomException.withMessage(ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS, PENDING_ON_ASSIGN);
        }
        ActivityGroup.Kind kind = group.kind();
        Long enrollmentId = request.getEnrollmentId();
        // 잠그기 전에는 값만 읽는다. 엔티티를 올리면 뒤의 잠금 읽기가 그 옛 엔티티를 돌려준다.
        EnrollmentKey key = enrollmentRepository.findKeysByIdIn(List.of(enrollmentId)).stream().findFirst()
                .orElseThrow(() -> new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND));
        Member member = kind == ActivityGroup.Kind.MENMEN
                ? memberRepository.findAllLiveByIdInForShare(List.of(key.getMemberId())).stream().findFirst()
                .orElse(null)
                : null;
        MemberEnrollment enrollment = enrollmentRepository.lockForUpdateByIdIn(List.of(enrollmentId)).stream()
                .findFirst()
                .filter(e -> !e.isCancelled())
                .orElseThrow(() -> new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND));
        if (kind == ActivityGroup.Kind.MENMEN && member == null) {
            throw new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND);
        }
        if (!enrollment.getActivitySeasonId().equals(group.getActivitySeasonId())) {
            throw new CustomException(ErrorCode.ENROLLMENT_SEASON_MISMATCH);
        }
        checkAssignable(kind, enrollment);
        if (kind == ActivityGroup.Kind.MENMEN) {
            checkTrack(group.getTrack(), enrollment, member);
        }
        // 충돌 문구의 이름은 INSERT 전에 읽는다. 제약 위반으로 실패한 flush 뒤에는 세션을 다시 쓰지 않는다.
        CustomException alreadyInThisGroup = alreadyInThisGroup(key.getMemberId());
        if (membershipRepository.existsByGroupIdAndEnrollmentId(groupId, enrollmentId)) {
            throw alreadyInThisGroup;
        }
        if (kind.isExclusive()) {
            checkNoOtherGroup(kind, group.getTrack(), List.of(enrollment));
        }
        try {
            membershipRepository.saveAndFlush(GroupMembership.builder()
                    .groupId(groupId).enrollmentId(enrollmentId).activitySeasonId(group.getActivitySeasonId())
                    .assignedOn(LocalDate.now(clock))
                    .build());
        } catch (DataIntegrityViolationException e) {
            if (Objects.toString(e.getMostSpecificCause().getMessage()).contains(UK_MEMBERSHIP)) {
                throw alreadyInThisGroup;
            }
            throw e;
        }
        groupWriteGuard.bumpVersion(group);
        return groupAssembler.toMemberships(group);
    }

    /**
     * ATT-30. 한 명을 해제하고 version을 1 올린다. 이 그룹 구성원이 아니면 400이다. 스터디 구성원이 2명 미만이 돼도
     * 막지 않는다. 이 그룹의 승인 대기 제출에 들어 있는 회원은 409 {@code GROUP_HAS_PENDING_SUBMISSIONS}로 거부한다.
     * 해제하면 승인할 때의 구성원 검사가 깨진다. 제출을 쓰는 쪽도 그룹을 먼저 배타 잠금하므로 일반 읽기로 본다.
     *
     * <p>현재 그룹장은 409 {@code GROUP_LEADER_NOT_REMOVABLE}로 거부한다. 그룹장은 구성원 중에서 고르므로, 빼려면 그룹장을
     * 먼저 바꾼다(출결 담당 결정 2026-12-19). 그룹장을 바꾸는 쓰기(ATT-28·31)는 모두 이 그룹 행을 배타 잠금하므로, 그룹 잠금
     * 뒤의 일반 읽기(READ COMMITTED)는 마지막으로 커밋된 그룹장을 본다. 같은 그룹 version을 받은 교체(ATT-31)와 해제가
     * 겹치면 뒤에 잠금을 얻은 쪽이 version 409로 끝난다.
     *
     * <p>소속 행을 지우기 전에 대상 등록을 공유 잠금한다. 등록 취소(ATT-22)는 등록 X를 잡고 같은 소속 행을
     * {@code enrollment_id} 인덱스로 지우는데, 해제는 (group_id, enrollment_id) UNIQUE 인덱스로 지워 두 DELETE가 보조
     * 인덱스와 클러스터 레코드를 반대 순서로 잠근다. 등록에서 먼저 줄 세우지 않으면 교착된다(두 DELETE 직전에 만나게 한
     * 실험에서 15번 중 15번. ATT-30 TC-009는 등록 잠금으로 줄 서는지만 확인한다). 잠금 결과는 줄 세우기에만 쓴다.
     * READ COMMITTED라 없는 등록 id를 잠금 읽기해도 갭 잠금은 걸리지 않는다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GroupMembershipResponse release(Long groupId, GroupMembershipRequest request) {
        ActivityGroup group = groupWriteGuard.lock(groupId, request.getVersion());
        if (leaderRepository.findCurrentLeaderNames(List.of(groupId)).stream()
                .anyMatch(leader -> leader.getEnrollmentId().equals(request.getEnrollmentId()))) {
            throw new CustomException(ErrorCode.GROUP_LEADER_NOT_REMOVABLE);
        }
        if (submissionItemRepository.existsInGroup(groupId, request.getEnrollmentId(),
                AttendanceSubmission.Status.PENDING)) {
            throw CustomException.withMessage(ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS, IN_PENDING_SUBMISSION);
        }
        enrollmentRepository.lockForShareByIdIn(List.of(request.getEnrollmentId()));
        if (membershipRepository.deleteMember(groupId, request.getEnrollmentId()) == 0) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        groupWriteGuard.bumpVersion(group);
        return groupAssembler.toMemberships(group);
    }

    /**
     * 배정 자격. 멘멘에는 {@code menmen_joined=false}인 등록을, ADV 팀에는 {@code season_role}이 ADV가 아닌 등록을 넣지
     * 못한다(400). 그룹장도 구성원이라 함께 본다. 소속된 뒤 값을 바꾸는 반대 방향(ATT-21)은 409 {@code ENROLLMENT_IN_USE}로
     * 막는다. 잠근 등록의 값으로 판정하므로 ATT-21 수정과 겹쳐도 등록 잠금 순서대로 처리된다(출결 담당 결정 2026-12-20).
     */
    static void checkAssignable(ActivityGroup.Kind kind, MemberEnrollment enrollment) {
        boolean assignable = switch (kind) {
            case MENMEN -> !Boolean.FALSE.equals(enrollment.getMenmenJoined());
            case ADV_TEAM -> enrollment.getSeasonRole() == MemberEnrollment.SeasonRole.ADV;
            case GENERAL -> true;
        };
        if (!assignable) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    /** 멘멘 구성원은 본래 부문이나 병행 부문 중 하나가 그룹 부문과 같아야 한다. 삭제된 회원의 등록은 찾을 수 없는 것으로 본다. */
    static void checkTrack(Track track, MemberEnrollment enrollment, Member member) {
        if (member == null) {
            throw new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND);
        }
        if (member.getTrack() != track && enrollment.getParallelTrack() != track) {
            throw new CustomException(ErrorCode.MEMBER_TRACK_MISMATCH);
        }
    }

    /**
     * ADV 팀·멘멘은 한 회원이 반기에 같은 유형 그룹 하나에만 속한다. ADV 병행 회원만 예외로 두 팀까지 속한다
     * ({@link #canJoinAdvTeam}). 등록을 배타 잠금한 뒤의 일반 읽기(READ COMMITTED)라
     * 같은 등록을 배정하는 다른 요청의 커밋까지 본다. 충돌한 회원이 여럿이면 등록 id가 가장 작은 회원 이름을 메시지에 넣는다.
     */
    void checkNoOtherGroup(ActivityGroup.Kind kind, Track track, Collection<MemberEnrollment> enrollments) {
        Map<Long, List<Track>> otherTracks = membershipRepository
                .findSameKind(enrollments.stream().map(MemberEnrollment::getId).toList(), kind).stream()
                .collect(Collectors.groupingBy(MembershipOwner::getEnrollmentId,
                        Collectors.mapping(MembershipOwner::getTrack, Collectors.toList())));
        enrollments.stream()
                .filter(enrollment -> {
                    List<Track> others = otherTracks.getOrDefault(enrollment.getId(), List.of());
                    return kind == ActivityGroup.Kind.ADV_TEAM ? !canJoinAdvTeam(enrollment, track, others)
                            : !others.isEmpty();
                })
                .min(Comparator.comparing(MemberEnrollment::getId))
                .ifPresent(conflict -> {
                    throw duplicateMembership(conflict.getMemberId(), OTHER_GROUP_MESSAGE);
                });
    }

    /**
     * ADV 팀에 들어갈 수 있는지. 병행 부문이 있는 등록은 두 팀까지 속하고, 두 팀 가운데 하나만 병행 부문이어야 한다. 나머지
     * 한 팀이 회원의 본래 부문인지는 보지 않는다(한 팀만 속할 때와 같다). 병행을 포기한 등록은 다른 팀이 없어도 병행 부문
     * 팀에 새로 넣지 않는다(출결 담당 결정 2026-12-22).
     *
     * @param track       들어갈 팀의 부문
     * @param otherTracks 이미 속한 살아 있는 ADV 팀들의 부문
     */
    private static boolean canJoinAdvTeam(MemberEnrollment enrollment, Track track, List<Track> otherTracks) {
        Track parallelTrack = enrollment.getParallelTrack();
        if (enrollment.getParallelQuitOn() != null && track == parallelTrack) {
            return false;
        }
        if (otherTracks.isEmpty()) {
            return true;
        }
        return parallelTrack != null && otherTracks.size() == 1
                && (track == parallelTrack) != (otherTracks.get(0) == parallelTrack);
    }

    /**
     * ATT-27에서 ADV 팀 부문을 바꾸기 전에 구성원 등록을 X로 잠근다. 호출하는 쪽이 READ COMMITTED로 그룹을 X로 잠근 뒤, 기록을
     * 잠그기 전에 부른다(잠금 순서 그룹 → 등록 → 기록). 같은 회원을 다른 팀에 배정하거나(ATT-29) 다른 팀의 부문을 바꾸는 요청과
     * 등록 잠금에서 차례가 정해지므로, 잠근 뒤 읽는 다른 팀 소속은 커밋된 최신 값이다.
     */
    List<MemberEnrollment> lockAdvMembers(Long groupId) {
        List<Long> enrollmentIds = membershipRepository.findMembers(groupId).stream()
                .map(GroupMembershipRepository.MemberRow::getEnrollmentId).toList();
        return enrollmentIds.isEmpty() ? List.of() : enrollmentRepository.lockForUpdateByIdIn(enrollmentIds);
    }

    /**
     * ATT-27: ADV 팀 부문을 {@code track}으로 바꿔도 구성원마다 배정 규칙({@link #canJoinAdvTeam})이 지켜지는지. 이 팀을 뺀
     * 살아 있는 ADV 팀 소속으로 새 부문에 다시 배정하는 것처럼 본다. 병행 회원의 두 팀이 둘 다 병행 부문이 되거나 둘 다 아니게
     * 되면, 또는 병행을 포기한 회원의 팀이 병행 부문이 되면 409 {@code DUPLICATE_GROUP_MEMBERSHIP}이다. {@link #lockAdvMembers}로
     * 잠근 등록을 넘긴다. 구성원 목록을 읽은 뒤 등록을 잠그기 전에 등록 취소(ATT-22)가 커밋되면 취소된 등록도 넘어온다. 취소는
     * 그 등록의 소속을 함께 지우므로 이미 구성원이 아니어서 보지 않는다.
     */
    void checkAdvTrackChange(Long groupId, Track track, List<MemberEnrollment> lockedMembers) {
        List<MemberEnrollment> members = lockedMembers.stream().filter(e -> !e.isCancelled()).toList();
        if (members.isEmpty()) {
            return;
        }
        Map<Long, List<Track>> otherTracks = membershipRepository
                .findLiveGroupsOf(members.stream().map(MemberEnrollment::getId).toList()).stream()
                .filter(g -> g.getGroupType() == ActivityGroup.GroupType.ADV_TEAM && !g.getGroupId().equals(groupId))
                .collect(Collectors.groupingBy(GroupMembershipRepository.EnrollmentGroup::getEnrollmentId,
                        Collectors.mapping(GroupMembershipRepository.EnrollmentGroup::getTrack, Collectors.toList())));
        members.stream()
                .filter(e -> !canJoinAdvTeam(e, track, otherTracks.getOrDefault(e.getId(), List.of())))
                .min(Comparator.comparing(MemberEnrollment::getId))
                .ifPresent(conflict -> {
                    throw duplicateMembership(conflict.getMemberId(), OTHER_GROUP_MESSAGE);
                });
    }

    private CustomException alreadyInThisGroup(Long memberId) {
        return duplicateMembership(memberId, THIS_GROUP_MESSAGE);
    }

    private CustomException duplicateMembership(Long memberId, String message) {
        return memberRepository.findById(memberId)
                .map(m -> CustomException.withMessage(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP,
                        message.formatted(m.getDisplayName())))
                .orElseGet(() -> new CustomException(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP));
    }
}
