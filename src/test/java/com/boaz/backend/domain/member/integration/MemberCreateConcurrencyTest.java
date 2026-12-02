package com.boaz.backend.domain.member.integration;

import com.boaz.backend.domain.member.dto.request.MemberCreateRequest;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.domain.member.service.MemberService;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.TestcontainersBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * 같은 기수·부문·이름의 회원 등록 두 건이 <b>둘 다 동명이인 조회 잠금을 마친 뒤</b> INSERT하도록 맞춰 놓고 결과를 본다.
 *
 * <p>같은 조합의 회원이 없으면 {@code findSameIdentityForUpdate}가 잠글 행이 없어 두 요청이 같은 빈 범위에 갭 잠금을 건다.
 * 갭 잠금끼리는 서로 막지 않지만 INSERT는 상대의 갭 잠금을 기다리므로 한쪽이 교착 상태로 끝난다. 이 교착 상태 덕분에
 * 두 건이 모두 suffix 없이 저장되지 않는다. 진 쪽은 {@link PessimisticLockingFailureException}으로 끝나고,
 * {@code GlobalExceptionHandler}가 409 {@code CONCURRENT_REQUEST_CONFLICT}로 응답한다.
 *
 * <p><b>타이밍에 기대지 않는다.</b> 동명이인 조회 잠금 직후에 두 요청을 장벽({@link CyclicBarrier})에서 만나게 한다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("MEM-02 createMember 동시성 — 빈 범위 잠금")
class MemberCreateConcurrencyTest extends TestcontainersBase {

    private static final int TERM = 90;
    private static final Set<Permission> PERMISSIONS = Set.of(Permission.MEMBER_ALL_WRITE);

    @Autowired MemberService memberService;
    @MockitoSpyBean MemberRepository memberRepository;

    private CyclicBarrier barrier;

    @BeforeEach
    void setUp() {
        barrier = new CyclicBarrier(2);
        // 리포지토리는 JDK 프록시라 callRealMethod를 쓸 수 없다. 스파이의 기본 응답(원래 리포지토리에 위임)을 부른다.
        Answer<?> real = mockingDetails(memberRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            Object locked = real.answer(inv);
            barrier.await(5, TimeUnit.SECONDS);
            return locked;
        }).when(memberRepository).findSameIdentityForUpdate(anyInt(), any(), anyString());
    }

    @AfterEach
    void tearDown() {
        // 이 테스트는 커밋을 실제로 내므로 만든 행을 직접 지운다.
        memberRepository.deleteAll(createdMembers());
    }

    private List<Member> createdMembers() {
        return memberRepository.findAll().stream()
                .filter(m -> m.getTerm() == TERM)
                .toList();
    }

    private MemberCreateRequest request(String name) {
        MemberCreateRequest req = new MemberCreateRequest();
        ReflectionTestUtils.setField(req, "name", name);
        ReflectionTestUtils.setField(req, "term", TERM);
        ReflectionTestUtils.setField(req, "track", Track.ENGINEERING);
        ReflectionTestUtils.setField(req, "status", Member.Status.COMPLETED);
        return req;
    }

    /** 두 요청을 동시에 보내고 각 결과를 돌려준다. 성공이면 null, 실패면 그 예외다. */
    private List<Throwable> runConcurrently(MemberCreateRequest first, MemberCreateRequest second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Throwable> a = pool.submit(() -> create(first));
            Future<Throwable> b = pool.submit(() -> create(second));
            List<Throwable> results = new ArrayList<>();
            results.add(a.get(20, TimeUnit.SECONDS));
            results.add(b.get(20, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private Throwable create(MemberCreateRequest request) {
        try {
            memberService.createMember(request, PERMISSIONS);
            return null;
        } catch (RuntimeException e) {
            return e;
        }
    }

    @Test
    @DisplayName("TC-017 같은 기수·부문·이름을 동시에 등록하면 한쪽만 저장되고 다른 쪽은 잠금 실패(409 CONCURRENT_REQUEST_CONFLICT)로 끝난다")
    void sameIdentityOneFailsWithLockFailure() throws Exception {
        List<Throwable> results = runConcurrently(request("김동시"), request("김동시"));

        assertThat(results).filteredOn(r -> r == null).hasSize(1);
        assertThat(results).filteredOn(r -> r != null).singleElement()
                .isInstanceOf(PessimisticLockingFailureException.class);
        assertThat(createdMembers()).singleElement()
                .satisfies(m -> assertThat(m.getNameSuffix()).isNull());
    }
}
