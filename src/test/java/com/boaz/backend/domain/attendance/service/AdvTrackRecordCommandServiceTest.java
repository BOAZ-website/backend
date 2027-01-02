package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.request.AdvTrackRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvTrackRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceRecordHistory;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ADV 부문 출결 입력(ATT-86). 실제 MySQL로 확인한다. 셀 판정의 세부(사유 글자 수 등)는 {@code AttendanceRecordServiceTest}가 보고,
 * 여기서는 요청 전체 검사, 부문 출석부 생성, 부문 명단 판정, 팀·제출과 무관함을 본다.
 *
 * <p>반기 26-2: 방학 2026-07-06~08-23(1~7주차), 학기 08-31~12-13(8~22주차), 휴강 2주차. ADV 시작은 1주차, 팀장 입력 시작은 ADV
 * 3주차(공통 4주차), 오늘은 2026-07-14(2주차).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AdvTrackRecordCommandService.class, SeasonWriteGuard.class, SeasonQueryService.class,
        AttendanceRecordService.class, AttendanceSessionService.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("ATT-86 ADV 부문 출결 입력")
class AdvTrackRecordCommandServiceTest extends TestcontainersBase {

    private static final String REASON = "대면 지각으로 확인";

    @Autowired TestEntityManager em;
    @Autowired AdvTrackRecordCommandService service;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule s;
    private MemberEnrollment seoyeon;
    private MemberEnrollment jihun;
    private Long adminId;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        clock.setToday(LocalDate.of(2026, 7, 14));
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        updateSeason("advLeaderEntryFromWeekNo", 3);
        s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 2);
        seoyeon = enroll("이서연", Track.ENGINEERING, SeasonRole.ADV, null);
        jihun = enroll("박지훈", Track.ENGINEERING, SeasonRole.ADV, null);
        adminId = fx.admin(fx.member("운영진")).getId();
    }

    private MemberEnrollment enroll(String name, Track track, SeasonRole role, Track parallel) {
        return fx.enroll(fx.member(name, null, 27, track, Member.Status.ACTIVE), season, role, parallel);
    }

    private void updateSeason(String field, Object value) {
        em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s." + field + " = :v WHERE s.id = :id")
                .setParameter("v", value).setParameter("id", season.getId()).executeUpdate();
        em.clear();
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

    private AdvTrackRecordsResponse save(int weekNo, BaseRecordsRequest.Cell... cells) {
        return save(s.week(weekNo).getId(), Track.ENGINEERING, cells);
    }

    private AdvTrackRecordsResponse save(Long weekId, Track track, BaseRecordsRequest.Cell... cells) {
        AdvTrackRecordsRequest request = new AdvTrackRecordsRequest();
        ReflectionTestUtils.setField(request, "weekId", weekId);
        ReflectionTestUtils.setField(request, "track", track);
        ReflectionTestUtils.setField(request, "cells", Arrays.asList(cells));
        AdvTrackRecordsResponse response = service.save(request, adminId);
        em.flush();
        em.clear();
        return response;
    }

    private long count(String entity) {
        return em.getEntityManager().createQuery("SELECT COUNT(x) FROM " + entity + " x", Long.class)
                .getSingleResult();
    }

    /** 이력에는 FK가 없어 커밋하는 다른 테스트가 남긴 행이 있을 수 있다. 전체가 아니라 기록 하나의 이력만 센다. */
    private long createHistoryCount(Long recordId) {
        return em.getEntityManager().createQuery("SELECT COUNT(h) FROM AttendanceRecordHistory h"
                        + " WHERE h.recordId = :id AND h.action = :action", Long.class)
                .setParameter("id", recordId).setParameter("action", AttendanceRecordHistory.Action.CREATE)
                .getSingleResult();
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    @DisplayName("TC-001 팀이 없는 회원의 빈 칸에 입력하면 팀 정보가 없는 부문 출석부를 만들고 CREATED, source=DIRECT를 준다. 응답은 저장 뒤 "
            + "명단 기준 집계다. 제출은 만들지 않는다")
    void create() {
        AdvTrackRecordsResponse response = save(1, create(seoyeon, Status.PRESENT), create(jihun, Status.REMOTE));

        AttendanceSession session = em.getEntityManager()
                .createQuery("SELECT x FROM AttendanceSession x", AttendanceSession.class).getSingleResult();
        assertThat(session.getSessionKey()).isEqualTo("ADV:" + s.week(1).getId() + ":ENGINEERING");
        assertThat(session).extracting(AttendanceSession::getActivityType, AttendanceSession::getGroupId,
                        AttendanceSession::getTrack, AttendanceSession::getHeldOn)
                .containsExactly(AttendanceSession.ActivityType.ADV, null, Track.ENGINEERING, null);
        assertThat(response.summary()).isEqualTo(new BaseSheetResponse.Summary(2, 2, 0, List.of(
                new BaseSheetResponse.StatusCount(Status.PRESENT, 1),
                new BaseSheetResponse.StatusCount(Status.REMOTE, 1))));
        assertThat(response.results()).extracting(BaseRecordsResponse.Result::enrollmentId)
                .containsExactly(seoyeon.getId(), jihun.getId());
        assertThat(response.results()).allSatisfy(r -> {
            assertThat(r.result()).isEqualTo(Result.CREATED);
            assertThat(r.record().source()).isEqualTo(AttendanceRecord.Source.DIRECT);
            assertThat(createHistoryCount(r.record().recordId())).isEqualTo(1);
        });
        assertThat(count("AttendanceSubmission")).isZero();
    }

    @Test
    @DisplayName("TC-002 정정은 사유가 있어야 UPDATED·DELETED이고 없으면 그 칸만 INVALID다. version이 다르면 그 칸만 CONFLICT와 최신 기록을 "
            + "준다. 있는 출석부를 다시 쓴다")
    void correct() {
        MemberEnrollment haneul = enroll("정하늘", Track.ENGINEERING, SeasonRole.ADV, null);
        MemberEnrollment yujin = enroll("최유진", Track.ENGINEERING, SeasonRole.ADV, null);
        AttendanceRecord updated = fx.advTrackRecord(Track.ENGINEERING, s.week(1), seoyeon, Status.REMOTE);
        AttendanceRecord deleted = fx.advTrackRecord(Track.ENGINEERING, s.week(1), jihun, Status.PRESENT);
        AttendanceRecord noReason = fx.advTrackRecord(Track.ENGINEERING, s.week(1), haneul, Status.PRESENT);
        AttendanceRecord stale = fx.advTrackRecord(Track.ENGINEERING, s.week(1), yujin, Status.PRESENT);

        AdvTrackRecordsResponse response = save(1, cell(seoyeon.getId(), Status.LATE, updated.getId(), 0L, REASON),
                cell(jihun.getId(), null, deleted.getId(), 0L, REASON),
                cell(haneul.getId(), Status.LATE, noReason.getId(), 0L, null),
                cell(yujin.getId(), Status.LATE, stale.getId(), 5L, REASON));

        assertThat(response.results()).extracting(BaseRecordsResponse.Result::result)
                .containsExactly(Result.UPDATED, Result.DELETED, Result.INVALID, Result.CONFLICT);
        assertThat(response.results().get(3).record().status()).isEqualTo(Status.PRESENT);
        assertThat(response.summary().recordedCount()).isEqualTo(3);
        assertThat(count("AttendanceSession")).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-003 명단 밖 등록(다른 부문, BASE, 취소, 다른 반기, 없는 id)과 휴동 회원, ADV에 없는 상태의 셀만 INVALID다. 다른 칸은 저장한다")
    void invalidCells() {
        MemberEnrollment otherTrack = enroll("강다은", Track.ANALYSIS, SeasonRole.ADV, null);
        MemberEnrollment base = enroll("임도윤", Track.ENGINEERING, SeasonRole.BASE, null);
        MemberEnrollment cancelled = enroll("송하린", Track.ENGINEERING, SeasonRole.ADV, null);
        fx.cancel(cancelled);
        MemberEnrollment otherSeason = fx.enroll(fx.member("오세훈"),
                fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT));
        MemberEnrollment onLeave = enroll("한지민", Track.ENGINEERING, SeasonRole.ADV, null);
        fx.setOnLeave(onLeave, true);

        AdvTrackRecordsResponse response = save(1, create(otherTrack, Status.PRESENT), create(base, Status.PRESENT),
                create(cancelled, Status.PRESENT), create(otherSeason, Status.PRESENT),
                cell(999_999L, Status.PRESENT, null, null, null), create(onLeave, Status.PRESENT),
                create(jihun, Status.ABSENT_STUDY), create(seoyeon, Status.PRESENT));

        assertThat(response.results().subList(0, 7)).allSatisfy(r -> {
            assertThat(r.result()).isEqualTo(Result.INVALID);
            assertThat(r.errorCode()).isEqualTo("INVALID_INPUT_VALUE");
        });
        assertThat(response.results().get(7).result()).isEqualTo(Result.CREATED);
        assertThat(count("AttendanceRecord")).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-004 병행 회원은 같은 주차에 본래 부문과 병행 부문에 따로 입력하고 출석부도 따로 생긴다")
    void parallelMember() {
        MemberEnrollment both = enroll("강다은", Track.ANALYSIS, SeasonRole.ADV, Track.ENGINEERING);

        assertThat(save(s.week(1).getId(), Track.ANALYSIS, create(both, Status.PRESENT)).results().get(0).result())
                .isEqualTo(Result.CREATED);
        assertThat(save(s.week(1).getId(), Track.ENGINEERING, create(both, Status.LATE)).results().get(0).result())
                .isEqualTo(Result.CREATED);
        assertThat(count("AttendanceSession")).isEqualTo(2);
        assertThat(count("AttendanceRecord")).isEqualTo(2);
    }

    @Test
    @DisplayName("TC-005 휴강·미래·마감된 부문 입력 주차에도 입력한다. 팀이 있거나 그 팀의 승인 대기 제출이 있어도 막지 않는다")
    void allowedWeeks() {
        ActivityGroup team = fx.advTeam(season, "ADV 1팀");
        fx.addMember(team, seoyeon);
        fx.advSubmission(team, s.week(3), AttendanceSubmission.Status.PENDING, seoyeon);

        for (int weekNo : List.of(1, 2, 3)) {
            assertThat(save(weekNo, create(seoyeon, Status.PRESENT)).results()).as("%d주차", weekNo)
                    .singleElement().extracting(BaseRecordsResponse.Result::result).isEqualTo(Result.CREATED);
        }

        updateSeason("advLeaderEntryFromWeekNo", null);
        assertThat(save(22, create(seoyeon, Status.PRESENT)).results().get(0).result()).isEqualTo(Result.CREATED);
    }

    @Test
    @DisplayName("TC-006 [예외] 409 순서는 SEASON_ARCHIVED → SEASON_NOT_ACTIVE → ADV_TEAM_ENTRY_WEEK이고 출석부를 만들지 않는다")
    void conflict() {
        assertThatThrownBy(() -> save(4, create(seoyeon, Status.PRESENT)))
                .isInstanceOfSatisfying(CustomException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ADV_TEAM_ENTRY_WEEK);
                    assertThat(e.getMessage()).isEqualTo("이 주차는 팀 화면에서 입력합니다.");
                });
        updateSeason("status", ActivitySeason.Status.DRAFT);
        assertError(() -> save(4, create(seoyeon, Status.PRESENT)), ErrorCode.SEASON_NOT_ACTIVE);
        updateSeason("status", ActivitySeason.Status.ARCHIVED);
        assertError(() -> save(1, create(seoyeon, Status.PRESENT)), ErrorCode.SEASON_ARCHIVED);
        assertThat(count("AttendanceSession")).isZero();
    }

    @Test
    @DisplayName("TC-007 [예외] track=ALL → 400 INVALID_TRACK_SELECTION, 셀 없음·같은 등록 두 번 → 400 INVALID_INPUT_VALUE, 없는 주차 → 404 "
            + "WEEK_NOT_FOUND. 이 순서로 본다")
    void badRequest() {
        assertError(() -> save(999_999L, Track.ALL), ErrorCode.INVALID_TRACK_SELECTION);
        assertError(() -> save(999_999L, Track.ENGINEERING), ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> save(999_999L, Track.ENGINEERING, create(seoyeon, Status.PRESENT),
                create(seoyeon, Status.LATE)), ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> save(999_999L, Track.ENGINEERING, create(seoyeon, Status.PRESENT)),
                ErrorCode.WEEK_NOT_FOUND);
    }
}
