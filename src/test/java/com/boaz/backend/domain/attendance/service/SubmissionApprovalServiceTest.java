package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.request.SubmissionApproveRequest;
import com.boaz.backend.domain.attendance.dto.response.SubmissionApproveResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import com.boaz.backend.support.MutableClock;
import com.boaz.backend.support.TestcontainersBase;
import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 운영진의 제출 승인(ATT-46). 실제 MySQL로 공식 기록·이력·제출 상태를 확인한다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), ADV 시작 07-13(2주차), 휴강 5주차. 오늘은
 * 2026-08-12 12:00(6주차)이다. 박지훈이 ADV 1팀의 리더로 제출하고, 운영진 계정이 승인한다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, SubmissionApprovalService.class, GroupWriteGuard.class, SeasonWriteGuard.class,
        AdvRosterPolicy.class, AttendanceSessionService.class, AttendanceRecordService.class,
        SeasonQueryService.class, StudyBoardLoader.class, ScopeGuard.class,
        MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("제출 승인")
class SubmissionApprovalServiceTest extends TestcontainersBase {

    private static final Set<Permission> ADV_WRITE = Set.of(Permission.ATTENDANCE_ADV_WRITE);
    private static final String REASON = "진행 사진으로 출석 확인";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired TestEntityManager em;
    @Autowired SubmissionApprovalService service;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private ActivityGroup team;
    private MemberEnrollment jihun;
    private MemberEnrollment seoyeon;
    private Admin jihunAdmin;
    private Admin reviewer;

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
        reviewer = fx.admin(fx.member("운영진"));
        fx.addMember(team, jihun);
        fx.addMember(team, seoyeon);
    }

    /** 사진이 있는 팀·주차 제출. 박지훈 {@code jihunStatus}, 이서연 {@code seoyeonStatus}. */
    private AttendanceSubmission submission(ActivityGroup group, int weekNo, Status jihunStatus, Status seoyeonStatus) {
        AttendanceSubmission submission = em.persistFlushFind(AttendanceSubmission.builder()
                .groupId(group.getId()).weekId(s.week(weekNo).getId()).status(AttendanceSubmission.Status.PENDING)
                .submittedBy(jihunAdmin.getId()).submittedAt(LocalDateTime.of(2026, 8, 1, 21, 10))
                .build());
        item(submission, jihun, jihunStatus);
        item(submission, seoyeon, seoyeonStatus);
        evidence(submission, SubmissionEvidence.EvidenceType.PHOTO, null);
        return submission;
    }

    private void item(AttendanceSubmission submission, MemberEnrollment enrollment, Status status) {
        em.persistAndFlush(SubmissionItem.builder()
                .submissionId(submission.getId()).slotKey(SubmissionItem.ADV_SLOT_KEY)
                .enrollmentId(enrollment.getId()).status(status)
                .build());
    }

    private void evidence(AttendanceSubmission submission, SubmissionEvidence.EvidenceType type,
                          LocalDateTime replacedAt) {
        em.persistAndFlush(SubmissionEvidence.builder()
                .submissionId(submission.getId()).evidenceType(type).s3Key("adv/" + submission.getId() + "/" + type)
                .contentType(type == SubmissionEvidence.EvidenceType.PHOTO ? "image/png" : "application/pdf")
                .fileSize(1024L).replacedAt(replacedAt).createdAt(LocalDateTime.of(2026, 8, 1, 21, 10))
                .build());
    }

    private static SubmissionApproveRequest request(long version, Boolean overwrite, String reason) {
        Map<String, Object> body = new HashMap<>();
        body.put("version", version);
        body.put("overwrite", overwrite);
        body.put("reason", reason);
        return JSON.convertValue(body, SubmissionApproveRequest.class);
    }

    private SubmissionApproveResponse approve(AttendanceSubmission submission, SubmissionApproveRequest request,
                                              Set<Permission> permissions) {
        em.flush();
        em.clear();
        return service.approve(submission.getId(), request, reviewer.getId(), permissions);
    }

    private SubmissionApproveResponse approve(AttendanceSubmission submission, SubmissionApproveRequest request) {
        return approve(submission, request, ADV_WRITE);
    }

    /** 팀·주차 ADV 출석부의 기록. 등록 id → 기록. */
    private Map<Long, AttendanceRecord> records(ActivityGroup group, int weekNo) {
        em.flush();
        em.clear();
        String key = AttendanceSession.adv(season.getId(), s.week(weekNo).getId(), group.getId()).key();
        return em.getEntityManager().createQuery("""
                        SELECT r FROM AttendanceRecord r JOIN AttendanceSession se ON se.id = r.sessionId
                        WHERE se.sessionKey = :key""", AttendanceRecord.class)
                .setParameter("key", key).getResultStream()
                .collect(Collectors.toMap(AttendanceRecord::getEnrollmentId, r -> r));
    }

    private AttendanceSubmission reload(AttendanceSubmission submission) {
        em.clear();
        return em.find(AttendanceSubmission.class, submission.getId());
    }

    /** 기록의 이력 (동작, 사유, 수행 계정). */
    private List<List<Object>> history(AttendanceRecord record) {
        List<?> rows = em.getEntityManager().createNativeQuery("SELECT action, reason, actor_admin_id FROM "
                        + "attendance_record_history WHERE record_id = ?1 ORDER BY id")
                .setParameter(1, record.getId()).getResultList();
        return rows.stream().map(row -> {
            Object[] cols = (Object[]) row;
            return List.of(cols[0], cols[1] == null ? "null" : cols[1], ((Number) cols[2]).longValue());
        }).toList();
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
    @DisplayName("TC-001 기록이 없는 칸은 제출 값으로 넣는다(source=SUBMISSION, recorded_by=제출자, 이력의 수행 계정=승인자, 사유 없음). "
            + "제출은 CONFIRMED가 되고 승인 계정·일시를 남기며 version이 1 오른다")
    void approveNew() {
        AttendanceSubmission submission = submission(team, 4, Status.REMOTE, Status.PRESENT);

        SubmissionApproveResponse response = approve(submission, request(0, null, REASON));

        Map<Long, AttendanceRecord> records = records(team, 4);
        assertThat(records).hasSize(2);
        assertThat(records.get(jihun.getId())).satisfies(r -> {
            assertThat(r.getStatus()).isEqualTo(Status.REMOTE);
            assertThat(r.getSource()).isEqualTo(AttendanceRecord.Source.SUBMISSION);
            assertThat(r.getRecordedBy()).isEqualTo(jihunAdmin.getId());
            assertThat(history(r)).containsExactly(List.of("CREATE", "null", reviewer.getId()));
        });
        assertThat(records.get(seoyeon.getId()).getStatus()).isEqualTo(Status.PRESENT);
        AttendanceSubmission confirmed = reload(submission);
        assertThat(confirmed.getStatus()).isEqualTo(AttendanceSubmission.Status.CONFIRMED);
        assertThat(confirmed.getReviewedBy()).isEqualTo(reviewer.getId());
        assertThat(confirmed.getReviewedAt()).isEqualTo(LocalDateTime.of(2026, 8, 12, 12, 0));
        assertThat(confirmed.getVersion()).isEqualTo(1L);
        Long sessionId = records.get(jihun.getId()).getSessionId();
        assertThat(response).isEqualTo(new SubmissionApproveResponse(submission.getId(),
                AttendanceSubmission.Status.CONFIRMED, 1L, new SubmissionDetailResponse.Account(reviewer.getId(), "운영진"),
                OffsetDateTime.parse("2026-08-12T12:00:00+09:00"), null,
                List.of(new SubmissionApproveResponse.Session(sessionId, null)), 2, 0));
    }

    @Test
    @DisplayName("TC-002 직접 입력 기록과 상태가 같은 칸은 충돌이 아니다. 그 기록은 그대로 두고(source=DIRECT, 이력 없음) 반영 수에 세지 않는다")
    void sameStatusDirect() {
        AttendanceSubmission submission = submission(team, 4, Status.PRESENT, Status.REMOTE);
        AttendanceRecord direct = fx.advRecord(team, s.week(4), jihun, Status.PRESENT);

        SubmissionApproveResponse response = approve(submission, request(0, false, null));

        Map<Long, AttendanceRecord> records = records(team, 4);
        assertThat(records.get(jihun.getId())).satisfies(r -> {
            assertThat(r.getSource()).isEqualTo(AttendanceRecord.Source.DIRECT);
            assertThat(r.getVersion()).isZero();
            assertThat(history(r)).isEmpty();
        });
        assertThat(records.get(seoyeon.getId()).getSource()).isEqualTo(AttendanceRecord.Source.SUBMISSION);
        assertThat(response.appliedRecordCount()).isEqualTo(1);
        assertThat(response.overwrittenRecordCount()).isZero();
        assertThat(direct.getId()).isEqualTo(records.get(jihun.getId()).getId());
    }

    @Test
    @DisplayName("TC-003 [예외] 직접 입력 기록과 상태가 다르면 overwrite=true가 아닐 때 409 SESSION_HAS_DIRECT_RECORDS이고 아무것도 "
            + "반영하지 않는다. 덮어쓰면 상태가 바뀌므로 사유가 필수이고, 사유와 함께 덮어쓰면 제출 기록이 되고 이력에 사유를 남긴다")
    void directConflict() {
        AttendanceSubmission submission = submission(team, 4, Status.REMOTE, Status.PRESENT);
        AttendanceRecord direct = fx.advRecord(team, s.week(4), jihun, Status.PRESENT);

        assertError(() -> approve(submission, request(0, null, null)), ErrorCode.SESSION_HAS_DIRECT_RECORDS);
        assertError(() -> approve(submission, request(0, false, REASON)), ErrorCode.SESSION_HAS_DIRECT_RECORDS);
        assertError(() -> approve(submission, request(0, true, null)), ErrorCode.INVALID_INPUT_VALUE);
        assertThat(records(team, 4)).containsOnlyKeys(jihun.getId());
        assertThat(reload(submission).getStatus()).isEqualTo(AttendanceSubmission.Status.PENDING);

        SubmissionApproveResponse response = approve(submission, request(0, true, "  " + REASON + " "));

        AttendanceRecord overwritten = records(team, 4).get(jihun.getId());
        assertThat(overwritten.getId()).isEqualTo(direct.getId());
        assertThat(overwritten.getStatus()).isEqualTo(Status.REMOTE);
        assertThat(overwritten.getSource()).isEqualTo(AttendanceRecord.Source.SUBMISSION);
        assertThat(overwritten.getRecordedBy()).isEqualTo(jihunAdmin.getId());
        assertThat(history(overwritten)).containsExactly(List.of("UPDATE", REASON, reviewer.getId()));
        assertThat(response.appliedRecordCount()).isEqualTo(2);
        assertThat(response.overwrittenRecordCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-004 [예외] 제출 기록의 상태가 바뀌면 사유가 필수다. 사유는 공백·특수기호·이모지를 뺀 5자 이상, 200자 이하여야 하고 "
            + "아니면 400 INVALID_INPUT_VALUE로 아무것도 반영하지 않는다")
    void reasonOnStatusChange() {
        AttendanceSubmission submission = submission(team, 4, Status.REMOTE, Status.PRESENT);
        AttendanceRecord record = fx.advRecord(team, s.week(4), jihun, Status.PRESENT);
        update("UPDATE AttendanceRecord r SET r.source = :v WHERE r.id = :id", AttendanceRecord.Source.SUBMISSION,
                record.getId());

        for (String reason : new String[]{null, "", "출석 확인", "확 인 !! 🙂 ok", "가".repeat(201)}) {
            assertError(() -> approve(submission, request(0, false, reason)), ErrorCode.INVALID_INPUT_VALUE);
        }
        assertThat(records(team, 4)).containsOnlyKeys(jihun.getId());
        assertThat(reload(submission).getStatus()).isEqualTo(AttendanceSubmission.Status.PENDING);

        SubmissionApproveResponse response = approve(submission, request(0, false, "가".repeat(200)));

        AttendanceRecord updated = records(team, 4).get(jihun.getId());
        assertThat(updated.getStatus()).isEqualTo(Status.REMOTE);
        assertThat(history(updated)).containsExactly(List.of("UPDATE", "가".repeat(200), reviewer.getId()));
        assertThat(response.overwrittenRecordCount()).isZero();
    }

    @Test
    @DisplayName("TC-005 지각 제출(주차 종료일 다음 날 이후)과 휴강 주차 제출도 사유 없이 승인한다. 휴강 여부는 바꾸지 않는다")
    void lateAndVoidWeek() {
        AttendanceSubmission late = submission(team, 4, Status.PRESENT, Status.PRESENT);
        update("UPDATE AttendanceSubmission s SET s.submittedAt = :v WHERE s.id = :id",
                LocalDateTime.of(2026, 8, 10, 9, 0), late.getId());
        assertThat(approve(late, request(0, null, null)).status()).isEqualTo(AttendanceSubmission.Status.CONFIRMED);

        AttendanceSubmission voided = submission(team, 5, Status.PRESENT, Status.UNEXCUSED_ABSENCE);
        assertThat(approve(voided, request(0, null, null)).appliedRecordCount()).isEqualTo(2);
        em.clear();
        assertThat(em.find(SeasonWeek.class, s.week(5).getId()).isVoided()).isTrue();
    }

    @Test
    @DisplayName("TC-006 다른 팀·다른 주차의 기록은 바꾸지 않는다. 두 팀에 속한 회원도 승인한 팀·주차의 칸만 바뀐다")
    void otherTeamsUntouched() {
        ActivityGroup team2 = fx.advTeam(season, "ADV 2팀");
        fx.addMember(team2, jihun);
        AttendanceRecord otherTeam = fx.advRecord(team2, s.week(4), jihun, Status.UNEXCUSED_ABSENCE);
        AttendanceRecord otherWeek = fx.advRecord(team, s.week(3), jihun, Status.UNEXCUSED_ABSENCE);
        AttendanceSubmission submission = submission(team, 4, Status.PRESENT, Status.PRESENT);

        approve(submission, request(0, null, null));

        assertThat(records(team2, 4).get(jihun.getId())).satisfies(r -> {
            assertThat(r.getId()).isEqualTo(otherTeam.getId());
            assertThat(r.getStatus()).isEqualTo(Status.UNEXCUSED_ABSENCE);
            assertThat(r.getVersion()).isZero();
        });
        assertThat(records(team, 3).get(jihun.getId()).getVersion()).isEqualTo(otherWeek.getVersion());
        assertThat(records(team, 4).get(jihun.getId()).getStatus()).isEqualTo(Status.PRESENT);
    }

    @Test
    @DisplayName("TC-007 [예외] 없는 제출 404, 그룹 종류에 맞는 승인 권한 없음 403, 종료된 반기 409 SEASON_ARCHIVED, 승인한 제출 409 "
            + "SUBMISSION_NOT_PENDING, version 불일치 409 OPTIMISTIC_LOCK_CONFLICT")
    void errors() {
        AttendanceSubmission submission = submission(team, 4, Status.PRESENT, Status.PRESENT);

        assertError(() -> service.approve(999_999L, request(0, null, null), reviewer.getId(), ADV_WRITE),
                ErrorCode.SUBMISSION_NOT_FOUND);
        assertError(() -> approve(submission, request(0, null, null),
                Set.of(Permission.ATTENDANCE_STUDY_WRITE, Permission.ATTENDANCE_ADV_READ)), ErrorCode.ACCESS_DENIED);
        assertError(() -> approve(submission, request(1, null, null)), ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

        update("UPDATE ActivitySeason s SET s.status = :v WHERE s.id = :id", ActivitySeason.Status.ARCHIVED,
                season.getId());
        assertError(() -> approve(submission, request(0, null, null)), ErrorCode.SEASON_ARCHIVED);
        update("UPDATE ActivitySeason s SET s.status = :v WHERE s.id = :id", ActivitySeason.Status.ACTIVE,
                season.getId());

        approve(submission, request(0, null, null));
        assertError(() -> approve(submission, request(1, null, null)), ErrorCode.SUBMISSION_NOT_PENDING);
        assertError(() -> approve(submission, request(0, null, null)), ErrorCode.SUBMISSION_NOT_PENDING);
        assertThat(records(team, 4).values()).allSatisfy(r -> assertThat(r.getVersion()).isZero());
    }

    @Test
    @DisplayName("TC-008 [예외] 현재 사진이 없으면(교체된 사진만 있음 포함) 400 SUBMISSION_EVIDENCE_REQUIRED. PDF는 선택이다")
    void photoRequired() {
        AttendanceSubmission submission = submission(team, 4, Status.PRESENT, Status.PRESENT);
        em.getEntityManager().createQuery("UPDATE SubmissionEvidence e SET e.replacedAt = :now WHERE e.submissionId = :id")
                .setParameter("now", LocalDateTime.of(2026, 8, 1, 22, 0)).setParameter("id", submission.getId())
                .executeUpdate();
        evidence(submission, SubmissionEvidence.EvidenceType.PDF, null);

        assertError(() -> approve(submission, request(0, null, null)), ErrorCode.SUBMISSION_EVIDENCE_REQUIRED);
        assertThat(records(team, 4)).isEmpty();

        evidence(submission, SubmissionEvidence.EvidenceType.PHOTO, null);
        assertThat(approve(submission, request(0, null, null)).appliedRecordCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("TC-009 [예외] 그룹이 삭제됐으면 승인 대기 제출이 아니므로 409 SUBMISSION_NOT_PENDING")
    void deletedGroup() {
        AttendanceSubmission submission = submission(team, 4, Status.PRESENT, Status.PRESENT);
        update("UPDATE ActivityGroup g SET g.deletedAt = :v WHERE g.id = :id", LocalDateTime.of(2026, 8, 11, 9, 0),
                team.getId());

        assertError(() -> approve(submission, request(0, null, null)), ErrorCode.SUBMISSION_NOT_PENDING);
    }

    @Test
    @DisplayName("TC-010 모든 칸의 직접 입력 기록이 제출과 같은 상태면 사유·덮어쓰기 없이 승인한다. 기록은 바꾸지 않고 반영·덮어쓴 수는 0이며 "
            + "제출만 CONFIRMED가 된다")
    void allSameStatusDirect() {
        AttendanceSubmission submission = submission(team, 4, Status.PRESENT, Status.LATE);
        fx.advRecord(team, s.week(4), jihun, Status.PRESENT);
        fx.advRecord(team, s.week(4), seoyeon, Status.LATE);

        SubmissionApproveResponse response = approve(submission, request(0, null, null));

        assertThat(response.status()).isEqualTo(AttendanceSubmission.Status.CONFIRMED);
        assertThat(response.appliedRecordCount()).isZero();
        assertThat(response.overwrittenRecordCount()).isZero();
        assertThat(response.sessions()).hasSize(1);
        assertThat(records(team, 4).values()).hasSize(2).allSatisfy(r -> {
            assertThat(r.getSource()).isEqualTo(AttendanceRecord.Source.DIRECT);
            assertThat(r.getVersion()).isZero();
            assertThat(history(r)).isEmpty();
        });
        assertThat(reload(submission).getVersion()).isEqualTo(1L);
    }

    @Test
    @DisplayName("TC-011 [예외] 직접 입력 기록이 한 칸은 같고 한 칸은 다르면 다른 칸 때문에 409 SESSION_HAS_DIRECT_RECORDS다. 덮어쓰면 "
            + "다른 칸만 바꾸고 같은 칸은 직접 입력 기록으로 남는다")
    void mixedDirect() {
        AttendanceSubmission submission = submission(team, 4, Status.PRESENT, Status.LATE);
        fx.advRecord(team, s.week(4), jihun, Status.PRESENT);
        fx.advRecord(team, s.week(4), seoyeon, Status.UNEXCUSED_ABSENCE);

        assertError(() -> approve(submission, request(0, false, REASON)), ErrorCode.SESSION_HAS_DIRECT_RECORDS);
        SubmissionApproveResponse response = approve(submission, request(0, true, REASON));

        assertThat(response.appliedRecordCount()).isEqualTo(1);
        assertThat(response.overwrittenRecordCount()).isEqualTo(1);
        Map<Long, AttendanceRecord> records = records(team, 4);
        assertThat(records.get(jihun.getId()).getSource()).isEqualTo(AttendanceRecord.Source.DIRECT);
        assertThat(history(records.get(jihun.getId()))).isEmpty();
        assertThat(records.get(seoyeon.getId()).getSource()).isEqualTo(AttendanceRecord.Source.SUBMISSION);
        assertThat(records.get(seoyeon.getId()).getStatus()).isEqualTo(Status.LATE);
    }

    @Test
    @DisplayName("TC-050 제출한 뒤 휴동한 회원의 항목도 제출한 대로 승인한다. 제출한 뒤 배정돼 항목이 없는 팀원은 기록을 만들지 않는다")
    void rosterChangedAfterSubmission() {
        // 승인 대기 제출이 있으면 배정 API(ATT-29)는 409라서, 새 팀원은 DB에 직접 넣어 만든다.
        AttendanceSubmission submission = submission(team, 4, Status.PRESENT, Status.LATE);
        fx.setOnLeave(seoyeon, true);
        MemberEnrollment haneul = fx.enroll(fx.member("정하늘"), season);
        fx.addMember(team, haneul, LocalDate.of(2026, 7, 30));

        SubmissionApproveResponse response = approve(submission, request(0, null, null));

        assertThat(response.appliedRecordCount()).isEqualTo(2);
        Map<Long, AttendanceRecord> records = records(team, 4);
        assertThat(records).containsOnlyKeys(jihun.getId(), seoyeon.getId());
        assertThat(records.get(seoyeon.getId()).getStatus()).isEqualTo(Status.LATE);
    }
}
