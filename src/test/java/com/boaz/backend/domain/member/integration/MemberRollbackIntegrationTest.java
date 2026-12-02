package com.boaz.backend.domain.member.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.member.dto.request.MemberCompletionRequest;
import com.boaz.backend.domain.member.dto.request.MemberUpdateRequest;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.domain.member.service.MemberService;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.TestcontainersBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

@SpringBootTest
@ActiveProfiles("test")
class MemberRollbackIntegrationTest extends TestcontainersBase {

    private static final int TERM = 991;
    private static final String SAVE_FAILURE = "회원 변경을 DB에 반영한 뒤 커밋 전에 발생한 테스트 오류";

    @Autowired MemberService memberService;
    @Autowired AdminRepository adminRepository;
    @Autowired ObjectMapper objectMapper;
    @Autowired EntityManager entityManager;
    @Autowired JdbcTemplate jdbcTemplate;

    @MockitoSpyBean MemberRepository memberRepository;

    private final List<Long> memberIds = new ArrayList<>();
    private Long hostId;

    @AfterEach
    void cleanUp() {
        if (hostId != null) {
            adminRepository.deleteById(hostId);
        }
        memberRepository.deleteAllById(memberIds);
    }

    @Test
    @DisplayName("MEM-03 TC-027 회원과 HOST 변경을 DB에 반영한 뒤 실패하면 두 변경을 모두 롤백한다")
    void rollsBackMemberAndHost() throws Exception {
        Member member = saveMember("정정 전 이름", Member.Status.COMPLETED);
        Admin host = adminRepository.save(Admin.builder()
                .username("rollback_host").password("ENC").name(member.getName())
                .role(Admin.Role.HOST).teamName(Admin.TeamName.그룹리더)
                .memberId(member.getId()).term(TERM).track(Track.ANALYSIS)
                .build());
        hostId = host.getId();
        MemberUpdateRequest request = objectMapper.readValue(
                "{\"version\":0,\"name\":\"정정한 이름\"}", MemberUpdateRequest.class);

        doAnswer(invocation -> {
            failBeforeCommit(() -> {
                assertThat(jdbcTemplate.queryForObject(
                        "SELECT name FROM member WHERE id = ?", String.class, member.getId())).isEqualTo("정정한 이름");
                assertThat(jdbcTemplate.queryForObject(
                        "SELECT name FROM admin WHERE id = ?", String.class, hostId)).isEqualTo("정정한 이름");
            });
            return mockingDetails(memberRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
        }).when(memberRepository).findLiveByIdForUpdate(member.getId());

        assertThatThrownBy(() -> memberService.updateMember(member.getId(), request, Set.of(Permission.MEMBER_ALL_WRITE)))
                .isInstanceOf(IllegalStateException.class).hasMessage(SAVE_FAILURE);

        Member reloaded = memberRepository.findById(member.getId()).orElseThrow();
        assertThat(reloaded.getName()).isEqualTo(member.getName());
        assertThat(reloaded.getVersion()).isZero();
        assertThat(adminRepository.findById(hostId).orElseThrow().getName()).isEqualTo(host.getName());
    }

    @Test
    @DisplayName("MEM-08 TC-008 일괄 수료를 DB에 반영한 뒤 실패하면 대상 전원의 상태와 version을 롤백한다")
    void rollsBackTermCompletion() throws Exception {
        saveMember("첫 번째 회원", Member.Status.ACTIVE);
        saveMember("두 번째 회원", Member.Status.ACTIVE);
        MemberCompletionRequest request = objectMapper.readValue(
                "{\"term\":" + TERM + "}", MemberCompletionRequest.class);

        doAnswer(invocation -> {
            failBeforeCommit(() -> assertThat(jdbcTemplate.queryForList(
                    "SELECT status FROM member WHERE id IN (?, ?) ORDER BY id",
                    String.class, memberIds.get(0), memberIds.get(1))).containsExactly("COMPLETED", "COMPLETED"));
            return mockingDetails(memberRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
        }).when(memberRepository).findActiveByTermForUpdate(TERM);

        assertThatThrownBy(() -> memberService.completeTerm(request))
                .isInstanceOf(IllegalStateException.class).hasMessage(SAVE_FAILURE);

        assertThat(memberRepository.findAllById(memberIds)).hasSize(2).allSatisfy(member -> {
            assertThat(member.getStatus()).isEqualTo(Member.Status.ACTIVE);
            assertThat(member.getVersion()).isZero();
        });
    }

    private Member saveMember(String name, Member.Status status) {
        Member member = memberRepository.save(Member.builder()
                .name(name).term(TERM).track(Track.ANALYSIS).status(status).build());
        memberIds.add(member.getId());
        return member;
    }

    private void failBeforeCommit(Runnable verifyWrites) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void beforeCommit(boolean readOnly) {
                entityManager.flush();
                verifyWrites.run();
                throw new IllegalStateException(SAVE_FAILURE);
            }
        });
    }
}
