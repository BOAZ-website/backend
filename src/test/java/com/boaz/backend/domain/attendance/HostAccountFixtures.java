package com.boaz.backend.domain.attendance;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.auth.entity.RefreshToken;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.AccountType;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.time.LocalDateTime;

/**
 * 그룹장 계정(HOST 계정 발급·정리, 리더십 파생) 테스트용 데이터. HOST 계정은 {@link AttendanceFixtures#admin}을 쓴다.
 * 값은 DB에서 다시 읽는다.
 */
public class HostAccountFixtures {

    private final TestEntityManager em;

    public HostAccountFixtures(TestEntityManager em) {
        this.em = em;
    }

    /** 회원에 연결된 운영진 계정. 대표진·차기대표진이면 SUPER, 그 밖이면 TEAM. */
    public Admin operator(Member member, Admin.TeamName team) {
        return em.persistFlushFind(Admin.builder()
                .username("op" + member.getId()).password("{noop}pw")
                .role(Admin.Role.ofOperatorTeam(team)).name(member.getName()).track(member.getTrack())
                .term(member.getTerm()).teamName(team).memberId(member.getId())
                .build());
    }

    public RefreshToken refreshToken(Admin admin) {
        return em.persistFlushFind(RefreshToken.builder()
                .accountId(admin.getId()).accountType(AccountType.ADMIN).token("rt-" + admin.getId())
                .expiresAt(LocalDateTime.now().plusDays(7))
                .build());
    }

    public long refreshTokenCount(Long adminId) {
        return em.getEntityManager().createQuery("SELECT COUNT(t) FROM RefreshToken t"
                        + " WHERE t.accountType = :type AND t.accountId = :id", Long.class)
                .setParameter("type", AccountType.ADMIN).setParameter("id", adminId).getSingleResult();
    }

    /** 영속성 컨텍스트를 비우고 다시 읽는다. */
    public boolean isDeleted(Long adminId) {
        em.flush();
        em.clear();
        return em.find(Admin.class, adminId).getDeletedAt() != null;
    }
}
