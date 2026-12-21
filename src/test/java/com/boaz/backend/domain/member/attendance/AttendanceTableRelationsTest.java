package com.boaz.backend.domain.member.attendance;

import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.GroupProgressPolicy;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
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

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 출결 테이블을 읽는 관계 검사를 테스트 데이터({@link AttendanceFixtures})로 실제 MySQL에서 확인한다.
 * 진행 상태 경계일은 {@code GroupProgressPolicyTest}가 확인하므로 여기서는 쿼리의 행 조건을 본다.
 *
 * <p>ACTIVE 반기는 2026 H2(학기 기간 2026-09-06~10-25)이고 시계는 학기 기간 다음 날인 2026-10-26이다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("출결 관계 검사")
class AttendanceTableRelationsTest extends TestcontainersBase {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired MemberAttendanceRelationRepository repository;
    @Autowired TestEntityManager em;

    private AttendanceFixtures fx;
    private AttendanceTableRelations relations;
    private ActivitySeason active;
    private SeasonPeriod semester;
    private Member chulsu;
    private MemberEnrollment chulsuEnrollment;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        active = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        semester = fx.period(active, SeasonPeriod.Type.SEMESTER);
        LocalDate today = semester.getEndDate().plusDays(1);
        Clock clock = Clock.fixed(today.atStartOfDay(SEOUL).toInstant(), SEOUL);
        relations = new AttendanceTableRelations(repository, new GroupProgressPolicy(clock));
        chulsu = fx.member("철수");
        chulsuEnrollment = fx.enroll(chulsu, active);
    }

    private void setParallelTrack(MemberEnrollment enrollment, Track track) {
        em.getEntityManager().createNativeQuery("UPDATE member_enrollment SET parallel_track = ?1 WHERE id = ?2")
                .setParameter(1, track.name()).setParameter(2, enrollment.getId()).executeUpdate();
    }

    private void cancel(MemberEnrollment enrollment) {
        em.getEntityManager().createNativeQuery("UPDATE member_enrollment SET deleted_at = NOW() WHERE id = ?1")
                .setParameter(1, enrollment.getId()).executeUpdate();
    }

    private void deleteGroup(ActivityGroup group) {
        em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = NOW() WHERE id = ?1")
                .setParameter(1, group.getId()).executeUpdate();
    }

    @Nested
    @DisplayName("currentParallelTracks")
    class CurrentParallelTracks {

        @Test
        @DisplayName("TC-001 ACTIVE 반기의 취소되지 않은 등록에서 병행 부문을 읽고, 병행하지 않거나 등록이 없는 회원은 빠진다")
        void activeSeasonOnly() {
            setParallelTrack(chulsuEnrollment, Track.ANALYSIS);
            Member younghee = fx.member("영희");
            fx.enroll(younghee, active);
            Member minsu = fx.member("민수");
            em.clear();

            assertThat(relations.currentParallelTracks(List.of(chulsu.getId(), younghee.getId(), minsu.getId())))
                    .containsExactlyEntriesOf(Map.of(chulsu.getId(), Track.ANALYSIS));
        }

        @Test
        @DisplayName("TC-002 취소된 등록과 ACTIVE가 아닌 반기의 등록은 병행 부문으로 보지 않는다")
        void cancelledOrOtherSeason() {
            setParallelTrack(chulsuEnrollment, Track.ANALYSIS);
            cancel(chulsuEnrollment);
            Member younghee = fx.member("영희");
            ActivitySeason archived = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            ActivitySeason draft = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            setParallelTrack(fx.enroll(younghee, archived), Track.VISUALIZATION);
            setParallelTrack(fx.enroll(younghee, draft), Track.VISUALIZATION);
            em.clear();

            assertThat(relations.currentParallelTracks(List.of(chulsu.getId(), younghee.getId()))).isEmpty();
        }

        @Test
        @DisplayName("TC-003 회원 목록이 비어 있으면 빈 결과")
        void emptyInput() {
            assertThat(relations.currentParallelTracks(List.of())).isEmpty();
        }
    }

    @Nested
    @DisplayName("hasLiveEnrollment")
    class HasLiveEnrollment {

        @Test
        @DisplayName("TC-004 반기 상태와 관계없이 취소되지 않은 등록이 있으면 true, 취소된 등록만 있거나 등록이 없으면 false")
        void liveEnrollment() {
            Member younghee = fx.member("영희");
            fx.enroll(younghee, fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED));
            Member minsu = fx.member("민수");
            cancel(fx.enroll(minsu, active));
            Member jiho = fx.member("지호");
            em.clear();

            assertThat(relations.hasLiveEnrollment(chulsu.getId())).isTrue();
            assertThat(relations.hasLiveEnrollment(younghee.getId())).isTrue();
            assertThat(relations.hasLiveEnrollment(minsu.getId())).isFalse();
            assertThat(relations.hasLiveEnrollment(jiho.getId())).isFalse();
        }
    }

    @Nested
    @DisplayName("isCurrentGroupLeader")
    class IsCurrentGroupLeader {

        private boolean isLeader(Member member) {
            em.clear();
            return relations.isCurrentGroupLeader(member.getId());
        }

        @Test
        @DisplayName("TC-005 진행 중 그룹(ACTIVE 반기 ADV 팀)과 시작 전 그룹(DRAFT 반기)의 현재 그룹장이면 true")
        void inProgressOrNotStarted() {
            fx.assignLeader(fx.advTeam(active, "ADV 팀"), chulsuEnrollment);
            Member younghee = fx.member("영희");
            ActivitySeason draft = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            SeasonPeriod draftSemester = fx.period(draft, SeasonPeriod.Type.SEMESTER);
            fx.assignLeader(fx.generalStudy(draftSemester, "다음 반기 스터디"), fx.enroll(younghee, draft));

            assertThat(isLeader(chulsu)).isTrue();
            assertThat(isLeader(younghee)).isTrue();
        }

        @Test
        @DisplayName("TC-006 운영 기간이 끝난 스터디와 ARCHIVED 반기 그룹의 그룹장이면 false")
        void endedGroups() {
            fx.assignLeader(fx.generalStudy(semester, "끝난 학기 스터디"), chulsuEnrollment);
            Member younghee = fx.member("영희");
            ActivitySeason archived = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            fx.assignLeader(fx.advTeam(archived, "지난 반기 ADV 팀"), fx.enroll(younghee, archived));

            assertThat(isLeader(chulsu)).isFalse();
            assertThat(isLeader(younghee)).isFalse();
        }

        @Test
        @DisplayName("TC-007 해임된 그룹장, 취소된 등록의 그룹장, 삭제된 그룹의 그룹장이면 false")
        void revokedCancelledOrDeleted() {
            ActivityGroup team = fx.advTeam(active, "ADV 팀");
            Member younghee = fx.member("영희");
            AdminGroupLeader first = fx.assignLeader(team, chulsuEnrollment);
            fx.changeLeader(first, fx.enroll(younghee, active));

            Member minsu = fx.member("민수");
            MemberEnrollment minsuEnrollment = fx.enroll(minsu, active);
            fx.assignLeader(fx.advTeam(active, "취소 팀"), minsuEnrollment);
            cancel(minsuEnrollment);

            Member jiho = fx.member("지호");
            ActivityGroup deleted = fx.advTeam(active, "삭제 팀");
            fx.assignLeader(deleted, fx.enroll(jiho, active));
            deleteGroup(deleted);

            assertThat(isLeader(chulsu)).isFalse();
            assertThat(isLeader(younghee)).isTrue();
            assertThat(isLeader(minsu)).isFalse();
            assertThat(isLeader(jiho)).isFalse();
        }
    }
}
