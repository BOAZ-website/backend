package com.boaz.backend.domain.attendance;

import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import jakarta.persistence.PersistenceException;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 출결 공통 테이블(V2.5.1~V2.5.5, 그룹 구성원 V2.5.16)이 Flyway로 만들어지고 엔티티 매핑과 DB 제약이 동작하는지 실제 MySQL에서 확인한다.
 * 테스트 프로필은 Flyway 적용 후 Hibernate {@code validate}로 매핑을 검사하므로, 컨텍스트가 뜨는 것 자체가 매핑 검증이다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("출결 공통 테이블 마이그레이션과 제약")
class AttendanceSchemaTest extends TestcontainersBase {

    @Autowired TestEntityManager em;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private SeasonPeriod semester;
    private Member chulsu;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        semester = fx.period(season, SeasonPeriod.Type.SEMESTER);
        chulsu = fx.member("철수");
    }

    private Object nativeValue(String sql) {
        return em.getEntityManager().createNativeQuery(sql).getSingleResult();
    }

    private void insertBySql(String sql) {
        em.getEntityManager().createNativeQuery(sql).executeUpdate();
    }

    @Test
    @DisplayName("TC-001 반기·기간·반기 등록·그룹·그룹장을 JPA로 저장 → 값이 그대로 조회되고 version은 0")
    void saveAndLoadAll() {
        MemberEnrollment enrollment = fx.enroll(chulsu, season);
        ActivityGroup group = fx.generalStudy(semester, "SQL 스터디");
        AdminGroupLeader leader = fx.assignLeader(group, enrollment);
        em.clear();

        ActivitySeason foundSeason = em.find(ActivitySeason.class, season.getId());
        assertThat(foundSeason.getHalf()).isEqualTo(ActivitySeason.Half.H2);
        assertThat(foundSeason.getStatus()).isEqualTo(ActivitySeason.Status.ACTIVE);
        assertThat(foundSeason.getCreatedAt()).isNotNull();

        assertThat(em.find(SeasonPeriod.class, semester.getId()).getPeriodType())
                .isEqualTo(SeasonPeriod.Type.SEMESTER);

        MemberEnrollment foundEnrollment = em.find(MemberEnrollment.class, enrollment.getId());
        assertThat(foundEnrollment.getSeasonRole()).isEqualTo(MemberEnrollment.SeasonRole.ADV);
        assertThat(foundEnrollment.getMenmenJoined()).isTrue();
        assertThat(foundEnrollment.getVersion()).isZero();

        ActivityGroup foundGroup = em.find(ActivityGroup.class, group.getId());
        assertThat(foundGroup.getGroupType()).isEqualTo(ActivityGroup.GroupType.STUDY);
        assertThat(foundGroup.getStudyKind()).isEqualTo(ActivityGroup.StudyKind.GENERAL);
        assertThat(foundGroup.getSeasonPeriodId()).isEqualTo(semester.getId());
        assertThat(foundGroup.getVersion()).isZero();

        AdminGroupLeader foundLeader = em.find(AdminGroupLeader.class, leader.getId());
        assertThat(foundLeader.getEnrollmentId()).isEqualTo(enrollment.getId());
        assertThat(foundLeader.getActivitySeasonId()).isEqualTo(season.getId());
        assertThat(foundLeader.getRevokedAt()).isNull();
    }

    @Test
    @DisplayName("TC-002 생성 컬럼: ADV 팀 period_key=0, 삭제된 그룹 live_name=NULL, 해임된 그룹장 current_group_id=NULL")
    void generatedColumns() {
        ActivityGroup adv = fx.advTeam(season, "ADV A");
        ActivityGroup study = fx.generalStudy(semester, "SQL 스터디");
        AdminGroupLeader leader = fx.assignLeader(study, fx.enroll(chulsu, season));

        assertThat(((Number) nativeValue("SELECT period_key FROM activity_group WHERE id = " + adv.getId())).longValue())
                .isZero();
        assertThat(((Number) nativeValue("SELECT current_group_id FROM admin_group_leader WHERE id = " + leader.getId()))
                .longValue()).isEqualTo(study.getId());

        insertBySql("UPDATE activity_group SET deleted_at = NOW(6) WHERE id = " + study.getId());
        insertBySql("UPDATE admin_group_leader SET revoked_at = NOW(6) WHERE id = " + leader.getId());

        assertThat(nativeValue("SELECT live_name FROM activity_group WHERE id = " + study.getId())).isNull();
        assertThat(nativeValue("SELECT current_group_id FROM admin_group_leader WHERE id = " + leader.getId())).isNull();
    }

    @Test
    @DisplayName("TC-003 [예외] 같은 반기에 같은 회원을 두 번 등록 → uk_member_enrollment_season_member 위반")
    void duplicateEnrollmentRejected() {
        fx.enroll(chulsu, season);

        assertThatThrownBy(() -> fx.enroll(chulsu, season))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_member_enrollment_season_member");
    }

    @Test
    @DisplayName("TC-004 [예외] 다른 반기의 기간에 그룹을 붙임 → fk_activity_group_period 위반")
    void groupWithOtherSeasonPeriodRejected() {
        ActivitySeason other = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
        SeasonPeriod otherSemester = fx.period(other, SeasonPeriod.Type.SEMESTER);

        assertThatThrownBy(() -> em.persistAndFlush(ActivityGroup.builder()
                .activitySeasonId(season.getId()).seasonPeriodId(otherSemester.getId())
                .groupType(ActivityGroup.GroupType.STUDY).studyKind(ActivityGroup.StudyKind.GENERAL)
                .name("섞인 그룹").plannedSessions(10)
                .build()))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("fk_activity_group_period");
    }

    @Test
    @DisplayName("TC-005 [예외] 기간 없는 스터디 → ck_activity_group_period_by_type 위반")
    void studyWithoutPeriodRejected() {
        assertThatThrownBy(() -> em.persistAndFlush(ActivityGroup.builder()
                .activitySeasonId(season.getId())
                .groupType(ActivityGroup.GroupType.STUDY).studyKind(ActivityGroup.StudyKind.GENERAL)
                .name("기간 없음").plannedSessions(10)
                .build()))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("ck_activity_group_period_by_type");
    }

    @Test
    @DisplayName("TC-006 [예외] 부문 없는 ADV 팀 → ck_activity_group_track_by_kind 위반")
    void advTeamWithoutTrackRejected() {
        assertThatThrownBy(() -> em.persistAndFlush(ActivityGroup.builder()
                .activitySeasonId(season.getId())
                .groupType(ActivityGroup.GroupType.ADV_TEAM)
                .name("부문 없음")
                .build()))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("ck_activity_group_track_by_kind");
    }

    @Test
    @DisplayName("TC-007 [예외] 부문 있는 일반 스터디 → ck_activity_group_track_by_kind 위반")
    void generalStudyWithTrackRejected() {
        assertThatThrownBy(() -> em.persistAndFlush(ActivityGroup.builder()
                .activitySeasonId(season.getId()).seasonPeriodId(semester.getId())
                .groupType(ActivityGroup.GroupType.STUDY).studyKind(ActivityGroup.StudyKind.GENERAL)
                .name("부문 있음").track(Track.ANALYSIS).plannedSessions(10)
                .build()))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("ck_activity_group_track_by_kind");
    }

    @Test
    @DisplayName("TC-008 [예외] 같은 반기 ADV 팀 이름 중복 → uk_activity_group_live_name 위반")
    void duplicateAdvTeamNameRejected() {
        fx.advTeam(season, "ADV A");

        assertThatThrownBy(() -> fx.advTeam(season, "ADV A"))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_activity_group_live_name");
    }

    @Test
    @DisplayName("TC-009 삭제한 스터디의 이름은 같은 기간에 다시 쓸 수 있다")
    void deletedGroupNameReusable() {
        ActivityGroup deleted = fx.generalStudy(semester, "SQL 스터디");
        insertBySql("UPDATE activity_group SET deleted_at = NOW(6) WHERE id = " + deleted.getId());

        ActivityGroup again = fx.generalStudy(semester, "SQL 스터디");

        assertThat(again.getId()).isNotEqualTo(deleted.getId());
    }

    @Test
    @DisplayName("TC-010 [예외] 현재 그룹장이 있는 그룹에 그룹장을 한 명 더 지정 → uk_current_group_leader 위반")
    void secondCurrentLeaderRejected() {
        ActivityGroup group = fx.generalStudy(semester, "SQL 스터디");
        fx.assignLeader(group, fx.enroll(chulsu, season));
        MemberEnrollment younghee = fx.enroll(fx.member("영희"), season);

        assertThatThrownBy(() -> fx.assignLeader(group, younghee))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_current_group_leader");
    }

    @Test
    @DisplayName("TC-011 그룹장을 해임하면 같은 그룹에 새 그룹장을 지정할 수 있고, 이전 행은 이력으로 남는다")
    void reassignAfterRevoke() {
        ActivityGroup group = fx.generalStudy(semester, "SQL 스터디");
        AdminGroupLeader first = fx.assignLeader(group, fx.enroll(chulsu, season));

        AdminGroupLeader second = fx.changeLeader(first, fx.enroll(fx.member("영희"), season));
        em.clear();

        assertThat(em.find(AdminGroupLeader.class, first.getId()).getRevokedAt()).isNotNull();
        assertThat(em.find(AdminGroupLeader.class, second.getId()).getRevokedAt()).isNull();
        assertThat(((Number) nativeValue(
                "SELECT COUNT(*) FROM admin_group_leader WHERE group_id = " + group.getId())).longValue())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("TC-012 [예외] 다른 반기의 반기 등록으로 그룹장 지정 → fk_admin_group_leader_enrollment 위반")
    void leaderFromOtherSeasonRejected() {
        ActivityGroup group = fx.generalStudy(semester, "SQL 스터디");
        ActivitySeason other = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
        MemberEnrollment otherSeasonEnrollment = fx.enroll(chulsu, other);

        assertThatThrownBy(() -> fx.assignLeader(group, otherSeasonEnrollment))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("fk_admin_group_leader_enrollment");
    }

    @Test
    @DisplayName("TC-013 [예외] 반기 칸을 등록의 반기로 맞춰도 그룹이 다른 반기면 → fk_admin_group_leader_group 위반")
    void leaderSeasonMatchesEnrollmentButNotGroup() {
        ActivityGroup group = fx.generalStudy(semester, "SQL 스터디");
        ActivitySeason other = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
        MemberEnrollment otherSeasonEnrollment = fx.enroll(chulsu, other);

        assertThatThrownBy(() -> em.persistAndFlush(AdminGroupLeader.builder()
                .groupId(group.getId()).enrollmentId(otherSeasonEnrollment.getId())
                .activitySeasonId(other.getId()).assignedAt(LocalDateTime.now())
                .build()))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("fk_admin_group_leader_group");
    }

    @Test
    @DisplayName("TC-014 [예외] 반기 half에 H1·H2 밖의 값(SQL) → ck_activity_season_half 위반")
    void unknownHalfRejected() {
        Long ruleSetId = fx.ruleSetId();
        assertThatThrownBy(() -> insertBySql("""
                INSERT INTO activity_season (name, base_term, adv_term, base_start_on, adv_start_on,
                    vacation_study_start_on, semester_study_start_on, year, half, status, score_rule_set_id)
                VALUES ('30-3', 40, 39, '2030-01-06', '2030-01-06', '2030-01-06', '2030-03-06', 2030, 'H3', 'DRAFT', %d)
                """.formatted(ruleSetId)))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("ck_activity_season_half");
    }

    @Test
    @DisplayName("TC-015 [예외] 같은 그룹에 같은 반기 등록을 두 번 배정 → uk_group_membership_group_enrollment 위반")
    void duplicateMembershipRejected() {
        ActivityGroup group = fx.advTeam(season, "ADV A");
        MemberEnrollment enrollment = fx.enroll(chulsu, season);
        fx.addMember(group, enrollment);

        assertThatThrownBy(() -> fx.addMember(group, enrollment))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_group_membership_group_enrollment");
    }

    @Test
    @DisplayName("TC-016 [예외] 다른 반기의 반기 등록을 구성원으로 배정 → fk_group_membership_enrollment 위반")
    void membershipFromOtherSeasonRejected() {
        ActivityGroup group = fx.advTeam(season, "ADV A");
        ActivitySeason other = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
        MemberEnrollment otherSeasonEnrollment = fx.enroll(chulsu, other);

        assertThatThrownBy(() -> fx.addMember(group, otherSeasonEnrollment))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("fk_group_membership_enrollment");
    }

    @Test
    @DisplayName("TC-017 [예외] 반기 칸을 등록의 반기로 맞춰도 그룹이 다른 반기면 → fk_group_membership_group 위반")
    void membershipSeasonMatchesEnrollmentButNotGroup() {
        ActivityGroup group = fx.advTeam(season, "ADV A");
        ActivitySeason other = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
        MemberEnrollment otherSeasonEnrollment = fx.enroll(chulsu, other);

        assertThatThrownBy(() -> em.persistAndFlush(GroupMembership.builder()
                .groupId(group.getId()).enrollmentId(otherSeasonEnrollment.getId())
                .activitySeasonId(other.getId())
                .build()))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("fk_group_membership_group");
    }

    @Test
    @DisplayName("TC-018 그룹 이름 UNIQUE에 부문(track_key = IFNULL(track, ''))이 들어간다: 다른 부문 ADV 팀은 같은 이름을 "
            + "쓰고, 같은 부문이나 부문 없는 일반 스터디끼리는 uk_activity_group_live_name 위반")
    void liveNameUniqueIncludesTrack() {
        ActivityGroup engineering = fx.advTeam(season, "1팀");
        ActivityGroup analysis = em.persistFlushFind(ActivityGroup.builder()
                .activitySeasonId(season.getId()).groupType(ActivityGroup.GroupType.ADV_TEAM)
                .name("1팀").track(Track.ANALYSIS)
                .build());
        ActivityGroup study = fx.generalStudy(semester, "SQL 스터디");

        assertThat(nativeValue("SELECT track_key FROM activity_group WHERE id = " + engineering.getId()))
                .isEqualTo("ENGINEERING");
        assertThat(nativeValue("SELECT track_key FROM activity_group WHERE id = " + analysis.getId()))
                .isEqualTo("ANALYSIS");
        assertThat(nativeValue("SELECT track_key FROM activity_group WHERE id = " + study.getId())).isEqualTo("");
        assertThatThrownBy(() -> fx.advTeam(season, "1팀"))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_activity_group_live_name");
        em.clear();
        assertThatThrownBy(() -> fx.generalStudy(semester, "SQL 스터디"))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_activity_group_live_name");
    }

    @Test
    @DisplayName("TC-019 [예외] 병행 포기 종류에 GIVE_UP·FORCE_MAJEURE 밖의 값(SQL) → ck_member_enrollment_parallel_quit_type 위반. "
            + "발표 여부와 휴동 여부의 DB 기본값은 FALSE다")
    void parallelQuitTypeCheck() {
        MemberEnrollment enrollment = fx.enroll(chulsu, season);
        assertThat(nativeValue("SELECT base_session_presented + is_on_leave FROM member_enrollment WHERE id = "
                + enrollment.getId())).hasToString("0");

        assertThatThrownBy(() -> insertBySql("UPDATE member_enrollment SET parallel_quit_type = 'LEAVE' WHERE id = "
                + enrollment.getId()))
                .rootCause().hasMessageContaining("ck_member_enrollment_parallel_quit_type");
    }

    @Test
    @DisplayName("TC-020 구성원의 배정일은 넣은 날짜 그대로 저장되고, 배정일 없이 넣은 행(SQL)은 NULL이다")
    void membershipAssignedOn() {
        ActivityGroup group = fx.advTeam(season, "ADV A");
        MemberEnrollment dated = fx.enroll(chulsu, season);
        MemberEnrollment undated = fx.enroll(fx.member("영희"), season);

        GroupMembership saved = em.persistFlushFind(GroupMembership.builder()
                .groupId(group.getId()).enrollmentId(dated.getId()).activitySeasonId(season.getId())
                .assignedOn(LocalDate.of(2026, 9, 14))
                .build());
        insertBySql("INSERT INTO group_membership (group_id, enrollment_id, activity_season_id) VALUES (%d, %d, %d)"
                .formatted(group.getId(), undated.getId(), season.getId()));

        assertThat(saved.getAssignedOn()).isEqualTo(LocalDate.of(2026, 9, 14));
        assertThat(nativeValue("SELECT assigned_on FROM group_membership WHERE enrollment_id = " + undated.getId()))
                .isNull();
    }
}
