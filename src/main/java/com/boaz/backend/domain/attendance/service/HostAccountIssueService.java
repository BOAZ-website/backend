package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository.LeaderName;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.admin.service.AccountHolderRule;
import com.boaz.backend.domain.admin.service.AdminService;
import com.boaz.backend.domain.attendance.dto.request.HostAccountIssueRequest;
import com.boaz.backend.domain.attendance.dto.response.HostAccountIssueResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * HOST 계정 발급(ATT-81). 경로 그룹의 현재 그룹장 중 활성 관리자 계정이 없는 사람에게 HOST 전용 계정을 만든다. 발급 뒤 그룹장
 * 행은 고치지 않는다. 담당 그룹 권한은 {@code admin.member_id}로 매 요청 파생된다({@code EffectivePermissions}).
 *
 * <p>발급 검증은 운영진 계정 생성(ADMIN-02)과 같은 {@link AdminService#lockAccountHolder}·{@link AdminService#insertAccount}를
 * 쓰고 회원 상태 조건만 {@link AccountHolderRule#GROUP_LEADER}로 넘긴다. 운영진 계정 생성과 달리 같은 회원의 활성 계정이
 * 어떤 역할이든 409 {@code DUPLICATE_MEMBER_ACCOUNT}다.
 *
 * <p>판정 순서: 404 {@code GROUP_NOT_FOUND} → 409 {@code SEASON_ARCHIVED}·{@code SEASON_NOT_ACTIVE} → 409
 * {@code LEADER_CHANGED} → 404 {@code MEMBER_NOT_FOUND}·409 {@code MEMBER_WITHDRAWN}·{@code MEMBER_EXPELLED} → 409
 * {@code DUPLICATE_MEMBER_ACCOUNT} → 409 {@code DUPLICATE_USERNAME}. 그룹으로 반기를 찾으므로 404가 먼저다.
 *
 * <p>잠금은 반기 S({@link SeasonWriteGuard}) → 그룹 S → 그룹장 회원 S다. 그룹 공유 잠금으로 그룹장 교체(ATT-31)·그룹
 * 삭제(ATT-28)와 줄 서서, 현재 그룹장을 확인한 뒤 계정을 넣는 사이에 그룹장이 바뀌지 않는다. 같은 회원의 활성 계정은 잠그지
 * 않고 값으로만 본다. 이 경로는 기존 계정을 바꾸지 않고, 없는 행에 잠금 읽기를 하지 않기 위해서다. 검사 뒤 다른 요청이 같은
 * 회원에게 먼저 계정을 만들면 {@code uk_admin_live_member} 위반을 같은 409로 돌려준다.
 */
@Service
@RequiredArgsConstructor
public class HostAccountIssueService {

    static final String SEASON_NOT_ACTIVE_MESSAGE = "진행 중인 반기에서만 계정을 발급할 수 있습니다.";

    private final SeasonWriteGuard seasonWriteGuard;
    private final ActivityGroupRepository groupRepository;
    private final AdminGroupLeaderRepository leaderRepository;
    private final AdminRepository adminRepository;
    private final AdminService adminService;

    /**
     * READ COMMITTED로 실행한다. 첫 읽기(그룹의 반기 찾기)가 일반 읽기라, REPEATABLE READ면 잠금을 기다린 뒤에도 그 시점
     * 스냅숏으로 현재 그룹장과 활성 계정을 읽는다. 계정 INSERT의 UNIQUE 대기도 갭 잠금 없이 끝나야 한다
     * ({@link AdminService#insertAccount}).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public HostAccountIssueResponse issue(Long groupId, HostAccountIssueRequest request, Admin currentAdmin) {
        Long seasonId = groupRepository.findLiveSeasonIdById(groupId)
                .orElseThrow(() -> new CustomException(ErrorCode.GROUP_NOT_FOUND));
        ActivitySeason season = lockSeason(seasonId);
        if (season.getStatus() != ActivitySeason.Status.ACTIVE) {
            throw CustomException.withMessage(ErrorCode.SEASON_NOT_ACTIVE, SEASON_NOT_ACTIVE_MESSAGE);
        }
        groupRepository.findByIdForShare(groupId)
                .filter(g -> !g.isDeleted())
                .orElseThrow(() -> new CustomException(ErrorCode.GROUP_NOT_FOUND));

        LeaderName leader = leaderRepository.findCurrentLeaderNames(List.of(groupId)).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("현재 그룹장이 없는 그룹: " + groupId));
        if (!leader.getEnrollmentId().equals(request.getEnrollmentId())) {
            throw new CustomException(ErrorCode.LEADER_CHANGED);
        }

        Member holder = adminService.lockAccountHolder(leader.getMemberId(), AccountHolderRule.GROUP_LEADER);
        if (adminRepository.findLiveIdByMemberId(holder.getId()).isPresent()) {
            throw new CustomException(ErrorCode.DUPLICATE_MEMBER_ACCOUNT);
        }
        Admin admin = adminService.insertAccount(holder, new AdminService.NewAccount(request.getUsername(),
                request.getPassword(), Admin.Role.HOST, Admin.TeamName.그룹리더, false, currentAdmin.getId()));
        return HostAccountIssueResponse.of(admin, groupId, leader.getEnrollmentId(), holder);
    }

    /** 반기 잠금을 기다리는 동안 반기 삭제(ATT-83)가 반기와 그룹을 지우면 그룹이 없어진 것이므로 404로 바꾼다. */
    private ActivitySeason lockSeason(Long seasonId) {
        try {
            return seasonWriteGuard.lockForWrite(seasonId);
        } catch (CustomException e) {
            if (e.getErrorCode() == ErrorCode.SEASON_NOT_FOUND) {
                throw new CustomException(ErrorCode.GROUP_NOT_FOUND);
            }
            throw e;
        }
    }
}
