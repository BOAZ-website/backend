package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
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
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

/**
 * BASE 출결 입력(ATT-38). 실제 MySQL에 반기·주차·명단을 저장해 확인한다. 셀 판정의 세부(사유 글자 수, 이모지 등)는
 * {@code AttendanceRecordServiceTest}가 보고, 여기서는 요청 전체 검사, 출석부 생성, 부문 명단 판정, 응답을 본다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13, BASE 시작 07-15(2주차), 휴강 4주차, 엔지니어링 활동
 * 요일 수요일. 오늘은 2026-07-29(4주차).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, BaseRecordCommandService.class, AttendanceRecordService.class,
        AttendanceSessionService.class, SeasonWriteGuard.class, SeasonQueryService.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("BASE 출결 입력")
class BaseRecordCommandServiceTest extends TestcontainersBase {

    private static final String REASON = "지각 사유 증빙 확인";

    @Autowired TestEntityManager em;
    @Autowired BaseRecordCommandService service;
    @Autowired MutableClock clock;
    @MockitoSpyBean MemberEnrollmentRepository enrollmentRepository;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private Long adminId;
    private MemberEnrollment minsu;
    private MemberEnrollment jihun;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        clock.setToday(LocalDate.of(2026, 7, 29));
        season = season(2026, ActivitySeason.Status.ACTIVE);
        s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 4);
        weekday(season, Track.ENGINEERING, DayOfWeek.WEDNESDAY);
        adminId = fx.admin(fx.member("운영진")).getId();
        minsu = base("김민수", Track.ENGINEERING, null);
        jihun = base("박지훈", Track.ENGINEERING, null);
    }

    private ActivitySeason season(int year, ActivitySeason.Status status) {
        return fx.season(ActivitySeason.builder()
                .name((year - 2000) + "-2").baseTerm(year - 1998).advTerm(year - 1999)
                .baseStartOn(LocalDate.of(year, 7, 15)).advStartOn(LocalDate.of(year, 7, 9))
                .vacationStudyStartOn(LocalDate.of(year, 7, 20)).semesterStudyStartOn(LocalDate.of(year, 9, 7))
                .year(year).half(ActivitySeason.Half.H2).status(status)
                .scoreRuleSetId(fx.ruleSetId())
                .build());
    }

    private void weekday(ActivitySeason target, Track track, DayOfWeek day) {
        em.persistFlushFind(SeasonBaseWeekday.builder()
                .activitySeasonId(target.getId()).track(track).dayOfWeek(day).build());
    }

    private MemberEnrollment base(String name, Track track, Track parallel) {
        return enroll(season, name, track, SeasonRole.BASE, parallel);
    }

    private MemberEnrollment enroll(ActivitySeason target, String name, Track track, SeasonRole role,
                                    Track parallel) {
        return fx.enroll(fx.member(name, null, 28, track, Member.Status.ACTIVE), target, role, parallel);
    }

    private SeasonWeek week(int weekNo) {
        return s.week(weekNo);
    }

    private static BaseRecordsRequest request(Long weekId, Track track, BaseRecordsRequest.Cell... cells) {
        BaseRecordsRequest request = new BaseRecordsRequest();
        ReflectionTestUtils.setField(request, "weekId", weekId);
        ReflectionTestUtils.setField(request, "track", track);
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

    private static BaseRecordsRequest.Cell withoutStatus(MemberEnrollment enrollment) {
        return without(create(enrollment, Status.PRESENT), "status");
    }

    /** 요청 JSON에서 그 필드를 뺀 셀(역직렬화하면 {@code JsonNullable.undefined()}). */
    private static BaseRecordsRequest.Cell without(BaseRecordsRequest.Cell cell, String... fields) {
        for (String field : fields) {
            ReflectionTestUtils.setField(cell, field, JsonNullable.undefined());
        }
        return cell;
    }

    private BaseRecordsResponse save(BaseRecordsRequest request) {
        BaseRecordsResponse response = service.save(request, adminId);
        em.flush();
        em.clear();
        return response;
    }

    private BaseRecordsResponse.Result only(BaseRecordsResponse response) {
        assertThat(response.results()).hasSize(1);
        return response.results().get(0);
    }

    private int count(String sql, Object... params) {
        var query = em.getEntityManager().createNativeQuery(sql);
        for (int i = 0; i < params.length; i++) {
            query.setParameter(i + 1, params[i]);
        }
        return ((Number) query.getSingleResult()).intValue();
    }

    private int sessionCount() {
        return count("SELECT COUNT(*) FROM attendance_session WHERE activity_season_id = ?", season.getId());
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOf(CustomException.class)
                .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(code);
    }

    @Test
    @DisplayName("TC-001 빈 칸에 새로 입력하면 출석부를 만들고(진행일은 부문 활동 요일) CREATED, source=DIRECT, recorded_by는 "
            + "입력 계정이다. 최초 입력의 사유는 저장하지 않고, 이력 CREATE를 남긴다. 응답 집계는 저장 뒤 명단 기준이다")
    void create() {
        BaseRecordsResponse response = save(request(week(2).getId(), Track.ENGINEERING,
                cell(minsu.getId(), Status.LATE, null, null, "처음 넣는 사유는 버림")));

        assertThat(response.session().sessionId()).isNotNull();
        assertThat(response.session().heldOn()).isEqualTo(LocalDate.of(2026, 7, 15));
        BaseRecordsResponse.Result result = only(response);
        assertThat(result.enrollmentId()).isEqualTo(minsu.getId());
        assertThat(result.result()).isEqualTo(Result.CREATED);
        assertThat(result.errorCode()).isNull();
        assertThat(result.record().status()).isEqualTo(Status.LATE);
        assertThat(result.record().version()).isZero();
        assertThat(response.summary()).isEqualTo(new BaseSheetResponse.Summary(2, 1, 1,
                List.of(new BaseSheetResponse.StatusCount(Status.LATE, 1))));
        assertThat(count("SELECT COUNT(*) FROM attendance_session WHERE id = ? AND activity_type = 'BASE'"
                + " AND track = 'ENGINEERING' AND held_on = '2026-07-15'", response.session().sessionId()))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM attendance_record WHERE id = ? AND source = 'DIRECT'"
                + " AND recorded_by = ?", result.record().recordId(), adminId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM attendance_record_history WHERE record_id = ? AND action = 'CREATE'"
                + " AND reason IS NULL AND actor_admin_id = ?", result.record().recordId(), adminId)).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-002 기존 기록 정정 UPDATED·미기록 DELETED·같은 값 UNCHANGED. 정정·삭제 사유는 이력에 남고, 같은 값은 사유를 "
            + "보지 않고 이력도 남기지 않는다. 출석부가 이미 있으면 저장된 진행일을 그대로 쓴다")
    void correct() {
        AttendanceSession existing = em.persistFlushFind(AttendanceSession.base(season.getId(), week(3).getId(),
                Track.ENGINEERING, LocalDate.of(2026, 7, 23)));
        MemberEnrollment seoyeon = base("이서연", Track.ENGINEERING, null);
        BaseRecordsResponse first = save(request(week(3).getId(), Track.ENGINEERING,
                create(minsu, Status.LATE), create(jihun, Status.PRESENT), create(seoyeon, Status.PRESENT)));
        BaseSheetResponse.Record late = first.results().get(0).record();
        BaseSheetResponse.Record present = first.results().get(1).record();
        BaseSheetResponse.Record same = first.results().get(2).record();

        BaseRecordsResponse response = save(request(week(3).getId(), Track.ENGINEERING,
                cell(minsu.getId(), Status.PRESENT, late.recordId(), late.version(), REASON),
                cell(jihun.getId(), null, present.recordId(), present.version(), "중복 입력 정정"),
                cell(seoyeon.getId(), Status.PRESENT, same.recordId(), same.version(), null)));

        assertThat(response.session()).isEqualTo(new BaseRecordsResponse.Session(existing.getId(),
                LocalDate.of(2026, 7, 23)));
        assertThat(response.results()).extracting(BaseRecordsResponse.Result::result)
                .containsExactly(Result.UPDATED, Result.DELETED, Result.UNCHANGED);
        assertThat(response.results().get(0).record().version()).isEqualTo(1L);
        assertThat(response.results().get(1).record()).isNull();
        assertThat(response.results().get(2).record()).isEqualTo(same);
        assertThat(response.summary()).isEqualTo(new BaseSheetResponse.Summary(3, 2, 1,
                List.of(new BaseSheetResponse.StatusCount(Status.PRESENT, 2))));
        assertThat(count("SELECT COUNT(*) FROM attendance_record_history WHERE record_id = ? AND action = 'UPDATE'"
                + " AND reason = ?", late.recordId(), REASON)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM attendance_record_history WHERE record_id = ? AND action = 'DELETE'"
                + " AND reason = '중복 입력 정정'", present.recordId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM attendance_record_history WHERE record_id = ?", same.recordId()))
                .isEqualTo(1);
        assertThat(sessionCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-003 저장된 기록과 record_id·version이 다르면 그 칸만 CONFLICT(최신 기록, OPTIMISTIC_LOCK_CONFLICT). "
            + "지우고 다시 만든 기록(version 0)에 예전 record_id를 보내도 CONFLICT, 새 칸인데 기록이 있어도 CONFLICT. 다른 칸은 저장한다")
    void conflict() {
        Long weekId = week(2).getId();
        BaseSheetResponse.Record old = only(save(request(weekId, Track.ENGINEERING, create(minsu, Status.LATE))))
                .record();
        save(request(weekId, Track.ENGINEERING, cell(minsu.getId(), null, old.recordId(), 0L, REASON)));
        BaseSheetResponse.Record recreated = only(save(request(weekId, Track.ENGINEERING,
                create(minsu, Status.PRESENT)))).record();

        BaseRecordsResponse response = save(request(weekId, Track.ENGINEERING,
                cell(minsu.getId(), Status.LATE, old.recordId(), 0L, REASON), create(jihun, Status.PRESENT)));
        BaseRecordsResponse again = save(request(weekId, Track.ENGINEERING, create(minsu, Status.LATE)));

        assertThat(recreated.version()).isZero();
        assertThat(recreated.recordId()).isNotEqualTo(old.recordId());
        assertThat(response.results().get(0).result()).isEqualTo(Result.CONFLICT);
        assertThat(response.results().get(0).errorCode()).isEqualTo("OPTIMISTIC_LOCK_CONFLICT");
        assertThat(response.results().get(0).record()).isEqualTo(recreated);
        assertThat(response.results().get(1).result()).isEqualTo(Result.CREATED);
        assertThat(only(again).result()).isEqualTo(Result.CONFLICT);
        assertThat(count("SELECT COUNT(*) FROM attendance_record WHERE enrollment_id = ? AND status = 'PRESENT'",
                minsu.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-004 명단 밖 등록(다른 부문, ADV·수료 구분, 취소, 다른 반기, 없는 id)과 status 누락·한쪽만 온 record_id/version·"
            + "BASE에 없는 상태·사유 없는 정정은 그 칸만 INVALID(INVALID_INPUT_VALUE)다. 다른 칸은 저장하고 HTTP 오류가 아니다")
    void invalidCells() {
        Long weekId = week(2).getId();
        BaseSheetResponse.Record saved = only(save(request(weekId, Track.ENGINEERING, create(jihun, Status.LATE))))
                .record();
        MemberEnrollment analysis = base("최유진", Track.ANALYSIS, null);
        MemberEnrollment adv = enroll(season, "정하늘", Track.ENGINEERING, SeasonRole.ADV, null);
        MemberEnrollment completed = enroll(season, "한지민", Track.ENGINEERING, SeasonRole.COMPLETED, null);
        MemberEnrollment cancelled = base("오세훈", Track.ENGINEERING, null);
        fx.cancel(cancelled);
        ActivitySeason other = season(2027, ActivitySeason.Status.DRAFT);
        MemberEnrollment otherSeason = enroll(other, "윤아름", Track.ENGINEERING, SeasonRole.BASE, null);
        MemberEnrollment status = base("강다은", Track.ENGINEERING, null);
        MemberEnrollment half = base("임도윤", Track.ENGINEERING, null);
        MemberEnrollment notBase = base("송하린", Track.ENGINEERING, null);

        BaseRecordsResponse response = save(request(weekId, Track.ENGINEERING,
                create(analysis, Status.PRESENT), create(adv, Status.PRESENT), create(completed, Status.PRESENT),
                create(cancelled, Status.PRESENT), create(otherSeason, Status.PRESENT),
                cell(999_999L, Status.PRESENT, null, null, null), withoutStatus(status),
                cell(half.getId(), Status.PRESENT, null, 0L, null), create(notBase, Status.REMOTE),
                cell(jihun.getId(), Status.PRESENT, saved.recordId(), saved.version(), null),
                create(minsu, Status.PRESENT)));

        List<BaseRecordsResponse.Result> results = response.results();
        assertThat(results.subList(0, 10)).allSatisfy(r -> {
            assertThat(r.result()).isEqualTo(Result.INVALID);
            assertThat(r.errorCode()).isEqualTo("INVALID_INPUT_VALUE");
        });
        assertThat(results.subList(0, 9)).extracting(BaseRecordsResponse.Result::record).containsOnlyNulls();
        // 사유 없는 정정은 기록 쓰기 서비스가 판정하고 저장된 기록을 그대로 돌려준다.
        assertThat(results.get(9).record()).isEqualTo(saved);
        assertThat(results.get(10).result()).isEqualTo(Result.CREATED);
        assertThat(count("SELECT COUNT(*) FROM attendance_record WHERE session_id = ?",
                response.session().sessionId())).isEqualTo(2);
    }

    @Test
    @DisplayName("TC-005 병행 부문 회원은 병행 부문 출석부와 본래 부문 출석부 모두에 입력할 수 있다. 응답 집계도 병행 회원을 센다")
    void parallelTrack() {
        weekday(season, Track.ANALYSIS, DayOfWeek.THURSDAY);
        MemberEnrollment parallel = base("최유진", Track.ANALYSIS, Track.ENGINEERING);

        BaseRecordsResponse engineering = save(request(week(2).getId(), Track.ENGINEERING,
                create(parallel, Status.PRESENT)));
        BaseRecordsResponse analysis = save(request(week(2).getId(), Track.ANALYSIS,
                create(parallel, Status.LATE)));

        assertThat(only(engineering).result()).isEqualTo(Result.CREATED);
        assertThat(engineering.summary().totalCount()).isEqualTo(3);
        assertThat(only(analysis).result()).isEqualTo(Result.CREATED);
        assertThat(analysis.session().heldOn()).isEqualTo(LocalDate.of(2026, 7, 16));
        assertThat(analysis.summary().totalCount()).isEqualTo(1);
        assertThat(sessionCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("TC-006 [예외] 요청만으로 판정하는 400이 주차 404보다 먼저다: track=ALL → INVALID_TRACK_SELECTION, cells 비었음·"
            + "같은 등록 두 번 → INVALID_INPUT_VALUE. 아무것도 만들지 않는다")
    void badRequest() {
        assertError(() -> service.save(request(999_999L, Track.ALL, create(minsu, Status.PRESENT)), adminId),
                ErrorCode.INVALID_TRACK_SELECTION);
        assertError(() -> service.save(request(999_999L, Track.ENGINEERING), adminId),
                ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> service.save(request(999_999L, Track.ENGINEERING, create(minsu, Status.PRESENT),
                        cell(minsu.getId(), null, null, null, null)), adminId),
                ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> service.save(request(week(2).getId(), Track.ENGINEERING, create(minsu, Status.PRESENT),
                        create(minsu, Status.LATE)), adminId),
                ErrorCode.INVALID_INPUT_VALUE);
        assertThat(sessionCount()).isZero();
    }

    @Test
    @DisplayName("TC-007 [예외] 없는 주차 → 404 WEEK_NOT_FOUND")
    void weekNotFound() {
        assertError(() -> service.save(request(999_999L, Track.ENGINEERING, create(minsu, Status.PRESENT)), adminId),
                ErrorCode.WEEK_NOT_FOUND);
    }

    @Test
    @DisplayName("TC-008 [예외] 요청 전체 409는 ATT-37 입력 차단 이유와 같은 순서다: 종료 반기 SEASON_ARCHIVED → 준비 반기 "
            + "SEASON_NOT_ACTIVE → BASE 1주차 전 BASE_NOT_STARTED(휴강이어도) → 휴강 SEASON_WEEK_VOIDED. 출석부·기록을 만들지 않는다")
    void blocked() {
        BaseRecordsRequest voided = request(week(4).getId(), Track.ENGINEERING, create(minsu, Status.PRESENT));
        BaseRecordsRequest beforeStart = request(week(1).getId(), Track.ENGINEERING, create(minsu, Status.PRESENT));

        assertError(() -> service.save(voided, adminId), ErrorCode.SEASON_WEEK_VOIDED);
        assertError(() -> service.save(beforeStart, adminId), ErrorCode.BASE_NOT_STARTED);
        em.getEntityManager().createNativeQuery("UPDATE season_week SET is_void = TRUE WHERE id = ?1")
                .setParameter(1, week(1).getId()).executeUpdate();
        em.clear();
        assertError(() -> service.save(beforeStart, adminId), ErrorCode.BASE_NOT_STARTED);
        for (ActivitySeason.Status status : List.of(ActivitySeason.Status.DRAFT, ActivitySeason.Status.ARCHIVED)) {
            em.getEntityManager().createNativeQuery("UPDATE activity_season SET status = ?1 WHERE id = ?2")
                    .setParameter(1, status.name()).setParameter(2, season.getId()).executeUpdate();
            em.clear();
            ErrorCode expected = status == ActivitySeason.Status.DRAFT
                    ? ErrorCode.SEASON_NOT_ACTIVE : ErrorCode.SEASON_ARCHIVED;
            assertError(() -> service.save(request(week(2).getId(), Track.ENGINEERING,
                    create(minsu, Status.PRESENT)), adminId), expected);
            assertError(() -> service.save(voided, adminId), expected);
        }
        assertThat(sessionCount()).isZero();
        assertThat(count("SELECT COUNT(*) FROM attendance_record")).isZero();
    }

    @Test
    @DisplayName("TC-009 마감한 주차와 미래 주차도 입력할 수 있다")
    void closedAndFutureWeeks() {
        assertThat(only(save(request(week(2).getId(), Track.ENGINEERING, create(minsu, Status.PRESENT)))).result())
                .isEqualTo(Result.CREATED);
        assertThat(only(save(request(week(6).getId(), Track.ENGINEERING, create(minsu, Status.PRESENT)))).result())
                .isEqualTo(Result.CREATED);
    }

    @Test
    @DisplayName("TC-010 셀 전부가 명단 밖이어도 출석부는 만들고 모든 칸을 INVALID로 돌려준다(기록 쓰기는 부르지 않음)")
    void allInvalid() {
        MemberEnrollment analysis = base("최유진", Track.ANALYSIS, null);

        BaseRecordsResponse response = save(request(week(2).getId(), Track.ENGINEERING,
                create(analysis, Status.PRESENT), withoutStatus(minsu)));

        assertThat(response.results()).extracting(BaseRecordsResponse.Result::result)
                .containsExactly(Result.INVALID, Result.INVALID);
        assertThat(response.summary()).isEqualTo(new BaseSheetResponse.Summary(2, 0, 2, List.of()));
        assertThat(sessionCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-020 셀 등록 잠금 읽기가 교착 상태·잠금 대기 시간 초과로 실패하면 요청 전체가 409 CONCURRENT_REQUEST_CONFLICT다"
            + "(OPTIMISTIC_LOCK_CONFLICT가 아님). 출석부도 기록도 만들지 않는다")
    void lockFailure() {
        doThrow(new CannotAcquireLockException("Deadlock found when trying to get lock")).when(enrollmentRepository)
                .lockRosterForShareByIdIn(any());

        BaseRecordsRequest request = request(week(2).getId(), Track.ENGINEERING, create(minsu, Status.PRESENT));

        assertError(() -> service.save(request, adminId), ErrorCode.CONCURRENT_REQUEST_CONFLICT);
        assertThat(sessionCount()).isZero();
    }

    @Test
    @DisplayName("TC-021 record_id·version 필드를 둘 다 빼면 새 칸으로 보지 않고 그 칸만 INVALID(INVALID_INPUT_VALUE)다. "
            + "기록이 없던 칸도 만들지 않고, 기록이 있던 칸도 바꾸지 않는다. 다른 칸은 저장한다")
    void missingRecordIdAndVersion() {
        MemberEnrollment jihun = base("박지훈", Track.ENGINEERING, null);
        MemberEnrollment seoyeon = base("이서연", Track.ENGINEERING, null);
        Long weekId = week(2).getId();
        BaseSheetResponse.Record saved = only(save(request(weekId, Track.ENGINEERING, create(seoyeon, Status.LATE))))
                .record();

        BaseRecordsResponse response = save(request(weekId, Track.ENGINEERING,
                without(create(minsu, Status.PRESENT), "recordId", "version"),
                without(cell(seoyeon.getId(), Status.PRESENT, null, null, REASON), "recordId", "version"),
                create(jihun, Status.PRESENT)));

        assertThat(response.results()).extracting(BaseRecordsResponse.Result::result)
                .containsExactly(Result.INVALID, Result.INVALID, Result.CREATED);
        assertThat(response.results().get(0).errorCode()).isEqualTo("INVALID_INPUT_VALUE");
        assertThat(response.results().get(0).record()).isNull();
        assertThat(response.results().get(1).errorCode()).isEqualTo("INVALID_INPUT_VALUE");
        assertThat(count("SELECT COUNT(*) FROM attendance_record WHERE enrollment_id = ?", minsu.getId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM attendance_record WHERE id = ? AND status = 'LATE' AND version = ?",
                saved.recordId(), saved.version())).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-022 record_id·version 중 하나만 빼도 그 칸만 INVALID(INVALID_INPUT_VALUE)다. 남은 하나가 null이어도, "
            + "기존 기록과 맞는 값이어도 같다")
    void missingRecordIdOrVersion() {
        MemberEnrollment jihun = base("박지훈", Track.ENGINEERING, null);
        MemberEnrollment seoyeon = base("이서연", Track.ENGINEERING, null);
        MemberEnrollment hana = base("정하나", Track.ENGINEERING, null);
        Long weekId = week(2).getId();
        BaseSheetResponse.Record late = only(save(request(weekId, Track.ENGINEERING, create(seoyeon, Status.LATE))))
                .record();
        BaseSheetResponse.Record hanaLate = only(save(request(weekId, Track.ENGINEERING, create(hana, Status.LATE))))
                .record();

        BaseRecordsResponse response = save(request(weekId, Track.ENGINEERING,
                without(create(minsu, Status.PRESENT), "recordId"),
                without(create(jihun, Status.PRESENT), "version"),
                without(cell(seoyeon.getId(), Status.PRESENT, late.recordId(), late.version(), REASON), "version"),
                without(cell(hana.getId(), Status.PRESENT, hanaLate.recordId(), hanaLate.version(), REASON),
                        "recordId")));

        assertThat(response.results()).extracting(BaseRecordsResponse.Result::result).containsOnly(Result.INVALID);
        assertThat(response.results()).extracting(BaseRecordsResponse.Result::errorCode)
                .containsOnly("INVALID_INPUT_VALUE");
        assertThat(count("SELECT COUNT(*) FROM attendance_record WHERE enrollment_id IN (?, ?)", minsu.getId(),
                jihun.getId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM attendance_record WHERE id IN (?, ?) AND status = 'LATE'"
                + " AND version = 0", late.recordId(), hanaLate.recordId())).isEqualTo(2);
    }

    @Test
    @DisplayName("TC-023 휴동 회원의 셀은 새 입력도 기존 기록 정정도 INVALID(INVALID_INPUT_VALUE)이고 기록은 그대로다. 병행을 포기한 "
            + "회원과 나머지 셀은 저장한다. 휴동을 풀면 다시 입력할 수 있다")
    void onLeaveMember() {
        BaseSheetResponse.Record recorded = only(save(request(week(2).getId(), Track.ENGINEERING,
                create(minsu, Status.LATE)))).record();
        MemberEnrollment quit = base("이서연", Track.VISUALIZATION, Track.ENGINEERING);
        fx.quitParallel(quit, LocalDate.of(2026, 7, 6), MemberEnrollment.ParallelQuitType.GIVE_UP);
        fx.setOnLeave(minsu, true);

        BaseRecordsResponse corrected = save(request(week(2).getId(), Track.ENGINEERING,
                cell(minsu.getId(), Status.PRESENT, recorded.recordId(), recorded.version(), REASON),
                create(quit, Status.PRESENT)));
        assertThat(corrected.results()).extracting(BaseRecordsResponse.Result::result,
                        BaseRecordsResponse.Result::errorCode)
                .containsExactly(tuple(Result.INVALID, "INVALID_INPUT_VALUE"), tuple(Result.CREATED, null));
        assertThat(count("SELECT COUNT(*) FROM attendance_record WHERE id = ? AND status = 'LATE'",
                recorded.recordId())).isEqualTo(1);
        assertThat(corrected.summary().recordedCount()).isEqualTo(2);
        assertThat(only(save(request(week(3).getId(), Track.ENGINEERING, create(minsu, Status.PRESENT)))).result())
                .isEqualTo(Result.INVALID);

        fx.setOnLeave(minsu, false);
        assertThat(only(save(request(week(3).getId(), Track.ENGINEERING, create(minsu, Status.PRESENT)))).result())
                .isEqualTo(Result.CREATED);
    }
}
