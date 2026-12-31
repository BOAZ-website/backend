package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.AccessAction;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Set;

/** HOST 제출(ATT-69·71)이 담당 그룹을 잠그고 담당 그룹 판정을 잠근 값으로 다시 한다. */
@Component
@RequiredArgsConstructor
class LeaderGroupWriteGuard {

    private final GroupWriteGuard groupWriteGuard;
    private final ScopeGuard scopeGuard;

    /**
     * 반기 S → 그룹 X로 잠그고, {@code type} 그룹이며 요청 계정의 담당 그룹인지({@link ScopeGuard#checkGroupLeader}) 본다.
     * 그룹장 교체(ATT-31)도 그룹을 배타 잠금하므로 잠근 뒤의 판정은 최신 그룹장으로 한다. 그룹이 없거나 삭제됐거나 반기가
     * 종료됐으면 다른 그룹이 있는지 알려 주지 않도록 404·409가 아니라 403이다. ADV 팀의 리더 입력 시작 주차는 제출이 주차를 읽은
     * 뒤 {@link ScopeGuard#checkGroupEntry}로 본다.
     */
    GroupWriteGuard.LockedGroup lock(Admin admin, Set<Permission> permissions, Long groupId,
                                     ActivityGroup.GroupType type) {
        GroupWriteGuard.LockedGroup locked;
        try {
            locked = groupWriteGuard.lock(groupId);
        } catch (CustomException e) {
            if (e.getErrorCode() == ErrorCode.GROUP_NOT_FOUND || e.getErrorCode() == ErrorCode.SEASON_ARCHIVED) {
                throw new CustomException(ErrorCode.ACCESS_DENIED);
            }
            throw e;
        }
        if (locked.group().getGroupType() != type) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
        scopeGuard.checkGroupLeader(admin, permissions, locked.group(), locked.season(), AccessAction.WRITE);
        return locked;
    }
}
