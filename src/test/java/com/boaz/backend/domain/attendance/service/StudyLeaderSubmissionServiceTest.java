package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.request.StudyLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.response.StudyLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyRoundsResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@DisplayName("ATT-71 HOST 스터디 회차 제출")
class StudyLeaderSubmissionServiceTest extends StudyServiceTestBase {

    private static final LocalDate JULY_22 = LocalDate.of(2026, 7, 22);
    private static final LocalDate JULY_31 = LocalDate.of(2026, 7, 31);
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13};
    private static final List<MultipartFile> PHOTO =
            List.of(new MockMultipartFile("photo", "evidence.png", "image/png", PNG));
    private static final List<MultipartFile> PDF =
            List.of(new MockMultipartFile("pdf", "report.pdf", "application/pdf", "%PDF-1.7 test".getBytes()));

    @Autowired StudyLeaderSubmissionService service;

    private static StudyLeaderSubmissionRequest.Item item(MemberEnrollment member, StudyRow row, Status status) {
        StudyLeaderSubmissionRequest.Item item = new StudyLeaderSubmissionRequest.Item();
        ReflectionTestUtils.setField(item, "enrollmentId", member.getId());
        ReflectionTestUtils.setField(item, "studyRow", row);
        ReflectionTestUtils.setField(item, "status", status);
        return item;
    }

    private static StudyLeaderSubmissionRequest request(Long version, LocalDate heldOn,
                                                        List<StudyLeaderSubmissionRequest.Item> items) {
        StudyLeaderSubmissionRequest request = new StudyLeaderSubmissionRequest();
        ReflectionTestUtils.setField(request, "version", JsonNullable.of(version));
        ReflectionTestUtils.setField(request, "heldOn", heldOn);
        ReflectionTestUtils.setField(request, "items", items);
        return request;
    }

    /** 두 구성원의 GENERAL 항목. 이서연은 출석이다. */
    private StudyLeaderSubmissionRequest generalRequest(Long version, LocalDate heldOn, Status jihunStatus) {
        return request(version, heldOn, List.of(item(seoyeon, StudyRow.GENERAL, Status.PRESENT),
                item(jihun, StudyRow.GENERAL, jihunStatus)));
    }

    private StudyLeaderSubmissionRequest menmenRequest(Long version) {
        List<StudyLeaderSubmissionRequest.Item> items = new ArrayList<>();
        for (MemberEnrollment member : List.of(jihun, seoyeon)) {
            items.add(item(member, StudyRow.CHINBA, Status.ABSENT_STUDY));
            items.add(item(member, StudyRow.MENMEN, Status.PRESENT));
        }
        return request(version, null, items);
    }

    private StudyLeaderSubmissionResponse submit(ActivityGroup group, int roundNo, StudyLeaderSubmissionRequest request,
                                                 List<MultipartFile> photo, List<MultipartFile> pdf) {
        flushAndClear();
        StudyLeaderSubmissionResponse response = service.submit(jihunAdmin, permissionsOf(jihunAdmin), group.getId(),
                roundNo, request, photo, pdf);
        flushAndClear();
        return response;
    }

    private void assertRejected(ErrorCode code, ActivityGroup group, int roundNo, StudyLeaderSubmissionRequest request) {
        assertError(() -> submit(group, roundNo, request, PHOTO, PDF), code);
    }

    private List<SubmissionItem> items(Long submissionId) {
        return em.getEntityManager().createQuery("SELECT i FROM SubmissionItem i WHERE i.submissionId = :id ORDER BY i.id",
                SubmissionItem.class).setParameter("id", submissionId).getResultList();
    }

    private List<SubmissionEvidence> photos(Long submissionId) {
        return em.getEntityManager().createQuery("SELECT e FROM SubmissionEvidence e WHERE e.submissionId = :id"
                        + " AND e.evidenceType = :type ORDER BY e.id", SubmissionEvidence.class)
                .setParameter("id", submissionId).setParameter("type", SubmissionEvidence.EvidenceType.PHOTO)
                .getResultList();
    }

    private void verifyNothingUploaded() {
        verify(s3Service, never()).uploadFile(anyString(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("TC-001 일반 스터디의 첫 제출은 진행일의 주차로 저장하고 PDF는 선택이다. 파일은 그룹·회차 경로에 올리고 공식 기록은 만들지 않는다")
    void first() {
        StudyLeaderSubmissionResponse response =
                submit(general, 1, generalRequest(null, JULY_31, Status.ABSENT_STUDY), PHOTO, null);

        assertThat(response.status()).isEqualTo(AttendanceSubmission.Status.PENDING);
        assertThat(response.version()).isZero();
        assertThat(response.heldOn()).isEqualTo(JULY_31);
        assertThat(response.week()).isEqualTo(new StudyRoundsResponse.RoundWeek(s.week(4).getId(), 4, 2));
        assertThat(response.submittedAt().toLocalDate()).isEqualTo(LocalDate.of(2026, 8, 1));
        assertThat(response.submittedAt().getOffset()).isEqualTo(OffsetDateTime.parse("2026-08-01T00:00:00+09:00")
                .getOffset());
        assertThat(response.itemCount()).isEqualTo(2);
        assertThat(response.evidences().photo()).isNotNull();
        assertThat(response.evidences().pdf()).isNull();
        verify(s3Service).uploadFile(anyString(), startsWith("study/" + general.getId() + "/1/"), any(),
                eq("image/png"));

        AttendanceSubmission saved = em.find(AttendanceSubmission.class, response.submissionId());
        assertThat(saved.getWeekId()).isEqualTo(s.week(4).getId());
        assertThat(saved.getSubmittedBy()).isEqualTo(jihunAdmin.getId());
        assertThat(items(saved.getId())).extracting(SubmissionItem::getEnrollmentId, SubmissionItem::getSlotKey,
                        SubmissionItem::getRoundNo, SubmissionItem::getHeldOn, SubmissionItem::getStatus)
                .containsExactly(tuple(jihun.getId(), "R1:GENERAL", 1, JULY_31, Status.ABSENT_STUDY),
                        tuple(seoyeon.getId(), "R1:GENERAL", 1, JULY_31, Status.PRESENT));
        assertThat(em.getEntityManager().createQuery("SELECT COUNT(r) FROM StudyRound r", Long.class).getSingleResult())
                .isZero();
    }

    @Test
    @DisplayName("TC-002 멘멘은 서버가 정한 날짜로 구성원마다 MENMEN·CHINBA 항목을 저장한다. 마지막 회차가 아니면 PDF가 없을 때 400 "
            + "SUBMISSION_EVIDENCE_REQUIRED다")
    void menmen() {
        assertError(() -> submit(menmen, 2, menmenRequest(null), PHOTO, null), ErrorCode.SUBMISSION_EVIDENCE_REQUIRED);
        verifyNothingUploaded();

        StudyLeaderSubmissionResponse response = submit(menmen, 2, menmenRequest(null), PHOTO, PDF);

        assertThat(response.heldOn()).isEqualTo(LocalDate.of(2026, 7, 29));
        assertThat(response.week().weekNo()).isEqualTo(4);
        assertThat(response.itemCount()).isEqualTo(4);
        assertThat(items(response.submissionId())).extracting(SubmissionItem::getSlotKey, SubmissionItem::getHeldOn)
                .containsExactly(tuple("R2:MENMEN", null), tuple("R2:CHINBA", null), tuple("R2:MENMEN", null),
                        tuple("R2:CHINBA", null));

        em.getEntityManager().createQuery("UPDATE ActivityGroup g SET g.plannedSessions = 1 WHERE g.id = :id")
                .setParameter("id", menmen.getId()).executeUpdate();
        assertThat(submit(menmen, 1, menmenRequest(null), PHOTO, null).evidences().pdf()).isNull();
    }

    @Test
    @DisplayName("TC-003 재제출은 같은 행을 고친다. 진행일을 바꾸면 주차도 바뀌고, 생략한 사진은 유지한다")
    void resubmit() {
        StudyLeaderSubmissionResponse first =
                submit(general, 1, generalRequest(null, JULY_31, Status.PRESENT), PHOTO, null);

        StudyLeaderSubmissionResponse second =
                submit(general, 1, generalRequest(0L, JULY_22, Status.ABSENT_STUDY), null, PDF);

        assertThat(second.submissionId()).isEqualTo(first.submissionId());
        assertThat(second.version()).isEqualTo(1L);
        assertThat(second.week().weekNo()).isEqualTo(3);
        assertThat(second.evidences().photo().evidenceId()).isEqualTo(first.evidences().photo().evidenceId());
        assertThat(second.evidences().pdf()).isNotNull();
        assertThat(em.find(AttendanceSubmission.class, first.submissionId()).getWeekId()).isEqualTo(s.week(3).getId());
        assertThat(items(first.submissionId())).extracting(SubmissionItem::getHeldOn).containsExactly(JULY_22, JULY_22);
    }

    @Test
    @DisplayName("TC-004 승인된 회차의 정정 제출은 새 사진이 필요하고 같은 행을 PENDING으로 되돌린다. 지난 승인 정보와 옛 사진은 남는다. "
            + "승인 전에 다시 낼 때는 사진을 생략할 수 있다")
    void correctConfirmed() {
        StudyLeaderSubmissionResponse first =
                submit(general, 1, generalRequest(null, JULY_31, Status.ABSENT_STUDY), PHOTO, null);
        LocalDateTime reviewedAt = LocalDateTime.of(2026, 8, 1, 22, 0);
        em.getEntityManager().createQuery("UPDATE AttendanceSubmission s SET s.status = :status, s.version = 1,"
                        + " s.reviewedBy = :admin, s.reviewedAt = :at WHERE s.id = :id")
                .setParameter("status", AttendanceSubmission.Status.CONFIRMED).setParameter("admin", jihunAdmin.getId())
                .setParameter("at", reviewedAt).setParameter("id", first.submissionId()).executeUpdate();

        assertError(() -> submit(general, 1, generalRequest(1L, JULY_31, Status.PRESENT), null, null),
                ErrorCode.SUBMISSION_EVIDENCE_REQUIRED);
        StudyLeaderSubmissionResponse corrected =
                submit(general, 1, generalRequest(1L, JULY_31, Status.PRESENT), PHOTO, null);

        assertThat(corrected.submissionId()).isEqualTo(first.submissionId());
        assertThat(corrected.status()).isEqualTo(AttendanceSubmission.Status.PENDING);
        assertThat(corrected.version()).isEqualTo(2L);
        assertThat(em.find(AttendanceSubmission.class, first.submissionId()).getReviewedAt()).isEqualTo(reviewedAt);
        assertThat(photos(first.submissionId())).extracting(photo -> photo.getReplacedAt() == null)
                .containsExactly(false, true);

        assertThat(submit(general, 1, generalRequest(2L, JULY_31, Status.PRESENT), null, null).version()).isEqualTo(3L);
    }

    @Test
    @DisplayName("TC-005 직접 입력으로 완료된 회차의 정정 제출은 새 행을 만들고 기존 기록과 진행일을 바꾸지 않는다")
    void correctDirect() {
        var round = direct(1, JULY_22, Status.ABSENT_STUDY);

        StudyLeaderSubmissionResponse response =
                submit(general, 1, generalRequest(null, JULY_31, Status.PRESENT), PHOTO, null);

        assertThat(response.version()).isZero();
        assertThat(em.getEntityManager().createQuery("SELECT r.status FROM AttendanceRecord r WHERE r.enrollmentId = :id",
                Status.class).setParameter("id", jihun.getId()).getResultList()).containsExactly(Status.ABSENT_STUDY);
        assertThat(em.getEntityManager().createQuery("SELECT r.heldOn FROM StudyRound r WHERE r.id = :id", LocalDate.class)
                .setParameter("id", round.getId()).getSingleResult()).isEqualTo(JULY_22);
    }

    @Test
    @DisplayName("TC-006 마감이 지난 주차, 휴강 주차의 일반 스터디, 운영 기간이 끝난 뒤의 제출도 받는다")
    void late() {
        clock.setToday(LocalDate.of(2026, 10, 1));

        assertThat(submit(general, 1, generalRequest(null, JULY_22, Status.PRESENT), PHOTO, null).week().weekNo())
                .isEqualTo(3);
        assertThat(submit(general, 2, generalRequest(null, LocalDate.of(2026, 8, 5), Status.PRESENT), PHOTO, null)
                .week()).isEqualTo(new StudyRoundsResponse.RoundWeek(s.week(5).getId(), 5, null));
    }

    @Test
    @DisplayName("TC-007 [예외] 400: version 누락, 같은 등록·출결 행 중복, 허용되지 않은 상태, 회차 범위 밖, 종류에 없는 행, 일반 스터디에 진행일 "
            + "없음·운영 기간 밖, 멘멘에 진행일·놓일 주차 없음, 항목 누락. 파일을 올리지 않는다")
    void invalid() {
        StudyLeaderSubmissionRequest noVersion = generalRequest(null, JULY_31, Status.PRESENT);
        ReflectionTestUtils.setField(noVersion, "version", JsonNullable.undefined());
        StudyLeaderSubmissionRequest.Item one = item(jihun, StudyRow.GENERAL, Status.PRESENT);
        StudyLeaderSubmissionRequest menmenWithDate = menmenRequest(null);
        ReflectionTestUtils.setField(menmenWithDate, "heldOn", LocalDate.of(2026, 7, 29));

        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, noVersion);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, request(null, JULY_31, List.of(one, one)));
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, generalRequest(null, JULY_31, Status.LATE));
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 11, generalRequest(null, JULY_31, Status.PRESENT));
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, request(null, JULY_31, menmenRequest(null).getItems()));
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, generalRequest(null, null, Status.PRESENT));
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1,
                generalRequest(null, LocalDate.of(2026, 9, 7), Status.PRESENT));
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, menmen, 2, menmenWithDate);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, menmen, 7, menmenRequest(null));
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, request(null, JULY_31, List.of(one)));
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, request(null, JULY_31, List.of()));
        verifyNothingUploaded();
    }

    @Test
    @DisplayName("TC-008 [예외] 미래 주차 409 WEEK_NOT_STARTED, 낸 멘멘 회차의 주차가 휴강이 됨 409 SEASON_WEEK_VOIDED, 버전이 다름 409 "
            + "OPTIMISTIC_LOCK_CONFLICT")
    void conflict() {
        assertRejected(ErrorCode.WEEK_NOT_STARTED, general, 1,
                generalRequest(null, LocalDate.of(2026, 8, 3), Status.PRESENT));
        assertRejected(ErrorCode.WEEK_NOT_STARTED, menmen, 3, menmenRequest(null));

        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, general, 1, generalRequest(0L, JULY_31, Status.PRESENT));
        fx.studySubmission(general, s.week(3), 1, JULY_22, AttendanceSubmission.Status.PENDING, seoyeon);
        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, general, 1, generalRequest(null, JULY_31, Status.PRESENT));

        fx.studySubmission(menmen, s.week(5), 3, null, AttendanceSubmission.Status.PENDING, seoyeon);
        clock.setToday(LocalDate.of(2026, 8, 5));
        assertRejected(ErrorCode.SEASON_WEEK_VOIDED, menmen, 3, menmenRequest(0L));
        verifyNothingUploaded();
    }

    @Test
    @DisplayName("TC-009 [예외] 멘멘은 같은 주차에 다른 회차의 제출이 있으면 409 MENMEN_WEEKLY_ROUND_EXCEEDED(제출 문구)다")
    void menmenWeekly() {
        fx.studySubmission(menmen, s.week(4), 5, null, AttendanceSubmission.Status.PENDING, seoyeon);

        assertThatThrownBy(() -> submit(menmen, 2, menmenRequest(null), PHOTO, PDF))
                .isInstanceOfSatisfying(CustomException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MENMEN_WEEKLY_ROUND_EXCEEDED);
                    assertThat(e.getMessage()).isEqualTo("멘멘은 한 주에 한 번만 제출할 수 있습니다.");
                });
    }

    @Test
    @DisplayName("TC-010 일반 스터디는 같은 날 두 번을 한 번만 낼 수 있다. 다른 회차의 승인 대기 진행일도 세고, 재제출로 넘는 경우도 409 "
            + "STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED다")
    void sameDay() {
        direct(1, JULY_22, Status.PRESENT);
        submit(general, 2, generalRequest(null, JULY_22, Status.PRESENT), PHOTO, null);
        submit(general, 3, generalRequest(null, JULY_31, Status.PRESENT), PHOTO, null);

        assertRejected(ErrorCode.STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED, general, 4,
                generalRequest(null, JULY_22, Status.PRESENT));
        assertRejected(ErrorCode.STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED, general, 4,
                generalRequest(null, JULY_31, Status.PRESENT));
        assertRejected(ErrorCode.STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED, general, 3,
                generalRequest(0L, JULY_22, Status.PRESENT));
    }

    @Test
    @DisplayName("TC-011 [예외] 구성원이 아닌 회원 → 400 SUBMISSION_ITEM_NOT_MEMBER(스터디 문구), 첫 제출에 사진 없음 → 400 "
            + "SUBMISSION_EVIDENCE_REQUIRED")
    void itemsAndEvidence() {
        MemberEnrollment outsider = fx.enroll(fx.member("외부인"), season);

        assertThatThrownBy(() -> submit(general, 1, request(null, JULY_31,
                List.of(item(jihun, StudyRow.GENERAL, Status.PRESENT), item(outsider, StudyRow.GENERAL, Status.PRESENT))),
                PHOTO, null)).isInstanceOfSatisfying(CustomException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SUBMISSION_ITEM_NOT_MEMBER);
                    assertThat(e.getMessage()).isEqualTo("스터디 구성원이 아닌 회원이 있습니다.");
                });
        assertError(() -> submit(general, 1, generalRequest(null, JULY_31, Status.PRESENT), null, PDF),
                ErrorCode.SUBMISSION_EVIDENCE_REQUIRED);
        verifyNothingUploaded();
    }

    @Test
    @DisplayName("TC-012 [예외] 남의 스터디·없는 그룹·담당 ADV 팀·진행 중이 아닌 반기는 모두 403 ACCESS_DENIED")
    void accessDenied() {
        ActivityGroup others = fx.generalStudy(s.period(SeasonPeriod.Type.VACATION), "다른 스터디");
        fx.assignLeader(others, seoyeon);
        ActivityGroup team = fx.advTeam(season, "ADV 1팀");
        fx.assignLeader(team, jihun);
        StudyLeaderSubmissionRequest request = generalRequest(null, JULY_31, Status.PRESENT);

        assertRejected(ErrorCode.ACCESS_DENIED, others, 1, request);
        assertRejected(ErrorCode.ACCESS_DENIED, team, 1, request);
        assertError(() -> service.submit(jihunAdmin, permissionsOf(jihunAdmin), 999_999L, 1, request, PHOTO, null),
                ErrorCode.ACCESS_DENIED);
        setSeasonStatus(ActivitySeason.Status.ARCHIVED);
        assertRejected(ErrorCode.ACCESS_DENIED, general, 1, request);
        verifyNothingUploaded();
    }

    @Test
    @DisplayName("TC-013 [예외] 올리는 사이 그룹장이 바뀌면 잠근 뒤 다시 봐 403이고, 이번에 올린 파일을 지운다")
    void leaderChangedWhileUploading() {
        doAnswer(call -> {
            em.getEntityManager().createQuery("UPDATE AdminGroupLeader l SET l.revokedAt = :now")
                    .setParameter("now", LocalDateTime.of(2026, 8, 1, 10, 0)).executeUpdate();
            return null;
        }).when(s3Service).uploadFile(anyString(), anyString(), any(), anyString());

        assertRejected(ErrorCode.ACCESS_DENIED, general, 1, generalRequest(null, JULY_31, Status.PRESENT));

        verify(s3Service).deleteFile(anyString(), endsWith(".png"));
        verify(s3Service).deleteFile(anyString(), endsWith(".pdf"));
    }

    @Test
    @DisplayName("TC-017 [예외] 그룹장이어도 스터디 담당 그룹 쓰기 권한이 없으면 403. 그 권한이 있어도 해임됐거나 스터디가 삭제됐거나 반기가 "
            + "진행 중이 아니면 403 ACCESS_DENIED이고 파일을 올리지 않는다")
    void ownGroupOnly() {
        Set<Permission> write = Set.of(Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE);
        Set<Permission> others = EnumSet.complementOf(EnumSet.of(Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE));
        flushAndClear();
        assertDenied(others, general, generalRequest(null, JULY_31, Status.PRESENT));

        setSeasonStatus(ActivitySeason.Status.DRAFT);
        assertDenied(write, general, generalRequest(null, JULY_31, Status.PRESENT));
        setSeasonStatus(ActivitySeason.Status.ACTIVE);
        deleteGroup(general);
        assertDenied(write, general, generalRequest(null, JULY_31, Status.PRESENT));
        revokeLeader(menmen);
        assertDenied(write, menmen, menmenRequest(null));
        verifyNothingUploaded();
    }

    private void assertDenied(Set<Permission> permissions, ActivityGroup group, StudyLeaderSubmissionRequest request) {
        assertError(() -> service.submit(jihunAdmin, permissions, group.getId(), 1, request, PHOTO, PDF),
                ErrorCode.ACCESS_DENIED);
    }
}
