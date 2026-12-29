package com.boaz.backend.global.security.authz;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.HostAccountFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.service.SeasonSchedule;
import com.boaz.backend.domain.attendance.service.StoredSeasonSchedule;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.support.TestcontainersBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 담당 그룹 판정 격자. 실제 MySQL에 그룹장 관계를 만들고, 유효 권한({@link EffectivePermissions}의 리더십 파생)과
 * {@link ScopeGuard#checkGroupEntry}를 이어 본다. ADV 리더 입력(ATT-67~69, 출결-05)은 서비스가 있지만 스터디 리더 입력
 * (ATT-70·71, 출결-06)은 아직 없어, 두 그룹 종류를 같은 격자로 보려고 서비스 대신 두 컴포넌트를 직접 부른다. 기대값은
 * ATT-67~71의 "필요한 permission"·"대상 조건"과 #285 오너 결정(2026-12-24)에서 옮겼다.
 *
 * <ul>
 *   <li>리더 경로는 HOST 전용이라 모든 그룹 권한(운영지원팀)으로는 통과하지 않는다.</li>
 *   <li>반기 ACTIVE면 스터디 운영 기간이 끝나도 통과한다. DRAFT·ARCHIVED 반기 그룹은 그룹장이어도 403이다.</li>
 *   <li>마감이 지난 주차도 막지 않는다(지각 제출). ADV는 리더 입력 시작 주차 전이면 409 LEADER_ENTRY_NOT_OPEN이다.</li>
 * </ul>
 *
 * <p>설계 6.2의 주체 중 "담당 그룹 permission을 오버라이드로 회수한 스터디장"은 없다. 커스텀 권한(ADMIN-12)이
 * {@code _OWN_GROUP_} 권한을 받지 않는다. 동작 중 삭제는 리더 경로에 없다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, EffectivePermissions.class, ScopeGuard.class})
@ActiveProfiles("test")
@DisplayName("담당 그룹 판정 격자(checkGroupEntry + 리더십 파생)")
class GroupEntryScopeGridTest extends TestcontainersBase {

    private static final int ADV_ENTRY_FROM = 4;

    @Autowired TestEntityManager em;
    @Autowired EffectivePermissions effectivePermissions;
    @Autowired ScopeGuard scopeGuard;

    private AttendanceFixtures fx;
    private HostAccountFixtures accounts;
    private ActivitySeason active;
    private AttendanceFixtures.Schedule schedule;
    private final Map<Long, Map<Long, MemberEnrollment>> enrollments = new HashMap<>();

    enum Subject {
        OPS("운영지원팀"),
        OPERATOR_LEADER("운영진 겸임 그룹장"),
        HOST_LEADER("전업 그룹장(HOST)"),
        OTHER_GROUP_LEADER("다른 그룹 그룹장"),
        REVOKED_LEADER("해임된 그룹장");

        final String label;

        Subject(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * @param weekNo ADV 쓰기의 공통 주차 번호. 2026-2 반기는 7/6에 시작하고 ADV 1주차가 공통 1주차다.
     */
    enum Scenario {
        STUDY_READ("스터디 조회", ActivitySeason.Status.ACTIVE, GroupType.STUDY, AccessAction.READ, null),
        STUDY_WRITE("스터디 제출", ActivitySeason.Status.ACTIVE, GroupType.STUDY, AccessAction.WRITE, null),
        ENDED_STUDY_WRITE("운영 기간 끝난 스터디 제출", ActivitySeason.Status.ACTIVE, GroupType.STUDY, AccessAction.WRITE, null),
        ADV_READ("ADV 조회", ActivitySeason.Status.ACTIVE, GroupType.ADV_TEAM, AccessAction.READ, null),
        ADV_WRITE("ADV 제출(시작 주차)", ActivitySeason.Status.ACTIVE, GroupType.ADV_TEAM, AccessAction.WRITE, 4),
        ADV_WRITE_BEFORE_ENTRY("ADV 시작 주차 전 제출", ActivitySeason.Status.ACTIVE, GroupType.ADV_TEAM,
                AccessAction.WRITE, 3),
        ADV_WRITE_CLOSED_WEEK("ADV 마감 지난 주차 제출", ActivitySeason.Status.ACTIVE, GroupType.ADV_TEAM,
                AccessAction.WRITE, 5),
        DRAFT_READ("시작 전 그룹 조회", ActivitySeason.Status.DRAFT, GroupType.STUDY, AccessAction.READ, null),
        ARCHIVED_READ("종료된 반기 그룹 조회", ActivitySeason.Status.ARCHIVED, GroupType.STUDY, AccessAction.READ, null);

        final String label;
        final ActivitySeason.Status seasonStatus;
        final GroupType type;
        final AccessAction action;
        final Integer weekNo;

        Scenario(String label, ActivitySeason.Status seasonStatus, GroupType type, AccessAction action,
                 Integer weekNo) {
            this.label = label;
            this.seasonStatus = seasonStatus;
            this.type = type;
            this.action = action;
            this.weekNo = weekNo;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** O = 통과, X = 403 ACCESS_DENIED, L = 409 LEADER_ENTRY_NOT_OPEN. 열 순서는 {@link Scenario} 선언 순서. */
    private static final String[] GRID = {
            //                     S_R  S_W  끝난S_W A_R  A_W  A_전  A_마감 시작전 종료
            "OPS                  X    X    X      X    X    X    X     X    X",
            "OPERATOR_LEADER      O    O    O      O    O    L    O     X    X",
            "HOST_LEADER          O    O    O      O    O    L    O     X    X",
            "OTHER_GROUP_LEADER   X    X    X      X    X    X    X     X    X",
            "REVOKED_LEADER       X    X    X      X    X    X    X     X    X",
    };

    static Stream<Arguments> grid() {
        Scenario[] scenarios = Scenario.values();
        return IntStream.range(0, GRID.length).boxed().flatMap(row -> {
            String[] cells = GRID[row].trim().split("\\s+");
            Subject subject = Subject.valueOf(cells[0]);
            if (subject.ordinal() != row || cells.length != scenarios.length + 1) {
                throw new IllegalStateException("격자 행이 맞지 않음: " + GRID[row]);
            }
            return IntStream.range(0, scenarios.length)
                    .mapToObj(col -> Arguments.of(subject, scenarios[col], cells[col + 1]));
        });
    }

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        accounts = new HostAccountFixtures(em);
        active = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        schedule = fx.schedule(active, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 30),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 20));
        em.getEntityManager().createNativeQuery(
                        "UPDATE activity_season SET adv_leader_entry_from_week_no = :from WHERE id = :id")
                .setParameter("from", ADV_ENTRY_FROM).setParameter("id", active.getId()).executeUpdate();
    }

    private MemberEnrollment enrollment(Member member, ActivitySeason season) {
        return enrollments.computeIfAbsent(season.getId(), k -> new HashMap<>())
                .computeIfAbsent(member.getId(), k -> fx.enroll(member, season));
    }

    private ActivityGroup group(Scenario scenario, ActivitySeason season, String name) {
        if (scenario.type == GroupType.ADV_TEAM) {
            return fx.advTeam(season, name);
        }
        if (scenario == Scenario.ENDED_STUDY_WRITE) {
            // 방학 스터디 운영 기간은 학기 스터디 시작일(2026-09-06) 전날까지라 이미 끝났다.
            return fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), name);
        }
        SeasonPeriod period = season.getId().equals(active.getId())
                ? schedule.period(SeasonPeriod.Type.SEMESTER) : fx.period(season, SeasonPeriod.Type.SEMESTER);
        return fx.generalStudy(period, name);
    }

    private ActivitySeason targetSeason(Scenario scenario) {
        return switch (scenario.seasonStatus) {
            case ACTIVE -> active;
            case DRAFT -> fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            case ARCHIVED -> fx.season(2025, ActivitySeason.Half.H2, ActivitySeason.Status.ARCHIVED);
        };
    }

    /** 주체와 대상 그룹을 만들고 판정 결과를 O·X·L로 돌려준다. */
    private String outcome(Subject subject, Scenario scenario) {
        ActivitySeason season = targetSeason(scenario);
        ActivityGroup target = group(scenario, season, "대상 그룹");
        Member member = fx.member("주체");
        Admin account = subject == Subject.OPS || subject == Subject.OPERATOR_LEADER
                ? accounts.operator(member, subject == Subject.OPS ? Admin.TeamName.운영지원팀 : Admin.TeamName.기획팀)
                : fx.admin(member);
        MemberEnrollment someone = enrollment(fx.member("다른 그룹장"), season);

        switch (subject) {
            case OPS -> fx.assignLeader(target, someone);
            case OPERATOR_LEADER, HOST_LEADER -> fx.assignLeader(target, enrollment(member, season));
            case OTHER_GROUP_LEADER -> {
                fx.assignLeader(target, someone);
                fx.assignLeader(group(scenario, active, "주체의 그룹"), enrollment(member, active));
            }
            case REVOKED_LEADER -> {
                AdminGroupLeader revoked = fx.assignLeader(target, enrollment(member, season));
                fx.changeLeader(revoked, someone);
                fx.assignLeader(group(scenario, active, "주체의 그룹"), enrollment(member, active));
            }
        }
        em.flush();
        em.clear();

        Admin principal = em.find(Admin.class, account.getId());
        Set<Permission> permissions = effectivePermissions.of(principal);
        ActivitySeason loadedSeason = em.find(ActivitySeason.class, season.getId());
        SeasonSchedule seasonSchedule = scenario.weekNo == null ? null : storedSchedule(loadedSeason);
        try {
            scopeGuard.checkGroupEntry(principal, permissions, em.find(ActivityGroup.class, target.getId()),
                    loadedSeason, scenario.action, seasonSchedule, scenario.weekNo);
            return "O";
        } catch (CustomException e) {
            return switch (e.getErrorCode()) {
                case ACCESS_DENIED -> "X";
                case LEADER_ENTRY_NOT_OPEN -> "L";
                default -> e.getErrorCode().name();
            };
        }
    }

    private SeasonSchedule storedSchedule(ActivitySeason season) {
        List<SeasonPeriod> periods = em.getEntityManager().createQuery(
                "SELECT p FROM SeasonPeriod p WHERE p.activitySeasonId = :id", SeasonPeriod.class)
                .setParameter("id", season.getId()).getResultList();
        List<SeasonWeek> weeks = em.getEntityManager().createQuery(
                "SELECT w FROM SeasonWeek w WHERE w.activitySeasonId = :id", SeasonWeek.class)
                .setParameter("id", season.getId()).getResultList();
        return StoredSeasonSchedule.of(season, periods, weeks).schedule();
    }

    @ParameterizedTest(name = "{0}, {1}: {2}")
    @DisplayName("TC-001 주체(운영지원팀·운영진 겸임 그룹장·전업 그룹장·다른 그룹 그룹장·해임된 그룹장) × 동작 격자")
    @MethodSource("grid")
    void grid(Subject subject, Scenario scenario, String expected) {
        assertThat(outcome(subject, scenario)).isEqualTo(expected);
    }
}
