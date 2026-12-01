package com.boaz.backend.domain.admin.integration;

import com.boaz.backend.domain.admin.dto.request.AdminCreateRequest;
import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.admin.service.AdminService;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.TestcontainersBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * 계정 생성 두 건이 <b>둘 다 계정 조회 잠금을 마친 뒤</b> INSERT하도록 맞춰 놓고 결과를 본다.
 *
 * <p>계정이 없는 회원이면 {@code findLiveByMemberIdForUpdate}가 잠글 행이 없다. REPEATABLE READ였다면 두 요청이
 * 같은 빈 범위에 갭 잠금을 걸고 서로의 INSERT를 막아 교착 상태(500)로 끝난다. {@code createAccount}는 READ
 * COMMITTED라서 서로 다른 회원은 둘 다 성공하고, 겹친 요청은 UNIQUE 위반으로 409가 된다.
 *
 * <p><b>타이밍에 기대지 않는다.</b> 계정 조회 잠금 직후에 두 요청을 장벽({@link CyclicBarrier})에서 만나게 하므로,
 * 격리 수준을 기본값으로 되돌리면 이 테스트는 항상 교착 상태로 실패한다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("ADMIN-02 createAccount 동시성 — 빈 범위 잠금")
class AdminCreateConcurrencyTest extends TestcontainersBase {

    @Autowired AdminService adminService;
    @Autowired MemberRepository memberRepository;
    @MockitoSpyBean AdminRepository adminRepository;

    private final List<Long> memberIds = new ArrayList<>();
    private final Admin creator = creator();
    private CyclicBarrier barrier;

    private static Admin creator() {
        Admin admin = Admin.builder()
                .username("creator").password("ENC").role(Admin.Role.MASTER).name("생성자")
                .track(Track.ANALYSIS).term(25).teamName(Admin.TeamName.서비스운영팀)
                .build();
        ReflectionTestUtils.setField(admin, "id", 999_999L);
        return admin;
    }

    @BeforeEach
    void setUp() {
        barrier = new CyclicBarrier(2);
        // 리포지토리는 JDK 프록시라 callRealMethod를 쓸 수 없다. 스파이의 기본 응답(원래 리포지토리에 위임)을 부른다.
        Answer<?> real = mockingDetails(adminRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            Object locked = real.answer(inv);
            barrier.await(5, TimeUnit.SECONDS);
            return locked;
        }).when(adminRepository).findLiveByMemberIdForUpdate(anyLong());
    }

    @AfterEach
    void tearDown() {
        // 이 테스트는 커밋을 실제로 내므로 만든 행을 직접 지운다.
        adminRepository.deleteAll(adminRepository.findAllByMemberIdInAndDeletedAtIsNull(memberIds));
        memberRepository.deleteAllById(memberIds);
        memberIds.clear();
    }

    private Long saveMember() {
        Long id = memberRepository.save(Member.builder()
                .term(28).track(Track.ENGINEERING).name("동시" + memberIds.size()).status(Member.Status.ACTIVE)
                .build()).getId();
        memberIds.add(id);
        return id;
    }

    private AdminCreateRequest request(Long memberId, String username) {
        AdminCreateRequest req = new AdminCreateRequest();
        ReflectionTestUtils.setField(req, "memberId", memberId);
        ReflectionTestUtils.setField(req, "username", username);
        ReflectionTestUtils.setField(req, "password", "Boaz1234!");
        ReflectionTestUtils.setField(req, "teamName", Admin.TeamName.기획팀);
        ReflectionTestUtils.setField(req, "isLeader", false);
        return req;
    }

    /** 두 요청을 동시에 보내고 각 결과를 돌려준다. 성공이면 null, 409 등 업무 오류면 그 에러 코드다. */
    private List<ErrorCode> runConcurrently(AdminCreateRequest first, AdminCreateRequest second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ErrorCode> a = pool.submit(() -> create(first));
            Future<ErrorCode> b = pool.submit(() -> create(second));
            List<ErrorCode> results = new ArrayList<>();
            results.add(a.get(20, TimeUnit.SECONDS));
            results.add(b.get(20, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private ErrorCode create(AdminCreateRequest request) {
        try {
            adminService.createAccount(request, creator);
            return null;
        } catch (CustomException e) {
            return e.getErrorCode();
        }
        // 교착 상태 같은 그 밖의 예외는 Future.get에서 ExecutionException으로 드러나 테스트가 실패한다.
    }

    @Test
    @DisplayName("TC-031 서로 다른 회원에게 동시에 계정을 만들면 둘 다 성공한다")
    void differentMembersBothSucceed() throws Exception {
        Long first = saveMember();
        Long second = saveMember();

        List<ErrorCode> results = runConcurrently(request(first, "conc_one"), request(second, "conc_two"));

        assertThat(results).containsOnlyNulls();
        assertThat(adminRepository.findAllByMemberIdInAndDeletedAtIsNull(memberIds)).hasSize(2);
    }

    @Test
    @DisplayName("TC-032 서로 다른 회원에게 같은 username으로 동시에 만들면 한쪽만 성공하고 다른 쪽은 DUPLICATE_USERNAME")
    void sameUsernameOneFails() throws Exception {
        Long first = saveMember();
        Long second = saveMember();

        List<ErrorCode> results = runConcurrently(request(first, "conc_same"), request(second, "conc_same"));

        assertThat(results).containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_USERNAME);
        assertThat(adminRepository.findAllByMemberIdInAndDeletedAtIsNull(memberIds)).hasSize(1);
    }

    @Test
    @DisplayName("TC-033 같은 회원에게 동시에 만들면 한쪽만 성공하고 다른 쪽은 DUPLICATE_MEMBER_ACCOUNT")
    void sameMemberOneFails() throws Exception {
        Long member = saveMember();

        List<ErrorCode> results = runConcurrently(request(member, "conc_a"), request(member, "conc_b"));

        assertThat(results).containsExactlyInAnyOrder(null, ErrorCode.DUPLICATE_MEMBER_ACCOUNT);
        assertThat(adminRepository.findAllByMemberIdInAndDeletedAtIsNull(memberIds)).hasSize(1);
    }
}
