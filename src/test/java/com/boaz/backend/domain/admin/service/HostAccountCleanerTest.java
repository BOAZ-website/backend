package com.boaz.backend.domain.admin.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.HostAccountFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HOST 계정 정리(#285). 그룹장 교체·그룹 삭제에서의 정리는 {@code GroupLeaderServiceTest}(ATT-31 TC-018·019)와
 * {@code GroupCommandServiceTest}(ATT-28 TC-016·017)가 API 단위로 본다. 여기서는 해임 뒤 유지 조건의 경계와, 유지 조건을
 * 쓰지 않는 반기 종료 정리(ATT-11)를 본다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, HostAccountCleaner.class})
@ActiveProfiles("test")
@DisplayName("HOST 계정 정리")
class HostAccountCleanerTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired HostAccountCleaner cleaner;

    private AttendanceFixtures fx;
    private HostAccountFixtures accounts;
    private ActivitySeason active;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        accounts = new HostAccountFixtures(em);
        active = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
    }

    /** 반기에 등록하고 그 반기 ADV 팀의 현재 그룹장으로 넣는다. */
    private ActivityGroup leadAdv(Member member, ActivitySeason season, String name) {
        ActivityGroup team = fx.advTeam(season, name);
        fx.assignLeader(team, fx.enroll(member, season));
        return team;
    }

    private void archive(ActivitySeason season) {
        em.getEntityManager().createNativeQuery("UPDATE activity_season SET status = 'ARCHIVED' WHERE id = :id")
                .setParameter("id", season.getId()).executeUpdate();
        em.clear();
    }

    @Test
    @DisplayName("TC-001 해임한 그룹장에게 활성 계정이 없으면 아무것도 하지 않고 false다")
    void noAccount() {
        Member member = fx.member("최유진");
        ActivityGroup team = leadAdv(member, active, "ADV 1팀");

        assertThat(cleaner.cleanupAfterRevoke(member.getId(), team.getId())).isFalse();
    }

    @Test
    @DisplayName("TC-002 남은 그룹이 ACTIVE 반기의 운영 기간이 끝난 스터디나 DRAFT 반기 그룹이면 HOST 계정을 유지하고, ARCHIVED 반기 "
            + "그룹뿐이면 지운다")
    void keepingGroups() {
        Member ended = fx.member("최유진");
        Admin endedHost = fx.admin(ended);
        MemberEnrollment endedEnrollment = fx.enroll(ended, active);
        ActivityGroup endedTeam = fx.advTeam(active, "ADV 1팀");
        fx.assignLeader(endedTeam, endedEnrollment);
        SeasonPeriod past = em.persistFlushFind(SeasonPeriod.builder()
                .activitySeasonId(active.getId()).periodType(SeasonPeriod.Type.VACATION)
                .startDate(LocalDate.of(2020, 3, 2)).endDate(LocalDate.of(2020, 4, 26))
                .build());
        fx.assignLeader(fx.generalStudy(past, "끝난 방학 스터디"), endedEnrollment);

        Member next = fx.member("박지훈");
        Admin nextHost = fx.admin(next);
        ActivityGroup nextTeam = leadAdv(next, active, "ADV 2팀");
        leadAdv(next, fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT), "다음 ADV 1팀");

        Member old = fx.member("김민수");
        Admin oldHost = fx.admin(old);
        ActivityGroup oldTeam = leadAdv(old, active, "ADV 3팀");
        leadAdv(old, fx.season(2025, ActivitySeason.Half.H2, ActivitySeason.Status.ARCHIVED), "지난 ADV 1팀");

        assertThat(cleaner.cleanupAfterRevoke(ended.getId(), endedTeam.getId())).isFalse();
        assertThat(cleaner.cleanupAfterRevoke(next.getId(), nextTeam.getId())).isFalse();
        assertThat(cleaner.cleanupAfterRevoke(old.getId(), oldTeam.getId())).isTrue();
        assertThat(accounts.isDeleted(endedHost.getId())).isFalse();
        assertThat(accounts.isDeleted(nextHost.getId())).isFalse();
        assertThat(accounts.isDeleted(oldHost.getId())).isTrue();
    }

    @Test
    @DisplayName("TC-004 반기 종료 정리를 다시 불러도 이미 지운 계정은 건드리지 않고 0을 돌려준다")
    void cleanupTwice() {
        Member a = fx.member("최유진");
        fx.admin(a);
        leadAdv(a, active, "ADV 1팀");
        archive(active);

        assertThat(cleaner.cleanupHostAccounts(active.getId())).isOne();
        em.flush();
        em.clear();
        assertThat(cleaner.cleanupHostAccounts(active.getId())).isZero();
    }

    @Test
    @DisplayName("TC-005 반기 종료 정리(ATT-11): 삭제되지 않은 HOST 계정을 모두 지우고 refresh token도 지운다. 다음 반기(DRAFT) "
            + "그룹장, 그 반기에 그룹장 행이 없는 HOST도 지운다. 운영진 계정(DRAFT 반기 그룹장 겸임 포함)과 이미 지운 계정은 그대로다")
    void cleanupHostAccountsRemovesAll() {
        ActivitySeason draft = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);

        Member a = fx.member("최유진");
        Admin aHost = fx.admin(a);
        accounts.refreshToken(aHost);
        leadAdv(a, active, "ADV 1팀");

        Member b = fx.member("박지훈");
        Admin bHost = fx.admin(b);
        accounts.refreshToken(bHost);
        leadAdv(b, active, "ADV 2팀");
        leadAdv(b, draft, "다음 ADV 1팀");

        Member c = fx.member("이서연");
        Admin cHost = fx.admin(c);
        leadAdv(c, draft, "다음 ADV 2팀");

        Admin noLeaderHost = fx.admin(fx.member("한지민"));

        Member d = fx.member("김민수");
        Admin dOperator = accounts.operator(d, Admin.TeamName.운영지원팀);
        accounts.refreshToken(dOperator);
        leadAdv(d, active, "ADV 3팀");
        leadAdv(d, draft, "다음 ADV 3팀");

        Admin deletedHost = fx.admin(fx.member("정다은"));
        em.find(Admin.class, deletedHost.getId()).softDelete();
        em.flush();
        // DB에 저장된 값(마이크로초)과 비교하려고 다시 읽는다. 메모리 값은 OS에 따라 나노초까지 있다.
        em.clear();
        LocalDateTime deletedAt = em.find(Admin.class, deletedHost.getId()).getDeletedAt();

        archive(active);
        int removed = cleaner.cleanupHostAccounts(active.getId());

        assertThat(removed).isEqualTo(4);
        for (Admin host : List.of(aHost, bHost, cHost, noLeaderHost)) {
            assertThat(accounts.isDeleted(host.getId())).as(host.getUsername()).isTrue();
            assertThat(accounts.refreshTokenCount(host.getId())).as(host.getUsername()).isZero();
        }
        assertThat(accounts.isDeleted(dOperator.getId())).isFalse();
        assertThat(accounts.refreshTokenCount(dOperator.getId())).isOne();
        assertThat(em.find(Admin.class, deletedHost.getId()).getDeletedAt()).isEqualTo(deletedAt);
    }

    @Test
    @DisplayName("TC-006 [예외] 반기를 ARCHIVED로 바꾸기 전에 부르면 호출 순서 오류이고 계정을 지우지 않는다")
    void cleanupBeforeArchive() {
        Member a = fx.member("최유진");
        Admin host = fx.admin(a);
        leadAdv(a, active, "ADV 1팀");

        assertThatThrownBy(() -> cleaner.cleanupHostAccounts(active.getId()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(accounts.isDeleted(host.getId())).isFalse();
    }
}
