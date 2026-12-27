package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * HOST 담당 그룹 판정(ATT-67~69). 요청 계정이 지금 그룹장인 그룹만 담당 그룹이다. ACTIVE 반기의 삭제되지 않은 그룹만 본다.
 *
 * <p>담당 그룹 공통 판정({@code ScopeGuard} 축 ②)은 #285에서 만든다. 그 판정이 생기면 호출하는 쪽을 그쪽으로 옮긴다.
 */
@Component
@RequiredArgsConstructor
class LeaderGroupAccess {

    private final AdminGroupLeaderRepository leaderRepository;

    /** 요청 계정의 담당 그룹. 겸임이면 여러 개다. */
    List<ActivityGroup> currentGroups(Long adminId) {
        return leaderRepository.findCurrentGroupsByAdminId(adminId);
    }

    /**
     * 요청 계정이 지금 그룹장인 ADV 팀. 아니면 403이다. 다른 그룹이 있는지 알려 주지 않도록, 없는 그룹·삭제된 그룹·ACTIVE가 아닌
     * 반기의 그룹·스터디도 모두 403이다.
     */
    ActivityGroup advTeam(Long adminId, Long groupId) {
        return currentGroups(adminId).stream()
                .filter(group -> group.getId().equals(groupId))
                .filter(group -> group.getGroupType() == ActivityGroup.GroupType.ADV_TEAM)
                .findFirst()
                .orElseThrow(() -> new CustomException(ErrorCode.ACCESS_DENIED));
    }
}
