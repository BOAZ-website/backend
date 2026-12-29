package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.StudyKind;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 그룹 목록·상세 조회(ATT-24·25). 실제 MySQL에 반기·주차·그룹·그룹장·구성원을 저장해 확인한다. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, GroupQueryService.class, GroupAssembler.class})
@ActiveProfiles("test")
@DisplayName("그룹 조회")
class GroupQueryServiceTest extends TestcontainersBase {

    private static final GroupQueryService.Filter NO_FILTER = new GroupQueryService.Filter(null, null, null);

    @Autowired TestEntityManager em;
    @Autowired GroupQueryService service;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule schedule;

    /** 2026-2 반기. 방학 7/6~8/30(1~8주차), 학기 8/31~12/20(9~24주차). ADV·방학 스터디 시작 7/6, 학기 스터디 시작 9/6. */
    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        schedule = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 30),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 20));
    }

    private SeasonPeriod vacation() {
        return schedule.period(SeasonPeriod.Type.VACATION);
    }

    private SeasonPeriod semester() {
        return schedule.period(SeasonPeriod.Type.SEMESTER);
    }

    private ActivityGroup menmen(SeasonPeriod period, String name, Track track) {
        return em.persistFlushFind(ActivityGroup.builder()
                .activitySeasonId(period.getActivitySeasonId()).seasonPeriodId(period.getId())
                .groupType(GroupType.STUDY).studyKind(StudyKind.MENMEN)
                .name(name).track(track).plannedSessions(7)
                .build());
    }

    private MemberEnrollment enroll(String name, String suffix, int term, SeasonRole role) {
        return fx.enroll(fx.member(name, suffix, term, Track.ENGINEERING, Member.Status.ACTIVE), season, role, null);
    }

    /** 그룹장을 지정한다. 그룹마다 그룹장은 늘 있다(ATT-26). */
    private ActivityGroup withLeader(ActivityGroup group, String leaderName) {
        fx.assignLeader(group, enroll(leaderName, null, 27, SeasonRole.ADV));
        return group;
    }

    private void delete(ActivityGroup group) {
        em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = :now WHERE id = :id")
                .setParameter("now", LocalDateTime.now()).setParameter("id", group.getId()).executeUpdate();
        em.clear();
    }

    @Nested
    @DisplayName("ATT-24 그룹 목록")
    class GroupList {

        @Test
        @DisplayName("TC-001 명세 예시처럼 ADV 팀과 멘멘 → 저장값·기간 종류·계획 회차가 그대로 나오고, ADV 팀은 기간·계획 회차가 null")
        void fields() {
            ActivityGroup adv = withLeader(fx.advTeam(season, "ADV 1팀"), "박지훈");
            ActivityGroup mm = withLeader(menmen(vacation(), "멘멘 스터디 A", Track.ANALYSIS), "최유진");

            List<GroupResponse> groups = service.getGroups(season.getId(), NO_FILTER);

            assertThat(groups).hasSize(2);
            GroupResponse first = groups.get(0);
            assertThat(first.groupId()).isEqualTo(adv.getId());
            assertThat(first.name()).isEqualTo("ADV 1팀");
            assertThat(first.groupType()).isEqualTo(GroupType.ADV_TEAM);
            assertThat(first.studyKind()).isNull();
            assertThat(first.track()).isEqualTo(Track.ENGINEERING);
            assertThat(first.seasonPeriodId()).isNull();
            assertThat(first.periodType()).isNull();
            assertThat(first.plannedSessions()).isNull();
            assertThat(first.version()).isZero();
            GroupResponse second = groups.get(1);
            assertThat(second.groupId()).isEqualTo(mm.getId());
            assertThat(second.studyKind()).isEqualTo(StudyKind.MENMEN);
            assertThat(second.track()).isEqualTo(Track.ANALYSIS);
            assertThat(second.seasonPeriodId()).isEqualTo(vacation().getId());
            assertThat(second.periodType()).isEqualTo(SeasonPeriod.Type.VACATION);
            assertThat(second.plannedSessions()).isEqualTo(7);
        }

        @Test
        @DisplayName("TC-002 삭제한 그룹은 목록에서 빠진다")
        void excludesDeleted() {
            ActivityGroup live = withLeader(fx.advTeam(season, "ADV 1팀"), "박지훈");
            ActivityGroup deleted = withLeader(fx.advTeam(season, "ADV 2팀"), "이서연");
            delete(deleted);

            assertThat(service.getGroups(season.getId(), NO_FILTER))
                    .extracting(GroupResponse::groupId).containsExactly(live.getId());
        }

        @Test
        @DisplayName("TC-003 필터 조합: 종류·스터디 종류·기간. 스터디 종류나 기간을 주면 ADV 팀은 빠진다")
        void filters() {
            ActivityGroup adv = withLeader(fx.advTeam(season, "ADV 1팀"), "박지훈");
            ActivityGroup mm = withLeader(menmen(vacation(), "멘멘 A", Track.ANALYSIS), "최유진");
            ActivityGroup vacationStudy = withLeader(fx.generalStudy(vacation(), "방학 스터디"), "이서연");
            ActivityGroup semesterStudy = withLeader(fx.generalStudy(semester(), "학기 스터디"), "정하늘");

            assertThat(ids(new GroupQueryService.Filter(Set.of(GroupType.ADV_TEAM), null, null)))
                    .containsExactly(adv.getId());
            assertThat(ids(new GroupQueryService.Filter(Set.of(GroupType.STUDY), Set.of(StudyKind.MENMEN), null)))
                    .containsExactly(mm.getId());
            assertThat(ids(new GroupQueryService.Filter(null, Set.of(StudyKind.GENERAL), null)))
                    .containsExactly(vacationStudy.getId(), semesterStudy.getId());
            assertThat(ids(new GroupQueryService.Filter(null, null, Set.of(semester().getId()))))
                    .containsExactly(semesterStudy.getId());
            assertThat(ids(new GroupQueryService.Filter(Set.of(), Set.of(), Set.of()))).hasSize(4);
        }

        private List<Long> ids(GroupQueryService.Filter filter) {
            return service.getGroups(season.getId(), filter).stream().map(GroupResponse::groupId).toList();
        }

        @Test
        @DisplayName("TC-004 정렬은 종류(ADV_TEAM → STUDY) → 스터디 종류(MENMEN → GENERAL) → 기간(방학 → 학기) → 이름")
        void fixedOrder() {
            ActivityGroup semesterGa = withLeader(fx.generalStudy(semester(), "가 스터디"), "a");
            ActivityGroup vacationNa = withLeader(fx.generalStudy(vacation(), "나 스터디"), "b");
            ActivityGroup vacationGa = withLeader(fx.generalStudy(vacation(), "가 스터디"), "c");
            ActivityGroup menmenDa = withLeader(menmen(vacation(), "다 멘멘", Track.ANALYSIS), "d");
            ActivityGroup advB = withLeader(fx.advTeam(season, "B팀"), "e");
            ActivityGroup advA = withLeader(fx.advTeam(season, "A팀"), "f");

            assertThat(service.getGroups(season.getId(), NO_FILTER)).extracting(GroupResponse::groupId)
                    .containsExactly(advA.getId(), advB.getId(), menmenDa.getId(), vacationGa.getId(),
                            vacationNa.getId(), semesterGa.getId());
        }

        @Test
        @DisplayName("TC-005 구성원 수는 소속 행 수(구성원인 그룹장 포함)이고, 활동 1주차는 시작일이 속한 주차를 휴강이어도 그대로 준다")
        void memberCountAndFirstWeek() {
            ActivitySeason voided = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.ACTIVE);
            AttendanceFixtures.Schedule voidedSchedule = fx.schedule(voided, LocalDate.of(2027, 1, 4),
                    LocalDate.of(2027, 2, 28), LocalDate.of(2027, 3, 1), LocalDate.of(2027, 6, 20), 1);
            ActivityGroup adv = fx.advTeam(voided, "ADV 1팀");
            MemberEnrollment leader = fx.enroll(fx.member("박지훈"), voided);
            fx.assignLeader(adv, leader);
            fx.addMember(adv, leader);
            fx.addMember(adv, fx.enroll(fx.member("김민수"), voided));
            ActivityGroup empty = fx.advTeam(voided, "ADV 2팀");
            fx.assignLeader(empty, fx.enroll(fx.member("이서연"), voided));

            List<GroupResponse> groups = service.getGroups(voided.getId(), NO_FILTER);

            assertThat(groups.get(0).memberCount()).isEqualTo(2);
            assertThat(groups.get(1).memberCount()).isZero();
            assertThat(voidedSchedule.week(1).isVoided()).isTrue();
            assertThat(groups.get(0).activityFirstWeek())
                    .isEqualTo(new GroupResponse.FirstWeek(voidedSchedule.week(1).getId(), 1));
        }

        @Test
        @DisplayName("TC-006 leader는 현재 그룹장의 등록 id·회원 id·이름·동명이인 표시 네 값이고, 해임한 그룹장은 나오지 않는다")
        void leader() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment previous = enroll("박지훈", null, 27, SeasonRole.ADV);
            MemberEnrollment current = enroll("김민수", "98", 28, SeasonRole.BASE);
            fx.changeLeader(fx.assignLeader(adv, previous), current);

            GroupResponse.Leader leader = service.getGroups(season.getId(), NO_FILTER).get(0).leader();

            assertThat(leader).isEqualTo(new GroupResponse.Leader(current.getId(), current.getMemberId(), "김민수", "98"));
        }

        @Test
        @DisplayName("TC-007 [예외] 반기가 없으면 404 SEASON_NOT_FOUND")
        void seasonNotFound() {
            assertThatThrownBy(() -> service.getGroups(999_999L, NO_FILTER))
                    .isInstanceOf(CustomException.class)
                    .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.SEASON_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("ATT-25 그룹 상세")
    class GroupDetail {

        @Test
        @DisplayName("TC-001 상세 필드: 반기 id·종류·기간·계획 회차·version·현재 그룹장")
        void fields() {
            ActivityGroup mm = menmen(vacation(), "멘멘 스터디 A", Track.ANALYSIS);
            MemberEnrollment leader = enroll("최유진", null, 28, SeasonRole.BASE);
            fx.assignLeader(mm, leader);

            GroupDetailResponse detail = service.getGroup(mm.getId());

            assertThat(detail.id()).isEqualTo(mm.getId());
            assertThat(detail.seasonId()).isEqualTo(season.getId());
            assertThat(detail.name()).isEqualTo("멘멘 스터디 A");
            assertThat(detail.groupType()).isEqualTo(GroupType.STUDY);
            assertThat(detail.studyKind()).isEqualTo(StudyKind.MENMEN);
            assertThat(detail.track()).isEqualTo(Track.ANALYSIS);
            assertThat(detail.seasonPeriodId()).isEqualTo(vacation().getId());
            assertThat(detail.periodType()).isEqualTo(SeasonPeriod.Type.VACATION);
            assertThat(detail.plannedSessions()).isEqualTo(7);
            assertThat(detail.version()).isZero();
            assertThat(detail.leader())
                    .isEqualTo(new GroupResponse.Leader(leader.getId(), leader.getMemberId(), "최유진", null));
            assertThat(detail.members()).isEmpty();
            assertThat(detail.memberCount()).isZero();
        }

        @Test
        @DisplayName("TC-002 구성원은 기수 내림차순 → 이름 순이고, 구성원인 그룹장은 목록에 그대로 들어간다")
        void memberOrder() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment leader = enroll("박지훈", null, 27, SeasonRole.ADV);
            fx.assignLeader(adv, leader);
            MemberEnrollment younger = enroll("가나다", null, 28, SeasonRole.BASE);
            MemberEnrollment older = enroll("가나다", null, 26, SeasonRole.COMPLETED);
            MemberEnrollment sameTerm = enroll("나다라", null, 28, SeasonRole.BASE);
            fx.addMember(adv, older);
            fx.addMember(adv, leader);
            fx.addMember(adv, sameTerm);
            fx.addMember(adv, younger);

            GroupDetailResponse detail = service.getGroup(adv.getId());

            assertThat(detail.members()).extracting(GroupDetailResponse.Member::enrollmentId)
                    .containsExactly(younger.getId(), sameTerm.getId(), leader.getId(), older.getId());
            assertThat(detail.memberCount()).isEqualTo(4);
            GroupDetailResponse.Member first = detail.members().get(0);
            assertThat(first.membershipId()).isNotNull();
            assertThat(first.memberId()).isEqualTo(younger.getMemberId());
            assertThat(first.term()).isEqualTo(28);
            assertThat(first.seasonRole()).isEqualTo(SeasonRole.BASE);
        }

        @Test
        @DisplayName("TC-003 활동 1주차: ADV 팀은 ADV 시작일(BASE 시작일과 다른 주), 방학 스터디는 방학 스터디 시작일, 학기 스터디는 학기 스터디 시작일이 속한 공통 주차")
        void firstWeek() {
            ActivitySeason split = fx.season(ActivitySeason.builder()
                    .name("27-1").baseTerm(30).advTerm(29)
                    .baseStartOn(LocalDate.of(2027, 1, 4)).advStartOn(LocalDate.of(2027, 1, 11))
                    .vacationStudyStartOn(LocalDate.of(2027, 1, 18)).semesterStudyStartOn(LocalDate.of(2027, 3, 8))
                    .year(2027).half(ActivitySeason.Half.H1).status(ActivitySeason.Status.ACTIVE)
                    .scoreRuleSetId(season.getScoreRuleSetId())
                    .build());
            AttendanceFixtures.Schedule splitSchedule = fx.schedule(split, LocalDate.of(2027, 1, 4),
                    LocalDate.of(2027, 2, 28), LocalDate.of(2027, 3, 1), LocalDate.of(2027, 6, 20));
            ActivityGroup adv = fx.advTeam(split, "ADV 1팀");
            fx.assignLeader(adv, fx.enroll(fx.member("박지훈"), split));
            ActivityGroup vacationStudy = fx.generalStudy(splitSchedule.period(SeasonPeriod.Type.VACATION), "방학 스터디");
            fx.assignLeader(vacationStudy, fx.enroll(fx.member("이서연"), split));
            ActivityGroup semesterStudy = fx.generalStudy(splitSchedule.period(SeasonPeriod.Type.SEMESTER), "학기 스터디");
            fx.assignLeader(semesterStudy, fx.enroll(fx.member("정하늘"), split));

            assertThat(service.getGroup(adv.getId()).activityFirstWeek())
                    .isEqualTo(new GroupResponse.FirstWeek(splitSchedule.week(2).getId(), 2));
            assertThat(service.getGroup(vacationStudy.getId()).activityFirstWeek())
                    .isEqualTo(new GroupResponse.FirstWeek(splitSchedule.week(3).getId(), 3));
            assertThat(service.getGroup(semesterStudy.getId()).activityFirstWeek())
                    .isEqualTo(new GroupResponse.FirstWeek(splitSchedule.week(10).getId(), 10));
        }

        @Test
        @DisplayName("TC-004 min_allowed는 기간 하한(방학 7·학기 10)이고 ADV 팀은 null")
        void minAllowed() {
            ActivityGroup adv = withLeader(fx.advTeam(season, "ADV 1팀"), "박지훈");
            ActivityGroup vacationStudy = withLeader(fx.generalStudy(vacation(), "방학 스터디"), "이서연");
            ActivityGroup semesterStudy = withLeader(fx.generalStudy(semester(), "학기 스터디"), "정하늘");

            assertThat(service.getGroup(adv.getId()).minAllowed()).isNull();
            assertThat(service.getGroup(vacationStudy.getId()).minAllowed()).isEqualTo(7);
            assertThat(service.getGroup(semesterStudy.getId()).minAllowed()).isEqualTo(10);
        }

        @Test
        @DisplayName("TC-006 min_allowed는 회차 행과 제출(상태 무관)이 쓴 가장 큰 회차 번호가 기간 하한보다 크면 그 번호다")
        void minAllowedByUsedRound() {
            ActivityGroup study = withLeader(fx.generalStudy(vacation(), "방학 스터디"), "이서연");
            fx.studyRound(study, 8, null);
            assertThat(service.getGroup(study.getId()).minAllowed()).isEqualTo(8);

            fx.studySubmission(study, schedule.week(1), 9, LocalDate.of(2026, 7, 7), AttendanceSubmission.Status.PENDING,
                    fx.enroll(fx.member("김민수"), season));
            assertThat(service.getGroup(study.getId()).minAllowed()).isEqualTo(9);
        }

        @Test
        @DisplayName("TC-005 [예외] 없는 그룹과 삭제한 그룹은 404 GROUP_NOT_FOUND")
        void notFound() {
            ActivityGroup deleted = withLeader(fx.advTeam(season, "ADV 1팀"), "박지훈");
            delete(deleted);

            for (Long id : List.of(999_999L, deleted.getId())) {
                assertThatThrownBy(() -> service.getGroup(id))
                        .isInstanceOf(CustomException.class)
                        .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.GROUP_NOT_FOUND);
            }
        }
    }
}
