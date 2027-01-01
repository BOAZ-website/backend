package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.dto.request.SubmissionApproveRequest;
import com.boaz.backend.domain.attendance.dto.response.SubmissionApproveResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Source;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence.EvidenceType;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DisplayName("ATT-44·46 스터디 제출 확인·승인")
class StudySubmissionReviewServiceTest extends StudyServiceTestBase {

    private static final Set<Permission> STUDY_WRITE = Set.of(Permission.ATTENDANCE_STUDY_WRITE);
    private static final Set<Permission> STUDY_READ = Set.of(Permission.ATTENDANCE_STUDY_READ);
    private static final LocalDate JULY_22 = LocalDate.of(2026, 7, 22);
    private static final LocalDate JULY_29 = LocalDate.of(2026, 7, 29);
    private static final LocalDate JULY_31 = LocalDate.of(2026, 7, 31);
    private static final String REASON = "진행 사진으로 출석 확인";
    private static final String LATE_REASON = "보강 일정 사전 연락 확인";

    @Autowired SubmissionApprovalService approvalService;
    @Autowired SubmissionQueryService queryService;

    private Admin reviewer;

    @BeforeEach
    void setUpReviewer() {
        reviewer = fx.admin(fx.member("운영진"));
    }

    private AttendanceSubmission submission(ActivityGroup study, int weekNo, int roundNo) {
        AttendanceSubmission submission = em.persistFlushFind(AttendanceSubmission.builder()
                .groupId(study.getId()).weekId(s.week(weekNo).getId()).roundNo(roundNo)
                .status(AttendanceSubmission.Status.PENDING).submittedBy(jihunAdmin.getId())
                .submittedAt(LocalDateTime.of(2026, 8, 1, 21, 10)).build());
        evidence(submission, EvidenceType.PHOTO);
        return submission;
    }

    private void evidence(AttendanceSubmission submission, EvidenceType type) {
        em.persistAndFlush(SubmissionEvidence.builder()
                .submissionId(submission.getId()).evidenceType(type).s3Key("study/" + submission.getId() + "/" + type)
                .contentType(type == EvidenceType.PHOTO ? "image/png" : "application/pdf").fileSize(1024L)
                .createdAt(LocalDateTime.of(2026, 8, 1, 21, 10)).build());
    }

    private void item(AttendanceSubmission submission, int roundNo, LocalDate heldOn, MemberEnrollment member,
                      StudyRow row, Status status) {
        em.persistAndFlush(SubmissionItem.builder()
                .submissionId(submission.getId()).slotKey(SubmissionItem.studySlotKey(roundNo, row)).roundNo(roundNo)
                .heldOn(heldOn).studyRow(row).enrollmentId(member.getId()).status(status).build());
    }

    /** 일반 스터디 제출. 이서연은 출석이다. */
    private AttendanceSubmission general(int weekNo, int roundNo, LocalDate heldOn, Status jihunStatus) {
        AttendanceSubmission submission = submission(general, weekNo, roundNo);
        item(submission, roundNo, heldOn, jihun, StudyRow.GENERAL, jihunStatus);
        item(submission, roundNo, heldOn, seoyeon, StudyRow.GENERAL, Status.PRESENT);
        return submission;
    }

    /** 멘멘 제출. 멘멘은 모두 출석, 친바는 모두 결석이다. */
    private AttendanceSubmission menmen(int weekNo, int roundNo) {
        AttendanceSubmission submission = submission(menmen, weekNo, roundNo);
        for (MemberEnrollment member : List.of(jihun, seoyeon)) {
            item(submission, roundNo, null, member, StudyRow.MENMEN, Status.PRESENT);
            item(submission, roundNo, null, member, StudyRow.CHINBA, Status.ABSENT_STUDY);
        }
        return submission;
    }

    private SubmissionApproveResponse approve(AttendanceSubmission submission, long version, Boolean overwrite,
                                              String reason) {
        SubmissionApproveRequest request = new SubmissionApproveRequest();
        ReflectionTestUtils.setField(request, "version", version);
        ReflectionTestUtils.setField(request, "overwrite", overwrite);
        ReflectionTestUtils.setField(request, "reason", reason);
        flushAndClear();
        SubmissionApproveResponse response =
                approvalService.approve(submission.getId(), request, reviewer.getId(), STUDY_WRITE);
        flushAndClear();
        return response;
    }

    private void assertRejected(ErrorCode code, AttendanceSubmission submission) {
        assertError(() -> approve(submission, 0, null, null), code);
        em.clear();
    }

    private SubmissionDetailResponse detail(AttendanceSubmission submission) {
        flushAndClear();
        return queryService.getDetail(submission.getId(), STUDY_READ);
    }

    private List<AttendanceRecord> records(ActivityGroup study, int roundNo, StudyRow row) {
        return em.getEntityManager().createQuery("""
                        SELECT r FROM AttendanceRecord r JOIN AttendanceSession s ON s.id = r.sessionId
                        JOIN StudyRound d ON d.id = s.studyRoundId
                        WHERE d.groupId = :group AND d.roundNo = :no AND s.studyRow = :row ORDER BY r.enrollmentId""",
                        AttendanceRecord.class)
                .setParameter("group", study.getId()).setParameter("no", roundNo).setParameter("row", row)
                .getResultList();
    }

    private List<?> history(AttendanceRecord record) {
        return em.getEntityManager().createNativeQuery("SELECT CONCAT(action, '/', COALESCE(reason, '-'), '/', "
                        + "COALESCE(JSON_UNQUOTE(JSON_EXTRACT(before_json, '$.held_on')), '-'), '/', "
                        + "JSON_UNQUOTE(JSON_EXTRACT(after_json, '$.held_on'))) FROM attendance_record_history "
                        + "WHERE record_id = ?1 ORDER BY id")
                .setParameter(1, record.getId()).getResultList();
    }

    private LocalDate heldOn(StudyRound round) {
        return em.find(StudyRound.class, round.getId()).getHeldOn();
    }

    @Test
    @DisplayName("TC-001 일반 스터디 승인은 회차와 출석부를 만들고 제출 값을 공식 기록으로 넣는다(source=SUBMISSION, recorded_by=제출자)")
    void approveGeneral() {
        AttendanceSubmission submission = general(4, 2, JULY_31, Status.ABSENT_STUDY);

        SubmissionApproveResponse response = approve(submission, 0, null, null);

        assertThat(response.status()).isEqualTo(AttendanceSubmission.Status.CONFIRMED);
        assertThat(response.version()).isEqualTo(1L);
        assertThat(response.studyRound().roundNo()).isEqualTo(2);
        assertThat(response.studyRound().heldOn()).isEqualTo(JULY_31);
        assertThat(response.sessions()).extracting(SubmissionApproveResponse.Session::studyRow)
                .containsExactly(StudyRow.GENERAL);
        assertThat(response.appliedRecordCount()).isEqualTo(2);
        assertThat(response.overwrittenRecordCount()).isZero();
        List<AttendanceRecord> records = records(general, 2, StudyRow.GENERAL);
        assertThat(records).extracting(AttendanceRecord::getEnrollmentId, AttendanceRecord::getStatus,
                        AttendanceRecord::getSource, AttendanceRecord::getRecordedBy)
                .containsExactly(tuple(jihun.getId(), Status.ABSENT_STUDY, Source.SUBMISSION, jihunAdmin.getId()),
                        tuple(seoyeon.getId(), Status.PRESENT, Source.SUBMISSION, jihunAdmin.getId()));
        assertThat(history(records.get(0))).isEqualTo(List.of("CREATE/-/-/2026-07-31"));
    }

    @Test
    @DisplayName("TC-002 멘멘 승인은 제출 주차의 활동 날짜로 회차를 정하고 MENMEN·CHINBA 출석부에 각각 반영한다")
    void approveMenmen() {
        AttendanceSubmission submission = menmen(4, 2);
        evidence(submission, EvidenceType.PDF);

        SubmissionApproveResponse response = approve(submission, 0, null, null);

        assertThat(response.studyRound().heldOn()).isEqualTo(JULY_29);
        assertThat(response.sessions()).extracting(SubmissionApproveResponse.Session::studyRow)
                .containsExactly(StudyRow.MENMEN, StudyRow.CHINBA);
        assertThat(response.appliedRecordCount()).isEqualTo(4);
        assertThat(records(menmen, 2, StudyRow.MENMEN)).extracting(AttendanceRecord::getStatus)
                .containsExactly(Status.PRESENT, Status.PRESENT);
        assertThat(records(menmen, 2, StudyRow.CHINBA)).extracting(AttendanceRecord::getStatus)
                .containsExactly(Status.ABSENT_STUDY, Status.ABSENT_STUDY);
    }

    @Test
    @DisplayName("TC-003 정정 승인은 같은 회차의 기록과 진행일을 제출 값으로 바꾼다. 상태가 바뀌면 사유가 필수이고 바뀐 기록의 이력에만 남는다")
    void correction() {
        AttendanceSubmission submission = general(4, 1, JULY_31, Status.ABSENT_STUDY);
        SubmissionApproveResponse first = approve(submission, 0, null, null);
        em.getEntityManager().createQuery("UPDATE SubmissionItem i SET i.status = :status, i.heldOn = :date"
                        + " WHERE i.submissionId = :id").setParameter("status", Status.PRESENT)
                .setParameter("date", JULY_29).setParameter("id", submission.getId()).executeUpdate();
        updateSubmission(submission, "s.status = 'PENDING', s.version = 2");

        assertThat(detail(submission).reviewedBy()).isNull();
        assertThat(detail(submission).reviewedAt()).isNull();
        assertError(() -> approve(submission, 2, null, null), ErrorCode.INVALID_INPUT_VALUE);
        em.clear();
        updateRoundHeldOn(first, JULY_31);
        SubmissionApproveResponse second = approve(submission, 2, null, REASON);

        assertThat(second.studyRound()).isEqualTo(new SubmissionApproveResponse.StudyRound(
                first.studyRound().studyRoundId(), 1, JULY_29));
        assertThat(second.sessions()).isEqualTo(first.sessions());
        List<AttendanceRecord> records = records(general, 1, StudyRow.GENERAL);
        assertThat(records).extracting(AttendanceRecord::getStatus).containsExactly(Status.PRESENT, Status.PRESENT);
        assertThat(history(records.get(0))).isEqualTo(
                List.of("CREATE/-/-/2026-07-31", "UPDATE/" + REASON + "/2026-07-31/2026-07-29"));
        assertThat(history(records.get(1))).isEqualTo(
                List.of("CREATE/-/-/2026-07-31", "UPDATE/-/2026-07-31/2026-07-29"));
    }

    /** 테스트는 한 트랜잭션이라 실패한 승인이 되돌아가지 않는다. 회차 진행일을 승인 전 값으로 돌려놓는다. */
    private void updateRoundHeldOn(SubmissionApproveResponse response, LocalDate heldOn) {
        em.getEntityManager().createQuery("UPDATE StudyRound r SET r.heldOn = :date WHERE r.id = :id")
                .setParameter("date", heldOn).setParameter("id", response.studyRound().studyRoundId()).executeUpdate();
    }

    @Test
    @DisplayName("TC-004 직접 입력으로 완료된 회차: 상세가 충돌을 알려 주고, 승인은 overwrite와 사유가 있어야 한다. 상태가 같은 직접 입력 기록은 "
            + "그대로 둔다")
    void directConflict() {
        direct(1, JULY_31, Status.ABSENT_STUDY);
        AttendanceSubmission submission = general(4, 1, JULY_31, Status.PRESENT);

        SubmissionDetailResponse detail = detail(submission);
        assertThat(detail.heldOn()).isEqualTo(JULY_31);
        assertThat(detail.week().activityWeekNo()).isEqualTo(2);
        assertThat(detail.directConflictCount()).isEqualTo(1);
        assertThat(detail.items()).extracting(SubmissionDetailResponse.Item::name,
                        i -> i.existingRecord().status(), SubmissionDetailResponse.Item::hasDirectConflict)
                .containsExactly(tuple("박지훈", Status.ABSENT_STUDY, true), tuple("이서연", Status.PRESENT, false));

        assertRejected(ErrorCode.SESSION_HAS_DIRECT_RECORDS, submission);
        assertError(() -> approve(submission, 0, true, null), ErrorCode.INVALID_INPUT_VALUE);
        em.clear();
        SubmissionApproveResponse response = approve(submission, 0, true, REASON);

        assertThat(response.appliedRecordCount()).isEqualTo(1);
        assertThat(response.overwrittenRecordCount()).isEqualTo(1);
        assertThat(records(general, 1, StudyRow.GENERAL)).extracting(AttendanceRecord::getStatus,
                AttendanceRecord::getSource).containsExactly(tuple(Status.PRESENT, Source.SUBMISSION),
                tuple(Status.PRESENT, Source.DIRECT));
    }

    @Test
    @DisplayName("TC-005 진행일이 없던 회차 행은 승인한 진행일로 채운다")
    void fillHeldOn() {
        StudyRound round = fx.studyRound(general, 1, null);

        SubmissionApproveResponse response = approve(general(4, 1, JULY_31, Status.PRESENT), 0, null, null);

        assertThat(response.studyRound().studyRoundId()).isEqualTo(round.getId());
        assertThat(heldOn(round)).isEqualTo(JULY_31);
    }

    @Test
    @DisplayName("TC-006 멘멘 상세의 기존 기록은 출결 행까지 같은 칸만 본다")
    void menmenExistingRecord() {
        StudyRound round = fx.studyRound(menmen, 2, JULY_29);
        fx.studyRecord(menmen, round, StudyRow.CHINBA, jihun, Status.PRESENT);

        SubmissionDetailResponse detail = detail(menmen(4, 2));

        assertThat(detail.heldOn()).isEqualTo(JULY_29);
        assertThat(detail.directConflictCount()).isEqualTo(1);
        assertThat(detail.items()).filteredOn(SubmissionDetailResponse.Item::hasDirectConflict)
                .extracting(SubmissionDetailResponse.Item::studyRow, SubmissionDetailResponse.Item::enrollmentId)
                .containsExactly(tuple(StudyRow.CHINBA, jihun.getId()));
        assertThat(detail.items()).filteredOn(item -> item.existingRecord() == null).hasSize(3);
    }

    @Test
    @DisplayName("TC-007 휴강 주차: 일반 스터디 제출은 승인하고, 멘멘 제출은 409 SEASON_WEEK_VOIDED다")
    void voidWeek() {
        LocalDate august5 = LocalDate.of(2026, 8, 5);
        assertThat(approve(general(5, 1, august5, Status.PRESENT), 0, null, null).studyRound().heldOn())
                .isEqualTo(august5);

        AttendanceSubmission voided = menmen(5, 3);
        evidence(voided, EvidenceType.PDF);
        assertRejected(ErrorCode.SEASON_WEEK_VOIDED, voided);
    }

    @Test
    @DisplayName("TC-008 [예외] 멘멘: 현재 PDF 없음 → 400 SUBMISSION_EVIDENCE_REQUIRED(마지막 회차는 승인), 같은 주에 다른 공식 회차 → 409 "
            + "MENMEN_WEEKLY_ROUND_EXCEEDED")
    void menmenErrors() {
        assertRejected(ErrorCode.SUBMISSION_EVIDENCE_REQUIRED, menmen(4, 2));
        assertThat(approve(menmen(6, 7), 0, null, null).status()).isEqualTo(AttendanceSubmission.Status.CONFIRMED);

        AttendanceSubmission sameWeek = menmen(6, 4);
        evidence(sameWeek, EvidenceType.PDF);
        assertRejected(ErrorCode.MENMEN_WEEKLY_ROUND_EXCEEDED, sameWeek);
    }

    @Test
    @DisplayName("TC-009 [예외] 일반 스터디: 같은 날 세 번째 회차 → 409 STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED")
    void sameDay() {
        direct(1, JULY_22, Status.PRESENT);
        direct(2, JULY_22, Status.PRESENT);

        assertRejected(ErrorCode.STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED, general(3, 3, JULY_22, Status.PRESENT));
    }

    @Test
    @DisplayName("TC-010 [예외] 400 INVALID_INPUT_VALUE: 계획 회차 밖, 제출 주차 밖의 진행일, 진행일이 다르거나 없는 항목, 회차가 다른 항목, "
            + "스터디 종류에 없는 출결 행")
    void mismatched() {
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general(4, 11, JULY_31, Status.PRESENT));
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general(4, 1, JULY_22, Status.PRESENT));
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general(4, 2, null, Status.PRESENT));

        AttendanceSubmission differentDates = submission(general, 4, 3);
        item(differentDates, 3, JULY_31, jihun, StudyRow.GENERAL, Status.PRESENT);
        item(differentDates, 3, JULY_29, seoyeon, StudyRow.GENERAL, Status.PRESENT);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, differentDates);

        AttendanceSubmission otherRound = submission(general, 4, 4);
        item(otherRound, 5, JULY_31, jihun, StudyRow.GENERAL, Status.PRESENT);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, otherRound);

        AttendanceSubmission otherRow = submission(general, 4, 6);
        item(otherRow, 6, JULY_31, jihun, StudyRow.MENMEN, Status.PRESENT);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, otherRow);
        assertThat(em.getEntityManager().createQuery("SELECT COUNT(r) FROM StudyRound r", Long.class).getSingleResult())
                .isZero();
    }

    @Test
    @DisplayName("TC-011 [예외] ADV 승인 권한만 있으면 403, 종료된 반기 409 SEASON_ARCHIVED, 이미 승인한 제출 409 SUBMISSION_NOT_PENDING")
    void commonErrors() {
        AttendanceSubmission submission = general(4, 1, JULY_31, Status.PRESENT);
        assertError(() -> approvalService.approve(submission.getId(), new SubmissionApproveRequest(), reviewer.getId(),
                Set.of(Permission.ATTENDANCE_ADV_WRITE)), ErrorCode.ACCESS_DENIED);

        approve(submission, 0, null, null);
        assertError(() -> approve(submission, 1, null, null), ErrorCode.SUBMISSION_NOT_PENDING);

        AttendanceSubmission archived = general(4, 2, JULY_29, Status.PRESENT);
        setSeasonStatus(ActivitySeason.Status.ARCHIVED);
        assertRejected(ErrorCode.SEASON_ARCHIVED, archived);
    }

    @Test
    @DisplayName("TC-012 지각 제출은 상태와 관계없이 사유가 필수다. 새로 넣은 칸마다 이력에 사유가 남는다. 마감 날 낸 제출은 지각이 아니라 사유를 "
            + "저장하지 않는다")
    void lateSubmission() {
        AttendanceSubmission late = general(3, 1, JULY_22, Status.PRESENT);
        for (String invalid : new String[]{null, "늦음!!", "가".repeat(201)}) {
            assertError(() -> approve(late, 0, null, invalid), ErrorCode.INVALID_INPUT_VALUE);
            em.clear();
            assertThat(records(general, 1, StudyRow.GENERAL)).isEmpty();
        }
        // 한 트랜잭션이라 실패한 승인이 만든 회차가 남는다.
        em.getEntityManager().createQuery("UPDATE StudyRound r SET r.heldOn = null").executeUpdate();

        approve(late, 0, null, " " + LATE_REASON + " ");

        assertThat(records(general, 1, StudyRow.GENERAL)).hasSize(2).allSatisfy(record ->
                assertThat(history(record)).isEqualTo(List.of("CREATE/" + LATE_REASON + "/-/2026-07-22")));

        AttendanceSubmission onLastDay = general(4, 2, JULY_31, Status.PRESENT);
        updateSubmission(onLastDay, "s.submittedAt = {ts '2026-08-02 23:59:59'}");
        approve(onLastDay, 0, null, LATE_REASON);
        assertThat(records(general, 2, StudyRow.GENERAL)).hasSize(2).allSatisfy(record ->
                assertThat(history(record)).isEqualTo(List.of("CREATE/-/-/2026-07-31")));
    }

    @Test
    @DisplayName("TC-013 정정으로 낸 지각 제출: 진행일만 바뀐 기록의 이력에도 사유가 남는다. 상태가 같은 직접 입력 기록은 그대로 두지만 사유는 "
            + "필수다")
    void lateCorrection() {
        AttendanceSubmission submission = general(4, 1, JULY_31, Status.PRESENT);
        approve(submission, 0, null, null);
        em.getEntityManager().createQuery("UPDATE SubmissionItem i SET i.heldOn = :date WHERE i.submissionId = :id")
                .setParameter("date", JULY_29).setParameter("id", submission.getId()).executeUpdate();
        updateSubmission(submission, "s.status = 'PENDING', s.version = 2, s.submittedAt = {ts '2026-08-03 00:00:00'}");

        approve(submission, 2, null, LATE_REASON);

        assertThat(records(general, 1, StudyRow.GENERAL)).hasSize(2).allSatisfy(record -> assertThat(history(record))
                .isEqualTo(List.of("CREATE/-/-/2026-07-31", "UPDATE/" + LATE_REASON + "/2026-07-31/2026-07-29")));

        direct(2, JULY_22, Status.PRESENT);
        AttendanceSubmission sameStatus = general(3, 2, JULY_22, Status.PRESENT);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, sameStatus);
        SubmissionApproveResponse response = approve(sameStatus, 0, null, LATE_REASON);
        assertThat(response.appliedRecordCount()).isZero();
        assertThat(records(general, 2, StudyRow.GENERAL)).extracting(AttendanceRecord::getSource)
                .containsOnly(Source.DIRECT);
    }

    @Test
    @DisplayName("TC-014 승인으로 진행일이 바뀌면 상태가 같은 직접 입력 기록도 이력을 남기고 version을 올린다. 출처와 입력한 계정은 그대로고 "
            + "반영 건수에 세지 않는다. 지각 제출이면 이력에 사유도 남는다. 진행일이 같으면 기록을 건드리지 않는다")
    void directRecordKeptWithNewHeldOn() {
        direct(1, JULY_31, Status.PRESENT);
        List<Long> recordedBy = records(general, 1, StudyRow.GENERAL).stream().map(AttendanceRecord::getRecordedBy)
                .toList();

        SubmissionApproveResponse response = approve(general(4, 1, JULY_29, Status.PRESENT), 0, null, null);

        assertThat(response.studyRound().heldOn()).isEqualTo(JULY_29);
        assertThat(response.appliedRecordCount()).isZero();
        assertThat(response.overwrittenRecordCount()).isZero();
        List<AttendanceRecord> moved = records(general, 1, StudyRow.GENERAL);
        assertThat(moved).extracting(AttendanceRecord::getRecordedBy).isEqualTo(recordedBy);
        assertThat(moved).hasSize(2).allSatisfy(record -> {
            assertThat(record.getStatus()).isEqualTo(Status.PRESENT);
            assertThat(record.getSource()).isEqualTo(Source.DIRECT);
            assertThat(record.getVersion()).isEqualTo(1L);
            assertThat(history(record)).isEqualTo(List.of("UPDATE/-/2026-07-31/2026-07-29"));
        });

        direct(2, JULY_22, Status.PRESENT);
        approve(general(3, 2, JULY_22, Status.PRESENT), 0, null, LATE_REASON);
        assertThat(records(general, 2, StudyRow.GENERAL)).hasSize(2).allSatisfy(record -> {
            assertThat(record.getVersion()).isZero();
            assertThat(history(record)).isEmpty();
        });

        direct(3, LocalDate.of(2026, 7, 23), Status.PRESENT);
        approve(general(3, 3, LocalDate.of(2026, 7, 24), Status.PRESENT), 0, null, LATE_REASON);
        assertThat(records(general, 3, StudyRow.GENERAL)).hasSize(2).allSatisfy(record -> assertThat(history(record))
                .isEqualTo(List.of("UPDATE/" + LATE_REASON + "/2026-07-23/2026-07-24")));
    }
}
