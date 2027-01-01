package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.AccessAction;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * HOST 담당 그룹(ATT-67~69). 담당 그룹 판정(현재 그룹장, 반기 ACTIVE, 삭제 안 됨, 담당 그룹 권한)은
 * {@link ScopeGuard#checkGroupEntry}가 한다. 여기서는 판정에 넘길 그룹·반기를 찾고, 다른 그룹이 있는지 알려 주지 않도록 없는
 * 그룹·다른 종류 그룹도 403으로 바꾼다.
 */
@Component
@RequiredArgsConstructor
class LeaderGroupAccess {

    private final AdminGroupLeaderRepository leaderRepository;
    private final ActivityGroupRepository groupRepository;
    private final ActivitySeasonRepository seasonRepository;
    private final ScopeGuard scopeGuard;

    /**
     * 요청 계정의 담당 그룹(ATT-67). 겸임이면 여러 개다. 유효 권한의 리더십 파생과 같은 조회다(ACTIVE 반기의 삭제되지 않은 그룹).
     */
    List<ActivityGroup> currentGroups(Long adminId) {
        return leaderRepository.findCurrentGroupsByAdminId(adminId);
    }

    /**
     * 요청 계정이 지금 그룹장인 ADV 팀(ATT-68 조회는 {@link AccessAction#READ}, ATT-69 제출의 사전 검사는
     * {@link AccessAction#WRITE}). 아니면 403이다. 없는 그룹·스터디도 403이다. 주차를 알기 전의 판정이라
     * {@link ScopeGuard#checkGroupLeader}로 보고, 제출은 주차를 읽은 뒤 {@link ScopeGuard#checkGroupEntry}로 리더 입력 시작
     * 주차까지 본다({@code AdvLeaderSubmissionWriter}).
     */
    ActivityGroup advTeam(Admin admin, Set<Permission> permissions, Long groupId, AccessAction action) {
        ActivityGroup team = groupRepository.findById(groupId)
                .filter(group -> group.getGroupType() == ActivityGroup.GroupType.ADV_TEAM)
                .orElseThrow(() -> new CustomException(ErrorCode.ACCESS_DENIED));
        ActivitySeason season = seasonRepository.findById(team.getActivitySeasonId())
                .orElseThrow(() -> new CustomException(ErrorCode.ACCESS_DENIED));
        scopeGuard.checkGroupLeader(admin, permissions, team, season, action);
        return team;
    }

    /**
     * 잠근 그룹·반기로 담당 ADV 팀인지 본다(ATT-69 저장). 그룹장 교체(ATT-31)도 그룹을 배타 잠금하므로 잠근 뒤의 판정은 최신
     * 그룹장으로 한다. 리더 입력 시작 주차는 주차를 읽은 뒤 본다.
     */
    void checkLockedAdvTeam(Admin admin, Set<Permission> permissions, GroupWriteGuard.LockedGroup locked) {
        if (locked.group().getGroupType() != ActivityGroup.GroupType.ADV_TEAM) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
        scopeGuard.checkGroupLeader(admin, permissions, locked.group(), locked.season(), AccessAction.WRITE);
    }

    /** 요청 계정이 지금 그룹장인 스터디(ATT-70·71). 아니면 {@link #advTeam}과 같은 이유로 모두 403이다. */
    ActivityGroup study(Long adminId, Long groupId) {
        return currentGroups(adminId).stream()
                .filter(group -> group.getId().equals(groupId))
                .filter(group -> group.getGroupType() == ActivityGroup.GroupType.STUDY)
                .findFirst()
                .orElseThrow(() -> new CustomException(ErrorCode.ACCESS_DENIED));
    }

    /** 요청 계정이 그룹의 현재 그룹장인지. 스터디 제출(ATT-71)이 그룹을 배타 잠금한 뒤 다시 본다. */
    boolean isCurrentLeader(Long adminId, Long groupId) {
        return leaderRepository.findCurrentLeader(groupId)
                .map(AdminGroupLeaderRepository.CurrentGroupLeader::getAdminId)
                .filter(adminId::equals)
                .isPresent();
    }
}
