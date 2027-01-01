package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceRecordHistory;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordHistoryRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.LockedEnrollment;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Cell;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.CellResult;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.WriteContext;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.TestcontainersBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.beans.Introspector;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 출결-02(#280) 공식 출결 기록 쓰기 규칙. 반기 공유 잠금과 버전 검사를 실제 MySQL에서 확인하려고 저장소까지 띄운다.
 * 같은 칸을 동시에 고치는 경우는 {@code AttendanceRecordConcurrencyTest}에서 본다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AttendanceRecordService.class, AttendanceSessionService.class, SeasonWriteGuard.class})
@ActiveProfiles("test")
@DisplayName("출결 기록 쓰기 — 최초 입력·정정·삭제·버전·반기 검사")
class AttendanceRecordServiceTest extends TestcontainersBase {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String REASON = "지각 사유 증빙 확인";

    @Autowired TestEntityManager em;
    @Autowired AttendanceRecordService recordService;
    @Autowired AttendanceSessionService sessionService;
    @Autowired AttendanceRecordRepository recordRepository;
    @Autowired AttendanceRecordHistoryRepository historyRepository;
    @MockitoSpyBean MemberEnrollmentRepository enrollmentRepository;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceSession baseSession;
    private MemberEnrollment minsu;
    private MemberEnrollment haneul;
    private Admin operator;
    private Long week11;
    private Long week12;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        Member minsuMember = fx.member("김민수");
        minsu = fx.enroll(minsuMember, season);
        haneul = fx.enroll(fx.member("정하늘"), season);
        operator = fx.admin(minsuMember);
        SeasonPeriod vacation = fx.period(season, SeasonPeriod.Type.VACATION);
        week11 = fx.week(vacation, 11).getId();
        week12 = fx.week(vacation, 12).getId();
        baseSession = sessionService.getOrCreate(
                AttendanceSession.base(season.getId(), week11, Track.ANALYSIS, LocalDate.of(2026, 7, 11)));
    }

    private List<CellResult> write(Cell... cells) {
        return recordService.write(baseSession, WriteContext.direct(operator.getId()), List.of(cells));
    }

    private CellResult writeOne(Cell cell) {
        return write(cell).get(0);
    }

    /** 김민수 칸에 최초 입력해 둔다. 저장된 기록의 version은 0이다. */
    private AttendanceRecord recordMinsu(Status status) {
        return writeOne(Cell.ofEnrollment(minsu.getId(), status, null, null, null)).record();
    }

    /** 그 회원 칸에 지금 저장된 기록의 id. 화면이 조회 때 받은 {@code record_id}에 해당한다. */
    private Long idOf(MemberEnrollment enrollment) {
        return recordRepository.findBySessionIdAndEnrollmentId(baseSession.getId(), enrollment.getId())
                .orElseThrow().getId();
    }

    private List<AttendanceRecordHistory> histories(Long recordId) {
        em.flush();
        return historyRepository.findByRecordIdOrderByIdAsc(recordId);
    }

    private static JsonNode json(String value) throws Exception {
        return JSON.readTree(value);
    }

    @Test
    @DisplayName("TC-001 최초 입력(기록 없음 → 상태) → CREATED, source=DIRECT, version 0, CREATE 이력에 사유 없음")
    void firstInput() throws Exception {
        CellResult result = writeOne(Cell.ofEnrollment(minsu.getId(), Status.LATE, null, null, null));

        assertThat(result.result()).isEqualTo(Result.CREATED);
        assertThat(result.errorCode()).isNull();
        AttendanceRecord record = result.record();
        assertThat(record.getStatus()).isEqualTo(Status.LATE);
        assertThat(record.getSource()).isEqualTo(AttendanceRecord.Source.DIRECT);
        assertThat(record.getRecordedBy()).isEqualTo(operator.getId());
        assertThat(record.getVersion()).isZero();

        List<AttendanceRecordHistory> histories = histories(record.getId());
        assertThat(histories).hasSize(1);
        AttendanceRecordHistory created = histories.get(0);
        assertThat(created.getAction()).isEqualTo(AttendanceRecordHistory.Action.CREATE);
        assertThat(created.getBeforeJson()).isNull();
        assertThat(json(created.getAfterJson()).get("status").asText()).isEqualTo("LATE");
        assertThat(created.getReason()).isNull();
        assertThat(created.getActorAdminId()).isEqualTo(operator.getId());
        assertThat(created.getEnrollmentId()).isEqualTo(minsu.getId());
        assertThat(created.getSessionId()).isEqualTo(baseSession.getId());
    }

    @Test
    @DisplayName("TC-002 최초 입력에 사유가 와도 저장하지 않는다")
    void firstInputIgnoresReason() {
        AttendanceRecord record = writeOne(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, null, null, REASON)).record();

        assertThat(histories(record.getId()).get(0).getReason()).isNull();
    }

    @Test
    @DisplayName("TC-003 정정(상태 → 다른 상태) + 사유 → UPDATED, version 1, UPDATE 이력에 이전 값·새 값·사유")
    void correction() throws Exception {
        AttendanceRecord before = recordMinsu(Status.LATE);

        CellResult result = writeOne(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 0L, "  " + REASON + " "));

        assertThat(result.result()).isEqualTo(Result.UPDATED);
        assertThat(result.record().getStatus()).isEqualTo(Status.PRESENT);
        assertThat(result.record().getVersion()).isEqualTo(1L);

        List<AttendanceRecordHistory> histories = histories(before.getId());
        assertThat(histories).extracting(AttendanceRecordHistory::getAction)
                .containsExactly(AttendanceRecordHistory.Action.CREATE, AttendanceRecordHistory.Action.UPDATE);
        AttendanceRecordHistory updated = histories.get(1);
        assertThat(json(updated.getBeforeJson()).get("status").asText()).isEqualTo("LATE");
        assertThat(json(updated.getBeforeJson()).get("version").asLong()).isZero();
        assertThat(json(updated.getAfterJson()).get("status").asText()).isEqualTo("PRESENT");
        assertThat(json(updated.getAfterJson()).get("version").asLong()).isEqualTo(1L);
        assertThat(updated.getReason()).isEqualTo(REASON);
    }

    @Test
    @DisplayName("TC-004 삭제(상태 → 미기록) + 사유 → DELETED, 행이 지워지고 DELETE 이력은 남는다")
    void deleteRecord() throws Exception {
        AttendanceRecord before = recordMinsu(Status.LATE);

        CellResult result = writeOne(Cell.ofEnrollment(minsu.getId(), null, idOf(minsu), 0L, "중복 입력 정정"));

        assertThat(result.result()).isEqualTo(Result.DELETED);
        assertThat(result.record()).isNull();
        em.flush();
        em.clear();
        assertThat(recordRepository.findById(before.getId())).isEmpty();

        AttendanceRecordHistory deleted = histories(before.getId()).get(1);
        assertThat(deleted.getAction()).isEqualTo(AttendanceRecordHistory.Action.DELETE);
        assertThat(json(deleted.getBeforeJson()).get("status").asText()).isEqualTo("LATE");
        assertThat(deleted.getAfterJson()).isNull();
        assertThat(deleted.getReason()).isEqualTo("중복 입력 정정");
    }

    @Test
    @DisplayName("TC-005 [예외] 정정·삭제에 사유 없음·공백 → 그 셀만 INVALID(INVALID_INPUT_VALUE), 기록·이력은 그대로")
    void correctionWithoutReason() {
        AttendanceRecord before = recordMinsu(Status.LATE);

        List<CellResult> results = write(
                Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 0L, null),
                Cell.ofEnrollment(haneul.getId(), Status.PRESENT, null, null, null));
        CellResult blank = writeOne(Cell.ofEnrollment(minsu.getId(), null, idOf(minsu), 0L, "   "));

        assertThat(results.get(0).result()).isEqualTo(Result.INVALID);
        assertThat(results.get(0).errorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(results.get(1).result()).as("다른 셀은 그대로 저장한다").isEqualTo(Result.CREATED);
        assertThat(blank.result()).isEqualTo(Result.INVALID);
        assertThat(recordRepository.findById(before.getId()).orElseThrow().getStatus()).isEqualTo(Status.LATE);
        assertThat(histories(before.getId())).hasSize(1);
    }

    @Test
    @DisplayName("TC-006 [예외] 사유에서 공백·특수기호·이모지를 빼면 5자 미만 → INVALID, 5자면 저장")
    void reasonMeaningfulLength() {
        recordMinsu(Status.LATE);

        assertThat(writeOne(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 0L, "정정 !! 😀🙏 사유")).result())
                .isEqualTo(Result.INVALID);
        assertThat(writeOne(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 0L, "a b-c.d?😀")).result())
                .isEqualTo(Result.INVALID);
        assertThat(writeOne(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 0L, "정정 사유 1!")).result())
                .isEqualTo(Result.UPDATED);
    }

    @Test
    @DisplayName("TC-007 같은 값 재전송 → UNCHANGED, 사유를 검사하지 않고 version·이력이 그대로")
    void unchanged() {
        AttendanceRecord before = recordMinsu(Status.LATE);

        CellResult same = writeOne(Cell.ofEnrollment(minsu.getId(), Status.LATE, idOf(minsu), 0L, null));
        CellResult emptyToEmpty = writeOne(Cell.ofEnrollment(haneul.getId(), null, null, null, null));

        assertThat(same.result()).isEqualTo(Result.UNCHANGED);
        assertThat(same.record().getVersion()).isZero();
        assertThat(emptyToEmpty.result()).isEqualTo(Result.UNCHANGED);
        assertThat(emptyToEmpty.record()).isNull();
        assertThat(histories(before.getId())).hasSize(1);
        assertThat(recordRepository.findBySessionIdAndEnrollmentId(baseSession.getId(), haneul.getId())).isEmpty();
    }

    @Test
    @DisplayName("TC-008 [예외] 버전이 저장값과 다름 → 그 셀만 CONFLICT(OPTIMISTIC_LOCK_CONFLICT)와 최신 기록, 다른 셀은 저장")
    void versionConflict() {
        recordMinsu(Status.LATE);

        List<CellResult> results = write(
                Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 3L, REASON),
                Cell.ofEnrollment(haneul.getId(), Status.PRESENT, null, null, null));

        assertThat(results.get(0).result()).isEqualTo(Result.CONFLICT);
        assertThat(results.get(0).errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(results.get(0).record().getStatus()).isEqualTo(Status.LATE);
        assertThat(results.get(1).result()).isEqualTo(Result.CREATED);
    }

    @Test
    @DisplayName("TC-009 [예외] 새 셀(version null)인데 그사이 기록이 생김, 값을 보냈는데 기록이 지워짐 → CONFLICT")
    void conflictOnCreatedOrDeletedMeanwhile() {
        recordMinsu(Status.LATE);

        assertThat(writeOne(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, null, null, null)).result())
                .isEqualTo(Result.CONFLICT);
        // 예전 화면에서 본 기록(id 999999)이 지금은 없다.
        assertThat(writeOne(Cell.ofEnrollment(haneul.getId(), Status.PRESENT, 999_999L, 0L, REASON)).result())
                .isEqualTo(Result.CONFLICT);
    }

    @Test
    @DisplayName("TC-010 [예외] 판정 순서: 형식 → 버전 → 같은 값 → 사유. 허용되지 않은 상태는 버전이 틀려도 INVALID")
    void decisionOrder() {
        recordMinsu(Status.LATE);

        assertThat(writeOne(Cell.ofEnrollment(minsu.getId(), Status.REMOTE, idOf(minsu), 9L, REASON)).result())
                .as("REMOTE는 BASE 허용 상태가 아니다").isEqualTo(Result.INVALID);
        assertThat(writeOne(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 9L, null)).result())
                .as("사유가 없어도 버전 충돌이 먼저다").isEqualTo(Result.CONFLICT);
        assertThat(writeOne(Cell.ofEnrollment(minsu.getId(), Status.LATE, idOf(minsu), 0L, "x".repeat(201))).result())
                .as("사유 200자 초과는 형식 오류라 같은 값보다 먼저다").isEqualTo(Result.INVALID);
    }

    @Test
    @DisplayName("TC-011 [예외] 활동별 허용 상태: ADV는 REMOTE·LATE를 포함한 8종(ABSENT_STUDY만 거부), 스터디는 ABSENT_STUDY만 결석")
    void allowedStatusByActivity() {
        AttendanceSession adv = sessionService.getOrCreate(
                AttendanceSession.adv(season.getId(), week11, fx.advTeam(season, "ADV A").getId()));
        AttendanceSession study = sessionService.getOrCreate(
                AttendanceSession.study(season.getId(), fx.studyRound(fx.generalStudy(
                        fx.period(season, SeasonPeriod.Type.SEMESTER), "SQL 스터디"), 1, null).getId(),
                        AttendanceSession.StudyRow.GENERAL));
        WriteContext direct = WriteContext.direct(operator.getId());

        List<CellResult> advResults = recordService.write(adv, direct, List.of(
                Cell.ofEnrollment(minsu.getId(), Status.REMOTE, null, null, null),
                Cell.ofEnrollment(haneul.getId(), Status.ABSENT_STUDY, null, null, null)));
        List<CellResult> studyResults = recordService.write(study, direct, List.of(
                Cell.ofEnrollment(minsu.getId(), Status.ABSENT_STUDY, null, null, null),
                Cell.ofEnrollment(haneul.getId(), Status.UNEXCUSED_ABSENCE, null, null, null)));

        assertThat(advResults).extracting(CellResult::result).containsExactly(Result.CREATED, Result.INVALID);
        assertThat(AttendanceSession.ActivityType.ADV.allowedStatuses()).containsExactly(Status.PRESENT, Status.LATE,
                Status.EARLY_LEAVE, Status.EXCUSED_ABSENCE, Status.APPROVED_ABSENCE, Status.REMOTE,
                Status.UNEXCUSED_LATE, Status.UNEXCUSED_ABSENCE);
        assertThat(studyResults).extracting(CellResult::result).containsExactly(Result.CREATED, Result.INVALID);
    }

    @Test
    @DisplayName("TC-012 [예외] BASE 출석부에 외부 참가자 셀·신입 특칙 표시 → INVALID")
    void guestAndModifierOnlyForEvent() {
        List<CellResult> results = write(
                Cell.ofGuest(77L, Status.PRESENT, null, null, null, null),
                new Cell(minsu.getId(), null, Status.PRESENT, AttendanceRecord.Modifier.EXCUSED, null, null, null));

        assertThat(results).extracting(CellResult::result).containsExactly(Result.INVALID, Result.INVALID);
    }

    @Test
    @DisplayName("TC-013 제출 승인 반영 → source=SUBMISSION, recorded_by는 제출자, 이력 actor는 승인자, 정정이어도 사유 없음")
    void submission() {
        AttendanceRecord before = recordMinsu(Status.LATE);
        Admin leader = fx.admin(fx.member("이리더"));

        CellResult result = recordService.write(baseSession,
                WriteContext.submission(operator.getId(), leader.getId()),
                List.of(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 0L, "무시되는 사유입니다"))).get(0);

        assertThat(result.result()).isEqualTo(Result.UPDATED);
        assertThat(result.record().getSource()).isEqualTo(AttendanceRecord.Source.SUBMISSION);
        assertThat(result.record().getRecordedBy()).isEqualTo(leader.getId());
        AttendanceRecordHistory updated = histories(before.getId()).get(1);
        assertThat(updated.getActorAdminId()).isEqualTo(operator.getId());
        assertThat(updated.getReason()).isNull();
    }

    @Test
    @DisplayName("TC-014 행사 직접 입력은 사유 선택: 사유 없이 정정 → UPDATED, 이력 사유 NULL")
    void eventReasonOptional() {
        AttendanceSession event = sessionService.getOrCreate(AttendanceSession.event(season.getId(), 51L, 61L));
        WriteContext direct = WriteContext.directReasonOptional(operator.getId());
        AttendanceRecord created = recordService.write(event, direct,
                List.of(Cell.ofGuest(71L, Status.PRESENT, AttendanceRecord.Modifier.FIRST_ONLY, null, null, null)))
                .get(0).record();

        CellResult result = recordService.write(event, direct,
                List.of(Cell.ofGuest(71L, Status.LATE, null, created.getId(), 0L, null))).get(0);

        assertThat(result.result()).isEqualTo(Result.UPDATED);
        assertThat(result.record().getModifier()).isNull();
        assertThat(histories(created.getId()).get(1).getReason()).isNull();
    }

    @Test
    @DisplayName("TC-015 [예외] 셀이 없거나 같은 회원이 두 번 → 400 INVALID_INPUT_VALUE, 아무것도 저장하지 않음")
    void invalidRequest() {
        assertThatThrownBy(() -> recordService.write(baseSession, WriteContext.direct(operator.getId()), List.of()))
                .isInstanceOf(CustomException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThatThrownBy(() -> write(
                Cell.ofEnrollment(minsu.getId(), Status.PRESENT, null, null, null),
                Cell.ofEnrollment(minsu.getId(), Status.LATE, null, null, null)))
                .isInstanceOf(CustomException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(recordRepository.findBySessionId(baseSession.getId())).isEmpty();
    }

    @Test
    @DisplayName("TC-016 [예외] ARCHIVED 반기 → 409 SEASON_ARCHIVED, 기록 쓰기와 출석부 생성 모두 거부")
    void archivedSeason() {
        em.getEntityManager().createNativeQuery(
                "UPDATE activity_season SET status = 'ARCHIVED' WHERE id = " + season.getId()).executeUpdate();
        em.clear();

        assertThatThrownBy(() -> write(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, null, null, null)))
                .isInstanceOf(CustomException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.SEASON_ARCHIVED);
        assertThatThrownBy(() -> sessionService.getOrCreate(
                AttendanceSession.base(season.getId(), week12, Track.ANALYSIS, LocalDate.of(2026, 7, 18))))
                .isInstanceOf(CustomException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.SEASON_ARCHIVED);
        assertThat(recordRepository.findBySessionId(baseSession.getId())).isEmpty();
    }

    @Test
    @DisplayName("TC-017 [예외] 없는 반기의 출석부 → 404 SEASON_NOT_FOUND")
    void seasonNotFound() {
        assertThatThrownBy(() -> sessionService.getOrCreate(
                AttendanceSession.adv(999_999L, 1L, 1L)))
                .isInstanceOf(CustomException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.SEASON_NOT_FOUND);
    }

    @Test
    @DisplayName("TC-018 같은 키로 출석부를 다시 요청 → 새로 만들지 않고 기존 출석부(진행일 포함)를 돌려준다")
    void getOrCreateReturnsExisting() {
        AttendanceSession again = sessionService.getOrCreate(
                AttendanceSession.base(season.getId(), week11, Track.ANALYSIS, LocalDate.of(2026, 7, 12)));

        assertThat(again.getId()).isEqualTo(baseSession.getId());
        assertThat(again.getHeldOn()).isEqualTo(LocalDate.of(2026, 7, 11));
        assertThat(again.getSessionKey()).isEqualTo("BASE:" + week11 + ":ANALYSIS");
    }

    @Test
    @DisplayName("TC-044 정정 제출 승인: 결석 → 출석은 사유 필수(없으면 INVALID, 기록 그대로), 사유가 있으면 UPDATED와 이력 사유. 상태가 같은 칸은 사유 없이 UPDATED·이력 사유 NULL")
    void submissionCorrectionRequiresReasonOnStatusChange() {
        AttendanceRecord minsuBefore = recordMinsu(Status.UNEXCUSED_ABSENCE);
        AttendanceRecord haneulBefore = writeOne(Cell.ofEnrollment(haneul.getId(), Status.PRESENT, null, null, null))
                .record();
        Admin leader = fx.admin(fx.member("이리더"));
        WriteContext correction = WriteContext.submissionCorrection(operator.getId(), leader.getId());

        CellResult noReason = recordService.write(baseSession, correction,
                List.of(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 0L, null))).get(0);

        assertThat(noReason.result()).isEqualTo(Result.INVALID);
        assertThat(noReason.errorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(recordRepository.findById(minsuBefore.getId()).orElseThrow().getStatus())
                .isEqualTo(Status.UNEXCUSED_ABSENCE);

        List<CellResult> results = recordService.write(baseSession, correction, List.of(
                Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 0L, "  스터디 진행 사진으로 출석 확인  "),
                Cell.ofEnrollment(haneul.getId(), Status.PRESENT, idOf(haneul), 0L, null)));

        assertThat(results).extracting(CellResult::result).containsExactly(Result.UPDATED, Result.UPDATED);
        assertThat(results.get(0).record().getSource()).isEqualTo(AttendanceRecord.Source.SUBMISSION);
        assertThat(results.get(0).record().getRecordedBy()).isEqualTo(leader.getId());
        AttendanceRecordHistory minsuUpdated = histories(minsuBefore.getId()).get(1);
        assertThat(minsuUpdated.getReason()).isEqualTo("스터디 진행 사진으로 출석 확인");
        assertThat(minsuUpdated.getActorAdminId()).isEqualTo(operator.getId());
        assertThat(histories(haneulBefore.getId()).get(1).getReason()).as("상태가 같으면 사유 없음").isNull();
    }

    @Test
    @DisplayName("TC-031 직접 입력과 같은 상태로 제출 승인 반영 → UNCHANGED가 아니라 UPDATED(source=SUBMISSION, recorded_by=제출자, 이력). 같은 승인 재반영은 UNCHANGED")
    void submissionOverDirectWithSameStatus() throws Exception {
        AttendanceRecord direct = recordMinsu(Status.PRESENT);
        Admin leader = fx.admin(fx.member("이리더"));
        WriteContext approve = WriteContext.submission(operator.getId(), leader.getId());

        CellResult applied = recordService.write(baseSession, approve,
                List.of(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 0L, null))).get(0);

        assertThat(applied.result()).isEqualTo(Result.UPDATED);
        assertThat(applied.record().getSource()).isEqualTo(AttendanceRecord.Source.SUBMISSION);
        assertThat(applied.record().getRecordedBy()).isEqualTo(leader.getId());
        assertThat(applied.record().getVersion()).isEqualTo(1L);
        AttendanceRecordHistory updated = histories(direct.getId()).get(1);
        assertThat(updated.getAction()).isEqualTo(AttendanceRecordHistory.Action.UPDATE);
        assertThat(json(updated.getBeforeJson()).get("source").asText()).isEqualTo("DIRECT");
        assertThat(json(updated.getBeforeJson()).get("recorded_by").asLong()).isEqualTo(operator.getId());
        assertThat(json(updated.getAfterJson()).get("source").asText()).isEqualTo("SUBMISSION");
        assertThat(json(updated.getAfterJson()).get("recorded_by").asLong()).isEqualTo(leader.getId());
        assertThat(updated.getReason()).isNull();

        CellResult reapplied = recordService.write(baseSession, approve,
                List.of(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 1L, null))).get(0);
        CellResult directSame = writeOne(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, idOf(minsu), 1L, null));

        assertThat(reapplied.result()).as("같은 제출자의 같은 상태").isEqualTo(Result.UNCHANGED);
        assertThat(directSame.result()).as("직접 입력은 상태만 본다").isEqualTo(Result.UNCHANGED);
        assertThat(histories(direct.getId())).hasSize(2);
    }

    @Test
    @DisplayName("TC-035 [예외] 예전 화면의 정정·삭제가 지우고 다시 만든 기록에 옴(version은 같고 record_id가 다름) → CONFLICT와 최신 기록, 덮어쓰지 않음")
    void conflictOnRecreatedRecord() {
        AttendanceRecord old = recordMinsu(Status.LATE);
        // 다른 운영진이 그 칸을 지우고 다시 입력했다. 새 기록도 version 0이다.
        assertThat(writeOne(Cell.ofEnrollment(minsu.getId(), null, old.getId(), 0L, REASON)).result())
                .isEqualTo(Result.DELETED);
        AttendanceRecord recreated = recordMinsu(Status.PRESENT);
        assertThat(recreated.getId()).isNotEqualTo(old.getId());
        assertThat(recreated.getVersion()).isZero();

        CellResult staleUpdate = writeOne(Cell.ofEnrollment(minsu.getId(), Status.EARLY_LEAVE, old.getId(), 0L, REASON));
        CellResult staleDelete = writeOne(Cell.ofEnrollment(minsu.getId(), null, old.getId(), 0L, REASON));

        for (CellResult stale : List.of(staleUpdate, staleDelete)) {
            assertThat(stale.result()).isEqualTo(Result.CONFLICT);
            assertThat(stale.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            assertThat(stale.record().getId()).as("최신 기록").isEqualTo(recreated.getId());
            assertThat(stale.record().getStatus()).isEqualTo(Status.PRESENT);
        }
        assertThat(histories(recreated.getId())).as("다시 만든 기록에는 CREATE 이력만").hasSize(1);
    }

    @Test
    @DisplayName("TC-036 [예외] record_id와 version 중 하나만 옴 → 그 셀만 INVALID(INVALID_INPUT_VALUE), 다른 셀은 저장")
    void recordIdAndVersionTogether() {
        AttendanceRecord minsuRecord = recordMinsu(Status.LATE);
        MemberEnrollment jisu = fx.enroll(fx.member("박지수"), season);

        List<CellResult> results = write(
                Cell.ofEnrollment(minsu.getId(), Status.PRESENT, null, 0L, REASON),
                Cell.ofEnrollment(haneul.getId(), Status.PRESENT, minsuRecord.getId(), null, null),
                Cell.ofEnrollment(jisu.getId(), Status.PRESENT, null, null, null));

        assertThat(results).extracting(CellResult::result)
                .containsExactly(Result.INVALID, Result.INVALID, Result.CREATED);
        assertThat(results.get(0).errorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(results.get(1).errorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(recordRepository.findBySessionIdAndEnrollmentId(baseSession.getId(), minsu.getId()))
                .get().extracting(AttendanceRecord::getStatus, AttendanceRecord::getVersion)
                .containsExactly(Status.LATE, 0L);
        assertThat(recordRepository.findBySessionIdAndEnrollmentId(baseSession.getId(), haneul.getId())).isEmpty();
    }

    /** 그 등록의 기록 이력 수. 기록이 남지 않은 셀은 이력도 없어야 한다. */
    private long historyCountOf(MemberEnrollment enrollment) {
        em.flush();
        return em.getEntityManager().createQuery(
                        "SELECT COUNT(h) FROM AttendanceRecordHistory h WHERE h.enrollmentId = :id", Long.class)
                .setParameter("id", enrollment.getId())
                .getSingleResult();
    }

    @Test
    @DisplayName("TC-040 [예외] 취소된 등록의 셀 → 그 셀만 INVALID(INVALID_INPUT_VALUE), 기록·이력 없음. 다른 셀은 저장")
    void cancelledEnrollment() {
        fx.cancel(haneul);

        List<CellResult> results = write(
                Cell.ofEnrollment(minsu.getId(), Status.PRESENT, null, null, null),
                Cell.ofEnrollment(haneul.getId(), Status.LATE, null, null, null));

        assertThat(results).extracting(CellResult::result).containsExactly(Result.CREATED, Result.INVALID);
        assertThat(results.get(1).errorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(results.get(1).record()).isNull();
        assertThat(recordRepository.findBySessionIdAndEnrollmentId(baseSession.getId(), haneul.getId())).isEmpty();
        assertThat(historyCountOf(haneul)).isZero();
        assertThat(recordRepository.findBySessionIdAndEnrollmentId(baseSession.getId(), minsu.getId())).isPresent();
    }

    @Test
    @DisplayName("TC-041 [예외] 다른 반기의 등록 셀 → 그 셀만 INVALID(INVALID_INPUT_VALUE), 기록 없음")
    void enrollmentOfOtherSeason() {
        ActivitySeason other = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
        MemberEnrollment elsewhere = fx.enroll(fx.member("다른반기"), other);

        List<CellResult> results = write(
                Cell.ofEnrollment(elsewhere.getId(), Status.PRESENT, null, null, null),
                Cell.ofEnrollment(minsu.getId(), Status.PRESENT, null, null, null));

        assertThat(results).extracting(CellResult::result).containsExactly(Result.INVALID, Result.CREATED);
        assertThat(results.get(0).errorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        assertThat(recordRepository.findBySessionIdAndEnrollmentId(baseSession.getId(), elsewhere.getId())).isEmpty();
    }

    @Test
    @DisplayName("TC-042 [예외] 없는 등록 id의 셀 → 예외 없이 그 셀만 INVALID(INVALID_INPUT_VALUE). 다른 셀은 저장")
    void missingEnrollment() {
        List<CellResult> results = write(
                Cell.ofEnrollment(999_999L, Status.PRESENT, null, null, null),
                Cell.ofEnrollment(minsu.getId(), Status.PRESENT, null, null, null));

        assertThat(results).extracting(CellResult::result).containsExactly(Result.INVALID, Result.CREATED);
        assertThat(results.get(0).errorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
    }

    @Test
    @DisplayName("TC-043 [예외] 취소된 등록에 기록이 없던 칸의 미기록 요청 → UNCHANGED가 아니라 INVALID(명단 판정이 ①단계)")
    void cancelledEnrollmentEmptyToEmpty() {
        fx.cancel(haneul);

        CellResult result = writeOne(Cell.ofEnrollment(haneul.getId(), null, null, null, null));

        assertThat(result.result()).isEqualTo(Result.INVALID);
        assertThat(result.errorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
    }

    @Test
    @DisplayName("TC-046 등록 잠금 읽기 projection(LockedEnrollment)은 쿼리 값 접근자와 default 메서드의 속성 이름이 겹치지 "
            + "않는다. 겹치면 리플렉션 메서드 순서에 따라 Spring Data가 접근자를 못 찾아, 있는 등록의 셀이 든 기록 쓰기가 실패한다")
    void lockedEnrollmentAccessorsDoNotCollide() {
        Set<String> queried = propertiesOf(LockedEnrollment.class, false);
        Set<String> computed = propertiesOf(LockedEnrollment.class, true);

        assertThat(queried).contains("id", "activitySeasonId");
        assertThat(computed).contains("cancelled");
        assertThat(queried).doesNotContainAnyElementsOf(computed);
    }

    /** get·is로 시작하는 메서드의 속성 이름. {@code defaults}가 참이면 default 메서드만, 거짓이면 추상 메서드만. */
    private static Set<String> propertiesOf(Class<?> type, boolean defaults) {
        return Arrays.stream(type.getMethods())
                .filter(m -> m.isDefault() == defaults && m.getParameterCount() == 0)
                .map(Method::getName)
                .filter(name -> name.matches("(get|is)[A-Z].*"))
                .map(name -> Introspector.decapitalize(name.substring(name.startsWith("is") ? 2 : 3)))
                .collect(Collectors.toSet());
    }

    @Test
    @DisplayName("TC-048 [예외] 등록 잠금 읽기가 교착 상태·잠금 대기 시간 초과로 실패 → 요청 전체가 409 "
            + "CONCURRENT_REQUEST_CONFLICT(OPTIMISTIC_LOCK_CONFLICT가 아님), 기록 없음")
    void lockFailure() {
        doThrow(new CannotAcquireLockException("Lock wait timeout exceeded")).when(enrollmentRepository)
                .lockForShareByIdIn(any());

        assertThatThrownBy(() -> write(Cell.ofEnrollment(minsu.getId(), Status.PRESENT, null, null, null)))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONCURRENT_REQUEST_CONFLICT));
        assertThat(recordRepository.findBySessionIdAndEnrollmentId(baseSession.getId(), minsu.getId())).isEmpty();
    }
}
