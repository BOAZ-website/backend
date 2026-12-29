package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.repository.ActivityGroupRepository;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * 기존 그룹 쓰기(ATT-27~30, 그룹장 교체 ATT-31도 같음)의 공통 첫 단계: 그룹의 반기 찾기(값만) → 반기 공유 잠금 → 그룹 배타 잠금 → 삭제면 404 → version 비교.
 *
 * <p>판정 순서는 404 {@code GROUP_NOT_FOUND} → 409 {@code SEASON_ARCHIVED} → 409 {@code OPTIMISTIC_LOCK_CONFLICT}다.
 * 그룹으로 반기를 찾으므로 404가 먼저다. 기다린 뒤 삭제 여부와 version은 잠금 읽기 값으로 본다. 반기 잠금을 기다리는
 * 동안 반기 삭제(ATT-83)가 반기와 그룹을 지우면 그룹이 없어진 것이므로 404 {@code GROUP_NOT_FOUND}로 바꿔 돌려준다.
 *
 * <p>부르는 쪽은 READ COMMITTED로 실행한다. 첫 단계의 반기 찾기가 일반 읽기라 REPEATABLE READ면 그 시점 스냅숏이 고정되어,
 * 잠금을 얻은 뒤의 일반 읽기(공식 출결 확인의 출석부 조인, 응답 조립)가 기다리는 동안 커밋된 값을 보지 못한다.
 */
@Component
@RequiredArgsConstructor
class GroupWriteGuard {

    private final SeasonWriteGuard seasonWriteGuard;
    private final ActivityGroupRepository groupRepository;
    private final EntityManager entityManager;

    /** 잠근 그룹과 그 반기. */
    record LockedGroup(ActivitySeason season, ActivityGroup group) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    ActivityGroup lock(Long groupId, Long version) {
        ActivityGroup group = lock(groupId).group();
        if (!Objects.equals(group.getVersion(), version)) {
            throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }
        return group;
    }

    /** 그룹을 고치지 않고 그 그룹의 출결을 쓰는 요청(ADV 직접 입력 ATT-42)용. version을 받지 않으므로 비교하지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    LockedGroup lock(Long groupId) {
        Long seasonId = groupRepository.findLiveSeasonIdById(groupId)
                .orElseThrow(() -> new CustomException(ErrorCode.GROUP_NOT_FOUND));
        ActivitySeason season;
        try {
            season = seasonWriteGuard.lockForWrite(seasonId);
        } catch (CustomException e) {
            if (e.getErrorCode() == ErrorCode.SEASON_NOT_FOUND) {
                throw new CustomException(ErrorCode.GROUP_NOT_FOUND);
            }
            throw e;
        }
        ActivityGroup group = groupRepository.findByIdForUpdate(groupId)
                .filter(g -> !g.isDeleted())
                .orElseThrow(() -> new CustomException(ErrorCode.GROUP_NOT_FOUND));
        return new LockedGroup(season, group);
    }

    /**
     * 그룹 컬럼을 바꾸지 않는 쓰기(값이 같은 수정, 구성원·그룹장 변경)의 version을 1 올린다. 이미 배타 잠금한 그룹이라
     * 기다리지 않고 바로 UPDATE를 내고, 엔티티를 다시 읽어 새 version을 담는다. 컬럼을 바꾼 쓰기에는 쓰지 않는다
     * ({@code @Version}이 따로 올린다). {@code PESSIMISTIC_FORCE_INCREMENT} 잠금은 쓰지 않는다: 이미
     * {@code PESSIMISTIC_WRITE}로 잠근 그룹에 걸면 Hibernate 6.6.8에서 version이 오르지 않았다(ATT-27 TC-003으로 확인).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void bumpVersion(ActivityGroup group) {
        groupRepository.incrementVersion(group.getId());
        entityManager.refresh(group);
    }
}
