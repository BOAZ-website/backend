package com.boaz.backend.domain.admin.integration;

import com.boaz.backend.domain.admin.dto.request.AdminPermissionUpdateRequest;
import com.boaz.backend.domain.admin.dto.request.AdminUpdateRequest;
import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminPermissionOverride;
import com.boaz.backend.domain.admin.repository.AdminPermissionOverrideRepository;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.admin.service.AdminPermissionService;
import com.boaz.backend.domain.admin.service.AdminService;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.TestcontainersBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

/**
 * 팀 변경(ADMIN-04)이 대상 계정을 잠그기 전에 다른 요청의 커스텀 권한 저장(ADMIN-12)이 커밋된 경우를 본다.
 *
 * <p>ADMIN-04의 첫 읽기는 잠금 없는 {@code findLiveRefById}다. REPEATABLE READ였다면 이 시점에 스냅숏이 고정되어,
 * 대상 계정을 잠근 뒤 override를 지울 때도 ADMIN-12가 새로 넣은 행을 보지 못한다. 새 행은 남고(이전 팀 기준의
 * 커스텀이 새 팀에 붙음), 이미 지워진 옛 행을 지우려다 0행 삭제로 실패한다. {@code updateAccount}는 READ
 * COMMITTED라 잠근 뒤의 읽기가 최신 커밋을 본다.
 *
 * <p><b>타이밍에 기대지 않는다.</b> ADMIN-04를 첫 읽기 직후 멈춰 두고 ADMIN-12를 커밋시킨 뒤 이어 가므로,
 * 격리 수준을 기본값으로 되돌리면 이 테스트는 항상 실패한다.
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("ADMIN-04 updateAccount 동시성 — 커스텀 권한 저장과 겹침")
class AdminUpdateConcurrencyTest extends TestcontainersBase {

    @Autowired AdminService adminService;
    @Autowired AdminPermissionService adminPermissionService;
    @Autowired MemberRepository memberRepository;
    @Autowired AdminPermissionOverrideRepository overrideRepository;
    @MockitoSpyBean AdminRepository adminRepository;

    private Long memberId;
    private Long targetId;

    @AfterEach
    void tearDown() {
        // 이 테스트는 커밋을 실제로 내므로 만든 행을 직접 지운다.
        overrideRepository.deleteAll(overrideRepository.findByAdminId(targetId));
        adminRepository.deleteById(targetId);
        memberRepository.deleteById(memberId);
    }

    private static Admin operator(long id) {
        Admin admin = Admin.builder()
                .username("operator" + id).password("ENC").role(Admin.Role.MASTER).name("운영자")
                .track(Track.ANALYSIS).term(25).teamName(Admin.TeamName.서비스운영팀)
                .build();
        ReflectionTestUtils.setField(admin, "id", id);
        return admin;
    }

    @Test
    @DisplayName("TC-042 팀 변경이 대상을 잠그기 전에 커스텀 권한 저장이 커밋되어도, 팀 변경 뒤 커스텀 권한은 모두 지워진다")
    void teamChangeClearsOverridesCommittedMeanwhile() throws Exception {
        memberId = memberRepository.save(Member.builder()
                .term(28).track(Track.ENGINEERING).name("대상").status(Member.Status.ACTIVE)
                .build()).getId();
        targetId = adminRepository.save(Admin.builder()
                .username("conc_target").password("ENC").role(Admin.Role.TEAM).name("대상")
                .track(Track.ENGINEERING).term(28).teamName(Admin.TeamName.기획팀).memberId(memberId)
                .build()).getId();
        overrideRepository.save(AdminPermissionOverride.builder()
                .adminId(targetId).permission(Permission.AUDIT_LOG_READ)
                .effect(AdminPermissionOverride.Effect.GRANT).grantedBy(1L).build());

        CountDownLatch firstReadDone = new CountDownLatch(1);
        CountDownLatch permissionSaved = new CountDownLatch(1);
        // 리포지토리는 JDK 프록시라 callRealMethod를 쓸 수 없다. 스파이의 기본 응답(원래 리포지토리에 위임)을 부른다.
        Answer<?> real = mockingDetails(adminRepository).getMockCreationSettings().getDefaultAnswer();
        doAnswer(inv -> {
            Object ref = real.answer(inv);
            firstReadDone.countDown();
            assertThat(permissionSaved.await(10, TimeUnit.SECONDS)).isTrue();
            return ref;
        }).when(adminRepository).findLiveRefById(anyLong());

        AdminUpdateRequest teamChange = new AdminUpdateRequest();
        ReflectionTestUtils.setField(teamChange, "teamName", JsonNullable.of(Admin.TeamName.운영지원팀));
        ReflectionTestUtils.setField(teamChange, "isLeader", JsonNullable.of(false));

        AdminPermissionUpdateRequest.Item grant = new AdminPermissionUpdateRequest.Item();
        ReflectionTestUtils.setField(grant, "permission", Permission.CONTENT_WRITE);
        ReflectionTestUtils.setField(grant, "effect", AdminPermissionOverride.Effect.GRANT);
        AdminPermissionUpdateRequest permissionChange = new AdminPermissionUpdateRequest();
        ReflectionTestUtils.setField(permissionChange, "overrides", List.of(grant));

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> update = pool.submit(() -> adminService.updateAccount(targetId, teamChange, operator(900_001L)));
            assertThat(firstReadDone.await(10, TimeUnit.SECONDS)).isTrue();

            adminPermissionService.updatePermissions(targetId, permissionChange, operator(900_002L));
            permissionSaved.countDown();

            update.get(20, TimeUnit.SECONDS);   // 예외가 나면 여기서 테스트가 실패한다
        } finally {
            pool.shutdownNow();
        }

        assertThat(adminRepository.findById(targetId).orElseThrow().getTeamName()).isEqualTo(Admin.TeamName.운영지원팀);
        assertThat(overrideRepository.findByAdminId(targetId))
                .as("팀이 바뀌었으므로 그사이 저장된 커스텀 권한도 남지 않아야 한다")
                .isEmpty();
    }
}
