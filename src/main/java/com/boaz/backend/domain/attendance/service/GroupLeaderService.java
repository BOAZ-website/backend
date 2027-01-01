package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository.LeaderName;
import com.boaz.backend.domain.admin.service.AccountHolderRule;
import com.boaz.backend.domain.admin.service.HostAccountCleaner;
import com.boaz.backend.domain.attendance.dto.request.GroupLeaderChangeRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupLeaderChangeResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.EnrollmentKey;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.LockedEnrollment;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 그룹장 행 쓰기(ATT-26 최초 지정, ATT-28 해임, ATT-31 교체). 탈퇴·제명 회원은 그룹장이 될 수 없다. 수료기수는 될 수 있다.
 *
 * <p>그룹장을 해임하면(교체·그룹 삭제) 이전 그룹장의 HOST 전용 계정을 {@link HostAccountCleaner}로 정리한다. 활성 계정이
 * 있는 회원을 그룹장으로 넣으면 다음 요청부터 그 그룹의 담당 그룹 권한이 생긴다({@code EffectivePermissions}). 교체
 * ({@link #change})만 자기 트랜잭션을 열고, 나머지는 호출한 쪽 트랜잭션을 쓴다.
 */
@Service
@RequiredArgsConstructor
public class GroupLeaderService {

    static final String UK_CURRENT_LEADER = "uk_current_group_leader";

    private final GroupWriteGuard groupWriteGuard;
    private final MemberRepository memberRepository;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final AdminGroupLeaderRepository leaderRepository;
    private final GroupMembershipRepository membershipRepository;
    private final HostAccountCleaner hostAccountCleaner;
    private final Clock clock;

    /**
     * ATT-31. 현재 그룹장을 해임하고 새 그룹장을 넣은 뒤 version을 1 올린다. 같은 등록을 다시 지정하면 아무것도 바꾸지 않고
     * {@code changed=false}다. 새 그룹장은 이 그룹 구성원이어야 하고(아니면 400), 이전 그룹장은 구성원으로 남는다(출결 담당
     * 결정 2026-12-19). 구성원 여부는 그룹 X와 새 등록 S를 잡은 뒤의 일반 읽기다. 이 그룹의 소속을 바꾸는 배정·해제(ATT-29·30)는
     * 그룹 X에서, 소속을 지우는 등록 취소(ATT-22)는 등록 X에서 이 요청과 줄 선다.
     *
     * <p>잠금 순서는 반기 S → 그룹 X({@link GroupWriteGuard}) → 새 그룹장 회원 S → 새 등록·현재 그룹장 등록 S(id 오름차순)
     * → 현재 그룹장 행 X → 이전 그룹장 계정 X({@link HostAccountCleaner})다. 현재 그룹장 등록도 잠가, 그 등록의 취소(ATT-22)와의 순서를 그룹장 행보다 먼저 등록 단계에서
     * 정한다. {@link GroupWriteGuard}가 요구하는 대로 READ COMMITTED로 실행한다. 격리 수준은 새 트랜잭션에서만 적용되므로
     * 다른 트랜잭션 안에서 부르지 않는다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GroupLeaderChangeResponse change(Long groupId, GroupLeaderChangeRequest request) {
        ActivityGroup group = groupWriteGuard.lock(groupId, request.getVersion());
        Long enrollmentId = request.getEnrollmentId();
        LeaderName current = leaderRepository.findCurrentLeaderNames(List.of(groupId)).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("현재 그룹장이 없는 그룹: " + groupId));
        if (current.getEnrollmentId().equals(enrollmentId)) {
            return new GroupLeaderChangeResponse(groupId, toLeader(current), null, false, false, group.getVersion());
        }
        // 잠그기 전에는 값만 읽는다. 다른 준비 반기의 등록은 그 반기 삭제(ATT-83)로 잠그기 전에 지워질 수 있어, 잠근
        // 결과에 없으면 404로 본다.
        EnrollmentKey key = enrollmentRepository.findKeysByIdIn(List.of(enrollmentId)).stream().findFirst()
                .orElseThrow(() -> new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND));
        Member leader = memberRepository.findAllLiveByIdInForShare(List.of(key.getMemberId())).stream().findFirst()
                .orElse(null);
        Map<Long, LockedEnrollment> locked = enrollmentRepository
                .lockForShareByIdIn(new TreeSet<>(List.of(enrollmentId, current.getEnrollmentId()))).stream()
                .collect(Collectors.toMap(LockedEnrollment::getId, Function.identity()));
        LockedEnrollment target = locked.get(enrollmentId);
        if (target == null || target.isCancelled() || leader == null) {
            throw new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND);
        }
        if (!target.getActivitySeasonId().equals(group.getActivitySeasonId())) {
            throw new CustomException(ErrorCode.ENROLLMENT_SEASON_MISMATCH);
        }
        if (!membershipRepository.existsByGroupIdAndEnrollmentId(groupId, enrollmentId)) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        checkEligible(leader);

        AdminGroupLeader previous = leaderRepository.lockCurrentByGroupId(groupId)
                .orElseThrow(() -> new IllegalStateException("현재 그룹장이 없는 그룹: " + groupId));
        previous.revoke(LocalDateTime.now(clock));
        try {
            // 해임 UPDATE를 먼저 내보낸다. 새 행 INSERT가 먼저 나가면 current_group_id가 겹쳐 늘 UNIQUE 위반이다.
            leaderRepository.flush();
            assign(group, enrollmentId);
        } catch (DataIntegrityViolationException e) {
            if (Objects.toString(e.getMostSpecificCause().getMessage()).contains(UK_CURRENT_LEADER)) {
                throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            }
            throw e;
        }
        boolean accountRemoved = hostAccountCleaner.cleanupAfterRevoke(current.getMemberId(), groupId);
        groupWriteGuard.bumpVersion(group);
        return new GroupLeaderChangeResponse(groupId,
                new GroupResponse.Leader(enrollmentId, leader.getId(), leader.getName(), leader.getNameSuffix()),
                toLeader(current), accountRemoved, true, group.getVersion());
    }

    /** 호출하는 쪽이 그룹장 회원을 공유 잠금으로 읽어 넘긴다. HOST 계정 발급(ATT-81)과 같은 조건이다. */
    void checkEligible(Member leader) {
        AccountHolderRule.GROUP_LEADER.check(leader);
    }

    /**
     * 그룹장 행을 넣고 바로 내보낸다(ATT-26 첫 그룹장, ATT-31 새 그룹장). 제약 위반은 호출하는 쪽이 잡는다. 그룹장 회원과
     * 등록은 호출하는 쪽이 먼저 잠근다.
     */
    void assign(ActivityGroup group, Long enrollmentId) {
        leaderRepository.saveAndFlush(AdminGroupLeader.builder()
                .groupId(group.getId()).enrollmentId(enrollmentId).activitySeasonId(group.getActivitySeasonId())
                .assignedAt(LocalDateTime.now(clock))
                .build());
    }

    /**
     * 그룹 삭제(ATT-28)에서 현재 그룹장을 해임한다. 행은 남겨 이력을 보존한다. 호출하는 쪽이 그룹 행을 먼저 배타 잠금한다.
     * 그룹장 회원에게 맡은 그룹이 남지 않으면 HOST 전용 계정을 정리한다({@link HostAccountCleaner}). 잠금은 현재 그룹장 행 X
     * → 계정 X 순서다. 그룹장 등록은 값만 읽는다.
     */
    void revokeOnDelete(Long groupId) {
        leaderRepository.lockCurrentByGroupId(groupId).ifPresent(leader -> {
            leader.revoke(LocalDateTime.now(clock));
            Long memberId = enrollmentRepository.findKeysByIdIn(List.of(leader.getEnrollmentId())).stream()
                    .findFirst().map(EnrollmentKey::getMemberId)
                    .orElseThrow(() -> new IllegalStateException("그룹장 등록이 없음: " + leader.getEnrollmentId()));
            hostAccountCleaner.cleanupAfterRevoke(memberId, groupId);
        });
    }

    private static GroupResponse.Leader toLeader(LeaderName leader) {
        return new GroupResponse.Leader(leader.getEnrollmentId(), leader.getMemberId(), leader.getName(),
                leader.getNameSuffix());
    }
}
