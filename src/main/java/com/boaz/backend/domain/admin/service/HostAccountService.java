package com.boaz.backend.domain.admin.service;

import com.boaz.backend.domain.admin.dto.response.GroupLeaderAccountResponse;
import com.boaz.backend.domain.admin.dto.response.HostAccountResponse;
import com.boaz.backend.domain.admin.repository.GroupLeaderAccountRepository;
import com.boaz.backend.domain.admin.repository.GroupLeaderAccountRepository.LeaderAccountRow;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.service.GroupProgressPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 그룹 리더 계정 조회(ADMIN-09, ADMIN-13). 인가는 {@code HostAccountController}의 {@code @PreAuthorize}가 본다.
 * 진행 중 그룹 판정은 {@link GroupProgressPolicy}를 쓴다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class HostAccountService {

    private final GroupLeaderAccountRepository groupLeaderAccountRepository;
    private final GroupProgressPolicy groupProgressPolicy;

    /** ADMIN-09. 계정이 있는 현재 그룹 리더를 한 사람당 한 행으로 묶는다. role로 거르지 않는다. */
    public List<HostAccountResponse> getHostAccounts() {
        List<LeaderAccountRow> rows =
                groupLeaderAccountRepository.findInProgressLeadersWithAccount(groupProgressPolicy.today());
        // 쿼리가 사람 순서 → 그룹 순서로 정렬해 주므로, 처음 나온 순서를 지키며 묶으면 사람 순서와 배열 안 순서가 그대로다.
        return rows.stream()
                .collect(Collectors.groupingBy(LeaderAccountRow::getMemberId, LinkedHashMap::new, Collectors.toList()))
                .values().stream()
                .map(HostAccountResponse::of)
                .toList();
    }

    /** ADMIN-13. 고른 종류의 진행 중 그룹마다 현재 리더와 계정을 한 행씩 돌려준다. 계정이 없는 리더도 포함한다. */
    public List<GroupLeaderAccountResponse> getGroupLeaderAccounts(ActivityGroup.GroupType groupType) {
        return groupLeaderAccountRepository.findInProgressLeaders(groupType, groupProgressPolicy.today()).stream()
                .map(GroupLeaderAccountResponse::of)
                .toList();
    }
}
