package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.response.EvidenceUrlResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 운영진의 제출 확인: 상세(ATT-44)와 증빙 URL 다시 받기(ATT-45). 실제 MySQL로 확인하고 S3만 목으로 둔다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), ADV 시작 07-13(2주차), 방학 스터디 시작 07-20(3주차),
 * 휴강 5주차. 오늘은 2026-08-12(6주차)다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, SubmissionQueryService.class, SeasonQueryService.class, SubmissionEvidenceStorage.class,
        StudyBoardLoader.class, AdvRosterPolicy.class, ScopeGuard.class,
        MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("제출 확인")
class SubmissionQueryServiceTest extends TestcontainersBase {

    private static final String BUCKET = "test-attendance-bucket";
    private static final OffsetDateTime URL_EXPIRES_AT = OffsetDateTime.parse("2026-08-12T12:05:00+09:00");
    private static final Set<Permission> ADV_READ = Set.of(Permission.ATTENDANCE_ADV_READ);
    private static final Set<Permission> STUDY_READ = Set.of(Permission.ATTENDANCE_STUDY_READ);

    @Autowired TestEntityManager em;
    @Autowired SubmissionQueryService service;
    @Autowired MutableClock clock;

    @MockitoBean S3Service s3Service;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private ActivityGroup team;
    private MemberEnrollment jihun;
    private MemberEnrollment seoyeon;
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
        when(s3Service.exists(eq(BUCKET), anyString())).thenReturn(true);
        when(s3Service.createPresignedGetUrl(anyString(), anyString(), anyString(), any(Duration.class)))
                .thenAnswer(call -> new S3Service.PresignedUrl("https://s3.example.com/" + call.getArgument(1),
                        URL_EXPIRES_AT));
    }

    private AttendanceSubmission submission(ActivityGroup group, SeasonWeek week, Integer roundNo,
                                            AttendanceSubmission.Status status, LocalDateTime submittedAt) {
        return em.persistFlushFind(AttendanceSubmission.builder()
                .groupId(group.getId()).weekId(week.getId()).roundNo(roundNo).status(status)
                .submittedBy(jihunAdmin.getId()).submittedAt(submittedAt)
                .build());
    }

    private AttendanceSubmission advSubmission(int weekNo, Status jihunStatus, Status seoyeonStatus) {
        AttendanceSubmission submission = submission(team, s.week(weekNo), null, AttendanceSubmission.Status.PENDING,
                LocalDateTime.of(2026, 8, 1, 21, 10));
        item(submission, seoyeon, seoyeonStatus);
        item(submission, jihun, jihunStatus);
        return submission;
    }

    private SubmissionItem item(AttendanceSubmission submission, MemberEnrollment enrollment, Status status) {
        return em.persistFlushFind(SubmissionItem.builder()
                .submissionId(submission.getId()).slotKey(SubmissionItem.ADV_SLOT_KEY)
                .enrollmentId(enrollment.getId()).status(status)
                .build());
    }

    private SubmissionEvidence evidence(AttendanceSubmission submission, SubmissionEvidence.EvidenceType type,
                                        String key, String contentType, LocalDateTime replacedAt) {
        return em.persistFlushFind(SubmissionEvidence.builder()
                .submissionId(submission.getId()).evidenceType(type).s3Key(key).contentType(contentType)
                .fileSize(2_097_152L).replacedAt(replacedAt).createdAt(LocalDateTime.of(2026, 8, 1, 21, 10))
                .build());
    }

    private SubmissionDetailResponse detail(AttendanceSubmission submission, Set<Permission> permissions) {
        em.flush();
        em.clear();
        return service.getDetail(submission.getId(), permissions);
    }

    private void update(String jpql, Object value, Long id) {
        em.getEntityManager().createQuery(jpql).setParameter("v", value).setParameter("id", id).executeUpdate();
        em.clear();
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    @DisplayName("TC-001 ADV 제출: 상태·version·그룹·주차(공통·ADV 주차 번호)·제출 계정·제출 일시(+09:00)·항목(이름 순)·현재 증빙 "
            + "URL을 준다. 회차·진행일·승인 정보는 null이다")
    void advDetail() {
        AttendanceSubmission submission = advSubmission(4, Status.REMOTE, Status.PRESENT);
        SubmissionEvidence photo = evidence(submission, SubmissionEvidence.EvidenceType.PHOTO, "photo.png", "image/png",
                null);
        evidence(submission, SubmissionEvidence.EvidenceType.PHOTO, "old.png", "image/png",
                LocalDateTime.of(2026, 8, 1, 21, 0));

        SubmissionDetailResponse response = detail(submission, ADV_READ);

        assertThat(response).usingRecursiveComparison().ignoringFields("items").isEqualTo(
                new SubmissionDetailResponse(submission.getId(), AttendanceSubmission.Status.PENDING, true, 0L,
                        new SubmissionDetailResponse.Group(team.getId(), "ADV 1팀", ActivityGroup.GroupType.ADV_TEAM,
                                null),
                        new SubmissionDetailResponse.Week(s.week(4).getId(), 4, 3, LocalDate.of(2026, 7, 27),
                                LocalDate.of(2026, 8, 2)),
                        null, null, new SubmissionDetailResponse.Account(jihunAdmin.getId(), "박지훈"),
                        OffsetDateTime.parse("2026-08-01T21:10:00+09:00"), false, null, null, 0, null,
                        new SubmissionDetailResponse.Evidences(new SubmissionDetailResponse.Evidence(photo.getId(),
                                "image/png", 2_097_152L, OffsetDateTime.parse("2026-08-01T21:10:00+09:00"),
                                "https://s3.example.com/photo.png", URL_EXPIRES_AT, false), null)));
        assertThat(response.items()).extracting(SubmissionDetailResponse.Item::name,
                        SubmissionDetailResponse.Item::slotKey, SubmissionDetailResponse.Item::studyRow,
                        SubmissionDetailResponse.Item::status, SubmissionDetailResponse.Item::existingRecord,
                        SubmissionDetailResponse.Item::hasDirectConflict)
                .containsExactly(tuple("박지훈", "ADV", null, Status.REMOTE, null, false),
                        tuple("이서연", "ADV", null, Status.PRESENT, null, false));
        verify(s3Service).createPresignedGetUrl(BUCKET, "photo.png", "image/png", Duration.ofMinutes(5));
        verify(s3Service, never()).createPresignedGetUrl(eq(BUCKET), eq("old.png"), anyString(), any());
    }

    @Test
    @DisplayName("TC-002 같은 위치의 공식 기록을 existing_record로 준다. DIRECT이고 상태가 다를 때만 충돌이고, 충돌 건수를 센다")
    void directConflict() {
        AttendanceSubmission submission = advSubmission(6, Status.REMOTE, Status.PRESENT);
        AttendanceRecord jihunRecord = fx.advRecord(team, s.week(6), jihun, Status.PRESENT);
        AttendanceRecord seoyeonRecord = fx.advRecord(team, s.week(6), seoyeon, Status.PRESENT);

        SubmissionDetailResponse response = detail(submission, ADV_READ);
        assertThat(response.directConflictCount()).isEqualTo(1);
        assertThat(response.items()).extracting(SubmissionDetailResponse.Item::enrollmentId,
                        SubmissionDetailResponse.Item::existingRecord, SubmissionDetailResponse.Item::hasDirectConflict)
                .containsExactly(
                        tuple(jihun.getId(), new SubmissionDetailResponse.ExistingRecord(jihunRecord.getId(),
                                Status.PRESENT, AttendanceRecord.Source.DIRECT, 0L), true),
                        tuple(seoyeon.getId(), new SubmissionDetailResponse.ExistingRecord(seoyeonRecord.getId(),
                                Status.PRESENT, AttendanceRecord.Source.DIRECT, 0L), false));

        update("UPDATE AttendanceRecord r SET r.source = :v WHERE r.id = :id", AttendanceRecord.Source.SUBMISSION,
                jihunRecord.getId());
        SubmissionDetailResponse after = detail(submission, ADV_READ);
        assertThat(after.directConflictCount()).isZero();
        assertThat(after.items().get(0).existingRecord().source()).isEqualTo(AttendanceRecord.Source.SUBMISSION);

        // 다른 팀·주차의 기록은 보지 않는다.
        fx.advRecord(team, s.week(4), jihun, Status.UNEXCUSED_ABSENCE);
        assertThat(detail(submission, ADV_READ).directConflictCount()).isZero();
    }

    @Test
    @DisplayName("TC-003 지각 제출(종료일 다음 날 00:00 이후)은 is_late=true다. 승인된 제출은 is_reviewable=false이고 승인 계정·일시를 준다")
    void lateAndConfirmed() {
        AttendanceSubmission submission = advSubmission(4, Status.PRESENT, Status.PRESENT);
        update("UPDATE AttendanceSubmission s SET s.submittedAt = :v WHERE s.id = :id",
                LocalDateTime.of(2026, 8, 2, 23, 59, 59), submission.getId());
        assertThat(detail(submission, ADV_READ).isLate()).isFalse();
        update("UPDATE AttendanceSubmission s SET s.submittedAt = :v WHERE s.id = :id",
                LocalDateTime.of(2026, 8, 3, 0, 0), submission.getId());
        assertThat(detail(submission, ADV_READ).isLate()).isTrue();

        Admin reviewer = fx.admin(fx.member("운영진"));
        update("UPDATE AttendanceSubmission s SET s.status = :v WHERE s.id = :id",
                AttendanceSubmission.Status.CONFIRMED, submission.getId());
        update("UPDATE AttendanceSubmission s SET s.reviewedBy = :v WHERE s.id = :id", reviewer.getId(),
                submission.getId());
        update("UPDATE AttendanceSubmission s SET s.reviewedAt = :v WHERE s.id = :id",
                LocalDateTime.of(2026, 8, 4, 10, 0), submission.getId());
        SubmissionDetailResponse confirmed = detail(submission, ADV_READ);
        assertThat(confirmed.status()).isEqualTo(AttendanceSubmission.Status.CONFIRMED);
        assertThat(confirmed.isReviewable()).isFalse();
        assertThat(confirmed.reviewedBy()).isEqualTo(new SubmissionDetailResponse.Account(reviewer.getId(), "운영진"));
        assertThat(confirmed.reviewedAt()).isEqualTo(OffsetDateTime.parse("2026-08-04T10:00:00+09:00"));
    }

    @Test
    @DisplayName("TC-004 보관 기간이 지나 파일이 없으면 에러 없이 그 증빙의 url·url_expires_at은 null, is_expired=true다")
    void expiredEvidence() {
        AttendanceSubmission submission = advSubmission(4, Status.PRESENT, Status.PRESENT);
        SubmissionEvidence photo = evidence(submission, SubmissionEvidence.EvidenceType.PHOTO, "photo.png", "image/png",
                null);
        evidence(submission, SubmissionEvidence.EvidenceType.PDF, "report.pdf", "application/pdf", null);
        when(s3Service.exists(BUCKET, "photo.png")).thenReturn(false);

        SubmissionDetailResponse.Evidences evidences = detail(submission, ADV_READ).evidences();

        assertThat(evidences.photo()).isEqualTo(new SubmissionDetailResponse.Evidence(photo.getId(), "image/png",
                2_097_152L, OffsetDateTime.parse("2026-08-01T21:10:00+09:00"), null, null, true));
        assertThat(evidences.pdf().isExpired()).isFalse();
        assertThat(evidences.pdf().url()).isEqualTo("https://s3.example.com/report.pdf");
        verify(s3Service, never()).createPresignedGetUrl(eq(BUCKET), eq("photo.png"), anyString(), any());
    }

    @Test
    @DisplayName("TC-005 휴강 주차 제출의 activity_week_no는 null이다")
    void voidWeek() {
        assertThat(detail(advSubmission(5, Status.PRESENT, Status.PRESENT), ADV_READ).week().activityWeekNo()).isNull();
    }

    @Test
    @DisplayName("TC-006 스터디 제출: 스터디 조회 권한으로 보고, 항목은 출결 행(멘멘 → 친바 → 일반) → 이름 순, 회차·진행일·스터디 주차 "
            + "번호를 준다. 진행일은 제출 주차의 활동 날짜이고, 공식 기록이 없으면 existing_record는 null이다")
    void studyDetail() {
        fx.baseWeekdays(season);
        ActivityGroup study = fx.menmen(s.periods().get(SeasonPeriod.Type.VACATION), "멘멘 1조", Track.ENGINEERING);
        AttendanceSubmission submission = submission(study, s.week(6), 3, AttendanceSubmission.Status.PENDING,
                LocalDateTime.of(2026, 8, 12, 9, 0));
        for (Object[] row : new Object[][]{{seoyeon, AttendanceSession.StudyRow.CHINBA},
                {seoyeon, AttendanceSession.StudyRow.MENMEN}, {jihun, AttendanceSession.StudyRow.MENMEN}}) {
            AttendanceSession.StudyRow studyRow = (AttendanceSession.StudyRow) row[1];
            em.persistAndFlush(SubmissionItem.builder()
                    .submissionId(submission.getId()).slotKey("R3:" + studyRow).roundNo(3).studyRow(studyRow)
                    .enrollmentId(((MemberEnrollment) row[0]).getId())
                    .status(Status.PRESENT)
                    .build());
        }

        SubmissionDetailResponse response = detail(submission, STUDY_READ);

        assertThat(response.group()).isEqualTo(new SubmissionDetailResponse.Group(study.getId(), "멘멘 1조",
                ActivityGroup.GroupType.STUDY, ActivityGroup.StudyKind.MENMEN));
        assertThat(response.roundNo()).isEqualTo(3);
        assertThat(response.heldOn()).isEqualTo(LocalDate.of(2026, 8, 12));
        assertThat(response.week().activityWeekNo()).isEqualTo(3);
        assertThat(response.items()).extracting(SubmissionDetailResponse.Item::studyRow,
                        SubmissionDetailResponse.Item::name, SubmissionDetailResponse.Item::slotKey)
                .containsExactly(tuple(AttendanceSession.StudyRow.MENMEN, "박지훈", "R3:MENMEN"),
                        tuple(AttendanceSession.StudyRow.MENMEN, "이서연", "R3:MENMEN"),
                        tuple(AttendanceSession.StudyRow.CHINBA, "이서연", "R3:CHINBA"));
        assertThat(response.items()).allSatisfy(item -> assertThat(item.existingRecord()).isNull());
    }

    @Test
    @DisplayName("TC-007 [예외] 제출 그룹 종류에 맞는 조회 권한이 없으면 403 ACCESS_DENIED. 없는 제출은 404 SUBMISSION_NOT_FOUND")
    void accessAndNotFound() {
        AttendanceSubmission adv = advSubmission(4, Status.PRESENT, Status.PRESENT);
        assertError(() -> detail(adv, STUDY_READ), ErrorCode.ACCESS_DENIED);

        ActivityGroup study = fx.generalStudy(s.periods().get(SeasonPeriod.Type.VACATION), "SQL 스터디");
        AttendanceSubmission studySubmission = submission(study, s.week(6), 1, AttendanceSubmission.Status.PENDING,
                LocalDateTime.of(2026, 8, 12, 9, 0));
        assertError(() -> detail(studySubmission, ADV_READ), ErrorCode.ACCESS_DENIED);

        assertError(() -> service.getDetail(999_999L, ADV_READ), ErrorCode.SUBMISSION_NOT_FOUND);
    }

    @Test
    @DisplayName("TC-008 증빙 URL 다시 받기: 5분 조회 URL을 주고, 교체된 과거 파일도 주며 is_current로 구분한다")
    void evidenceUrl() {
        AttendanceSubmission submission = advSubmission(4, Status.PRESENT, Status.PRESENT);
        SubmissionEvidence old = evidence(submission, SubmissionEvidence.EvidenceType.PDF, "old.pdf", "application/pdf",
                LocalDateTime.of(2026, 8, 1, 21, 0));
        SubmissionEvidence current = evidence(submission, SubmissionEvidence.EvidenceType.PDF, "report.pdf",
                "application/pdf", null);
        em.clear();

        assertThat(service.getEvidenceUrl(submission.getId(), current.getId(), ADV_READ)).isEqualTo(
                new EvidenceUrlResponse(current.getId(), submission.getId(), SubmissionEvidence.EvidenceType.PDF,
                        "application/pdf", 2_097_152L, true, "https://s3.example.com/report.pdf", URL_EXPIRES_AT));
        assertThat(service.getEvidenceUrl(submission.getId(), old.getId(), ADV_READ).isCurrent()).isFalse();
        verify(s3Service).createPresignedGetUrl(BUCKET, "old.pdf", "application/pdf", Duration.ofMinutes(5));
    }

    @Test
    @DisplayName("TC-009 [예외] 증빙 URL: 없는 제출 → 404 SUBMISSION_NOT_FOUND, 권한 없음 → 403, 없거나 다른 제출의 증빙 → 404 "
            + "EVIDENCE_NOT_FOUND, 파일이 없음 → 410 EVIDENCE_EXPIRED")
    void evidenceUrlErrors() {
        AttendanceSubmission submission = advSubmission(4, Status.PRESENT, Status.PRESENT);
        SubmissionEvidence photo = evidence(submission, SubmissionEvidence.EvidenceType.PHOTO, "photo.png", "image/png",
                null);
        AttendanceSubmission other = advSubmission(6, Status.PRESENT, Status.PRESENT);
        SubmissionEvidence otherPhoto = evidence(other, SubmissionEvidence.EvidenceType.PHOTO, "other.png",
                "image/png", null);
        em.clear();

        assertError(() -> service.getEvidenceUrl(999_999L, photo.getId(), ADV_READ), ErrorCode.SUBMISSION_NOT_FOUND);
        assertError(() -> service.getEvidenceUrl(submission.getId(), photo.getId(), STUDY_READ),
                ErrorCode.ACCESS_DENIED);
        assertError(() -> service.getEvidenceUrl(submission.getId(), 999_999L, ADV_READ),
                ErrorCode.EVIDENCE_NOT_FOUND);
        assertError(() -> service.getEvidenceUrl(submission.getId(), otherPhoto.getId(), ADV_READ),
                ErrorCode.EVIDENCE_NOT_FOUND);
        when(s3Service.exists(BUCKET, "photo.png")).thenReturn(false);
        assertError(() -> service.getEvidenceUrl(submission.getId(), photo.getId(), ADV_READ),
                ErrorCode.EVIDENCE_EXPIRED);
    }
}
