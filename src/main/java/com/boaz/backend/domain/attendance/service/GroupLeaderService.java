package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 그룹장 행 쓰기(ATT-26 최초 지정, ATT-28 해임). 탈퇴·제명 회원은 그룹장이 될 수 없다. 수료기수는 될 수 있다.
 *
 * <p>HOST 전용 계정 정리는 부르지 않는다(#285가 연결). 트랜잭션은 호출한 쪽 것을 쓴다.
 */
@Component
@RequiredArgsConstructor
class GroupLeaderService {

    private final AdminGroupLeaderRepository leaderRepository;
    private final Clock clock;

    /** 호출하는 쪽이 그룹장 회원을 공유 잠금으로 읽어 넘긴다. */
    void checkEligible(Member leader) {
        if (leader.getStatus() == Member.Status.WITHDRAWN) {
            throw new CustomException(ErrorCode.MEMBER_WITHDRAWN);
        }
        if (leader.getStatus() == Member.Status.EXPELLED) {
            throw new CustomException(ErrorCode.MEMBER_EXPELLED);
        }
    }

    /**
     * 새 그룹의 첫 그룹장을 넣고 바로 내보낸다. 제약 위반은 호출하는 쪽이 잡는다. 그룹장 회원과 등록은 호출하는 쪽이
     * 먼저 잠근다.
     */
    void assignFirst(ActivityGroup group, Long enrollmentId) {
        leaderRepository.saveAndFlush(AdminGroupLeader.builder()
                .groupId(group.getId()).enrollmentId(enrollmentId).activitySeasonId(group.getActivitySeasonId())
                .assignedAt(LocalDateTime.now(clock))
                .build());
    }

    /**
     * 그룹 삭제(ATT-28)에서 현재 그룹장을 해임한다. 행은 남겨 이력을 보존한다. 호출하는 쪽이 그룹 행을 먼저 배타 잠금한다.
     * 그룹장 회원의 HOST 전용 계정은 정리하지 않는다(#285).
     */
    void revokeOnDelete(Long groupId) {
        leaderRepository.lockCurrentByGroupId(groupId)
                .ifPresent(leader -> leader.revoke(LocalDateTime.now(clock)));
    }
}
