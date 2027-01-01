package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.StudyRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyRecordsResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.global.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("ATT-50 스터디 출결 입력")
class StudyRecordCommandServiceTest extends StudyServiceTestBase {

    private static final String REASON = "출석 명단 재확인";
    private static final LocalDate JULY_22 = LocalDate.of(2026, 7, 22);
    private static final LocalDate JULY_23 = LocalDate.of(2026, 7, 23);

    @Autowired StudyRecordCommandService service;

    private Long adminId;

    @BeforeEach
    void setUpAdmin() {
        adminId = fx.admin(fx.member("운영진")).getId();
    }

    private static StudyRecordsRequest request(ActivityGroup group, int roundNo, StudyRow row, LocalDate heldOn,
                                               BaseRecordsRequest.Cell... cells) {
        StudyRecordsRequest request = new StudyRecordsRequest();
        ReflectionTestUtils.setField(request, "groupId", group.getId());
        ReflectionTestUtils.setField(request, "roundNo", roundNo);
        ReflectionTestUtils.setField(request, "studyRow", row);
        ReflectionTestUtils.setField(request, "heldOn", heldOn);
        ReflectionTestUtils.setField(request, "cells", Arrays.asList(cells));
        return request;
    }

    private static BaseRecordsRequest.Cell cell(Long enrollmentId, Status status, Long recordId, Long version,
                                                String reason) {
        BaseRecordsRequest.Cell cell = new BaseRecordsRequest.Cell();
        ReflectionTestUtils.setField(cell, "enrollmentId", enrollmentId);
        ReflectionTestUtils.setField(cell, "status", JsonNullable.of(status));
        ReflectionTestUtils.setField(cell, "recordId", JsonNullable.of(recordId));
        ReflectionTestUtils.setField(cell, "version", JsonNullable.of(version));
        ReflectionTestUtils.setField(cell, "reason", reason);
        return cell;
    }

    private static BaseRecordsRequest.Cell create(MemberEnrollment enrollment, Status status) {
        return cell(enrollment.getId(), status, null, null, null);
    }

    private static BaseRecordsRequest.Cell correct(AttendanceRecord record, Status status, String reason) {
        return cell(record.getEnrollmentId(), status, record.getId(), record.getVersion(), reason);
    }

    private StudyRecordsResponse save(ActivityGroup group, int roundNo, StudyRow row, LocalDate heldOn,
                                      BaseRecordsRequest.Cell... cells) {
        StudyRecordsResponse response = service.save(request(group, roundNo, row, heldOn, cells), adminId);
        flushAndClear();
        return response;
    }

    private void assertRejected(ErrorCode code, ActivityGroup group, int roundNo, StudyRow row, LocalDate heldOn,
                                BaseRecordsRequest.Cell... cells) {
        flushAndClear();
        assertError(() -> service.save(request(group, roundNo, row, heldOn, cells), adminId), code);
    }

    /** 요청이 이 값을 함께 바꾸지 않도록 영속성 컨텍스트에서 떼어 준다. */
    private AttendanceRecord record(StudyRound round, MemberEnrollment member) {
        AttendanceRecord record = em.getEntityManager().createQuery("SELECT r FROM AttendanceRecord r, AttendanceSession s"
                        + " WHERE s.id = r.sessionId AND s.studyRoundId = :round AND r.enrollmentId = :member",
                        AttendanceRecord.class)
                .setParameter("round", round.getId()).setParameter("member", member.getId()).getSingleResult();
        em.detach(record);
        return record;
    }

    /** 이 기록의 마지막 이력에서 {@code [이전 진행일, 새 진행일, 사유]}. */
    private List<Object> lastHistory(Long recordId) {
        return Arrays.asList((Object[]) em.getEntityManager().createNativeQuery(
                "SELECT JSON_UNQUOTE(JSON_EXTRACT(before_json, '$.held_on')),"
                        + " JSON_UNQUOTE(JSON_EXTRACT(after_json, '$.held_on')), reason FROM attendance_record_history"
                        + " WHERE record_id = ?1 ORDER BY id DESC LIMIT 1").setParameter(1, recordId).getSingleResult());
    }

    private long count(String entity) {
        return em.getEntityManager().createQuery("SELECT COUNT(x) FROM " + entity + " x", Long.class).getSingleResult();
    }

    @Test
    @DisplayName("TC-001 일반 스터디의 첫 입력은 회차와 출석부를 만들고 CREATED다. 일부만 넣으면 완료가 아니고, 진행일을 생략해 "
            + "나머지를 넣으면 완료다. 제출은 만들지 않는다")
    void create() {
        StudyRecordsResponse first = save(general, 1, StudyRow.GENERAL, JULY_22, create(seoyeon, Status.PRESENT));

        assertThat(first.studyRound().heldOn()).isEqualTo(JULY_22);
        assertThat(first.isDirectCompleted()).isFalse();
        assertThat(first.requiredCount()).isEqualTo(2);
        assertThat(first.recordedCount()).isEqualTo(1);
        BaseRecordsResponse.Result created = first.results().getFirst();
        assertThat(created.result()).isEqualTo(Result.CREATED);
        assertThat(created.record().source()).isEqualTo(AttendanceRecord.Source.DIRECT);
        assertThat(lastHistory(created.record().recordId())).containsExactly(null, "2026-07-22", null);

        StudyRecordsResponse second = save(general, 1, StudyRow.GENERAL, null, create(jihun, Status.ABSENT_STUDY));

        assertThat(second.studyRound()).isEqualTo(first.studyRound());
        assertThat(second.session()).isEqualTo(first.session());
        assertThat(second.isDirectCompleted()).isTrue();
        assertThat(count("StudyRound")).isEqualTo(1);
        assertThat(count("AttendanceSubmission")).isZero();
    }

    @Test
    @DisplayName("TC-002 멘멘의 진행일은 서버가 정하고 미래 회차도 넣는다. 친바 행은 구성원 누구나 넣지만 완료는 MENMEN 행만 본다")
    void menmen() {
        StudyRecordsResponse chinba = save(menmen, 3, StudyRow.CHINBA, null, create(seoyeon, Status.PRESENT),
                create(jihun, Status.PRESENT));

        assertThat(chinba.studyRound().heldOn()).isEqualTo(LocalDate.of(2026, 8, 12));
        assertThat(chinba.recordedCount()).isZero();
        assertThat(chinba.isDirectCompleted()).isFalse();

        StudyRecordsResponse main = save(menmen, 3, StudyRow.MENMEN, null, create(seoyeon, Status.PRESENT),
                create(jihun, Status.PRESENT));

        assertThat(main.studyRound()).isEqualTo(chinba.studyRound());
        assertThat(main.session().sessionId()).isNotEqualTo(chinba.session().sessionId());
        assertThat(main.isDirectCompleted()).isTrue();
    }

    @Test
    @DisplayName("TC-003 출석 → 결석과 삭제는 사유가 필요하고, 결석 → 출석은 사유가 있어도 그 칸만 INVALID(SUBMISSION_EVIDENCE_REQUIRED)다. "
            + "버전이 다르면 CONFLICT가 먼저다")
    void correct() {
        StudyRound round = direct(1, JULY_22, Status.ABSENT_STUDY);
        AttendanceRecord absent = record(round, jihun);
        AttendanceRecord present = record(round, seoyeon);

        StudyRecordsResponse response = save(general, 1, StudyRow.GENERAL, null,
                correct(absent, Status.PRESENT, REASON), correct(present, Status.ABSENT_STUDY, REASON));

        assertThat(response.results()).extracting(BaseRecordsResponse.Result::result)
                .containsExactly(Result.INVALID, Result.UPDATED);
        assertThat(response.results().getFirst().errorCode()).isEqualTo("SUBMISSION_EVIDENCE_REQUIRED");
        assertThat(record(round, jihun).getStatus()).isEqualTo(Status.ABSENT_STUDY);
        assertThat(lastHistory(present.getId())).containsExactly("2026-07-22", "2026-07-22", REASON);

        response = save(general, 1, StudyRow.GENERAL, null, correct(absent, null, null),
                correct(present, Status.PRESENT, REASON));

        assertThat(response.results()).extracting(BaseRecordsResponse.Result::errorCode)
                .containsExactly("INVALID_INPUT_VALUE", "OPTIMISTIC_LOCK_CONFLICT");

        response = save(general, 1, StudyRow.GENERAL, null, correct(absent, null, REASON));

        assertThat(response.results().getFirst().result()).isEqualTo(Result.DELETED);
        assertThat(lastHistory(absent.getId())).containsExactly("2026-07-22", null, REASON);
    }

    @Test
    @DisplayName("TC-004 진행일을 바꾸면 상태가 같은 칸도 UPDATED이고 이력에 앞뒤 진행일과 사유가 남는다. version도 올라 바꾸기 전 화면의 "
            + "요청은 CONFLICT다")
    void changeHeldOn() {
        StudyRound round = direct(1, JULY_22, Status.ABSENT_STUDY);
        AttendanceRecord absent = record(round, jihun);
        AttendanceRecord present = record(round, seoyeon);

        StudyRecordsResponse response = save(general, 1, StudyRow.GENERAL, JULY_23,
                correct(absent, Status.ABSENT_STUDY, REASON), correct(present, Status.PRESENT, REASON));

        assertThat(response.results()).extracting(BaseRecordsResponse.Result::result).containsOnly(Result.UPDATED);
        assertThat(response.studyRound().heldOn()).isEqualTo(JULY_23);
        assertThat(em.find(StudyRound.class, round.getId()).getHeldOn()).isEqualTo(JULY_23);
        assertThat(lastHistory(present.getId())).containsExactly("2026-07-22", "2026-07-23", REASON);

        assertThat(response.results()).extracting(r -> r.record().version()).containsOnly(1L);
        StudyRecordsResponse stale = save(general, 1, StudyRow.GENERAL, null,
                correct(present, Status.ABSENT_STUDY, REASON));
        assertThat(stale.results().getFirst().result()).isEqualTo(Result.CONFLICT);

        StudyRecordsResponse same = save(general, 1, StudyRow.GENERAL, JULY_23,
                correct(record(round, seoyeon), Status.PRESENT, null));
        assertThat(same.results().getFirst().result()).isEqualTo(Result.UNCHANGED);
    }

    @Test
    @DisplayName("TC-005 [예외] 진행일 변경에 기록이 있는 칸이 빠지거나 사유가 없으면 400, 기존 칸이 충돌하거나 결석 → 출석이면 그 칸의 "
            + "에러 코드로 전체를 거부한다")
    void changeHeldOnRejected() {
        StudyRound round = direct(1, JULY_22, Status.ABSENT_STUDY);
        AttendanceRecord absent = record(round, jihun);
        AttendanceRecord present = record(round, seoyeon);

        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, StudyRow.GENERAL, JULY_23,
                correct(present, Status.PRESENT, REASON));
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, StudyRow.GENERAL, JULY_23,
                correct(present, Status.PRESENT, REASON), correct(absent, Status.ABSENT_STUDY, "사유"));
        assertRejected(ErrorCode.OPTIMISTIC_LOCK_CONFLICT, general, 1, StudyRow.GENERAL, JULY_23,
                correct(present, Status.PRESENT, REASON),
                cell(jihun.getId(), Status.ABSENT_STUDY, absent.getId(), 9L, REASON));

        StudyRound second = direct(2, JULY_22, Status.ABSENT_STUDY);
        assertRejected(ErrorCode.SUBMISSION_EVIDENCE_REQUIRED, general, 2, StudyRow.GENERAL, JULY_23,
                correct(record(second, seoyeon), Status.PRESENT, REASON),
                correct(record(second, jihun), Status.PRESENT, REASON));
    }

    @Test
    @DisplayName("TC-006 저장한 칸이 없으면 회차와 출석부를 만들지 않는다. 구성원이 아닌 등록·허용되지 않은 상태·필드를 뺀 칸은 INVALID다")
    void nothingSaved() {
        MemberEnrollment outsider = fx.enroll(fx.member("외부인"), season);
        BaseRecordsRequest.Cell missingStatus = create(jihun, null);
        ReflectionTestUtils.setField(missingStatus, "status", JsonNullable.undefined());

        StudyRecordsResponse response = save(general, 1, StudyRow.GENERAL, JULY_22,
                create(outsider, Status.PRESENT), create(seoyeon, Status.LATE), missingStatus);

        assertThat(response.results()).extracting(BaseRecordsResponse.Result::result).containsOnly(Result.INVALID);
        assertThat(response.studyRound()).isEqualTo(new StudyRecordsResponse.Round(null, 1, null));
        assertThat(response.session().sessionId()).isNull();
        assertThat(count("StudyRound")).isZero();
        assertThat(count("AttendanceSession")).isZero();

        response = save(general, 1, StudyRow.GENERAL, JULY_22, create(jihun, null));

        assertThat(response.results().getFirst().result()).isEqualTo(Result.UNCHANGED);
        assertThat(count("StudyRound")).isZero();
    }

    @Test
    @DisplayName("TC-007 [예외] 요청 값 400: 셀 없음, 같은 등록 중복, ADV 팀, 회차 범위 밖, 종류에 없는 행, 첫 입력에 진행일 없음, 운영 기간 밖 "
            + "진행일, 멘멘에 진행일, 놓일 주차가 없는 멘멘 회차")
    void invalidRequest() {
        BaseRecordsRequest.Cell cell = create(seoyeon, Status.PRESENT);

        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, StudyRow.GENERAL, JULY_22);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, StudyRow.GENERAL, JULY_22, cell, cell);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, fx.advTeam(season, "ADV 1팀"), 1, StudyRow.GENERAL, JULY_22, cell);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 11, StudyRow.GENERAL, JULY_22, cell);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, StudyRow.MENMEN, JULY_22, cell);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, StudyRow.GENERAL, null, cell);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, StudyRow.GENERAL, LocalDate.of(2026, 7, 5), cell);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, general, 1, StudyRow.GENERAL, LocalDate.of(2026, 9, 7), cell);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, menmen, 1, StudyRow.MENMEN, JULY_22, cell);
        assertRejected(ErrorCode.INVALID_INPUT_VALUE, menmen, 5, StudyRow.MENMEN, null, cell);
    }

    @Test
    @DisplayName("TC-008 [예외] 삭제한 그룹 404, 종료된 반기 409 SEASON_ARCHIVED, 진행 중이 아닌 반기 409 SEASON_NOT_ACTIVE")
    void season() {
        BaseRecordsRequest.Cell cell = create(seoyeon, Status.PRESENT);

        setSeasonStatus(ActivitySeason.Status.DRAFT);
        assertRejected(ErrorCode.SEASON_NOT_ACTIVE, general, 1, StudyRow.GENERAL, JULY_22, cell);
        setSeasonStatus(ActivitySeason.Status.ARCHIVED);
        assertRejected(ErrorCode.SEASON_ARCHIVED, general, 1, StudyRow.GENERAL, JULY_22, cell);
        em.getEntityManager().createQuery("UPDATE ActivityGroup g SET g.deletedAt = CURRENT_TIMESTAMP WHERE g.id = :id")
                .setParameter("id", general.getId()).executeUpdate();
        assertRejected(ErrorCode.GROUP_NOT_FOUND, general, 1, StudyRow.GENERAL, JULY_22, cell);
    }

    @Test
    @DisplayName("TC-009 [예외] 같은 회차에 승인 대기 제출이 있으면 409 SUBMISSION_PENDING. 다른 회차는 넣을 수 있다")
    void pending() {
        fx.studySubmission(general, s.week(3), 1, JULY_22, AttendanceSubmission.Status.PENDING, jihun);

        assertRejected(ErrorCode.SUBMISSION_PENDING, general, 1, StudyRow.GENERAL, JULY_22,
                create(seoyeon, Status.PRESENT));
        assertThat(save(general, 2, StudyRow.GENERAL, JULY_23, create(seoyeon, Status.PRESENT)).results().getFirst()
                .result()).isEqualTo(Result.CREATED);
    }

    @Test
    @DisplayName("TC-010 휴강 주차: 진행일이 정해진 멘멘 회차는 409 SEASON_WEEK_VOIDED, 일반 스터디는 넣을 수 있다")
    void voided() {
        LocalDate voidedWednesday = LocalDate.of(2026, 8, 5);
        StudyRound third = fx.studyRound(menmen, 3, voidedWednesday);
        fx.studyRecord(menmen, third, StudyRow.MENMEN, jihun, Status.PRESENT);

        assertRejected(ErrorCode.SEASON_WEEK_VOIDED, menmen, 3, StudyRow.MENMEN, null, create(seoyeon, Status.PRESENT));
        assertThat(save(general, 1, StudyRow.GENERAL, voidedWednesday, create(seoyeon, Status.PRESENT)).studyRound()
                .heldOn()).isEqualTo(voidedWednesday);
    }

    @Test
    @DisplayName("TC-011 [예외] 같은 날 두 번은 한 번만 된다. 세 번째 회차와 진행일 변경으로 넘는 경우도 409 STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED")
    void sameDay() {
        direct(1, JULY_22, Status.PRESENT);
        direct(2, JULY_22, Status.PRESENT);
        StudyRound third = direct(3, JULY_23, Status.PRESENT);

        assertRejected(ErrorCode.STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED, general, 4, StudyRow.GENERAL, JULY_22,
                create(seoyeon, Status.PRESENT));
        assertRejected(ErrorCode.STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED, general, 4, StudyRow.GENERAL, JULY_23,
                create(seoyeon, Status.PRESENT));
        assertRejected(ErrorCode.STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED, general, 3, StudyRow.GENERAL, JULY_22,
                correct(record(third, jihun), Status.PRESENT, REASON),
                correct(record(third, seoyeon), Status.PRESENT, REASON));
    }

    @Test
    @DisplayName("TC-012 멘멘 기록을 모두 지운 뒤 그 주가 휴강이 되면, 옛 진행일에 묶이지 않고 회차 순번의 다음 주차로 사유 없이 다시 입력한다")
    void reenterAfterDeleteAndVoid() {
        // 회차를 만들 때는 휴강이 아니던 5주차(8월 5일)의 회차 행만 남은 상태다.
        StudyRound third = fx.studyRound(menmen, 3, LocalDate.of(2026, 8, 5));

        StudyRecordsResponse response = save(menmen, 3, StudyRow.MENMEN, null, create(seoyeon, Status.PRESENT));

        assertThat(response.studyRound().studyRoundId()).isEqualTo(third.getId());
        assertThat(response.studyRound().heldOn()).isEqualTo(LocalDate.of(2026, 8, 12));
        assertThat(em.find(StudyRound.class, third.getId()).getHeldOn()).isEqualTo(LocalDate.of(2026, 8, 12));
        assertThat(response.results().get(0).result()).isEqualTo(AttendanceRecordService.Result.CREATED);
    }
}
