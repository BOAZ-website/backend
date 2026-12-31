package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.EffectivePermissions;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import com.boaz.backend.global.util.S3Service;
import com.boaz.backend.support.MutableClock;
import com.boaz.backend.support.TestcontainersBase;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 스터디 출결 서비스 테스트의 공통 반기와 그룹. 실제 MySQL에 저장한다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), 방학 스터디 시작 07-20(3주차), 학기 스터디 시작
 * 09-07(9주차), 휴강 5주차(08-03~08-09). 기본 오늘은 2026-08-01(4주차)다.
 * <p>방학 스터디 두 개에 박지훈·이서연이 구성원이고 박지훈이 그룹장이다. 일반 스터디는 10회, 멘멘은 7회 계획이고, 멘멘은
 * 엔지니어링이라 수요일이다(1회차 07-22, 2회차 07-29, 3회차 08-12, 4회차 08-19).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, StudyBoardLoader.class, AdvRosterPolicy.class, SeasonQueryService.class,
        StudySheetQueryService.class, StudyRecordCommandService.class, GroupWriteGuard.class, SeasonWriteGuard.class,
        AttendanceSessionService.class, AttendanceRecordService.class, LeaderGroupAccess.class,
        SubmissionEvidenceStorage.class, StudyLeaderRoundQueryService.class, LeaderGroupWriteGuard.class,
        StudyLeaderSubmissionService.class, StudyLeaderSubmissionWriter.class,
        SubmissionQueryService.class, SubmissionApprovalService.class, EffectivePermissions.class, ScopeGuard.class,
        MutableClock.Config.class})
@ActiveProfiles("test")
abstract class StudyServiceTestBase extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired SeasonQueryService seasonQueryService;
    @Autowired EffectivePermissions effectivePermissions;
    @Autowired MutableClock clock;

    @MockitoBean S3Service s3Service;

    AttendanceFixtures fx;
    ActivitySeason season;
    AttendanceFixtures.Schedule s;
    ActivityGroup general;
    ActivityGroup menmen;
    MemberEnrollment jihun;
    Admin jihunAdmin;
    MemberEnrollment seoyeon;

    @BeforeEach
    void setUpStudies() {
        fx = new AttendanceFixtures(em);
        clock.setToday(LocalDate.of(2026, 8, 1));
        season = fx.season(ActivitySeason.builder()
                .name("26-2").baseTerm(28).advTerm(27)
                .baseStartOn(LocalDate.of(2026, 7, 6)).advStartOn(LocalDate.of(2026, 7, 13))
                .vacationStudyStartOn(LocalDate.of(2026, 7, 20)).semesterStudyStartOn(LocalDate.of(2026, 9, 7))
                .year(2026).half(ActivitySeason.Half.H2).status(ActivitySeason.Status.ACTIVE)
                .scoreRuleSetId(fx.ruleSetId())
                .build());
        s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 5);
        fx.baseWeekdays(season);
        general = fx.generalStudy(s.period(SeasonPeriod.Type.VACATION), "SQL 스터디");
        menmen = fx.menmen(s.period(SeasonPeriod.Type.VACATION), "멘멘 1조", Track.ENGINEERING);
        Member jihunMember = fx.member("박지훈");
        jihun = fx.enroll(jihunMember, season);
        jihunAdmin = fx.admin(jihunMember);
        seoyeon = fx.enroll(fx.member("이서연"), season);
        for (ActivityGroup study : new ActivityGroup[]{general, menmen}) {
            fx.addMember(study, jihun);
            fx.addMember(study, seoyeon);
            fx.assignLeader(study, jihun);
        }
        when(s3Service.createPresignedGetUrl(anyString(), anyString(), anyString(), any(Duration.class)))
                .thenAnswer(call -> new S3Service.PresignedUrl("https://s3.example.com/" + call.getArgument(1),
                        OffsetDateTime.parse("2026-08-01T09:05:00+09:00")));
    }

    void flushAndClear() {
        em.flush();
        em.clear();
    }

    /** 인증 때 계산하는 유효 권한(리더십 파생 포함). */
    Set<Permission> permissionsOf(Admin admin) {
        em.flush();
        return effectivePermissions.of(admin);
    }

    /** 두 구성원의 GENERAL 기록이 모두 있는 직접 입력 회차. 이서연은 출석이다. */
    StudyRound direct(int roundNo, LocalDate heldOn, AttendanceRecord.Status jihunStatus) {
        StudyRound round = fx.studyRound(general, roundNo, heldOn);
        fx.studyRecord(general, round, StudyRow.GENERAL, jihun, jihunStatus);
        fx.studyRecord(general, round, StudyRow.GENERAL, seoyeon, AttendanceRecord.Status.PRESENT);
        return round;
    }

    void updateSubmission(AttendanceSubmission submission, String set) {
        em.flush();
        em.getEntityManager().createQuery("UPDATE AttendanceSubmission s SET " + set + " WHERE s.id = :id")
                .setParameter("id", submission.getId()).executeUpdate();
    }

    void setSeasonStatus(ActivitySeason.Status status) {
        em.flush();
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.status = :status WHERE s.id = :id")
                .setParameter("status", status).setParameter("id", season.getId()).executeUpdate();
        em.clear();
    }

    void deleteGroup(ActivityGroup group) {
        em.flush();
        em.getEntityManager().createQuery("UPDATE ActivityGroup g SET g.deletedAt = :now WHERE g.id = :id")
                .setParameter("now", LocalDateTime.now()).setParameter("id", group.getId()).executeUpdate();
        em.clear();
    }

    /** 지금 그룹장을 해임한다. 다음 그룹장은 정하지 않는다. */
    void revokeLeader(ActivityGroup group) {
        em.flush();
        em.getEntityManager().createQuery("UPDATE AdminGroupLeader l SET l.revokedAt = :now WHERE l.groupId = :id")
                .setParameter("now", LocalDateTime.now()).setParameter("id", group.getId()).executeUpdate();
        em.clear();
    }

    static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
