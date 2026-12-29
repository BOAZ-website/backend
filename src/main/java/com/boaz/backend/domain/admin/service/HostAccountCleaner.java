package com.boaz.backend.domain.admin.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.domain.auth.repository.RefreshTokenRepository;
import com.boaz.backend.global.common.enums.AccountType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * HOST 전용 계정을 서버가 정리한다(HOST 설계 3.4). 운영지원팀이 직접 지우는 경로는 없다. 운영진 계정(MASTER·SUPER·TEAM)은
 * 그룹장을 그만두거나 반기가 끝나도 유지한다. 지울 때는 계정 삭제(ADMIN-05)처럼 {@code deleted_at}을 기록하고 그 계정의
 * refresh token을 지운다. 다음 요청부터 인증이 실패한다.
 *
 * <ul>
 *   <li>그룹장 교체(ATT-31)·그룹 삭제(ATT-28): 해임한 뒤 {@link #cleanupAfterRevoke}. 맡은 그룹이 남지 않은 계정만 지운다.
 *       유지 조건은 {@link AdminGroupLeaderRepository#existsAccountKeepingGroup}이다</li>
 *   <li>반기 종료(ATT-11): 반기를 ARCHIVED로 바꾼 뒤 {@link #cleanupHostAccounts}. 남은 그룹과 관계없이 HOST 계정을 모두
 *       지운다. 호출 연결은 반기 종료 이슈에서 한다</li>
 * </ul>
 *
 * <p>잠금은 전역 순서의 마지막인 {@code admin} 행이다. 같은 회원이 맡은 두 그룹에서 해임이 동시에 일어나면 둘 다 상대 그룹을
 * "남은 그룹"으로 보고 계정을 남길 수 있어(쓰기 스큐), 유지 판정 전에 계정 행을 배타 잠금해 줄 세운다. 유지 판정은 잠근 뒤의
 * 일반 읽기라 부르는 트랜잭션은 READ COMMITTED여야 한다. 없는 행에는 잠금 읽기를 하지 않도록 계정 id를 먼저 값으로 찾는다.
 */
@Component
@RequiredArgsConstructor
public class HostAccountCleaner {

    private final AdminRepository adminRepository;
    private final AdminGroupLeaderRepository leaderRepository;
    private final ActivitySeasonRepository seasonRepository;
    private final RefreshTokenRepository refreshTokenRepository;

    /**
     * 해임한 그룹장의 HOST 전용 계정을 정리한다. 호출하는 쪽은 그룹 행과 현재 그룹장 행을 먼저 잠그고 해임을 기록한다.
     *
     * @param memberId        해임한 그룹장 회원
     * @param revokedGroupId  해임한 그룹. 남은 그룹을 셀 때 뺀다
     * @return 계정을 지웠으면 true(ATT-31 {@code previous_leader_account_removed})
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean cleanupAfterRevoke(Long memberId, Long revokedGroupId) {
        return adminRepository.findLiveIdByMemberId(memberId)
                .map(adminId -> retire(adminId, revokedGroupId))
                .orElse(false);
    }

    /**
     * 반기 종료 정리(ATT-11). 삭제되지 않은 HOST 계정을 모두 지운다. 다음 반기(DRAFT) 그룹장이어도, 그 반기에 그룹장 행이 없는
     * 계정이어도 지운다(ATT-11 2026-11-15 결정, #285 오너 결정 2026-12-29). 다음 반기 그룹장은 그 반기가 ACTIVE가 된 뒤 HOST
     * 계정 발급(ATT-81)으로 새 계정을 받는다. 계정 행은 id 오름차순으로 하나씩 잠근다.
     *
     * <p>호출하는 쪽은 반기 행을 배타 잠금하고 ARCHIVED로 바꾼 뒤 같은 트랜잭션에서 부른다. HOST 계정 발급(ATT-81)은 ACTIVE
     * 반기를 공유 잠금한 뒤에만 되므로, 반기를 배타 잠금한 뒤에는 새 HOST 계정이 생기지 않는다.
     *
     * <p><b>호출 조건.</b> 지울 계정은 일반 읽기로 고른다. 그래서 반기 종료 트랜잭션은 READ COMMITTED이거나, 반기
     * {@code FOR UPDATE}가 그 트랜잭션의 첫 읽기여야 한다. REPEATABLE READ에서 반기를 잠그기 전에 다른 읽기를 하면 그 시점
     * 스냅숏이 고정되어, 잠금을 기다리는 사이 커밋된 HOST 계정 발급을 보지 못하고 그 계정을 남긴다.
     *
     * @param seasonId 종료한 반기. ARCHIVED가 아니면 호출 순서가 틀린 것이라 {@link IllegalStateException}
     * @return 지운 계정 수(ATT-11 {@code removed_host_account_count})
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int cleanupHostAccounts(Long seasonId) {
        ActivitySeason season = seasonRepository.findById(seasonId)
                .orElseThrow(() -> new IllegalStateException("반기가 없음: " + seasonId));
        if (season.getStatus() != ActivitySeason.Status.ARCHIVED) {
            throw new IllegalStateException("종료하지 않은 반기: " + seasonId + " " + season.getStatus());
        }
        int removed = 0;
        for (Long adminId : adminRepository.findLiveIdsByRole(Admin.Role.HOST)) {
            Admin admin = adminRepository.findLiveByIdForUpdate(adminId).orElse(null);
            if (admin != null && !admin.isOperator()) {
                softDelete(admin);
                removed++;
            }
        }
        return removed;
    }

    /** 운영진 계정이거나 맡은 그룹이 남았으면 그대로 둔다. */
    private boolean retire(Long adminId, Long excludedGroupId) {
        Admin admin = adminRepository.findLiveByIdForUpdate(adminId).orElse(null);
        if (admin == null || admin.isOperator()
                || leaderRepository.existsAccountKeepingGroup(admin.getMemberId(), excludedGroupId)) {
            return false;
        }
        softDelete(admin);
        return true;
    }

    private void softDelete(Admin admin) {
        admin.softDelete();
        refreshTokenRepository.deleteByAccountTypeAndAccountId(AccountType.ADMIN, admin.getId());
    }
}
