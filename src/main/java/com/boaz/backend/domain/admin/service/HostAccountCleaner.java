package com.boaz.backend.domain.admin.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.auth.repository.RefreshTokenRepository;
import com.boaz.backend.global.common.enums.AccountType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 맡은 그룹이 없는 HOST 전용 계정을 서버가 정리한다(HOST 설계 3.4). 운영지원팀이 직접 지우는 경로는 없다.
 *
 * <ul>
 *   <li>그룹장 교체(ATT-31)·그룹 삭제(ATT-28): 해임한 뒤 {@link #cleanupAfterRevoke}</li>
 *   <li>반기 종료(ATT-11): 반기를 ARCHIVED로 바꾼 뒤 {@link #cleanupHostAccounts}. 호출 연결은 반기 종료 이슈에서 한다</li>
 * </ul>
 *
 * <p>계정을 유지하는 조건은 {@link AdminGroupLeaderRepository#existsAccountKeepingGroup}이다. 운영진 계정(MASTER·SUPER·TEAM)은
 * 그룹장을 그만둬도 유지한다. 지울 때는 계정 삭제(ADMIN-05)처럼 {@code deleted_at}을 기록하고 그 계정의 refresh token을
 * 지운다. 다음 요청부터 인증이 실패한다.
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
                .map(adminId -> retireIfIdle(adminId, revokedGroupId))
                .orElse(false);
    }

    /**
     * 반기 종료 정리. 그 반기에 그룹장 행이 있는 회원의 HOST 계정 중 남은 그룹이 없는 것을 모두 지운다. 다음 반기(DRAFT)에
     * 미리 지정된 그룹장은 남은 그룹이 있어 유지한다. 호출하는 쪽은 반기 행을 배타 잠금하고 ARCHIVED로 바꾼 뒤 부른다.
     * 계정 행은 id 오름차순으로 잠근다.
     *
     * @return 지운 계정 수
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int cleanupHostAccounts(Long seasonId) {
        int removed = 0;
        for (Long adminId : leaderRepository.findLiveHostAdminIdsLedInSeason(seasonId)) {
            if (retireIfIdle(adminId, null)) {
                removed++;
            }
        }
        return removed;
    }

    private boolean retireIfIdle(Long adminId, Long excludedGroupId) {
        Admin admin = adminRepository.findLiveByIdForUpdate(adminId).orElse(null);
        if (admin == null || admin.isOperator()
                || leaderRepository.existsAccountKeepingGroup(admin.getMemberId(), excludedGroupId)) {
            return false;
        }
        admin.softDelete();
        refreshTokenRepository.deleteByAccountTypeAndAccountId(AccountType.ADMIN, adminId);
        return true;
    }
}
