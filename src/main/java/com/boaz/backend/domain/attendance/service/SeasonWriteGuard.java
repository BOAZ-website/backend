package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 반기 쓰기 공통 검사. 출결 쓰기 API(출결-03~06)와 HOST 계정 발급이 쓰기 전에 가장 먼저 부른다.
 *
 * <p>반기 행을 공유 잠금({@code FOR SHARE})하고 {@code ARCHIVED} 반기면 409 {@code SEASON_ARCHIVED}로 거부한다.
 * 잠금은 호출한 트랜잭션이 끝날 때까지 유지되므로, 쓰는 동안 반기가 종료되지 않는다. 트랜잭션 밖에서 부르면
 * 잠금이 바로 풀려 의미가 없어서 {@link Propagation#MANDATORY}로 막는다.
 *
 * <p><b>호출 조건.</b> 같은 트랜잭션에서 반기 엔티티({@link ActivitySeason})를 읽기 전에 부른다. 이미 읽어 둔 엔티티가
 * 영속성 컨텍스트에 있으면 잠금 조회도 그 객체를 그대로 돌려줘서, 그사이 종료({@code ARCHIVED})된 반기를 통과시킬 수
 * 있다. 반기를 먼저 읽어야 하는 호출이 생기면 잠근 뒤 다시 읽도록 바꾼다.
 *
 * <p><b>잠금 순서.</b> 교착 상태를 막기 위해 한 트랜잭션에서 여러 행을 잠글 때는 아래 순서를 지킨다.
 * 반기를 이 메서드로 먼저 잠그고, 그다음 필요한 것만 순서대로 잠근다.
 * <ol>
 *     <li>{@code activity_season}</li>
 *     <li>{@code activity_group}</li>
 *     <li>{@code member}</li>
 *     <li>{@code member_enrollment}</li>
 *     <li>{@code admin_group_leader}</li>
 *     <li>{@code admin}</li>
 * </ol>
 */
@Component
@RequiredArgsConstructor
public class SeasonWriteGuard {

    private final ActivitySeasonRepository activitySeasonRepository;

    @Transactional(propagation = Propagation.MANDATORY)
    public ActivitySeason lockForWrite(Long seasonId) {
        ActivitySeason season = activitySeasonRepository.findByIdForShare(seasonId)
                .orElseThrow(() -> new CustomException(ErrorCode.SEASON_NOT_FOUND));
        if (season.getStatus() == ActivitySeason.Status.ARCHIVED) {
            throw new CustomException(ErrorCode.SEASON_ARCHIVED);
        }
        return season;
    }
}
