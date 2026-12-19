package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ActivitySeasonRepository extends JpaRepository<ActivitySeason, Long> {

    /**
     * 반기 쓰기 공통 검사({@code SeasonWriteGuard})가 쓰는 공유 잠금({@code FOR SHARE}). 같은 반기에 쓰는 요청끼리는
     * 서로 막지 않고, 반기 상태를 바꾸는 요청(반기 종료 등의 {@code FOR UPDATE})은 이 잠금이 풀릴 때까지 기다린다.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT s FROM ActivitySeason s WHERE s.id = :id")
    Optional<ActivitySeason> findByIdForShare(@Param("id") Long id);

    /**
     * 반기 행 하나를 배타 잠금({@code FOR UPDATE})한다. 반기 수정(ATT-04)과 휴강 변경(ATT-09)이 쓴다.
     * 같은 반기에 쓰는 다른 요청({@code FOR SHARE} 포함)은 이 잠금이 풀릴 때까지 기다린다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ActivitySeason s WHERE s.id = :id")
    Optional<ActivitySeason> findByIdForUpdate(@Param("id") Long id);

    /** 반기 활성화(ATT-05). 모든 반기 행을 id 오름차순으로 배타 잠금한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ActivitySeason s ORDER BY s.id")
    List<ActivitySeason> findAllForUpdate();

    boolean existsByYearAndHalf(Integer year, ActivitySeason.Half half);

    boolean existsByYearAndHalfAndIdNot(Integer year, ActivitySeason.Half half, Long id);

    boolean existsByBaseTerm(Integer baseTerm);

    boolean existsByAdvTerm(Integer advTerm);

    /** ACTIVE는 최대 1개지만 DB 제약이 없어 목록으로 받는다. id 오름차순. */
    List<ActivitySeason> findByStatusOrderByIdAsc(ActivitySeason.Status status);

    /**
     * 반기 삭제(ATT-83)의 마지막 단계. 쌓인 변경을 먼저 내보낸 뒤, 지운 반기 엔티티가 다시 쓰이지 않게 영속성 컨텍스트를
     * 비운다.
     * {@code SeasonCommandService#delete}가 반기를 배타 잠금하고 딸린 행을 지운 뒤에만 부른다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM activity_season WHERE id = :id", nativeQuery = true)
    int deleteRowById(@Param("id") Long id);
}
