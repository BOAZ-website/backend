package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyRoundsResponse;
import com.boaz.backend.domain.attendance.dto.response.StudySheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceRecordHistory;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;

import static com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status.ABSENT_STUDY;
import static com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status.PRESENT;
import static org.assertj.core.api.Assertions.assertThat;

/** 스터디 출결표(ATT-48)와 회차 목록(ATT-49) 조회. 판정 규칙은 {@link StudyBoardTest}가 본다. */
@DisplayName("스터디 출결 조회")
class StudySheetQueryServiceTest extends StudyServiceTestBase {

    @Autowired StudySheetQueryService service;

    private StudySheetResponse sheet(ActivityGroup study) {
        flushAndClear();
        return service.getSheet(study.getId());
    }

    @Nested
    @DisplayName("ATT-49 회차 목록 조회")
    class Rounds {

        @Test
        @DisplayName("TC-001 계획 회차 전체를 준다. 승인 회차는 회차 행 진행일, 승인 대기는 제출 진행일, 모르는 회차는 null이고 미제출의 "
                + "제출 값은 모두 null이다")
        void rounds() {
            StudyRound first = fx.studyRound(general, 1, LocalDate.of(2026, 7, 22));
            AttendanceSubmission confirmed = fx.studySubmission(general, s.week(3), 1, LocalDate.of(2026, 7, 22),
                    AttendanceSubmission.Status.CONFIRMED, jihun);
            AttendanceSubmission pending = fx.studySubmission(general, s.week(4), 2, LocalDate.of(2026, 7, 31),
                    AttendanceSubmission.Status.PENDING, jihun);
            clock.setToday(LocalDate.of(2026, 8, 4));
            flushAndClear();

            StudyRoundsResponse result = service.getRounds(general.getId());

            assertThat(result.studyKind()).isEqualTo(ActivityGroup.StudyKind.GENERAL);
            assertThat(result.periodType()).isEqualTo(SeasonPeriod.Type.VACATION);
            assertThat(result.summary()).isEqualTo(new StudyRoundsResponse.Summary(10, 1));
            assertThat(result.rounds()).hasSize(10).startsWith(
                    new StudyRoundsResponse.Round(1, first.getId(), LocalDate.of(2026, 7, 22),
                            new StudyRoundsResponse.RoundWeek(s.week(3).getId(), 3, 1), true, StudyDisplayStatus.CONFIRMED,
                            new StudyRoundsResponse.RoundSubmission(confirmed.getId(),
                                    AttendanceSubmission.Status.CONFIRMED, confirmed.getVersion())),
                    new StudyRoundsResponse.Round(2, null, LocalDate.of(2026, 7, 31),
                            new StudyRoundsResponse.RoundWeek(s.week(4).getId(), 4, 2), true, StudyDisplayStatus.PENDING,
                            new StudyRoundsResponse.RoundSubmission(pending.getId(),
                                    AttendanceSubmission.Status.PENDING, pending.getVersion())),
                    new StudyRoundsResponse.Round(3, null, null, null, false, StudyDisplayStatus.PLANNED,
                            new StudyRoundsResponse.RoundSubmission(null, null, null)));
        }

        @Test
        @DisplayName("TC-002 [예외] 없는 그룹·삭제한 그룹 404 GROUP_NOT_FOUND, ADV 팀 400 INVALID_INPUT_VALUE. 출결표도 같다")
        void rejected() {
            ActivityGroup team = fx.advTeam(season, "ADV 1팀");
            em.getEntityManager().createQuery("UPDATE ActivityGroup g SET g.deletedAt = CURRENT_TIMESTAMP WHERE g.id = :id")
                    .setParameter("id", general.getId()).executeUpdate();
            flushAndClear();

            assertError(() -> service.getRounds(999_999L), ErrorCode.GROUP_NOT_FOUND);
            assertError(() -> service.getRounds(general.getId()), ErrorCode.GROUP_NOT_FOUND);
            assertError(() -> service.getRounds(team.getId()), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.getSheet(general.getId()), ErrorCode.GROUP_NOT_FOUND);
            assertError(() -> service.getSheet(team.getId()), ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    @Nested
    @DisplayName("ATT-48 출결표 조회")
    class Sheet {

        @Test
        @DisplayName("TC-001 멘멘: 그룹·집계·구성원 값, 칸은 구성원 → MENMEN·CHINBA 순이고 마감 뒤 미제출 칸은 ABSENT_STUDY로 계산한다")
        void menmenSheet() {
            StudyRound first = fx.studyRound(menmen, 1, LocalDate.of(2026, 7, 22));
            AttendanceRecord record = fx.studyRecord(menmen, first, StudyRow.MENMEN, jihun, PRESENT);
            fx.studyRecord(menmen, first, StudyRow.MENMEN, seoyeon, ABSENT_STUDY);
            fx.studyRecord(menmen, first, StudyRow.CHINBA, seoyeon, PRESENT);
            clock.setToday(LocalDate.of(2026, 8, 4));

            StudySheetResponse result = sheet(menmen);

            assertThat(result.group()).isEqualTo(new StudySheetResponse.Group(menmen.getId(), "멘멘 1조",
                    ActivityGroup.StudyKind.MENMEN, Track.ENGINEERING, SeasonPeriod.Type.VACATION,
                    new GroupResponse.FirstWeek(s.week(3).getId(), 3), ActivitySeason.Status.ACTIVE));
            assertThat(result.allowedStatuses()).containsExactly(PRESENT, ABSENT_STUDY);
            assertThat(result.summary()).isEqualTo(new StudySheetResponse.Summary(7, 7, 1));
            assertThat(result.members()).extracting(StudySheetResponse.Member::name).containsExactly("박지훈", "이서연");
            StudySheetResponse.Member member = result.members().get(0);
            assertThat(member.studyRows()).containsExactly(StudyRow.MENMEN, StudyRow.CHINBA);
            assertThat(List.of(member.presentCount(), member.absentCount(), member.missingSubmissionCount()))
                    .containsExactly(1, 1, 1);
            assertThat(member.attendanceRate()).isEqualTo(14.29);
            assertThat(member.studyResult()).isEqualTo(StudyResult.FAIL);

            StudySheetResponse.Round one = result.rounds().get(0);
            assertThat(one.displayStatus()).isEqualTo(StudyDisplayStatus.DIRECT_COMPLETED);
            assertThat(one.cells()).extracting(StudySheetResponse.Cell::enrollmentId, StudySheetResponse.Cell::studyRow)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple(jihun.getId(), StudyRow.MENMEN),
                            org.assertj.core.groups.Tuple.tuple(jihun.getId(), StudyRow.CHINBA),
                            org.assertj.core.groups.Tuple.tuple(seoyeon.getId(), StudyRow.MENMEN),
                            org.assertj.core.groups.Tuple.tuple(seoyeon.getId(), StudyRow.CHINBA));
            assertThat(one.cells().get(0).record().recordId()).isEqualTo(record.getId());
            assertThat(one.cells().get(0).effectiveStatus()).isEqualTo(PRESENT);
            assertThat(one.cells().get(1).isMissingSubmission()).isTrue();
            assertThat(one.cells().get(1).sessionId()).isNotNull();

            StudySheetResponse.Round two = result.rounds().get(1);
            assertThat(two.displayStatus()).isEqualTo(StudyDisplayStatus.NOT_SUBMITTED);
            assertThat(two.cells()).allSatisfy(cell -> {
                assertThat(cell.sessionId()).isNull();
                assertThat(cell.record()).isNull();
                assertThat(cell.effectiveStatus()).isEqualTo(ABSENT_STUDY);
                assertThat(cell.isMissingSubmission()).isTrue();
            });
            assertThat(result.rounds().get(2).cells()).allSatisfy(cell -> assertThat(cell.effectiveStatus()).isNull());
        }

        @Test
        @DisplayName("TC-002 can_direct_edit: 미래 회차도 true, 승인 대기 회차·놓일 주차가 없는 멘멘 회차·종료 반기는 false")
        void canDirectEdit() {
            fx.studySubmission(menmen, s.week(3), 1, null, AttendanceSubmission.Status.PENDING, jihun);

            assertThat(sheet(menmen).rounds()).extracting(StudySheetResponse.Round::canDirectEdit)
                    .containsExactly(false, true, true, true, false, false, false);
            assertThat(sheet(general).rounds()).allMatch(StudySheetResponse.Round::canDirectEdit);
            setSeasonStatus(ActivitySeason.Status.ARCHIVED);
            assertThat(sheet(general).rounds()).noneMatch(StudySheetResponse.Round::canDirectEdit);
        }

        @Test
        @DisplayName("TC-003 칸의 사유는 가장 최근 이력의 사유다. 지운 칸도 주고, 최근 변경에 사유가 없으면 null이다")
        void reasons() {
            StudyRound round = direct(1, LocalDate.of(2026, 7, 21), PRESENT);
            em.flush();
            List<AttendanceRecord> records = em.getEntityManager().createQuery(
                    "SELECT r FROM AttendanceRecord r JOIN AttendanceSession s ON s.id = r.sessionId "
                            + "WHERE s.studyRoundId = :round ORDER BY r.id", AttendanceRecord.class)
                    .setParameter("round", round.getId()).getResultList();
            em.persist(AttendanceRecordHistory.updated(records.get(0), "{}", "{}", "명단 착오", 1L));
            em.persist(AttendanceRecordHistory.deleted(records.get(0), "{}", "잘못 입력", 1L));
            em.persist(AttendanceRecordHistory.updated(records.get(1), "{}", "{}", "오기", 1L));
            em.persist(AttendanceRecordHistory.updated(records.get(1), "{}", "{}", null, 1L));
            em.remove(records.get(0));

            List<StudySheetResponse.Cell> cells = sheet(general).rounds().get(0).cells();
            assertThat(cells.get(0).record()).isNull();
            assertThat(cells.get(0).reason()).isEqualTo("잘못 입력");
            assertThat(cells.get(1).reason()).isNull();
        }

        @Test
        @DisplayName("TC-004 승인 대기 제출은 제출 시각 순으로 제출 계정과 함께 준다. 승인한 제출은 빠진다")
        void pendingSubmissions() {
            fx.studySubmission(general, s.week(3), 1, LocalDate.of(2026, 7, 21), AttendanceSubmission.Status.CONFIRMED,
                    jihun);
            AttendanceSubmission later = fx.studySubmission(general, s.week(3), 2, LocalDate.of(2026, 7, 22),
                    AttendanceSubmission.Status.PENDING, jihun);
            AttendanceSubmission earlier = fx.studySubmission(general, s.week(3), 3, LocalDate.of(2026, 7, 23),
                    AttendanceSubmission.Status.PENDING, jihun);
            Long adminId = fx.admin(fx.member("최관리")).getId();
            updateSubmission(later, "s.submittedAt = {ts '2026-07-25 10:00:00'}, s.submittedBy = " + adminId);
            updateSubmission(earlier, "s.submittedAt = {ts '2026-07-24 10:00:00'}, s.submittedBy = " + adminId);

            List<StudySheetResponse.PendingSubmission> result = sheet(general).pendingSubmissions();

            assertThat(result).extracting(StudySheetResponse.PendingSubmission::submissionId)
                    .containsExactly(earlier.getId(), later.getId());
            assertThat(result.get(0).roundNo()).isEqualTo(3);
            assertThat(result.get(0).submittedBy().name()).isEqualTo("최관리");
            assertThat(result.get(0).submittedAt()).hasToString("2026-07-24T10:00+09:00");
        }
    }
}
