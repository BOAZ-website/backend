package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.response.RosterCountResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.ParallelQuitType;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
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
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/** 반기 명단 조회(ATT-18). 실제 MySQL에 회원·등록을 저장해 확인한다. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, RosterQueryService.class, RosterAssembler.class})
@ActiveProfiles("test")
@DisplayName("반기 명단 조회")
class RosterQueryServiceTest extends TestcontainersBase {

    private static final RosterQueryService.Filter NO_FILTER =
            new RosterQueryService.Filter(null, null, null, null, false);

    @Autowired TestEntityManager em;
    @Autowired RosterQueryService service;

    private AttendanceFixtures fx;
    private ActivitySeason season;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
    }

    private MemberEnrollment enroll(ActivitySeason target, String name, String suffix, int term, Track track,
                                    Member.Status status, SeasonRole role, Track parallel) {
        return fx.enroll(fx.member(name, suffix, term, track, status), target, role, parallel);
    }

    private MemberEnrollment enroll(String name, String suffix, int term, Track track, SeasonRole role) {
        return enroll(season, name, suffix, term, track, Member.Status.ACTIVE, role, null);
    }

    @Nested
    @DisplayName("ATT-18 반기 명단 조회")
    class Roster {

        private MemberEnrollment minsu;
        private MemberEnrollment cancelled;

        @BeforeEach
        void roster() {
            enroll("최유진", null, 26, Track.ANALYSIS, SeasonRole.COMPLETED);
            enroll("박지훈", null, 27, Track.ENGINEERING, SeasonRole.ADV);
            enroll("이서연", null, 28, Track.VISUALIZATION, SeasonRole.BASE);
            enroll("정하늘", null, 27, Track.ANALYSIS, SeasonRole.BASE);
            enroll("김민수", "98", 28, Track.ANALYSIS, SeasonRole.BASE);
            minsu = enroll("김민수", null, 28, Track.ENGINEERING, SeasonRole.BASE);
            cancelled = enroll("취소됨", null, 27, Track.ENGINEERING, SeasonRole.ADV);
            fx.cancel(cancelled);
        }

        @Test
        @DisplayName("TC-001 구분 → 기수 내림차순 → 이름 → 동명이인 표시(NULL 먼저) 순. 등록 취소 행은 빼고, 요약은 기수·구분별 인원")
        void sortedRoster() {
            RosterResponse roster = service.getRoster(season.getId(), NO_FILTER);

            assertThat(roster.enrollments()).extracting(RosterResponse.Enrollment::name,
                            RosterResponse.Enrollment::nameSuffix, RosterResponse.Enrollment::seasonRole)
                    .containsExactly(
                            tuple("김민수", null, SeasonRole.BASE),
                            tuple("김민수", "98", SeasonRole.BASE),
                            tuple("이서연", null, SeasonRole.BASE),
                            tuple("정하늘", null, SeasonRole.BASE),
                            tuple("박지훈", null, SeasonRole.ADV),
                            tuple("최유진", null, SeasonRole.COMPLETED));
            assertThat(roster.totalCount()).isEqualTo(6);
            assertThat(roster.summary()).containsExactly(
                    new RosterCountResponse(28, SeasonRole.BASE, 3),
                    new RosterCountResponse(27, SeasonRole.BASE, 1),
                    new RosterCountResponse(27, SeasonRole.ADV, 1),
                    new RosterCountResponse(26, SeasonRole.COMPLETED, 1));

            RosterResponse.Enrollment first = roster.enrollments().get(0);
            assertThat(first.enrollmentId()).isEqualTo(minsu.getId());
            assertThat(first.memberId()).isEqualTo(minsu.getMemberId()).isNotEqualTo(minsu.getId());
            assertThat(first).extracting(RosterResponse.Enrollment::term, RosterResponse.Enrollment::track,
                            RosterResponse.Enrollment::memberStatus, RosterResponse.Enrollment::menmenJoined,
                            RosterResponse.Enrollment::parallelTrack, RosterResponse.Enrollment::isParallelCompleted,
                            RosterResponse.Enrollment::note, RosterResponse.Enrollment::groups,
                            RosterResponse.Enrollment::isCancelled, RosterResponse.Enrollment::version)
                    .containsExactly(28, Track.ENGINEERING, Member.Status.ACTIVE, true, null, null, null, List.of(),
                            false, 0L);
        }

        @Test
        @DisplayName("TC-002 필터: 기수·구분·부문은 여러 값, keyword는 앞뒤 공백을 빼고 이름 부분 일치. 요약은 필터와 무관")
        void filters() {
            RosterResponse filtered = service.getRoster(season.getId(), new RosterQueryService.Filter(
                    Set.of(28, 27), Set.of(SeasonRole.BASE), Set.of(Track.ENGINEERING, Track.ANALYSIS), " 김 ", false));

            assertThat(filtered.enrollments()).extracting(RosterResponse.Enrollment::name,
                            RosterResponse.Enrollment::nameSuffix)
                    .containsExactly(tuple("김민수", null), tuple("김민수", "98"));
            assertThat(filtered.totalCount()).isEqualTo(2);
            assertThat(filtered.summary()).hasSize(4);

            assertThat(service.getRoster(season.getId(),
                    new RosterQueryService.Filter(Set.of(), Set.of(), Set.of(), "   ", false)).totalCount())
                    .as("빈 필터와 공백 keyword는 조건이 없다").isEqualTo(6);
            assertThat(service.getRoster(season.getId(),
                    new RosterQueryService.Filter(Set.of(27), Set.of(SeasonRole.ADV, SeasonRole.COMPLETED),
                            null, null, false)).enrollments())
                    .extracting(RosterResponse.Enrollment::name).containsExactly("박지훈");
        }

        @Test
        @DisplayName("TC-003 include_cancelled → 등록 취소 행도 is_cancelled=true로 넣는다. 요약에는 넣지 않는다")
        void includeCancelled() {
            RosterResponse roster = service.getRoster(season.getId(),
                    new RosterQueryService.Filter(null, null, null, null, true));

            assertThat(roster.totalCount()).isEqualTo(7);
            assertThat(roster.enrollments()).filteredOn(RosterResponse.Enrollment::isCancelled)
                    .extracting(RosterResponse.Enrollment::enrollmentId).containsExactly(cancelled.getId());
            assertThat(roster.enrollments()).extracting(RosterResponse.Enrollment::name)
                    .containsSubsequence("박지훈", "취소됨", "최유진");
            assertThat(roster.summary()).contains(new RosterCountResponse(27, SeasonRole.ADV, 1));
        }

        @Test
        @DisplayName("TC-004 [예외] 없는 반기 → SEASON_NOT_FOUND")
        void notFound() {
            assertThatThrownBy(() -> service.getRoster(999_999L, NO_FILTER))
                    .extracting("errorCode").isEqualTo(ErrorCode.SEASON_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-010 행마다 소속 그룹을 종류(ADV 팀 → 스터디) → 이름 순으로 넣고, 삭제한 그룹은 뺀다. 소속이 없으면 빈 배열")
        void groups() {
            ActivityGroup adv = fx.advTeam(season, "ADV 2팀");
            ActivityGroup general = fx.generalStudy(fx.period(season, SeasonPeriod.Type.SEMESTER), "다 스터디");
            ActivityGroup menmen = fx.menmen(fx.period(season, SeasonPeriod.Type.VACATION), "가 멘멘", Track.ENGINEERING);
            ActivityGroup deleted = fx.advTeam(season, "ADV 1팀");
            fx.addMember(general, minsu);
            fx.addMember(menmen, minsu);
            fx.addMember(adv, minsu);
            fx.addMember(deleted, minsu);
            em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = NOW() WHERE id = :id")
                    .setParameter("id", deleted.getId()).executeUpdate();
            em.clear();

            List<RosterResponse.Enrollment> rows = service.getRoster(season.getId(), NO_FILTER).enrollments();

            assertThat(rows.get(0).enrollmentId()).isEqualTo(minsu.getId());
            assertThat(rows.get(0).groups()).containsExactly(
                    new RosterResponse.Group(adv.getId(), "ADV 2팀", ActivityGroup.GroupType.ADV_TEAM, null),
                    new RosterResponse.Group(menmen.getId(), "가 멘멘", ActivityGroup.GroupType.STUDY,
                            ActivityGroup.StudyKind.MENMEN),
                    new RosterResponse.Group(general.getId(), "다 스터디", ActivityGroup.GroupType.STUDY,
                            ActivityGroup.StudyKind.GENERAL));
            assertThat(rows.subList(1, rows.size())).allSatisfy(row -> assertThat(row.groups()).isEmpty());
        }
    }

    @Nested
    @DisplayName("ATT-18 반기 명단 조회 — 병행 수료")
    class Parallel {

        @Test
        @DisplayName("TC-005 병행 수료: 같은 병행 부문의 BASE·ADV 등록이 모두 ARCHIVED 반기에 있고 회원이 COMPLETED일 때만 true, 병행이 아니면 null. "
                + "두 등록 가운데 하나라도 병행을 포기했으면 false")
        void parallelCompleted() {
            ActivitySeason baseSeason = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            ActivitySeason advSeason = fx.season(2025, ActivitySeason.Half.H2, ActivitySeason.Status.ARCHIVED);

            Member done = fx.member("수료", null, 26, Track.ENGINEERING, Member.Status.COMPLETED);
            fx.enroll(done, baseSeason, SeasonRole.BASE, Track.ANALYSIS);
            fx.enroll(done, advSeason, SeasonRole.ADV, Track.ANALYSIS);
            fx.enroll(done, season, SeasonRole.COMPLETED, Track.ANALYSIS);

            Member advActive = fx.member("ADV진행", null, 27, Track.ENGINEERING, Member.Status.COMPLETED);
            fx.enroll(advActive, baseSeason, SeasonRole.BASE, Track.ANALYSIS);
            fx.enroll(advActive, season, SeasonRole.ADV, Track.ANALYSIS);

            Member notCompleted = fx.member("미수료", null, 26, Track.ENGINEERING, Member.Status.ACTIVE);
            fx.enroll(notCompleted, baseSeason, SeasonRole.BASE, Track.ANALYSIS);
            fx.enroll(notCompleted, advSeason, SeasonRole.ADV, Track.ANALYSIS);
            fx.enroll(notCompleted, season, SeasonRole.COMPLETED, Track.ANALYSIS);

            Member otherTrack = fx.member("부문다름", null, 26, Track.ENGINEERING, Member.Status.COMPLETED);
            fx.enroll(otherTrack, baseSeason, SeasonRole.BASE, Track.VISUALIZATION);
            fx.enroll(otherTrack, advSeason, SeasonRole.ADV, Track.ANALYSIS);
            fx.enroll(otherTrack, season, SeasonRole.COMPLETED, Track.ANALYSIS);

            Member cancelledAdv = fx.member("ADV취소", null, 26, Track.ENGINEERING, Member.Status.COMPLETED);
            fx.enroll(cancelledAdv, baseSeason, SeasonRole.BASE, Track.ANALYSIS);
            fx.cancel(fx.enroll(cancelledAdv, advSeason, SeasonRole.ADV, Track.ANALYSIS));
            fx.enroll(cancelledAdv, season, SeasonRole.COMPLETED, Track.ANALYSIS);

            // 병행을 포기한 반기가 하나라도 있으면(종류와 관계없이) 수료가 아니다.
            Member quit = fx.member("BASE포기", null, 26, Track.ENGINEERING, Member.Status.COMPLETED);
            fx.quitParallel(fx.enroll(quit, baseSeason, SeasonRole.BASE, Track.ANALYSIS),
                    LocalDate.of(2025, 3, 3), ParallelQuitType.FORCE_MAJEURE);
            fx.enroll(quit, advSeason, SeasonRole.ADV, Track.ANALYSIS);
            fx.enroll(quit, season, SeasonRole.COMPLETED, Track.ANALYSIS);

            enroll("병행없음", null, 28, Track.ENGINEERING, SeasonRole.BASE);

            assertThat(service.getRoster(season.getId(), NO_FILTER).enrollments())
                    .extracting(RosterResponse.Enrollment::name, RosterResponse.Enrollment::isParallelCompleted)
                    .containsExactlyInAnyOrder(
                            tuple("수료", true),
                            tuple("ADV진행", false),
                            tuple("미수료", false),
                            tuple("부문다름", false),
                            tuple("ADV취소", false),
                            tuple("BASE포기", false),
                            tuple("병행없음", null));
        }
    }
}
