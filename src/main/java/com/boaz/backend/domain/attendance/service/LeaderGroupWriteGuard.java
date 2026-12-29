package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** HOST 제출(ATT-69·71)이 담당 그룹을 잠그고 권한을 잠근 값으로 다시 본다. */
@Component
@RequiredArgsConstructor
class LeaderGroupWriteGuard {

    private final GroupWriteGuard groupWriteGuard;
    private final LeaderGroupAccess leaderGroupAccess;

    /**
     * 반기 S → 그룹 X로 잠그고, 진행 중인 반기의 {@code type} 그룹이며 요청 계정이 지금 그룹장인지 본다. 그룹이 없거나 삭제됐거나
     * 반기가 종료됐으면 다른 그룹이 있는지 알려 주지 않도록 404·409가 아니라 403이다.
     */
    GroupWriteGuard.LockedGroup lock(Long adminId, Long groupId, ActivityGroup.GroupType type) {
        GroupWriteGuard.LockedGroup locked;
        try {
            locked = groupWriteGuard.lock(groupId);
        } catch (CustomException e) {
            if (e.getErrorCode() == ErrorCode.GROUP_NOT_FOUND || e.getErrorCode() == ErrorCode.SEASON_ARCHIVED) {
                throw new CustomException(ErrorCode.ACCESS_DENIED);
            }
            throw e;
        }
        if (locked.season().getStatus() != ActivitySeason.Status.ACTIVE || locked.group().getGroupType() != type
                || !leaderGroupAccess.isCurrentLeader(adminId, groupId)) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
        return locked;
    }
}
