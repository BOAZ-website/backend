package com.boaz.backend.domain.member.repository;

import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface MemberRepository extends JpaRepository<Member, Long> {

    /** track은 문자열로 저장해 DB에서는 알파벳 순서로 정렬되므로, enum 선언 순서로 정렬하려고 순번을 매긴다. */
    String TRACK_ORDER = "CASE m.track"
            + " WHEN com.boaz.backend.global.common.enums.Track.ANALYSIS THEN 1"
            + " WHEN com.boaz.backend.global.common.enums.Track.VISUALIZATION THEN 2"
            + " WHEN com.boaz.backend.global.common.enums.Track.ENGINEERING THEN 3"
            + " ELSE 4 END";

    Optional<Member> findByIdAndDeletedAtIsNull(Long id);

    @Query("SELECT m FROM Member m"
            + " WHERE m.deletedAt IS NULL AND m.status IN :statuses"
            + " AND (:term IS NULL OR m.term = :term)"
            + " AND (:track IS NULL OR m.track = :track)"
            + " ORDER BY " + TRACK_ORDER + ", m.name, m.id")
    List<Member> findAllForList(@Param("statuses") Collection<Member.Status> statuses,
                                @Param("term") Integer term,
                                @Param("track") Track track);

    @Query(value = "SELECT m FROM Member m"
            + " WHERE m.deletedAt IS NULL AND m.status IN :statuses"
            + " ORDER BY m.term, " + TRACK_ORDER + ", m.name, m.id",
            countQuery = "SELECT COUNT(m) FROM Member m WHERE m.deletedAt IS NULL AND m.status IN :statuses")
    Page<Member> findPageByStatuses(@Param("statuses") Collection<Member.Status> statuses, Pageable pageable);

    @Query("SELECT m FROM Member m"
            + " WHERE m.deletedAt IS NULL AND m.status IN :statuses"
            + " ORDER BY m.term, " + TRACK_ORDER + ", m.name, m.id")
    List<Member> findAllByStatusesOrderByTerm(@Param("statuses") Collection<Member.Status> statuses);

    /**
     * 운영진 계정 생성·팀 변경(ADMIN-02, ADMIN-04)이 회원 상태를 검사하는 동안 상태 변경·삭제·인적사항 정정을 막는다
     * ({@code FOR SHARE}). 같은 회원을 잠그는 다른 쓰기는 {@link #findLiveByIdForUpdate}로 기다린다.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT m FROM Member m WHERE m.id = :id AND m.deletedAt IS NULL")
    Optional<Member> findLiveByIdForShare(@Param("id") Long id);

    /**
     * 반기 명단 추가(ATT-19)가 여러 회원을 검사하는 동안 상태 변경·삭제를 막는다({@code FOR SHARE}). 기본 키 IN 조회라
     * InnoDB가 id 오름차순으로 잠근다. 같은 회원을 담은 요청끼리 요청 순서와 관계없이 같은 순서로 잠근다.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT m FROM Member m WHERE m.id IN :ids AND m.deletedAt IS NULL ORDER BY m.id")
    List<Member> findAllLiveByIdInForShare(@Param("ids") Collection<Long> ids);

    /** 반기 설정 미리보기(ATT-82)의 자동 명단 대상. 해당 기수의 ACTIVE 회원. */
    @Query("SELECT m FROM Member m"
            + " WHERE m.term IN :terms AND m.status = com.boaz.backend.domain.member.entity.Member.Status.ACTIVE"
            + " AND m.deletedAt IS NULL")
    List<Member> findActiveByTermIn(@Param("terms") Collection<Integer> terms);

    /**
     * 반기 확정(ATT-03)의 자동 명단 대상 id. 잠그기 전에 읽으므로 엔티티를 영속성 컨텍스트에 올리지 않게 id만 읽고,
     * {@link #findAllLiveByIdInForShare}로 잠근 뒤 상태를 다시 본다.
     */
    @Query("SELECT m.id FROM Member m"
            + " WHERE m.term IN :terms AND m.status = com.boaz.backend.domain.member.entity.Member.Status.ACTIVE"
            + " AND m.deletedAt IS NULL ORDER BY m.id")
    List<Long> findActiveIdsByTermIn(@Param("terms") Collection<Integer> terms);

    /** 상태 변경이 같은 회원의 계정 생성, 반기 등록과 겹치지 않도록 회원 행을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM Member m WHERE m.id = :id AND m.deletedAt IS NULL")
    Optional<Member> findLiveByIdForUpdate(@Param("id") Long id);

    /**
     * 행이 없어도 REPEATABLE READ의 갭 잠금이 걸린다. 같은 이름을 동시에 등록하면 한쪽이 기다리거나 교착 상태로
     * 실패하고, 두 건이 모두 suffix 없이 저장되지는 않는다. 교착 상태로 실패한 요청은 409
     * {@code CONCURRENT_REQUEST_CONFLICT}로 응답한다({@code GlobalExceptionHandler}).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM Member m"
            + " WHERE m.term = :term AND m.track = :track AND m.name = :name AND m.deletedAt IS NULL"
            + " ORDER BY m.id")
    List<Member> findSameIdentityForUpdate(@Param("term") Integer term,
                                           @Param("track") Track track,
                                           @Param("name") String name);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM Member m"
            + " WHERE m.term = :term AND m.status = com.boaz.backend.domain.member.entity.Member.Status.ACTIVE"
            + " AND m.deletedAt IS NULL ORDER BY m.id")
    List<Member> findActiveByTermForUpdate(@Param("term") Integer term);
}
