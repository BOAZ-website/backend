package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderWeekResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * HOST의 ADV 주차 입력 화면(ATT-68). 실제 MySQL에 반기·주차·팀·그룹장·제출·증빙을 저장해 확인한다. 조회 URL 발급(S3)만 목으로 둔다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), ADV 시작 07-13(2주차), 휴강 5주차, 리더 입력 시작은
 * ADV 3주차(공통 4주차). 오늘은 2026-08-12(6주차, ADV 4주차)다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvLeaderWeekQueryService.class, LeaderGroupAccess.class, SeasonQueryService.class,
        AdvRosterPolicy.class, SubmissionEvidenceStorage.class, EffectivePermissions.class, ScopeGuard.class,
        MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("ATT-68 HOST ADV 주차 입력 화면 조회")
class AdvLeaderWeekQueryServiceTest extends TestcontainersBase {

    private static final OffsetDateTime URL_EXPIRES_AT = OffsetDateTime.parse("2026-08-12T09:05:00+09:00");

    @Autowired TestEntityManager em;
    @Autowired EffectivePermissions effectivePermissions;
    @Autowired AdvLeaderWeekQueryService service;
    @Autowired MutableClock clock;

    @MockitoBean S3Service s3Service;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private ActivityGroup team;
    private MemberEnrollment seoyeon;
    private MemberEnrollment jihun;
    private Admin jihunAdmin;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        clock.setToday(LocalDate.of(2026, 8, 12));
        season = fx.season(ActivitySeason.builder()
                .name("26-2").baseTerm(28).advTerm(27)
                .baseStartOn(LocalDate.of(2026, 7, 6)).advStartOn(LocalDate.of(2026, 7, 13))
                .vacationStudyStartOn(LocalDate.of(2026, 7, 20)).semesterStudyStartOn(LocalDate.of(2026, 9, 7))
                .year(2026).half(ActivitySeason.Half.H2).status(ActivitySeason.Status.ACTIVE)
                .advLeaderEntryFromWeekNo(3).scoreRuleSetId(fx.ruleSetId())
                .build());
        s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 5);
        team = fx.advTeam(season, "ADV 1팀");
        Member jihunMember = fx.member("박지훈");
        jihun = fx.enroll(jihunMember, season);
        jihunAdmin = fx.admin(jihunMember);
        seoyeon = fx.enroll(fx.member("이서연"), season);
        fx.addMember(team, jihun);
        fx.addMember(team, seoyeon);
        fx.assignLeader(team, jihun);
        when(s3Service.createPresignedGetUrl(anyString(), anyString(), anyString(), any(Duration.class)))
                .thenAnswer(call -> new S3Service.PresignedUrl("https://s3.example.com/" + call.getArgument(1),
                        URL_EXPIRES_AT));
    }

    private AdvLeaderWeekResponse week(int weekNo) {
        return week(jihunAdmin, team, weekNo);
    }

    private AdvLeaderWeekResponse week(Admin admin, ActivityGroup group, int weekNo) {
        em.flush();
        em.clear();
        return service.getWeek(admin, permissionsOf(admin), group.getId(), s.week(weekNo).getId());
    }

    private SubmissionEvidence evidence(AttendanceSubmission submission, SubmissionEvidence.EvidenceType type,
                                        String key, String contentType, LocalDateTime replacedAt) {
        return em.persistFlushFind(SubmissionEvidence.builder()
                .submissionId(submission.getId()).evidenceType(type).s3Key(key).contentType(contentType)
                .fileSize(2_097_152L).replacedAt(replacedAt).createdAt(LocalDateTime.of(2026, 8, 1, 21, 10))
                .build());
    }

    private void updateSubmission(AttendanceSubmission submission, String field, Object value) {
        em.getEntityManager().createQuery("UPDATE AttendanceSubmission s SET s." + field + " = :v WHERE s.id = :id")
                .setParameter("v", value).setParameter("id", submission.getId()).executeUpdate();
        em.clear();
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    @DisplayName("TC-001 미제출 주차: 팀·주차 정보, 허용 상태 7종(인정결석 제외), 팀원(항목 null)을 주고 제출 하위 필드와 증빙은 null이다")
    void notSubmitted() {
        AdvLeaderWeekResponse response = week(6);

        assertThat(response.group()).isEqualTo(new AdvLeaderWeekResponse.Group(team.getId(), "ADV 1팀",
                Track.ENGINEERING));
        assertThat(response.week()).isEqualTo(new AdvLeaderWeekResponse.Week(s.week(6).getId(), 6, 4,
                SeasonPeriod.Type.VACATION, 6, LocalDate.of(2026, 8, 10), LocalDate.of(2026, 8, 16), false, true,
                false));
        assertThat(response.canSubmit()).isTrue();
        assertThat(response.blockedReason()).isNull();
        assertThat(response.allowedStatuses()).containsExactly(AttendanceRecord.Status.PRESENT,
                AttendanceRecord.Status.LATE, AttendanceRecord.Status.EARLY_LEAVE,
                AttendanceRecord.Status.EXCUSED_ABSENCE, AttendanceRecord.Status.REMOTE,
                AttendanceRecord.Status.UNEXCUSED_LATE, AttendanceRecord.Status.UNEXCUSED_ABSENCE);
        assertThat(response.submission()).isEqualTo(new AdvLeaderWeekResponse.Submission(null, null, null, null, null));
        assertThat(response.members()).extracting(AdvLeaderWeekResponse.Member::enrollmentId,
                        AdvLeaderWeekResponse.Member::name, AdvLeaderWeekResponse.Member::item)
                .containsExactly(tuple(jihun.getId(), "박지훈", null),
                        tuple(seoyeon.getId(), "이서연", null));
        assertThat(response.evidences()).isEqualTo(new AdvLeaderWeekResponse.Evidences(null, null));
        verifyNoInteractions(s3Service);
    }

    @Test
    @DisplayName("TC-002 승인 대기 제출: 제출 id·version·제출 일시(+09:00)와 팀원별 항목을 준다. 팀원이 아닌 등록의 항목은 넣지 않는다")
    void pending() {
        MemberEnrollment removed = fx.enroll(fx.member("최민준"), season);
        AttendanceSubmission submission = fx.advSubmission(team, s.week(4), AttendanceSubmission.Status.PENDING,
                seoyeon, removed);

        AdvLeaderWeekResponse response = week(4);

        AttendanceSubmission saved = em.find(AttendanceSubmission.class, submission.getId());
        assertThat(response.submission()).isEqualTo(new AdvLeaderWeekResponse.Submission(submission.getId(),
                AttendanceSubmission.Status.PENDING, saved.getVersion(),
                OffsetDateTime.parse("2026-08-01T21:10:00+09:00"), false));
        assertThat(response.members()).extracting(AdvLeaderWeekResponse.Member::enrollmentId,
                        AdvLeaderWeekResponse.Member::item)
                .containsExactly(tuple(jihun.getId(), null),
                        tuple(seoyeon.getId(),
                                new AdvLeaderWeekResponse.Item(AttendanceRecord.Status.PRESENT)));
        assertThat(response.canSubmit()).isTrue();
    }

    @Test
    @DisplayName("TC-003 지각 제출: 제출 일시가 주차 종료일 다음 날 00:00(Asia/Seoul) 이후면 is_late=true다. 23:59:59까지는 false다")
    void late() {
        AttendanceSubmission submission = fx.advSubmission(team, s.week(4), AttendanceSubmission.Status.PENDING, jihun);

        updateSubmission(submission, "submittedAt", LocalDateTime.of(2026, 8, 2, 23, 59, 59));
        assertThat(week(4).submission().isLate()).isFalse();

        updateSubmission(submission, "submittedAt", LocalDateTime.of(2026, 8, 3, 0, 0));
        assertThat(week(4).submission().isLate()).isTrue();
    }

    @Test
    @DisplayName("TC-004 승인된 제출은 can_submit=false, blocked_reason=SUBMISSION_ALREADY_CONFIRMED다")
    void confirmed() {
        fx.advSubmission(team, s.week(4), AttendanceSubmission.Status.CONFIRMED, jihun);

        AdvLeaderWeekResponse response = week(4);

        assertThat(response.submission().status()).isEqualTo(AttendanceSubmission.Status.CONFIRMED);
        assertThat(response.canSubmit()).isFalse();
        assertThat(response.blockedReason()).isEqualTo("SUBMISSION_ALREADY_CONFIRMED");
    }

    @Test
    @DisplayName("TC-005 현재 증빙(사진·PDF)마다 5분 조회 URL과 만료 일시를 준다. 교체된 파일은 넣지 않는다")
    void evidences() {
        AttendanceSubmission submission = fx.advSubmission(team, s.week(4), AttendanceSubmission.Status.PENDING, jihun);
        evidence(submission, SubmissionEvidence.EvidenceType.PHOTO, "old-photo.png", "image/png",
                LocalDateTime.of(2026, 8, 1, 22, 0));
        SubmissionEvidence photo = evidence(submission, SubmissionEvidence.EvidenceType.PHOTO, "photo.png",
                "image/png", null);
        SubmissionEvidence pdf = evidence(submission, SubmissionEvidence.EvidenceType.PDF, "report.pdf",
                "application/pdf", null);

        AdvLeaderWeekResponse response = week(4);

        assertThat(response.evidences()).isEqualTo(new AdvLeaderWeekResponse.Evidences(
                new AdvLeaderWeekResponse.Evidence(photo.getId(), "image/png", 2_097_152L,
                        "https://s3.example.com/photo.png", URL_EXPIRES_AT),
                new AdvLeaderWeekResponse.Evidence(pdf.getId(), "application/pdf", 2_097_152L,
                        "https://s3.example.com/report.pdf", URL_EXPIRES_AT)));
        verify(s3Service).createPresignedGetUrl("test-attendance-bucket", "photo.png", "image/png",
                Duration.ofMinutes(5));
        verify(s3Service).createPresignedGetUrl(eq("test-attendance-bucket"), eq("report.pdf"),
                eq("application/pdf"), eq(Duration.ofMinutes(5)));
    }

    @Test
    @DisplayName("TC-006 리더 입력 시작 전 주차(ADV 1주차 전 포함)와 미래 주차는 에러 없이 can_submit=false와 막는 이유를 준다")
    void blockedWeeks() {
        AdvLeaderWeekResponse beforeEntry = week(3);
        assertThat(beforeEntry.week().activityWeekNo()).isEqualTo(2);
        assertThat(beforeEntry.canSubmit()).isFalse();
        assertThat(beforeEntry.blockedReason()).isEqualTo("LEADER_ENTRY_NOT_OPEN");

        AdvLeaderWeekResponse beforeAdv = week(1);
        assertThat(beforeAdv.week().activityWeekNo()).isNull();
        assertThat(beforeAdv.blockedReason()).isEqualTo("LEADER_ENTRY_NOT_OPEN");

        AdvLeaderWeekResponse future = week(7);
        assertThat(future.week().isCurrent()).isFalse();
        assertThat(future.canSubmit()).isFalse();
        assertThat(future.blockedReason()).isEqualTo("WEEK_NOT_STARTED");
    }

    @Test
    @DisplayName("TC-007 휴강 주차와 마감 주차는 막지 않는다. 휴강 주차는 ADV 주차 번호가 null이다")
    void voidAndClosedWeeks() {
        AdvLeaderWeekResponse voidWeek = week(5);
        assertThat(voidWeek.week().isVoid()).isTrue();
        assertThat(voidWeek.week().activityWeekNo()).isNull();
        assertThat(voidWeek.week().isClosed()).isTrue();
        assertThat(voidWeek.canSubmit()).isTrue();
        assertThat(voidWeek.blockedReason()).isNull();

        AdvLeaderWeekResponse closed = week(4);
        assertThat(closed.week().isClosed()).isTrue();
        assertThat(closed.canSubmit()).isTrue();
    }

    @Test
    @DisplayName("TC-008 [예외] 담당 팀이 아님(다른 팀장, 해임된 그룹장, 없는 그룹, 스터디, ACTIVE가 아닌 반기) → 403 ACCESS_DENIED")
    void notOwnTeam() {
        ActivityGroup otherTeam = fx.advTeam(season, "ADV 2팀");
        fx.assignLeader(otherTeam, fx.enroll(fx.member("한지수"), season));
        assertError(() -> week(jihunAdmin, otherTeam, 6), ErrorCode.ACCESS_DENIED);

        ActivityGroup study = fx.generalStudy(s.periods().get(SeasonPeriod.Type.VACATION), "SQL 스터디");
        fx.assignLeader(study, jihun);
        assertError(() -> week(jihunAdmin, study, 6), ErrorCode.ACCESS_DENIED);

        assertError(() -> service.getWeek(jihunAdmin, permissionsOf(jihunAdmin), 999_999L, s.week(6).getId()), ErrorCode.ACCESS_DENIED);

        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.status = :v WHERE s.id = :id")
                .setParameter("v", ActivitySeason.Status.ARCHIVED).setParameter("id", season.getId()).executeUpdate();
        assertError(() -> week(6), ErrorCode.ACCESS_DENIED);
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.status = :v WHERE s.id = :id")
                .setParameter("v", ActivitySeason.Status.ACTIVE).setParameter("id", season.getId()).executeUpdate();

        AdminGroupLeader current = em.getEntityManager()
                .createQuery("SELECT l FROM AdminGroupLeader l WHERE l.groupId = :groupId AND l.revokedAt IS NULL",
                        AdminGroupLeader.class)
                .setParameter("groupId", team.getId()).getSingleResult();
        fx.changeLeader(current, seoyeon);
        assertError(() -> week(6), ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("TC-009 [예외] 주차가 없거나 다른 반기 주차 → 404 WEEK_NOT_FOUND")
    void weekNotFound() {
        assertError(() -> service.getWeek(jihunAdmin, permissionsOf(jihunAdmin), team.getId(), 999_999L), ErrorCode.WEEK_NOT_FOUND);

        ActivitySeason other = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
        Long otherWeekId = fx.week(fx.period(other, SeasonPeriod.Type.VACATION), 1).getId();
        assertError(() -> service.getWeek(jihunAdmin, permissionsOf(jihunAdmin), team.getId(), otherWeekId), ErrorCode.WEEK_NOT_FOUND);
    }

    @Test
    @DisplayName("TC-010 팀원은 기수 내림차순 → 이름 순이다")
    void memberOrder() {
        MemberEnrollment senior = fx.enroll(em.persistFlushFind(Member.builder()
                .term(26).track(Track.ENGINEERING).name("가나다").status(Member.Status.ACTIVE).build()), season);
        fx.addMember(team, senior);
        MemberEnrollment junior = fx.enroll(em.persistFlushFind(Member.builder()
                .term(28).track(Track.ENGINEERING).name("하하하").status(Member.Status.ACTIVE).build()), season);
        fx.addMember(team, junior);

        assertThat(week(6).members()).extracting(AdvLeaderWeekResponse.Member::enrollmentId)
                .containsExactly(junior.getId(), jihun.getId(), seoyeon.getId(), senior.getId());
    }

    @Test
    @DisplayName("TC-013 휴동·포기·배정 전 팀원도 명단에 남기고 배정일·휴동 여부·포기일을 준다. 포기일은 병행 부문 팀에서만 주고, 이미 낸 "
            + "항목은 그대로 준다")
    void inactiveMembers() {
        MemberEnrollment parallel = fx.enroll(
                fx.member("정하늘", null, 27, Track.ANALYSIS, Member.Status.ACTIVE), season,
                MemberEnrollment.SeasonRole.ADV, Track.ENGINEERING);
        fx.addMember(team, parallel, LocalDate.of(2026, 8, 13));
        fx.quitParallel(parallel, LocalDate.of(2026, 9, 1), MemberEnrollment.ParallelQuitType.GIVE_UP);
        MemberEnrollment own = fx.enroll(
                fx.member("한지수", null, 27, Track.ENGINEERING, Member.Status.ACTIVE), season,
                MemberEnrollment.SeasonRole.ADV, Track.ANALYSIS);
        fx.addMember(team, own);
        fx.quitParallel(own, LocalDate.of(2026, 7, 20), MemberEnrollment.ParallelQuitType.GIVE_UP);
        fx.advSubmission(team, s.week(4), AttendanceSubmission.Status.PENDING, seoyeon);
        fx.setOnLeave(seoyeon, true);

        assertThat(week(4).members()).extracting(AdvLeaderWeekResponse.Member::enrollmentId,
                        AdvLeaderWeekResponse.Member::assignedOn, AdvLeaderWeekResponse.Member::isOnLeave,
                        AdvLeaderWeekResponse.Member::parallelQuitOn, AdvLeaderWeekResponse.Member::item)
                .containsExactly(tuple(jihun.getId(), null, false, null, null),
                        tuple(seoyeon.getId(), null, true, null,
                                new AdvLeaderWeekResponse.Item(AttendanceRecord.Status.PRESENT)),
                        tuple(parallel.getId(), LocalDate.of(2026, 8, 13), false, LocalDate.of(2026, 9, 1), null),
                        tuple(own.getId(), null, false, null, null));
    }

    /** 인증 때 계산하는 유효 권한(리더십 파생 포함). 담당 그룹 판정은 {@code ScopeGuard#checkGroupEntry}가 이 권한으로 한다. */
    private Set<Permission> permissionsOf(Admin admin) {
        em.flush();
        return effectivePermissions.of(admin);
    }
}
