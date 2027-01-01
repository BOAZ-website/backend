package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.ParallelQuitType;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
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
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 주차별 출결 대상 판정. 실제 MySQL에 팀원을 저장하고 조회한 행으로 확인한다.
 *
 * <p>주차는 2026-07-06(월)부터 7일씩이다. 3주차는 07-20(월)~07-26(일)이다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvRosterPolicy.class})
@ActiveProfiles("test")
@DisplayName("주차별 출결 대상 판정")
class AdvRosterPolicyTest extends TestcontainersBase {

    private static final LocalDate WEEK3_MONDAY = LocalDate.of(2026, 7, 20);
    private static final LocalDate WEEK3_SUNDAY = LocalDate.of(2026, 7, 26);

    @Autowired TestEntityManager em;
    @Autowired AdvRosterPolicy policy;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private ActivityGroup own;
    private ActivityGroup parallel;
    private MemberEnrollment member;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        own = fx.advTeam(season, "ADV 1팀", Track.ENGINEERING);
        parallel = fx.advTeam(season, "ADV 2팀", Track.ANALYSIS);
        member = fx.enroll(fx.member("박지훈", null, 27, Track.ENGINEERING, Member.Status.ACTIVE), season,
                SeasonRole.ADV, Track.ANALYSIS);
    }

    private TeamMemberRow rowOf(ActivityGroup team) {
        em.flush();
        em.clear();
        return policy.membersOf(List.of(team.getId())).get(team.getId()).get(0);
    }

    /** 1~5주차 가운데 출결 대상인 주차. */
    private List<Integer> targetWeeks(ActivityGroup team) {
        TeamMemberRow row = rowOf(team);
        return IntStream.rangeClosed(1, 5).boxed()
                .filter(no -> AdvRosterPolicy.isTarget(row, LocalDate.of(2026, 7, 5).plusWeeks(no))).toList();
    }

    @Test
    @DisplayName("TC-001 휴동·포기·배정일이 없는 팀원(배정일 컬럼 추가 전 회원)은 모든 주차의 대상이다")
    void plainMember() {
        fx.addMember(own, member);

        assertThat(rowOf(own)).extracting(TeamMemberRow::getAssignedOn, TeamMemberRow::getIsOnLeave,
                TeamMemberRow::getParallelQuitOn).containsExactly(null, false, null);
        assertThat(targetWeeks(own)).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    @DisplayName("TC-002 휴동한 회원은 두 팀 모두 어느 주차에도 대상이 아니지만 팀원으로는 남는다. 휴동을 풀면 다시 대상이다")
    void onLeave() {
        fx.addMember(own, member);
        fx.addMember(parallel, member);
        fx.setOnLeave(member, true);

        assertThat(targetWeeks(own)).isEmpty();
        assertThat(targetWeeks(parallel)).isEmpty();
        assertThat(policy.lockMembers(own.getId(), List.of(member.getId()))).containsExactly(member.getId());

        fx.setOnLeave(member, false);
        assertThat(targetWeeks(own)).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    @DisplayName("TC-003 병행을 포기하면 병행 부문 팀에서만 포기일이 든 주차부터 대상이 아니다. 포기일이 월요일이든 일요일이든 같다")
    void parallelQuit() {
        fx.addMember(own, member);
        fx.addMember(parallel, member);

        for (LocalDate quitOn : List.of(WEEK3_MONDAY, WEEK3_SUNDAY)) {
            fx.quitParallel(member, quitOn, ParallelQuitType.GIVE_UP);
            assertThat(targetWeeks(parallel)).as("%s", quitOn).containsExactly(1, 2);
            assertThat(rowOf(parallel).getParallelQuitOn()).isEqualTo(quitOn);
            assertThat(targetWeeks(own)).as("%s", quitOn).containsExactly(1, 2, 3, 4, 5);
            assertThat(rowOf(own).getParallelQuitOn()).isNull();
        }
    }

    @Test
    @DisplayName("TC-004 배정일이 든 주차부터 대상이고 그보다 앞 주차는 아니다. 배정일이 월요일이든 일요일이든 같다")
    void assigned() {
        fx.addMember(own, member, WEEK3_MONDAY);
        fx.addMember(parallel, member, WEEK3_SUNDAY);

        assertThat(rowOf(own).getAssignedOn()).isEqualTo(WEEK3_MONDAY);
        assertThat(targetWeeks(own)).containsExactly(3, 4, 5);
        assertThat(targetWeeks(parallel)).containsExactly(3, 4, 5);
    }

    @Test
    @DisplayName("TC-005 두 팀에 속한 병행 회원은 배정일을 팀마다 따로 본다. 배정한 뒤 포기하면 그 사이 주차만 대상이다")
    void perTeam() {
        fx.addMember(own, member);
        fx.addMember(parallel, member, LocalDate.of(2026, 7, 15));
        fx.quitParallel(member, LocalDate.of(2026, 7, 29), ParallelQuitType.FORCE_MAJEURE);

        assertThat(targetWeeks(own)).containsExactly(1, 2, 3, 4, 5);
        assertThat(targetWeeks(parallel)).containsExactly(2, 3);
    }
}
