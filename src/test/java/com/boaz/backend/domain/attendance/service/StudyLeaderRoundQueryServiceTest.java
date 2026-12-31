package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.AdvLeaderWeekResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyLeaderRoundResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DisplayName("ATT-70 HOST 스터디 회차 입력 화면 조회")
class StudyLeaderRoundQueryServiceTest extends StudyServiceTestBase {

    private static final LocalDate JULY_22 = LocalDate.of(2026, 7, 22);

    @Autowired StudyLeaderRoundQueryService service;

    private StudyLeaderRoundResponse round(ActivityGroup group, int roundNo) {
        flushAndClear();
        return service.getRound(jihunAdmin, permissionsOf(jihunAdmin), group.getId(), roundNo);
    }

    @Test
    @DisplayName("TC-001 진행일을 모르는 일반 스터디 회차는 이번 주와 오늘을 준다. 추천 회차와 구성원별 누적 출석 횟수도 준다")
    void unknownDate() {
        direct(1, JULY_22, Status.ABSENT_STUDY);

        StudyLeaderRoundResponse response = round(general, 2);

        assertThat(response.group()).isEqualTo(new StudyLeaderRoundResponse.Group(general.getId(), "SQL 스터디",
                ActivityGroup.StudyKind.GENERAL, 10));
        assertThat(response.suggestedRoundNo()).isEqualTo(2);
        assertThat(response.week()).isEqualTo(new StudyLeaderRoundResponse.Week(s.week(4).getId(), 4, 2, 4,
                LocalDate.of(2026, 7, 27), LocalDate.of(2026, 8, 2), false));
        assertThat(response.suggestedHeldOn()).isEqualTo(LocalDate.of(2026, 8, 1));
        assertThat(response.displayStatus()).isEqualTo(StudyDisplayStatus.PLANNED);
        assertThat(response.isClosed()).isFalse();
        assertThat(response.canSubmit()).isTrue();
        assertThat(response.pdfRequired()).isFalse();
        assertThat(response.submission()).isEqualTo(new AdvLeaderWeekResponse.Submission(null, null, null, null, null));
        assertThat(response.evidences()).isEqualTo(new AdvLeaderWeekResponse.Evidences(null, null));
        assertThat(response.members()).extracting(StudyLeaderRoundResponse.Member::enrollmentId,
                        StudyLeaderRoundResponse.Member::studyRows, StudyLeaderRoundResponse.Member::items,
                        StudyLeaderRoundResponse.Member::presentCount)
                .containsExactly(tuple(jihun.getId(), List.of(StudyRow.GENERAL), List.of(), 0),
                        tuple(seoyeon.getId(), List.of(StudyRow.GENERAL), List.of(), 1));
    }

    @Test
    @DisplayName("TC-002 낸 회차는 제출한 진행일의 주차, 항목, 현재 증빙, 지각 여부를 준다")
    void submitted() {
        AttendanceSubmission submission =
                fx.studySubmission(general, s.week(3), 1, JULY_22, AttendanceSubmission.Status.PENDING, seoyeon);
        em.persistAndFlush(SubmissionEvidence.builder().submissionId(submission.getId())
                .evidenceType(SubmissionEvidence.EvidenceType.PHOTO).s3Key("study/1/1/a.png").contentType("image/png")
                .fileSize(10L).createdAt(LocalDateTime.of(2026, 8, 1, 21, 10)).build());

        StudyLeaderRoundResponse response = round(general, 1);

        assertThat(response.week().weekNo()).isEqualTo(3);
        assertThat(response.suggestedHeldOn()).isEqualTo(JULY_22);
        assertThat(response.displayStatus()).isEqualTo(StudyDisplayStatus.PENDING);
        assertThat(response.isClosed()).isTrue();
        assertThat(response.canSubmit()).isTrue();
        assertThat(response.submission()).isEqualTo(new AdvLeaderWeekResponse.Submission(submission.getId(),
                AttendanceSubmission.Status.PENDING, 0L, OffsetDateTime.parse("2026-08-01T21:10:00+09:00"), true));
        assertThat(response.members()).extracting(StudyLeaderRoundResponse.Member::items).containsExactly(List.of(),
                List.of(new StudyLeaderRoundResponse.Item(StudyRow.GENERAL, Status.PRESENT)));
        assertThat(response.evidences().photo().url()).isEqualTo("https://s3.example.com/study/1/1/a.png");
        assertThat(response.evidences().pdf()).isNull();
    }

    @Test
    @DisplayName("TC-003 이미 공식 인정된 회차(승인, 직접 입력 완료)도 정정 제출할 수 있다")
    void official() {
        fx.studySubmission(general, s.week(3), 1, JULY_22, AttendanceSubmission.Status.CONFIRMED, seoyeon);
        direct(2, LocalDate.of(2026, 7, 23), Status.PRESENT);

        assertThat(round(general, 1)).extracting(StudyLeaderRoundResponse::displayStatus,
                StudyLeaderRoundResponse::canSubmit).containsExactly(StudyDisplayStatus.CONFIRMED, true);
        assertThat(round(general, 2)).extracting(StudyLeaderRoundResponse::displayStatus,
                StudyLeaderRoundResponse::canSubmit).containsExactly(StudyDisplayStatus.DIRECT_COMPLETED, true);
    }

    @Test
    @DisplayName("TC-004 멘멘은 순번 주차와 활동 요일의 날짜를 준다. 미래 회차 WEEK_NOT_STARTED, 놓일 주차가 없으면 주차 null과 "
            + "ROUND_WEEK_NOT_ASSIGNED, 낸 회차의 주차가 휴강이면 SEASON_WEEK_VOIDED다. PDF는 마지막 회차만 선택이다")
    void menmen() {
        StudyLeaderRoundResponse second = round(menmen, 2);
        assertThat(second.week().weekNo()).isEqualTo(4);
        assertThat(second.suggestedHeldOn()).isEqualTo(LocalDate.of(2026, 7, 29));
        assertThat(second.canSubmit()).isTrue();
        assertThat(second.pdfRequired()).isTrue();
        assertThat(second.members().getFirst().studyRows()).containsExactly(StudyRow.MENMEN, StudyRow.CHINBA);

        assertThat(round(menmen, 3).blockedReason()).isEqualTo("WEEK_NOT_STARTED");

        StudyLeaderRoundResponse last = round(menmen, 7);
        assertThat(last.week()).isNull();
        assertThat(last.suggestedHeldOn()).isNull();
        assertThat(last.isClosed()).isFalse();
        assertThat(last.canSubmit()).isFalse();
        assertThat(last.blockedReason()).isEqualTo("ROUND_WEEK_NOT_ASSIGNED");
        assertThat(last.pdfRequired()).isFalse();

        clock.setToday(LocalDate.of(2026, 8, 5));
        fx.studySubmission(menmen, s.week(5), 3, null, AttendanceSubmission.Status.PENDING, seoyeon);
        StudyLeaderRoundResponse voided = round(menmen, 3);
        assertThat(voided.week().isVoid()).isTrue();
        assertThat(voided.week().activityWeekNo()).isNull();
        assertThat(voided.blockedReason()).isEqualTo("SEASON_WEEK_VOIDED");
    }

    @Test
    @DisplayName("TC-005 기간 사이 빈 주에 진행일을 모르는 일반 스터디 회차를 열면 주차와 추천 진행일이 null이고 제출은 막지 않는다")
    void gapWeek() {
        clock.setToday(LocalDate.of(2026, 8, 26));

        StudyLeaderRoundResponse response = round(general, 1);

        assertThat(response.week()).isNull();
        assertThat(response.suggestedHeldOn()).isNull();
        assertThat(response.isClosed()).isFalse();
        assertThat(response.canSubmit()).isTrue();
    }

    @Test
    @DisplayName("TC-007 공식 진행일이 있는 회차에 다른 날짜의 정정 제출이 승인 대기면, 제출한 진행일과 그 주차를 준다. 승인되면 공식 "
            + "진행일을 준다")
    void pendingCorrection() {
        StudyRound official = direct(1, JULY_22, Status.PRESENT);
        AttendanceSubmission submission = fx.studySubmission(general, s.week(4), 1, LocalDate.of(2026, 7, 29),
                AttendanceSubmission.Status.PENDING, seoyeon);

        StudyLeaderRoundResponse response = round(general, 1);

        assertThat(response.suggestedHeldOn()).isEqualTo(LocalDate.of(2026, 7, 29));
        assertThat(response.week().weekNo()).isEqualTo(4);
        assertThat(response.isClosed()).isFalse();
        assertThat(response.canSubmit()).isTrue();

        em.getEntityManager().createQuery("UPDATE AttendanceSubmission a SET a.status = :status WHERE a.id = :id")
                .setParameter("status", AttendanceSubmission.Status.CONFIRMED).setParameter("id", submission.getId())
                .executeUpdate();
        response = round(general, 1);
        assertThat(response.suggestedHeldOn()).isEqualTo(official.getHeldOn());
        assertThat(response.week().weekNo()).isEqualTo(3);
    }

    @Test
    @DisplayName("TC-006 [예외] 회차 범위 밖 400. 남의 스터디·없는 그룹·담당 ADV 팀·진행 중이 아닌 반기는 모두 403 ACCESS_DENIED")
    void rejected() {
        assertError(() -> round(general, 0), ErrorCode.INVALID_INPUT_VALUE);
        assertError(() -> round(general, 11), ErrorCode.INVALID_INPUT_VALUE);

        ActivityGroup others = fx.generalStudy(s.period(SeasonPeriod.Type.VACATION), "다른 스터디");
        fx.assignLeader(others, seoyeon);
        ActivityGroup team = fx.advTeam(season, "ADV 1팀");
        fx.assignLeader(team, jihun);
        assertError(() -> round(others, 1), ErrorCode.ACCESS_DENIED);
        assertError(() -> round(team, 1), ErrorCode.ACCESS_DENIED);
        assertError(() -> service.getRound(jihunAdmin, permissionsOf(jihunAdmin), 999_999L, 1),
                ErrorCode.ACCESS_DENIED);

        setSeasonStatus(ActivitySeason.Status.ARCHIVED);
        assertError(() -> round(general, 1), ErrorCode.ACCESS_DENIED);
    }

    @Test
    @DisplayName("TC-008 공식 진행일이 미래 주차인 회차에 이번 주 날짜로 낸 정정 제출이 승인 대기면, 제출한 주차로 보아 다시 낼 수 있다")
    void pendingCorrectionOfFutureRound() {
        direct(1, LocalDate.of(2026, 8, 12), Status.PRESENT);
        assertThat(round(general, 1).blockedReason()).isEqualTo("WEEK_NOT_STARTED");
        fx.studySubmission(general, s.week(4), 1, LocalDate.of(2026, 7, 29), AttendanceSubmission.Status.PENDING,
                seoyeon);

        StudyLeaderRoundResponse response = round(general, 1);

        assertThat(response.week().weekNo()).isEqualTo(4);
        assertThat(response.canSubmit()).isTrue();
        assertThat(response.blockedReason()).isNull();
    }

    @Test
    @DisplayName("TC-009 [예외] 그룹장이어도 스터디 담당 그룹 조회 권한이 없으면 403. 그 권한이 있어도 해임됐거나 스터디가 삭제됐거나 반기가 "
            + "진행 중이 아니면 403 ACCESS_DENIED")
    void ownGroupOnly() {
        Set<Permission> read = Set.of(Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ);
        flushAndClear();
        assertThat(service.getRound(jihunAdmin, read, general.getId(), 1).roundNo()).isEqualTo(1);

        Set<Permission> others = EnumSet.complementOf(EnumSet.of(Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ));
        assertError(() -> service.getRound(jihunAdmin, others, general.getId(), 1), ErrorCode.ACCESS_DENIED);

        setSeasonStatus(ActivitySeason.Status.DRAFT);
        assertError(() -> service.getRound(jihunAdmin, read, general.getId(), 1), ErrorCode.ACCESS_DENIED);
        setSeasonStatus(ActivitySeason.Status.ACTIVE);
        deleteGroup(general);
        assertError(() -> service.getRound(jihunAdmin, read, general.getId(), 1), ErrorCode.ACCESS_DENIED);
        revokeLeader(menmen);
        assertError(() -> service.getRound(jihunAdmin, read, menmen.getId(), 1), ErrorCode.ACCESS_DENIED);
    }
}
