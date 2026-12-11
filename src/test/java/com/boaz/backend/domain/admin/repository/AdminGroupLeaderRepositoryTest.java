package com.boaz.backend.domain.admin.repository;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository.CurrentGroupLeader;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 현재 그룹장 조회 두 가지를 그룹 생성 API 없이 테스트 데이터({@link AttendanceFixtures})로 실제 MySQL에서 확인한다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("현재 그룹장 조회")
class AdminGroupLeaderRepositoryTest extends TestcontainersBase {

    @Autowired AdminGroupLeaderRepository repository;
    @Autowired TestEntityManager em;

    private AttendanceFixtures fx;
    private ActivitySeason active;
    private SeasonPeriod semester;
    private Member chulsu;
    private Admin chulsuAdmin;
    private MemberEnrollment chulsuEnrollment;
    private ActivityGroup sqlStudy;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        active = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        semester = fx.period(active, SeasonPeriod.Type.SEMESTER);
        chulsu = fx.member("철수");
        chulsuAdmin = fx.admin(chulsu);
        chulsuEnrollment = fx.enroll(chulsu, active);
        sqlStudy = fx.generalStudy(semester, "SQL 스터디");
    }

    private List<Long> currentGroupIds(Admin admin) {
        em.clear();
        return repository.findCurrentGroupsByAdminId(admin.getId()).stream().map(ActivityGroup::getId).toList();
    }

    @Nested
    @DisplayName("findCurrentLeader")
    class FindCurrentLeader {

        @Test
        @DisplayName("TC-001 그룹장 → 반기 등록 → 동아리원 → 관리자 계정까지 조회")
        void leaderToAdmin() {
            fx.assignLeader(sqlStudy, chulsuEnrollment);
            em.clear();

            CurrentGroupLeader leader = repository.findCurrentLeader(sqlStudy.getId()).orElseThrow();

            assertThat(leader.getGroupId()).isEqualTo(sqlStudy.getId());
            assertThat(leader.getEnrollmentId()).isEqualTo(chulsuEnrollment.getId());
            assertThat(leader.getMemberId()).isEqualTo(chulsu.getId());
            assertThat(leader.getAdminId()).isEqualTo(chulsuAdmin.getId());
        }

        @Test
        @DisplayName("TC-002 관리자 계정이 없는 그룹장도 식별 → adminId만 NULL")
        void leaderWithoutAdmin() {
            Member younghee = fx.member("영희");
            fx.assignLeader(sqlStudy, fx.enroll(younghee, active));
            em.clear();

            CurrentGroupLeader leader = repository.findCurrentLeader(sqlStudy.getId()).orElseThrow();

            assertThat(leader.getMemberId()).isEqualTo(younghee.getId());
            assertThat(leader.getAdminId()).isNull();
        }

        @Test
        @DisplayName("TC-003 관리자 계정이 삭제됐으면 계정이 없는 것으로 본다 → adminId NULL")
        void deletedAdminIsAbsent() {
            fx.assignLeader(sqlStudy, chulsuEnrollment);
            em.find(Admin.class, chulsuAdmin.getId()).softDelete();
            em.flush();
            em.clear();

            CurrentGroupLeader leader = repository.findCurrentLeader(sqlStudy.getId()).orElseThrow();

            assertThat(leader.getMemberId()).isEqualTo(chulsu.getId());
            assertThat(leader.getAdminId()).isNull();
        }

        @Test
        @DisplayName("TC-004 그룹장을 교체하면 새 그룹장만 조회된다")
        void returnsNewLeaderAfterChange() {
            AdminGroupLeader first = fx.assignLeader(sqlStudy, chulsuEnrollment);
            Member younghee = fx.member("영희");
            fx.changeLeader(first, fx.enroll(younghee, active));
            em.clear();

            CurrentGroupLeader leader = repository.findCurrentLeader(sqlStudy.getId()).orElseThrow();

            assertThat(leader.getMemberId()).isEqualTo(younghee.getId());
        }

        @Test
        @DisplayName("TC-005 그룹장이 해임만 되고 새로 지정되지 않았으면 empty")
        void emptyWhenOnlyRevoked() {
            AdminGroupLeader first = fx.assignLeader(sqlStudy, chulsuEnrollment);
            em.find(AdminGroupLeader.class, first.getId()).revoke(LocalDateTime.now());
            em.flush();
            em.clear();

            assertThat(repository.findCurrentLeader(sqlStudy.getId())).isEmpty();
        }
    }

    @Nested
    @DisplayName("findCurrentGroupsByAdminId")
    class FindCurrentGroupsByAdminId {

        @Test
        @DisplayName("TC-006 ACTIVE 반기에서 맡은 그룹을 모두 반환(겸임이면 여러 개)")
        void returnsAllCurrentGroups() {
            ActivityGroup pyStudy = fx.generalStudy(semester, "파이썬 스터디");
            ActivityGroup advTeam = fx.advTeam(active, "ADV A");
            fx.assignLeader(sqlStudy, chulsuEnrollment);
            fx.assignLeader(pyStudy, chulsuEnrollment);
            fx.assignLeader(advTeam, chulsuEnrollment);

            assertThat(currentGroupIds(chulsuAdmin))
                    .containsExactly(sqlStudy.getId(), pyStudy.getId(), advTeam.getId());
        }

        @Test
        @DisplayName("TC-007 그룹장을 교체하면 이전 그룹장은 그 그룹을 찾지 못하고, 새 그룹장이 찾는다")
        void previousLeaderLosesGroupAfterChange() {
            AdminGroupLeader first = fx.assignLeader(sqlStudy, chulsuEnrollment);
            Member younghee = fx.member("영희");
            Admin youngheeAdmin = fx.admin(younghee);

            fx.changeLeader(first, fx.enroll(younghee, active));

            assertThat(currentGroupIds(chulsuAdmin)).isEmpty();
            assertThat(currentGroupIds(youngheeAdmin)).containsExactly(sqlStudy.getId());
        }

        @Test
        @DisplayName("TC-008 DRAFT·ARCHIVED 반기의 그룹은 반환하지 않는다")
        void excludesNonActiveSeasons() {
            fx.assignLeader(sqlStudy, chulsuEnrollment);
            for (ActivitySeason other : List.of(
                    fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED),
                    fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT))) {
                ActivityGroup group = fx.generalStudy(fx.period(other, SeasonPeriod.Type.SEMESTER), "다른 반기 스터디");
                fx.assignLeader(group, fx.enroll(chulsu, other));
            }

            assertThat(currentGroupIds(chulsuAdmin)).containsExactly(sqlStudy.getId());
        }

        @Test
        @DisplayName("TC-009 삭제된 그룹은 반환하지 않는다")
        void excludesDeletedGroups() {
            fx.assignLeader(sqlStudy, chulsuEnrollment);
            em.getEntityManager()
                    .createNativeQuery("UPDATE activity_group SET deleted_at = NOW(6) WHERE id = " + sqlStudy.getId())
                    .executeUpdate();

            assertThat(currentGroupIds(chulsuAdmin)).isEmpty();
        }

        @Test
        @DisplayName("TC-010 삭제된 관리자 계정은 그룹을 찾지 못한다")
        void deletedAdminFindsNothing() {
            fx.assignLeader(sqlStudy, chulsuEnrollment);
            em.find(Admin.class, chulsuAdmin.getId()).softDelete();
            em.flush();

            assertThat(currentGroupIds(chulsuAdmin)).isEmpty();
        }
    }
}
