package com.boaz.backend.domain.user.repository;

import com.boaz.backend.domain.user.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByProviderAndProviderId(String provider, String providerId);

    /**
     * 같은 사용자의 지원서 임시저장(REC-07)과 제출(REC-04)을 한 번에 하나씩 처리하려고 사용자 행을 잠근다 (#293).
     * 지원서가 아직 없으면 잠글 지원서 행이 없어 최초 생성이 겹치는 것을 막지 못하므로 사용자 행을 잠근다.
     *
     * <p><b>잠금 순서는 users → applicants다.</b> 지원서 행을 먼저 잠그거나 바꾼 뒤에 부르면 서로 상대의 잠금을
     * 기다리는 데드락이 날 수 있다.
     *
     * <p><b>트랜잭션의 첫 DB 접근이어야 한다.</b> 지원서를 먼저 읽으면 잠금을 기다린 뒤에도 기다리기 전에 읽은 DRAFT로
     * 판단한다. 다시 조회해도 영속성 컨텍스트가 이미 가진 엔티티를 돌려주고, REPEATABLE READ 스냅숏이 첫 조회 시점에
     * 고정되어 상대 요청이 커밋한 SUBMITTED가 보이지 않는다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") Long id);
}
