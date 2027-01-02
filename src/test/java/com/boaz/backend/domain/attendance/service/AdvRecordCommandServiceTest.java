package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.request.AdvRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.MutableClock;
import com.boaz.backend.support.TestcontainersBase;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * ADV 출결 직접 입력(ATT-42). 실제 MySQL로 확인한다. 셀 판정의 세부(사유 글자 수 등)는 {@code AttendanceRecordServiceTest}가 보고,
 * 여기서는 요청 전체 검사, 출석부 생성, 팀원 판정, 제출과의 관계, 응답을 본다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), 휴강 5주차. ADV 시작과 팀장 입력
 * 시작은 1주차, 오늘은 2026-08-12(6주차).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvRecordCommandService.class, AdvRosterPolicy.class, GroupWriteGuard.class,
        SeasonWriteGuard.class, SeasonQueryService.class, AttendanceRecordService.class,
        AttendanceSessionService.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("ADV 출결 입력")
class AdvRecordCommandServiceTest extends TestcontainersBase {

    private static final String REASON = "비대면 참여 확인";

    @Autowired TestEntityManager em;
    @Autowired AdvRecordCommandService service;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private ActivityGroup team;
    private MemberEnrollment seoyeon;
    private MemberEnrollment jihun;
    private Long adminId;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        clock.setToday(LocalDate.of(2026, 8, 12));
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        leaderEntryFrom(1);
        s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 5);
        team = fx.advTeam(season, "ADV 1팀");
        seoyeon = join("이서연");
        jihun = join("박지훈");
        adminId = fx.admin(fx.member("운영진")).getId();
    }

    private void leaderEntryFrom(int advWeekNo) {
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.advLeaderEntryFromWeekNo = :n WHERE s.id = :id")
                .setParameter("n", advWeekNo).setParameter("id", season.getId()).executeUpdate();
        em.clear();
    }

    private MemberEnrollment join(String name) {
        MemberEnrollment enrollment = fx.enroll(fx.member(name), season);
        fx.addMember(team, enrollment);
        return enrollment;
    }

    private static AdvRecordsRequest request(Long weekId, Long groupId, BaseRecordsRequest.Cell... cells) {
        AdvRecordsRequest request = new AdvRecordsRequest();
        ReflectionTestUtils.setField(request, "weekId", weekId);
        ReflectionTestUtils.setField(request, "groupId", groupId);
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

    private static BaseRecordsRequest.Cell correct(AttendanceRecord record, Status status) {
        return cell(record.getEnrollmentId(), status, record.getId(), record.getVersion(), REASON);
    }

    private AdvRecordsResponse save(int weekNo, BaseRecordsRequest.Cell... cells) {
        return save(request(s.week(weekNo).getId(), team.getId(), cells));
    }

    private AdvRecordsResponse save(AdvRecordsRequest request) {
        AdvRecordsResponse response = service.save(request, adminId);
        em.flush();
        em.clear();
        return response;
    }

    private void updateSeasonStatus(ActivitySeason.Status status) {
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.status = :v WHERE s.id = :id")
                .setParameter("v", status).setParameter("id", season.getId()).executeUpdate();
        em.clear();
    }

    private long count(String entity) {
        return em.getEntityManager().createQuery("SELECT COUNT(x) FROM " + entity + " x", Long.class)
                .getSingleResult();
    }

    private int historyCount(Long recordId, String action, String reason) {
        return ((Number) em.getEntityManager().createNativeQuery("SELECT COUNT(*) FROM attendance_record_history"
                        + " WHERE record_id = ?1 AND action = ?2 AND reason <=> ?3 AND actor_admin_id = ?4")
                .setParameter(1, recordId).setParameter(2, action).setParameter(3, reason).setParameter(4, adminId)
                .getSingleResult()).intValue();
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    @DisplayName("TC-001 빈 칸에 입력하면 진행일 없는 출석부를 만들고 CREATED, source=DIRECT와 이력 CREATE를 남긴다. 최초 입력의 사유는 "
            + "버린다. 응답은 저장 뒤 팀 비대면 여부와 팀원 기준 집계다. 제출은 만들지 않는다")
    void create() {
        AdvRecordsResponse response = save(2, create(seoyeon, Status.PRESENT),
                cell(jihun.getId(), Status.REMOTE, null, null, "처음 넣는 사유는 버림"));

        AttendanceSession session = em.find(AttendanceSession.class, response.session().sessionId());
        assertThat(session.key()).isEqualTo("ADV:" + s.week(2).getId() + ":" + team.getId());
        assertThat(session.getHeldOn()).isNull();
        assertThat(response.session().heldOn()).isNull();
        assertThat(response.isTeamRemote()).isTrue();
        assertThat(response.summary()).isEqualTo(new BaseSheetResponse.Summary(2, 2, 0, List.of(
                new BaseSheetResponse.StatusCount(Status.PRESENT, 1),
                new BaseSheetResponse.StatusCount(Status.REMOTE, 1))));
        assertThat(response.results()).extracting(BaseRecordsResponse.Result::enrollmentId)
                .containsExactly(seoyeon.getId(), jihun.getId());
        assertThat(response.results()).allSatisfy(r -> {
            assertThat(r.result()).isEqualTo(Result.CREATED);
            assertThat(r.record().source()).isEqualTo(AttendanceRecord.Source.DIRECT);
            assertThat(r.record().version()).isZero();
            assertThat(historyCount(r.record().recordId(), "CREATE", null)).isEqualTo(1);
        });
        assertThat(count("AttendanceSubmission")).isZero();
    }

    @Test
    @DisplayName("TC-002 정정 UPDATED·미기록 DELETED(사유는 이력에 저장), 같은 값 UNCHANGED(사유를 보지 않음). 마지막 비대면을 고치면 "
            + "팀 비대면이 풀린다. 이미 있는 출석부를 다시 쓴다")
    void correct() {
        MemberEnrollment haneul = join("정하늘");
        AttendanceRecord remote = fx.advRecord(team, s.week(3), seoyeon, Status.REMOTE);
        AttendanceRecord present = fx.advRecord(team, s.week(3), jihun, Status.PRESENT);
        AttendanceRecord same = fx.advRecord(team, s.week(3), haneul, Status.LATE);

        AdvRecordsResponse response = save(3, correct(remote, Status.APPROVED_ABSENCE), correct(present, null),
                cell(haneul.getId(), Status.LATE, same.getId(), same.getVersion(), null));

        assertThat(response.session().sessionId()).isEqualTo(remote.getSessionId());
        assertThat(response.results()).extracting(BaseRecordsResponse.Result::result)
                .containsExactly(Result.UPDATED, Result.DELETED, Result.UNCHANGED);
        assertThat(response.isTeamRemote()).isFalse();
        assertThat(response.summary().recordedCount()).isEqualTo(2);
        assertThat(historyCount(remote.getId(), "UPDATE", REASON)).isEqualTo(1);
        assertThat(historyCount(present.getId(), "DELETE", REASON)).isEqualTo(1);
        assertThat(count("AttendanceSession")).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-003 팀원이 아닌 등록(같은 반기의 팀 없는 회원, 다른 팀 팀원, 없는 id), ADV에 없는 상태, status 누락, record_id만 온 칸, "
            + "사유 없는 정정은 그 칸만 INVALID(INVALID_INPUT_VALUE)다. 다른 칸은 저장한다")
    void invalidCells() {
        MemberEnrollment noTeam = fx.enroll(fx.member("한지민"), season);
        MemberEnrollment otherTeam = fx.enroll(fx.member("오세훈"), season);
        fx.addMember(fx.advTeam(season, "ADV 2팀"), otherTeam);
        MemberEnrollment studyStatus = join("강다은");
        MemberEnrollment noStatus = join("임도윤");
        MemberEnrollment half = join("송하린");
        AttendanceRecord record = fx.advRecord(team, s.week(3), jihun, Status.PRESENT);
        BaseRecordsRequest.Cell withoutStatus = create(noStatus, Status.PRESENT);
        ReflectionTestUtils.setField(withoutStatus, "status", JsonNullable.undefined());

        AdvRecordsResponse response = save(3, create(noTeam, Status.PRESENT), create(otherTeam, Status.PRESENT),
                cell(999_999L, Status.PRESENT, null, null, null), create(studyStatus, Status.ABSENT_STUDY),
                withoutStatus, cell(half.getId(), Status.PRESENT, 1L, null, null),
                cell(jihun.getId(), Status.LATE, record.getId(), 0L, null), create(seoyeon, Status.PRESENT));

        assertThat(response.results().subList(0, 7)).allSatisfy(r -> {
            assertThat(r.result()).isEqualTo(Result.INVALID);
            assertThat(r.errorCode()).isEqualTo("INVALID_INPUT_VALUE");
        });
        assertThat(response.results().get(7).result()).isEqualTo(Result.CREATED);
        assertThat(count("AttendanceRecord")).isEqualTo(2);
    }

    @Test
    @DisplayName("TC-004 record_id·version이 저장된 기록과 다르면 그 칸만 CONFLICT(OPTIMISTIC_LOCK_CONFLICT)와 최신 기록을 주고, 다른 칸은 "
            + "저장한다")
    void conflict() {
        AttendanceRecord record = fx.advRecord(team, s.week(3), jihun, Status.PRESENT);

        AdvRecordsResponse response = save(3, cell(jihun.getId(), Status.LATE, record.getId(), 5L, REASON),
                create(seoyeon, Status.PRESENT));
        AdvRecordsResponse asNew = save(3, create(jihun, Status.LATE));

        for (BaseRecordsResponse.Result result : List.of(response.results().get(0), asNew.results().get(0))) {
            assertThat(result.result()).isEqualTo(Result.CONFLICT);
            assertThat(result.errorCode()).isEqualTo("OPTIMISTIC_LOCK_CONFLICT");
            assertThat(result.record()).isEqualTo(new BaseSheetResponse.Record(record.getId(), Status.PRESENT,
                    AttendanceRecord.Source.DIRECT, 0L));
        }
        assertThat(response.results().get(1).result()).isEqualTo(Result.CREATED);
    }

    @Test
    @DisplayName("TC-005 휴강 주차, 미래 주차, 마감한 주차에도 입력한다")
    void allowedWeeks() {
        for (int weekNo : List.of(4, 5, 22)) {
            assertThat(save(weekNo, create(seoyeon, Status.PRESENT)).results()).as("%d주차", weekNo)
                    .singleElement().extracting(BaseRecordsResponse.Result::result).isEqualTo(Result.CREATED);
        }
        assertThat(count("AttendanceSubmission")).isZero();
    }

    @Test
    @DisplayName("TC-006 [예외] 셀 없음·같은 등록 두 번(주차 404보다 먼저), ADV 팀이 아닌 그룹, 다른 반기의 주차 → 400 INVALID_INPUT_VALUE")
    void badRequest() {
        ActivityGroup study = fx.generalStudy(s.period(SeasonPeriod.Type.VACATION), "스터디 A");
        ActivitySeason other = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
        Long otherWeek = fx.week(fx.period(other, SeasonPeriod.Type.VACATION), 1).getId();

        assertError(() -> save(request(999_999L, team.getId())), ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> save(request(999_999L, team.getId(), create(seoyeon, Status.PRESENT),
                create(seoyeon, Status.LATE))), ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> save(request(s.week(3).getId(), study.getId(), create(seoyeon, Status.PRESENT))),
                ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> save(request(otherWeek, team.getId(), create(seoyeon, Status.PRESENT))),
                ErrorCode.INVALID_INPUT_VALUE);
        assertThat(count("AttendanceSession")).isZero();
    }

    @Test
    @DisplayName("TC-007 [예외] 없는 주차 → 404 WEEK_NOT_FOUND, 없거나 삭제한 팀 → 404 GROUP_NOT_FOUND")
    void notFound() {
        ActivityGroup deleted = fx.advTeam(season, "ADV 0팀");
        em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = NOW() WHERE id = :id")
                .setParameter("id", deleted.getId()).executeUpdate();
        em.clear();
        Long weekId = s.week(3).getId();

        assertError(() -> save(request(999_999L, 999_999L, create(seoyeon, Status.PRESENT))),
                ErrorCode.WEEK_NOT_FOUND);
        assertError(() -> save(request(weekId, 999_999L, create(seoyeon, Status.PRESENT))),
                ErrorCode.GROUP_NOT_FOUND);
        assertError(() -> save(request(weekId, deleted.getId(), create(seoyeon, Status.PRESENT))),
                ErrorCode.GROUP_NOT_FOUND);
    }

    @Test
    @DisplayName("TC-008 [예외] DRAFT 반기 → 409 SEASON_NOT_ACTIVE, ARCHIVED 반기 → 409 SEASON_ARCHIVED. 둘 다 승인 대기 제출보다 먼저다")
    void seasonStatus() {
        fx.advSubmission(team, s.week(3), AttendanceSubmission.Status.PENDING, seoyeon);

        updateSeasonStatus(ActivitySeason.Status.DRAFT);
        assertError(() -> save(3, create(seoyeon, Status.PRESENT)), ErrorCode.SEASON_NOT_ACTIVE);
        updateSeasonStatus(ActivitySeason.Status.ARCHIVED);
        assertError(() -> save(3, create(seoyeon, Status.PRESENT)), ErrorCode.SEASON_ARCHIVED);
        assertThat(count("AttendanceSession")).isZero();
    }

    @Test
    @DisplayName("TC-009 [예외] 같은 팀·주차에 승인 대기 제출이 있으면 409 SUBMISSION_PENDING이고 아무것도 저장하지 않는다. 다른 주차나 다른 "
            + "팀의 승인 대기는 막지 않는다")
    void submissionPending() {
        fx.advSubmission(team, s.week(3), AttendanceSubmission.Status.PENDING, seoyeon);
        fx.advSubmission(fx.advTeam(season, "ADV 2팀"), s.week(4), AttendanceSubmission.Status.PENDING);

        assertThatThrownBy(() -> save(3, create(jihun, Status.PRESENT)))
                .isInstanceOfSatisfying(CustomException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SUBMISSION_PENDING);
                    assertThat(e.getMessage()).isEqualTo("승인 대기 중인 제출이 있습니다. 먼저 검토해 주세요.");
                });
        assertThat(count("AttendanceSession")).isZero();
        assertThat(save(4, create(jihun, Status.PRESENT)).results().get(0).result()).isEqualTo(Result.CREATED);
    }

    @Test
    @DisplayName("TC-010 승인한 제출로 만든 기록을 정정하면 source=DIRECT가 되고 제출은 CONFIRMED 그대로다")
    void correctConfirmed() {
        AttendanceSubmission submission = fx.advSubmission(team, s.week(3), AttendanceSubmission.Status.CONFIRMED,
                seoyeon);
        AttendanceSession session = em.persistFlushFind(
                AttendanceSession.adv(season.getId(), s.week(3).getId(), team.getId()));
        AttendanceRecord record = em.persistFlushFind(AttendanceRecord.builder()
                .sessionId(session.getId()).enrollmentId(seoyeon.getId())
                .status(Status.PRESENT).source(AttendanceRecord.Source.SUBMISSION)
                .build());

        BaseRecordsResponse.Result result = save(3, correct(record, Status.REMOTE)).results().get(0);

        assertThat(result.result()).isEqualTo(Result.UPDATED);
        assertThat(result.record()).isEqualTo(new BaseSheetResponse.Record(record.getId(), Status.REMOTE,
                AttendanceRecord.Source.DIRECT, 1L));
        AttendanceSubmission after = em.find(AttendanceSubmission.class, submission.getId());
        assertThat(after.getStatus()).isEqualTo(AttendanceSubmission.Status.CONFIRMED);
        assertThat(after.getVersion()).isEqualTo(submission.getVersion());
    }

    @Test
    @DisplayName("TC-011 두 팀에 속한 병행 회원은 같은 주차에 팀마다 따로 입력한다. 한 팀의 승인 대기 제출은 다른 팀 입력을 막지 않는다")
    void twoTeams() {
        ActivityGroup analysis = fx.advTeam(season, "ADV 1팀", Track.ANALYSIS);
        fx.addMember(analysis, jihun);
        fx.advSubmission(analysis, s.week(3), AttendanceSubmission.Status.PENDING, jihun);

        AdvRecordsResponse own = save(2, create(jihun, Status.PRESENT));
        AdvRecordsResponse parallel = save(request(s.week(2).getId(), analysis.getId(), create(jihun, Status.REMOTE)));

        assertThat(own.session().sessionId()).isNotEqualTo(parallel.session().sessionId());
        assertThat(own.isTeamRemote()).isFalse();
        assertThat(parallel.isTeamRemote()).isTrue();
        assertThat(parallel.summary().totalCount()).isEqualTo(1);
        assertThat(save(3, create(jihun, Status.PRESENT)).results().get(0).result()).isEqualTo(Result.CREATED);
        assertError(() -> service.save(request(s.week(3).getId(), analysis.getId(), create(jihun, Status.PRESENT)),
                adminId), ErrorCode.SUBMISSION_PENDING);
    }

    @Test
    @DisplayName("TC-020 휴동 회원의 셀은 새 입력도 정정도 INVALID(INVALID_INPUT_VALUE)이고 기록은 그대로다. 다른 셀은 저장한다")
    void onLeaveMember() {
        AttendanceRecord recorded = fx.advRecord(team, s.week(3), jihun, Status.LATE);
        fx.setOnLeave(jihun, true);

        AdvRecordsResponse response = save(3, correct(recorded, Status.PRESENT), create(seoyeon, Status.PRESENT));

        assertThat(response.results()).extracting(BaseRecordsResponse.Result::result,
                        BaseRecordsResponse.Result::errorCode)
                .containsExactly(tuple(Result.INVALID, "INVALID_INPUT_VALUE"), tuple(Result.CREATED, null));
        assertThat(em.find(AttendanceRecord.class, recorded.getId()).getStatus()).isEqualTo(Status.LATE);
        assertThat(response.summary().totalCount()).isEqualTo(2);
        assertThat(save(4, create(jihun, Status.PRESENT)).results().get(0).result()).isEqualTo(Result.INVALID);
    }

    @Test
    @DisplayName("TC-021 배정 전 주차도 입력할 수 있지만 그 회원의 비대면은 응답의 팀 비대면에 세지 않는다. 배정한 주차부터 센다")
    void remoteBeforeAssignment() {
        MemberEnrollment haneul = fx.enroll(fx.member("정하늘"), season);
        fx.addMember(team, haneul, s.week(4).getEndDate());

        AdvRecordsResponse before = save(3, create(haneul, Status.REMOTE));
        assertThat(before.results().get(0).result()).isEqualTo(Result.CREATED);
        assertThat(before.isTeamRemote()).isFalse();
        assertThat(save(4, create(haneul, Status.REMOTE)).isTeamRemote()).isTrue();
    }

    @Test
    @DisplayName("TC-022 병행을 포기한 회원의 포기 뒤 주차도 운영진은 입력할 수 있다")
    void parallelQuitMember() {
        MemberEnrollment haneul = fx.enroll(fx.member("정하늘", null, 27, Track.ANALYSIS, Member.Status.ACTIVE), season,
                MemberEnrollment.SeasonRole.ADV, Track.ENGINEERING);
        fx.addMember(team, haneul);
        fx.quitParallel(haneul, s.week(2).getStartDate(), MemberEnrollment.ParallelQuitType.GIVE_UP);

        assertThat(save(3, create(haneul, Status.PRESENT)).results().get(0).result()).isEqualTo(Result.CREATED);
    }

    @Test
    @DisplayName("TC-024 [예외] 부문 입력 주차면 409 ADV_TRACK_ENTRY_WEEK이고 출석부를 만들지 않는다. 반기 상태보다 뒤, 승인 대기 제출보다 "
            + "앞이다. 팀 입력이 시작된 주차부터는 저장한다")
    void trackEntryWeek() {
        leaderEntryFrom(4);
        fx.advSubmission(team, s.week(3), AttendanceSubmission.Status.PENDING, seoyeon);

        assertThatThrownBy(() -> save(3, create(jihun, Status.PRESENT)))
                .isInstanceOfSatisfying(CustomException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ADV_TRACK_ENTRY_WEEK);
                    assertThat(e.getMessage()).isEqualTo("이 주차는 부문 출석 현황에서 입력합니다.");
                });
        assertThat(count("AttendanceSession")).isZero();
        assertThat(save(4, create(jihun, Status.PRESENT)).results().get(0).result()).isEqualTo(Result.CREATED);

        updateSeasonStatus(ActivitySeason.Status.DRAFT);
        assertError(() -> save(3, create(jihun, Status.PRESENT)), ErrorCode.SEASON_NOT_ACTIVE);
    }
}
