package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.request.AdvLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderWeekResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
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
import org.mockito.ArgumentCaptor;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * HOST ADV 주차 제출(ATT-69). 실제 MySQL로 확인하고 S3만 목으로 둔다. 파일 형식 판정의 세부는 {@code EvidenceFilePolicyTest}가 본다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), ADV 시작 07-13(2주차), 휴강 5주차, 리더 입력 시작은
 * ADV 3주차(공통 4주차). 오늘은 2026-08-12 12:00(6주차, ADV 4주차)이다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvLeaderSubmissionService.class, AdvLeaderSubmissionWriter.class, LeaderGroupAccess.class,
        LeaderGroupWriteGuard.class, GroupWriteGuard.class, SeasonWriteGuard.class, SeasonQueryService.class,
        AdvRosterPolicy.class, SubmissionEvidenceStorage.class, EffectivePermissions.class, ScopeGuard.class,
        MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("HOST ADV 주차 출결 제출")
class AdvLeaderSubmissionServiceTest extends TestcontainersBase {

    private static final String BUCKET = "test-attendance-bucket";
    private static final OffsetDateTime URL_EXPIRES_AT = OffsetDateTime.parse("2026-08-12T12:05:00+09:00");
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13};
    private static final byte[] PDF = "%PDF-1.7 test".getBytes();

    @Autowired TestEntityManager em;
    @Autowired EffectivePermissions effectivePermissions;
    @Autowired AdvLeaderSubmissionService service;
    @Autowired MutableClock clock;

    @MockitoBean S3Service s3Service;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private ActivityGroup team;
    private MemberEnrollment jihun;
    private MemberEnrollment seoyeon;
    private Member seoyeonMember;
    private Admin jihunAdmin;
    private AdminGroupLeader leader;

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
        seoyeonMember = fx.member("이서연");
        seoyeon = fx.enroll(seoyeonMember, season);
        fx.addMember(team, jihun);
        fx.addMember(team, seoyeon);
        leader = fx.assignLeader(team, jihun);
        when(s3Service.createPresignedGetUrl(anyString(), anyString(), anyString(), any(Duration.class)))
                .thenAnswer(call -> new S3Service.PresignedUrl("https://s3.example.com/" + call.getArgument(1),
                        URL_EXPIRES_AT));
    }

    private static AdvLeaderSubmissionRequest request(JsonNullable<Long> version, Object... pairs) {
        AdvLeaderSubmissionRequest request = new AdvLeaderSubmissionRequest();
        ReflectionTestUtils.setField(request, "version", version);
        AdvLeaderSubmissionRequest.Item[] items = new AdvLeaderSubmissionRequest.Item[pairs.length / 2];
        for (int i = 0; i < items.length; i++) {
            items[i] = new AdvLeaderSubmissionRequest.Item();
            ReflectionTestUtils.setField(items[i], "enrollmentId", ((MemberEnrollment) pairs[2 * i]).getId());
            ReflectionTestUtils.setField(items[i], "status", pairs[2 * i + 1]);
        }
        ReflectionTestUtils.setField(request, "items", Arrays.asList(items));
        return request;
    }

    /** 두 팀원 모두. */
    private AdvLeaderSubmissionRequest both(Long version, Status jihunStatus, Status seoyeonStatus) {
        return request(JsonNullable.of(version), jihun, jihunStatus, seoyeon, seoyeonStatus);
    }

    private static List<MultipartFile> photo() {
        return List.of(new MockMultipartFile("photo", "evidence.png", "image/png", PNG));
    }

    private static List<MultipartFile> pdf() {
        return List.of(new MockMultipartFile("pdf", "report.pdf", "application/pdf", PDF));
    }

    private AdvLeaderSubmissionResponse submit(int weekNo, AdvLeaderSubmissionRequest request,
                                               List<MultipartFile> photos, List<MultipartFile> pdfs) {
        return submit(jihunAdmin, team, weekNo, request, photos, pdfs);
    }

    private AdvLeaderSubmissionResponse submit(Admin admin, ActivityGroup group, int weekNo,
                                               AdvLeaderSubmissionRequest request, List<MultipartFile> photos,
                                               List<MultipartFile> pdfs) {
        AdvLeaderSubmissionResponse response = service.submit(admin, permissionsOf(admin), group.getId(), s.week(weekNo).getId(),
                request, photos, pdfs);
        em.flush();
        em.clear();
        return response;
    }

    private List<SubmissionEvidence> evidences(Long submissionId) {
        return em.getEntityManager().createQuery(
                        "SELECT e FROM SubmissionEvidence e WHERE e.submissionId = :id ORDER BY e.id", SubmissionEvidence.class)
                .setParameter("id", submissionId).getResultList();
    }

    private List<SubmissionItem> items(Long submissionId) {
        return em.getEntityManager().createQuery(
                        "SELECT i FROM SubmissionItem i WHERE i.submissionId = :id ORDER BY i.enrollmentId", SubmissionItem.class)
                .setParameter("id", submissionId).getResultList();
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private static void assertError(ThrowingCallable call, ErrorCode code, String message) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo(code);
            assertThat(e.getMessage()).isEqualTo(message);
        });
    }

    @Test
    @DisplayName("TC-001 첫 제출: PENDING 제출(version 0, 제출 일시 +09:00, 진행일 null)과 항목·사진을 저장하고 현재 증빙 URL을 준다")
    void firstSubmission() {
        AdvLeaderSubmissionResponse response = submit(6, both(null, Status.PRESENT, Status.REMOTE), photo(), null);

        AttendanceSubmission saved = em.find(AttendanceSubmission.class, response.submissionId());
        assertThat(saved).extracting(AttendanceSubmission::getGroupId, AttendanceSubmission::getWeekId,
                        AttendanceSubmission::getRoundNo, AttendanceSubmission::getStatus,
                        AttendanceSubmission::getSubmittedBy, AttendanceSubmission::getSubmittedAt,
                        AttendanceSubmission::getVersion)
                .containsExactly(team.getId(), s.week(6).getId(), null, AttendanceSubmission.Status.PENDING,
                        jihunAdmin.getId(), LocalDateTime.of(2026, 8, 12, 12, 0), 0L);
        assertThat(items(saved.getId())).extracting(SubmissionItem::getSlotKey, SubmissionItem::getEnrollmentId,
                        SubmissionItem::getStatus, SubmissionItem::getHeldOn)
                .containsExactly(tuple("ADV", jihun.getId(), Status.PRESENT, null),
                        tuple("ADV", seoyeon.getId(), Status.REMOTE, null));

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(s3Service).uploadFile(eq(BUCKET), key.capture(), any(MultipartFile.class), eq("image/png"));
        assertThat(key.getValue()).matches("adv/" + team.getId() + "/" + s.week(6).getId() + "/[0-9a-f-]{36}\\.png");
        SubmissionEvidence photo = evidences(saved.getId()).get(0);
        assertThat(photo).extracting(SubmissionEvidence::getEvidenceType, SubmissionEvidence::getS3Key,
                        SubmissionEvidence::getContentType, SubmissionEvidence::getFileSize,
                        SubmissionEvidence::getReplacedAt)
                .containsExactly(SubmissionEvidence.EvidenceType.PHOTO, key.getValue(), "image/png", (long) PNG.length,
                        null);

        assertThat(response).isEqualTo(new AdvLeaderSubmissionResponse(saved.getId(),
                AttendanceSubmission.Status.PENDING, 0L, OffsetDateTime.parse("2026-08-12T12:00:00+09:00"), null, 2,
                new AdvLeaderWeekResponse.Evidences(new AdvLeaderWeekResponse.Evidence(photo.getId(), "image/png",
                        (long) PNG.length, "https://s3.example.com/" + key.getValue(), URL_EXPIRES_AT), null)));
        verify(s3Service).createPresignedGetUrl(BUCKET, key.getValue(), "image/png", Duration.ofMinutes(5));
    }

    @Test
    @DisplayName("TC-002 PDF는 선택이고, 보내면 현재 증빙에 함께 준다")
    void withPdf() {
        AdvLeaderSubmissionResponse response = submit(6, both(null, Status.PRESENT, Status.PRESENT), photo(), pdf());

        assertThat(evidences(response.submissionId())).extracting(SubmissionEvidence::getEvidenceType,
                        SubmissionEvidence::getContentType)
                .containsExactly(tuple(SubmissionEvidence.EvidenceType.PHOTO, "image/png"),
                        tuple(SubmissionEvidence.EvidenceType.PDF, "application/pdf"));
        assertThat(response.evidences().pdf()).isNotNull();
        assertThat(response.evidences().pdf().contentType()).isEqualTo("application/pdf");
    }

    @Test
    @DisplayName("TC-003 HOST 상태 7종(인정결석 제외)을 모두 받는다")
    void leaderStatuses() {
        Long version = null;
        boolean first = true;
        for (Status status : AdvWeekState.LEADER_STATUSES) {
            AdvLeaderSubmissionResponse response = submit(6, both(version, status, Status.PRESENT),
                    first ? photo() : null, null);
            assertThat(items(response.submissionId())).extracting(SubmissionItem::getStatus)
                    .containsExactly(status, Status.PRESENT);
            version = response.version();
            first = false;
        }
        assertThat(version).isEqualTo(6L);
    }

    @Test
    @DisplayName("TC-004 재제출: 같은 행을 고친다. 제출 id·submitted_by는 그대로, 제출 일시는 서버 시각, version +1, 항목은 새로 넣는다. "
            + "생략한 파일은 유지하고 보낸 종류만 교체한다(옛 행은 replaced_at만 채우고 S3 객체는 지우지 않음)")
    void resubmit() {
        AdvLeaderSubmissionResponse first = submit(6, both(null, Status.PRESENT, Status.PRESENT), photo(), pdf());
        List<SubmissionEvidence> before = evidences(first.submissionId());

        // 그룹장이 바뀌어도 처음 제출한 계정은 그대로다.
        Admin seoyeonAdmin = fx.admin(seoyeonMember);
        fx.changeLeader(leader, seoyeon);
        clock.setNow(LocalDateTime.of(2026, 8, 13, 9, 30));
        AdvLeaderSubmissionResponse second = submit(seoyeonAdmin, team, 6,
                both(0L, Status.LATE, Status.UNEXCUSED_ABSENCE), null, pdf());

        assertThat(second.submissionId()).isEqualTo(first.submissionId());
        assertThat(second.version()).isEqualTo(1L);
        assertThat(second.submittedAt()).isEqualTo(OffsetDateTime.parse("2026-08-13T09:30:00+09:00"));
        AttendanceSubmission saved = em.find(AttendanceSubmission.class, first.submissionId());
        assertThat(saved.getSubmittedBy()).isEqualTo(jihunAdmin.getId());
        assertThat(saved.getVersion()).isEqualTo(1L);
        assertThat(items(saved.getId())).extracting(SubmissionItem::getEnrollmentId, SubmissionItem::getStatus)
                .containsExactly(tuple(jihun.getId(), Status.LATE), tuple(seoyeon.getId(), Status.UNEXCUSED_ABSENCE));

        List<SubmissionEvidence> after = evidences(saved.getId());
        assertThat(after).extracting(SubmissionEvidence::getId, SubmissionEvidence::getEvidenceType,
                        SubmissionEvidence::getReplacedAt)
                .containsExactly(tuple(before.get(0).getId(), SubmissionEvidence.EvidenceType.PHOTO, null),
                        tuple(before.get(1).getId(), SubmissionEvidence.EvidenceType.PDF,
                                LocalDateTime.of(2026, 8, 13, 9, 30)),
                        tuple(after.get(2).getId(), SubmissionEvidence.EvidenceType.PDF, null));
        assertThat(second.evidences().photo().evidenceId()).isEqualTo(before.get(0).getId());
        assertThat(second.evidences().pdf().evidenceId()).isEqualTo(after.get(2).getId());
        verify(s3Service, never()).deleteFile(anyString(), anyString());

        clock.setNow(LocalDateTime.of(2026, 8, 13, 10, 0));
        AdvLeaderSubmissionResponse third = submit(seoyeonAdmin, team, 6,
                both(1L, Status.PRESENT, Status.PRESENT), photo(), null);
        assertThat(third.version()).isEqualTo(2L);
        assertThat(evidences(saved.getId())).filteredOn(e -> e.getReplacedAt() == null)
                .extracting(SubmissionEvidence::getEvidenceType)
                .containsExactlyInAnyOrder(SubmissionEvidence.EvidenceType.PHOTO, SubmissionEvidence.EvidenceType.PDF);
        assertThat(evidences(saved.getId())).hasSize(4);
    }

    @Test
    @DisplayName("TC-005 마감 지난 주차(지각 제출)와 휴강 주차도 제출할 수 있다")
    void closedAndVoidWeeks() {
        assertThat(submit(4, both(null, Status.PRESENT, Status.PRESENT), photo(), null).status())
                .isEqualTo(AttendanceSubmission.Status.PENDING);
        assertThat(submit(5, both(null, Status.PRESENT, Status.PRESENT), photo(), null).status())
                .isEqualTo(AttendanceSubmission.Status.PENDING);
    }

    @Test
    @DisplayName("TC-006 [예외] 리더 입력 시작 전 → 409 LEADER_ENTRY_NOT_OPEN, 미래 주차 → 409 WEEK_NOT_STARTED, 승인된 제출 → "
            + "409 SUBMISSION_ALREADY_CONFIRMED. 파일을 올리지 않는다")
    void blocked() {
        assertError(() -> submit(3, both(null, Status.PRESENT, Status.PRESENT), photo(), null),
                ErrorCode.LEADER_ENTRY_NOT_OPEN);
        assertError(() -> submit(7, both(null, Status.PRESENT, Status.PRESENT), photo(), null),
                ErrorCode.WEEK_NOT_STARTED);
        fx.advSubmission(team, s.week(4), AttendanceSubmission.Status.CONFIRMED, jihun, seoyeon);
        assertError(() -> submit(4, both(0L, Status.PRESENT, Status.PRESENT), photo(), null),
                ErrorCode.SUBMISSION_ALREADY_CONFIRMED);
        verify(s3Service, never()).uploadFile(anyString(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("TC-007 [예외] version이 현재 값과 다르면(미제출인데 값, 제출이 있는데 null, 옛 값) 409 OPTIMISTIC_LOCK_CONFLICT")
    void versionConflict() {
        assertError(() -> submit(6, both(0L, Status.PRESENT, Status.PRESENT), photo(), null),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        submit(6, both(null, Status.PRESENT, Status.PRESENT), photo(), null);
        assertError(() -> submit(6, both(null, Status.PRESENT, Status.PRESENT), photo(), null),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        submit(6, both(0L, Status.PRESENT, Status.PRESENT), null, null);
        assertError(() -> submit(6, both(0L, Status.PRESENT, Status.PRESENT), null, null),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    @Test
    @DisplayName("TC-008 [예외] 담당 ADV 팀이 아님(다른 팀, 스터디, 없는 그룹, 해임된 그룹장, ACTIVE가 아닌 반기) → 403 ACCESS_DENIED. "
            + "파일을 올리지 않는다")
    void notOwnTeam() {
        ActivityGroup otherTeam = fx.advTeam(season, "ADV 2팀");
        fx.assignLeader(otherTeam, fx.enroll(fx.member("한지수"), season));
        assertError(() -> submit(jihunAdmin, otherTeam, 6, both(null, Status.PRESENT, Status.PRESENT), photo(), null),
                ErrorCode.ACCESS_DENIED);

        ActivityGroup study = fx.generalStudy(s.periods().get(SeasonPeriod.Type.VACATION), "SQL 스터디");
        fx.assignLeader(study, jihun);
        assertError(() -> submit(jihunAdmin, study, 6, both(null, Status.PRESENT, Status.PRESENT), photo(), null),
                ErrorCode.ACCESS_DENIED);

        assertError(() -> service.submit(jihunAdmin, permissionsOf(jihunAdmin), 999_999L, s.week(6).getId(),
                both(null, Status.PRESENT, Status.PRESENT), photo(), null), ErrorCode.ACCESS_DENIED);

        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.status = :v WHERE s.id = :id")
                .setParameter("v", ActivitySeason.Status.ARCHIVED).setParameter("id", season.getId()).executeUpdate();
        em.clear();
        assertError(() -> submit(6, both(null, Status.PRESENT, Status.PRESENT), photo(), null), ErrorCode.ACCESS_DENIED);
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.status = :v WHERE s.id = :id")
                .setParameter("v", ActivitySeason.Status.ACTIVE).setParameter("id", season.getId()).executeUpdate();
        em.clear();

        fx.changeLeader(leader, seoyeon);
        assertError(() -> submit(6, both(null, Status.PRESENT, Status.PRESENT), photo(), null), ErrorCode.ACCESS_DENIED);
        verify(s3Service, never()).uploadFile(anyString(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("TC-009 [예외] 주차가 없거나 다른 반기 주차 → 404 WEEK_NOT_FOUND")
    void weekNotFound() {
        assertError(() -> service.submit(jihunAdmin, permissionsOf(jihunAdmin), team.getId(), 999_999L,
                both(null, Status.PRESENT, Status.PRESENT), photo(), null), ErrorCode.WEEK_NOT_FOUND);

        ActivitySeason other = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
        Long otherWeekId = fx.week(fx.period(other, SeasonPeriod.Type.VACATION), 1).getId();
        assertError(() -> service.submit(jihunAdmin, permissionsOf(jihunAdmin), team.getId(), otherWeekId,
                both(null, Status.PRESENT, Status.PRESENT), photo(), null), ErrorCode.WEEK_NOT_FOUND);
    }

    @Test
    @DisplayName("TC-010 [예외] 항목: 구성원이 아닌 회원 → 400 SUBMISSION_ITEM_NOT_MEMBER, 팀원 누락·같은 회원 중복·인정결석·version 필드 "
            + "누락 → 400 INVALID_INPUT_VALUE")
    void invalidItems() {
        MemberEnrollment outsider = fx.enroll(fx.member("최민준"), season);
        assertError(() -> submit(6, request(JsonNullable.of(null), jihun, Status.PRESENT, seoyeon, Status.PRESENT,
                outsider, Status.PRESENT), photo(), null), ErrorCode.SUBMISSION_ITEM_NOT_MEMBER);
        assertError(() -> submit(6, request(JsonNullable.of(null), jihun, Status.PRESENT), photo(), null),
                ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> submit(6, request(JsonNullable.of(null), jihun, Status.PRESENT, jihun, Status.REMOTE,
                seoyeon, Status.PRESENT), photo(), null), ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> submit(6, both(null, Status.APPROVED_ABSENCE, Status.PRESENT), photo(), null),
                ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> submit(6, request(JsonNullable.undefined(), jihun, Status.PRESENT, seoyeon, Status.PRESENT),
                photo(), null), ErrorCode.INVALID_INPUT_VALUE);
        verify(s3Service, never()).uploadFile(anyString(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("TC-011 [예외] 증빙: 첫 제출에 사진 없음 → 400 SUBMISSION_EVIDENCE_REQUIRED(사진 증빙이 필요합니다.), 같은 종류 2개 → "
            + "400 INVALID_INPUT_VALUE, 허용하지 않는 형식 → 400 INVALID_FILE_TYPE(PDF를 포함한 문구)")
    void invalidEvidence() {
        assertError(() -> submit(6, both(null, Status.PRESENT, Status.PRESENT), null, pdf()),
                ErrorCode.SUBMISSION_EVIDENCE_REQUIRED, "사진 증빙이 필요합니다.");
        assertError(() -> submit(6, both(null, Status.PRESENT, Status.PRESENT),
                List.of(photo().get(0), photo().get(0)), null), ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> submit(6, both(null, Status.PRESENT, Status.PRESENT),
                List.of(new MockMultipartFile("photo", "evidence.png", "image/png", PDF)), null),
                ErrorCode.INVALID_FILE_TYPE, "허용되지 않는 파일 형식입니다. (jpg, jpeg, png, webp, pdf)");
        verify(s3Service, never()).uploadFile(anyString(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("TC-012 [예외] 두 번째 파일 업로드가 실패하면 500 S3_UPLOAD_FAILED이고, 두 파일을 모두 지우고 아무것도 저장하지 않는다")
    void uploadFailure() {
        doThrow(new CustomException(ErrorCode.S3_UPLOAD_FAILED))
                .when(s3Service).uploadFile(eq(BUCKET), anyString(), any(), eq("application/pdf"));

        assertError(() -> submit(6, both(null, Status.PRESENT, Status.PRESENT), photo(), pdf()),
                ErrorCode.S3_UPLOAD_FAILED);

        ArgumentCaptor<String> photoKey = ArgumentCaptor.forClass(String.class);
        verify(s3Service).uploadFile(eq(BUCKET), photoKey.capture(), any(), eq("image/png"));
        verify(s3Service).deleteFile(BUCKET, photoKey.getValue());
        verify(s3Service).deleteFile(eq(BUCKET), endsWith(".pdf"));
        assertThat(em.getEntityManager().createQuery("SELECT COUNT(s) FROM AttendanceSubmission s", Long.class)
                .getSingleResult()).isZero();
    }

    @Test
    @DisplayName("TC-013 [예외] 업로드 뒤 잠그고 다시 볼 때 막히면(그사이 승인됨) 그 요청이 올린 파일을 지운다")
    void saveFailureDeletesUploaded() {
        AttendanceSubmission pending = fx.advSubmission(team, s.week(6), AttendanceSubmission.Status.PENDING,
                jihun, seoyeon);
        doAnswer(call -> {
            em.getEntityManager().createQuery("UPDATE AttendanceSubmission s SET s.status = :v WHERE s.id = :id")
                    .setParameter("v", AttendanceSubmission.Status.CONFIRMED).setParameter("id", pending.getId())
                    .executeUpdate();
            em.clear();
            return null;
        }).when(s3Service).uploadFile(eq(BUCKET), anyString(), any(), anyString());

        assertError(() -> submit(6, both(0L, Status.REMOTE, Status.REMOTE), photo(), null),
                ErrorCode.SUBMISSION_ALREADY_CONFIRMED);

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(s3Service).uploadFile(eq(BUCKET), key.capture(), any(), eq("image/png"));
        verify(s3Service).deleteFile(BUCKET, key.getValue());
        assertThat(evidences(pending.getId())).isEmpty();
        assertThat(items(pending.getId())).extracting(SubmissionItem::getStatus)
                .containsExactly(Status.PRESENT, Status.PRESENT);
    }

    @Test
    @DisplayName("TC-036 [예외] 올린 파일을 지우는 것까지 실패해도 원래 에러를 그대로 주고, 남은 파일도 이어서 지운다")
    void cleanupFailureKeepsOriginalError() {
        doAnswer(call -> {
            em.getEntityManager().createQuery("UPDATE AdminGroupLeader l SET l.revokedAt = :now WHERE l.id = :id")
                    .setParameter("now", LocalDateTime.of(2026, 8, 12, 12, 0)).setParameter("id", leader.getId())
                    .executeUpdate();
            em.clear();
            return null;
        }).when(s3Service).uploadFile(eq(BUCKET), anyString(), any(), eq("application/pdf"));
        doThrow(new CustomException(ErrorCode.S3_DELETE_FAILED)).when(s3Service).deleteFile(eq(BUCKET), anyString());

        assertError(() -> submit(6, both(null, Status.PRESENT, Status.PRESENT), photo(), pdf()),
                ErrorCode.ACCESS_DENIED);

        ArgumentCaptor<String> uploaded = ArgumentCaptor.forClass(String.class);
        verify(s3Service, times(2)).uploadFile(eq(BUCKET), uploaded.capture(), any(), anyString());
        uploaded.getAllValues().forEach(key -> verify(s3Service).deleteFile(BUCKET, key));
    }

    private MemberEnrollment join(String name, Track track, Track parallelTrack, LocalDate assignedOn) {
        MemberEnrollment enrollment = fx.enroll(fx.member(name, null, 27, track, Member.Status.ACTIVE), season,
                MemberEnrollment.SeasonRole.ADV, parallelTrack);
        fx.addMember(team, enrollment, assignedOn);
        return enrollment;
    }

    /** {@code member}가 그 주차의 대상이면 항목이 있어야 하고, 아니면 없어야 한다. */
    private void assertTarget(int weekNo, MemberEnrollment member, boolean target) {
        AdvLeaderSubmissionRequest with = request(JsonNullable.of(null), jihun, Status.PRESENT, seoyeon,
                Status.PRESENT, member, Status.PRESENT);
        AdvLeaderSubmissionRequest without = both(null, Status.PRESENT, Status.PRESENT);
        assertError(() -> submit(weekNo, target ? without : with, photo(), null), ErrorCode.INVALID_INPUT_VALUE);
        assertThat(submit(weekNo, target ? with : without, photo(), null).itemCount()).as("%d주차", weekNo)
                .isEqualTo(target ? 3 : 2);
    }

    @Test
    @DisplayName("TC-042 휴동 회원은 모든 주차의 항목에서 빠진다. 넣으면 400 INVALID_INPUT_VALUE")
    void onLeaveMember() {
        MemberEnrollment haneul = join("정하늘", Track.ENGINEERING, null, null);
        fx.setOnLeave(haneul, true);

        assertTarget(4, haneul, false);
        assertTarget(6, haneul, false);
    }

    @Test
    @DisplayName("TC-043 배정일이 든 주차(7주차)와 그 뒤 주차는 항목이 있어야 하고, 그 앞 주차는 넣으면 400 INVALID_INPUT_VALUE. 배정일이 "
            + "없는 기존 회원은 모든 주차에 항목이 있어야 한다")
    void assignedMember() {
        clock.setToday(LocalDate.of(2026, 9, 2));
        MemberEnrollment haneul = join("정하늘", Track.ENGINEERING, null, LocalDate.of(2026, 8, 20));

        assertTarget(6, haneul, false);
        assertTarget(7, haneul, true);
        assertTarget(8, haneul, true);
    }

    @Test
    @DisplayName("TC-044 병행 부문 팀에서는 포기일이 든 주차(7주차)부터 항목에서 빠지고 그 앞 주차는 있어야 한다. 본래 부문 팀에서는 포기와 "
            + "관계없이 항목이 있어야 한다")
    void parallelQuitMember() {
        clock.setToday(LocalDate.of(2026, 9, 2));
        MemberEnrollment haneul = join("정하늘", Track.ANALYSIS, Track.ENGINEERING, null);
        fx.quitParallel(haneul, LocalDate.of(2026, 8, 20), MemberEnrollment.ParallelQuitType.GIVE_UP);

        assertTarget(6, haneul, true);
        assertTarget(7, haneul, false);
        assertTarget(8, haneul, false);

        ActivityGroup own = fx.advTeam(season, "ADV 분석 1팀", Track.ANALYSIS);
        fx.addMember(own, haneul);
        Member ownLeader = fx.member("한지수");
        MemberEnrollment jisu = fx.enroll(ownLeader, season);
        fx.addMember(own, jisu);
        fx.assignLeader(own, jisu);
        Admin ownAdmin = fx.admin(ownLeader);
        assertError(() -> submit(ownAdmin, own, 8, request(JsonNullable.of(null), jisu, Status.PRESENT), photo(), null),
                ErrorCode.INVALID_INPUT_VALUE);
        assertThat(submit(ownAdmin, own, 8, request(JsonNullable.of(null), jisu, Status.PRESENT, haneul,
                Status.PRESENT), photo(), null).itemCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("TC-045 제출한 뒤 팀원이 휴동하거나 새 팀원이 배정되면 재제출 항목은 지금 대상에 맞춰야 한다. 빠진 회원의 옛 항목은 지운다")
    void resubmitAfterRosterChange() {
        // 승인 대기 제출이 있으면 배정 API(ATT-29)는 409라서, 새 팀원은 DB에 직접 넣어 만든다.
        AdvLeaderSubmissionResponse first = submit(6, both(null, Status.PRESENT, Status.LATE), photo(), null);
        fx.setOnLeave(seoyeon, true);
        MemberEnrollment haneul = join("정하늘", Track.ENGINEERING, null, LocalDate.of(2026, 8, 12));

        assertError(() -> submit(6, both(0L, Status.PRESENT, Status.LATE), null, null), ErrorCode.INVALID_INPUT_VALUE);
        assertThat(items(first.submissionId())).hasSize(2);

        submit(6, request(JsonNullable.of(0L), jihun, Status.REMOTE, haneul, Status.PRESENT), null, null);
        assertThat(items(first.submissionId())).extracting(SubmissionItem::getEnrollmentId, SubmissionItem::getStatus)
                .containsExactly(tuple(jihun.getId(), Status.REMOTE), tuple(haneul.getId(), Status.PRESENT));
    }

    @Test
    @DisplayName("TC-046 [예외] 사전 검사 뒤 파일을 올리는 사이 팀원이 휴동하면 잠근 뒤 다시 보고 400 INVALID_INPUT_VALUE. 올린 파일을 지운다")
    void leaveDuringUpload() {
        doAnswer(call -> {
            fx.setOnLeave(seoyeon, true);
            return null;
        }).when(s3Service).uploadFile(eq(BUCKET), anyString(), any(), anyString());

        assertError(() -> submit(6, both(null, Status.PRESENT, Status.PRESENT), photo(), null),
                ErrorCode.INVALID_INPUT_VALUE);
        verify(s3Service).deleteFile(eq(BUCKET), anyString());
    }

    /** 인증 때 계산하는 유효 권한(리더십 파생 포함). 담당 그룹 판정은 {@code ScopeGuard#checkGroupEntry}가 이 권한으로 한다. */
    private Set<Permission> permissionsOf(Admin admin) {
        em.flush();
        return effectivePermissions.of(admin);
    }
}
