package com.boaz.backend.domain.member.repository;

import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * member 테이블의 DB 제약(V2.2.1)과 {@link MemberRepository} 조회 쿼리를 실제 MySQL에서 확인한다.
 * 컬럼 이름·타입은 Flyway 실행 뒤 Hibernate validate가 확인하므로 여기서 다루지 않는다.
 * 위반 케이스는 TestEntityManager로 저장해 Spring 예외 변환 없이 JPA 예외(PersistenceException)를 그대로 본다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("member 테이블 제약과 조회 쿼리")
class MemberRepositoryTest extends TestcontainersBase {

    @Autowired MemberRepository memberRepository;
    @Autowired TestEntityManager em;

    private Member.MemberBuilder member(Track track, Long sourceUserId) {
        return Member.builder()
                .term(27).track(track).name("김보아즈").status(Member.Status.ACTIVE)
                .sourceUserId(sourceUserId);
    }

    private int insertBySql(String sql) {
        EntityManager entityManager = em.getEntityManager();
        return entityManager.createNativeQuery(sql).executeUpdate();
    }

    private Member persist(int term, Track track, String name, Member.Status status) {
        return em.persistAndFlush(Member.builder()
                .term(term).track(track).name(name).status(status)
                .build());
    }

    private Member persistDeleted(int term, Track track, String name, Member.Status status) {
        Member member = persist(term, track, name, status);
        member.softDelete();
        em.flush();
        return member;
    }

    private static List<Long> ids(List<Member> members) {
        return members.stream().map(Member::getId).toList();
    }

    @Test
    @DisplayName("TC-001 JPA 저장 → version 0, created_at·updated_at 기록, 값이 그대로 조회됨")
    void saveByJpa() {
        Member saved = memberRepository.saveAndFlush(member(Track.ANALYSIS, null)
                .nameSuffix("01").phone("010-0000-0000").birthDate(LocalDate.of(2001, 5, 10))
                .build());
        em.clear();

        Member found = memberRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getVersion()).isZero();
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getUpdatedAt()).isNotNull();
        assertThat(found.getTrack()).isEqualTo(Track.ANALYSIS);
        assertThat(found.getStatus()).isEqualTo(Member.Status.ACTIVE);
        assertThat(found.getNameSuffix()).isEqualTo("01");
        assertThat(found.getPhone()).isEqualTo("010-0000-0000");
        assertThat(found.getBirthDate()).isEqualTo(LocalDate.of(2001, 5, 10));
        assertThat(found.getDeletedAt()).isNull();
    }

    @Test
    @DisplayName("TC-002 SQL INSERT에서 version·created_at·updated_at 생략 → DB 기본값(0, 현재 시각)")
    void dbDefaultsForSqlBackfill() {
        insertBySql("INSERT INTO member (term, track, name, status) VALUES (19, 'ANALYSIS', '백필', 'COMPLETED')");
        em.clear();

        Object[] row = (Object[]) em.getEntityManager()
                .createNativeQuery("SELECT version, created_at, updated_at FROM member WHERE name = '백필'")
                .getSingleResult();
        assertThat(((Number) row[0]).longValue()).isZero();
        assertThat(row[1]).isNotNull();
        assertThat(row[2]).isNotNull();
    }

    @Test
    @DisplayName("TC-003 [예외] track=ALL 저장 → ck_member_track 위반")
    void trackAllRejected() {
        assertThatThrownBy(() -> em.persistAndFlush(member(Track.ALL, null).build()))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("ck_member_track");
    }

    @Test
    @DisplayName("TC-004 [예외] 다섯 회원 상태 밖의 status(SQL) → ck_member_status 위반")
    void unknownStatusRejected() {
        assertThatThrownBy(() -> insertBySql(
                "INSERT INTO member (term, track, name, status) VALUES (27, 'ANALYSIS', '상태오류', 'DELETED')"))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("ck_member_status");
    }

    @Test
    @DisplayName("TC-005 source_user_id NULL은 여러 행 허용, 같은 값 두 번 → uk_member_source_user 위반")
    void sourceUserUnique() {
        memberRepository.saveAndFlush(member(Track.ANALYSIS, null).build());
        memberRepository.saveAndFlush(member(Track.ANALYSIS, null).build());
        memberRepository.saveAndFlush(member(Track.ANALYSIS, 100L).build());

        assertThatThrownBy(() -> em.persistAndFlush(member(Track.ENGINEERING, 100L).build()))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_member_source_user");
    }

    @Nested
    @DisplayName("findLiveByIdForUpdate")
    class FindLiveByIdForUpdate {

        @Test
        @DisplayName("TC-006 삭제되지 않은 회원은 반환하고, soft delete된 회원은 empty")
        void onlyLive() {
            Member live = persist(27, Track.ANALYSIS, "활성", Member.Status.ACTIVE);
            Member deleted = persistDeleted(27, Track.ANALYSIS, "삭제됨", Member.Status.ACTIVE);
            em.clear();

            assertThat(memberRepository.findLiveByIdForUpdate(live.getId())).isPresent();
            assertThat(memberRepository.findLiveByIdForUpdate(deleted.getId())).isEmpty();
        }
    }

    @Nested
    @DisplayName("findSameIdentityForUpdate")
    class FindSameIdentityForUpdate {

        @Test
        @DisplayName("TC-007 기수, 부문, 이름이 모두 같고 삭제되지 않은 회원만 id 순서로 반환하고, 상태는 보지 않는다")
        void sameTermTrackNameOnly() {
            Member first = persist(27, Track.ANALYSIS, "김보아즈", Member.Status.ACTIVE);
            Member second = persist(27, Track.ANALYSIS, "김보아즈", Member.Status.WITHDRAWN);
            persistDeleted(27, Track.ANALYSIS, "김보아즈", Member.Status.ACTIVE);
            persist(26, Track.ANALYSIS, "김보아즈", Member.Status.ACTIVE);
            persist(27, Track.ENGINEERING, "김보아즈", Member.Status.ACTIVE);
            persist(27, Track.ANALYSIS, "이보아즈", Member.Status.ACTIVE);
            em.clear();

            List<Member> found = memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "김보아즈");

            assertThat(ids(found)).containsExactly(first.getId(), second.getId());
        }

        @Test
        @DisplayName("TC-008 같은 회원이 없으면 빈 리스트")
        void none() {
            persist(27, Track.ANALYSIS, "김보아즈", Member.Status.ACTIVE);
            em.clear();

            assertThat(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "이보아즈")).isEmpty();
        }
    }

    @Nested
    @DisplayName("MEM-01 findAllForList")
    class FindAllForList {

        @Test
        @DisplayName("TC-012 요청 상태의 삭제되지 않은 회원을 track(enum 순서) → name → id 순서로 반환한다")
        void filtersAndOrders() {
            Member engineering = persist(27, Track.ENGINEERING, "가나다", Member.Status.ACTIVE);
            Member visualization = persist(26, Track.VISUALIZATION, "가나다", Member.Status.COMPLETED);
            Member analysisB = persist(27, Track.ANALYSIS, "나다라", Member.Status.ACTIVE);
            Member analysisA1 = persist(27, Track.ANALYSIS, "가나다", Member.Status.ACTIVE);
            Member analysisA2 = persist(25, Track.ANALYSIS, "가나다", Member.Status.ACTIVE);
            persist(27, Track.ANALYSIS, "탈퇴", Member.Status.WITHDRAWN);
            persistDeleted(27, Track.ANALYSIS, "삭제됨", Member.Status.ACTIVE);
            em.clear();

            List<Member> found = memberRepository.findAllForList(
                    EnumSet.of(Member.Status.ACTIVE, Member.Status.COMPLETED), null, null);

            assertThat(ids(found)).containsExactly(analysisA1.getId(), analysisA2.getId(), analysisB.getId(),
                    visualization.getId(), engineering.getId());
        }

        @Test
        @DisplayName("TC-013 term, track을 주면 둘 다 맞는 회원만 반환한다")
        void termAndTrackFilter() {
            Member target = persist(27, Track.VISUALIZATION, "대상", Member.Status.ACTIVE);
            persist(26, Track.VISUALIZATION, "다른기수", Member.Status.ACTIVE);
            persist(27, Track.ANALYSIS, "다른부문", Member.Status.ACTIVE);
            em.clear();

            Set<Member.Status> active = EnumSet.of(Member.Status.ACTIVE);

            assertThat(ids(memberRepository.findAllForList(active, 27, Track.VISUALIZATION)))
                    .containsExactly(target.getId());
            assertThat(memberRepository.findAllForList(active, 27, null)).hasSize(2);
            assertThat(memberRepository.findAllForList(active, null, Track.VISUALIZATION)).hasSize(2);
        }
    }

    @Nested
    @DisplayName("MEM-05 findAllByStatusesOrderByTerm")
    class FindAllByStatusesOrderByTerm {

        @Test
        @DisplayName("TC-004 요청 상태의 삭제되지 않은 회원을 term → track(enum 순서) → name 순서로 반환한다")
        void ordersByTermFirst() {
            Member term27Analysis = persist(27, Track.ANALYSIS, "가나다", Member.Status.ACTIVE);
            Member term26Engineering = persist(26, Track.ENGINEERING, "가나다", Member.Status.ACTIVE);
            Member term26VisualizationB = persist(26, Track.VISUALIZATION, "나다라", Member.Status.ACTIVE);
            Member term26VisualizationA = persist(26, Track.VISUALIZATION, "가나다", Member.Status.ACTIVE);
            persist(25, Track.ANALYSIS, "수료", Member.Status.COMPLETED);
            persistDeleted(25, Track.ANALYSIS, "삭제됨", Member.Status.ACTIVE);
            em.clear();

            List<Member> found = memberRepository.findAllByStatusesOrderByTerm(EnumSet.of(Member.Status.ACTIVE));

            assertThat(ids(found)).containsExactly(term26VisualizationA.getId(), term26VisualizationB.getId(),
                    term26Engineering.getId(), term27Analysis.getId());
        }
    }

    @Nested
    @DisplayName("MEM-06 findPageByStatuses")
    class FindPageByStatuses {

        @Test
        @DisplayName("TC-006 요청 상태의 삭제되지 않은 회원만 세고, term → track(enum 순서) → name 순서로 나눠 반환한다")
        void pagesInOrder() {
            Member c = persist(26, Track.ENGINEERING, "가나다", Member.Status.EXPELLED);
            Member b = persist(26, Track.VISUALIZATION, "가나다", Member.Status.NOT_COMPLETED);
            Member a = persist(25, Track.ENGINEERING, "가나다", Member.Status.WITHDRAWN);
            persist(25, Track.ANALYSIS, "활동", Member.Status.ACTIVE);
            persistDeleted(25, Track.ANALYSIS, "삭제됨", Member.Status.WITHDRAWN);
            em.clear();

            Set<Member.Status> statuses =
                    EnumSet.of(Member.Status.WITHDRAWN, Member.Status.NOT_COMPLETED, Member.Status.EXPELLED);
            Page<Member> first = memberRepository.findPageByStatuses(statuses, PageRequest.of(0, 2));
            Page<Member> second = memberRepository.findPageByStatuses(statuses, PageRequest.of(1, 2));

            assertThat(first.getTotalElements()).isEqualTo(3);
            assertThat(first.getTotalPages()).isEqualTo(2);
            assertThat(ids(first.getContent())).containsExactly(a.getId(), b.getId());
            assertThat(ids(second.getContent())).containsExactly(c.getId());
        }
    }

    @Nested
    @DisplayName("MEM-07 findByIdAndDeletedAtIsNull")
    class FindByIdAndDeletedAtIsNull {

        @Test
        @DisplayName("TC-005 삭제되지 않은 회원은 반환하고, soft delete된 회원은 empty")
        void onlyLive() {
            Member live = persist(27, Track.ANALYSIS, "활성", Member.Status.COMPLETED);
            Member deleted = persistDeleted(27, Track.ANALYSIS, "삭제됨", Member.Status.COMPLETED);
            em.clear();

            assertThat(memberRepository.findByIdAndDeletedAtIsNull(live.getId())).isPresent();
            assertThat(memberRepository.findByIdAndDeletedAtIsNull(deleted.getId())).isEmpty();
        }
    }

    @Nested
    @DisplayName("MEM-08 findActiveByTermForUpdate")
    class FindActiveByTermForUpdate {

        @Test
        @DisplayName("TC-009 대상 기수의 삭제되지 않은 ACTIVE 회원만 id 순서로 반환한다")
        void activeInTermOnly() {
            Member first = persist(27, Track.ENGINEERING, "가나다", Member.Status.ACTIVE);
            Member second = persist(27, Track.ANALYSIS, "나다라", Member.Status.ACTIVE);
            persist(27, Track.ANALYSIS, "수료", Member.Status.COMPLETED);
            persist(26, Track.ANALYSIS, "다른기수", Member.Status.ACTIVE);
            persistDeleted(27, Track.ANALYSIS, "삭제됨", Member.Status.ACTIVE);
            em.clear();

            assertThat(ids(memberRepository.findActiveByTermForUpdate(27)))
                    .containsExactly(first.getId(), second.getId());
            assertThat(memberRepository.findActiveByTermForUpdate(28)).isEmpty();
        }
    }

    @Nested
    @DisplayName("ADMIN-02 findLiveByIdForShare")
    class FindLiveByIdForShare {

        @Test
        @DisplayName("TC-030 삭제되지 않은 회원은 상태와 관계없이 반환하고, soft delete된 회원은 empty")
        void liveMemberOnly() {
            Member completed = persist(27, Track.ANALYSIS, "수료", Member.Status.COMPLETED);
            Member deleted = persistDeleted(27, Track.ANALYSIS, "삭제됨", Member.Status.ACTIVE);
            em.clear();

            assertThat(memberRepository.findLiveByIdForShare(completed.getId()))
                    .map(Member::getStatus).contains(Member.Status.COMPLETED);
            assertThat(memberRepository.findLiveByIdForShare(deleted.getId())).isEmpty();
        }
    }
}
