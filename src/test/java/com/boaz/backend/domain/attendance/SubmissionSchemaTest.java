package com.boaz.backend.domain.attendance;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence.EvidenceType;
import com.boaz.backend.domain.attendance.entity.SubmissionItem;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 제출 테이블(V2.5.18~V2.5.20)이 Flyway로 만들어지고 DB 제약이 동작하는지 실제 MySQL에서 확인한다. 컨텍스트가 뜨는 것
 * 자체가 엔티티 매핑 검증이다(Hibernate {@code validate}). 여러 기능이 쓰는 테이블이라 클래스 안에서 TC-001부터 매긴다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("제출·제출 항목·증빙 마이그레이션과 제약")
class SubmissionSchemaTest extends TestcontainersBase {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 8, 1, 21, 10);

    @Autowired TestEntityManager em;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private SeasonPeriod period;
    private SeasonWeek week;
    private ActivityGroup team;
    private MemberEnrollment member;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        period = fx.period(season, SeasonPeriod.Type.VACATION);
        week = fx.week(period, 1);
        team = fx.advTeam(season, "ADV A");
        member = fx.enroll(fx.member("철수"), season);
    }

    private AttendanceSubmission pending() {
        return fx.advSubmission(team, week, AttendanceSubmission.Status.PENDING);
    }

    private static SubmissionItem item(Long submissionId, Long enrollmentId) {
        return SubmissionItem.builder().submissionId(submissionId).slotKey(SubmissionItem.ADV_SLOT_KEY)
                .enrollmentId(enrollmentId).status(AttendanceRecord.Status.APPROVED_ABSENCE).build();
    }

    private static SubmissionEvidence evidence(Long submissionId, EvidenceType type, LocalDateTime replacedAt) {
        return SubmissionEvidence.builder().submissionId(submissionId).evidenceType(type).s3Key("key")
                .contentType("image/png").fileSize(1L).replacedAt(replacedAt).createdAt(NOW).build();
    }

    private int sql(String sql) {
        return em.getEntityManager().createNativeQuery(sql).executeUpdate();
    }

    private void assertViolates(ThrowingCallable call, String constraint) {
        assertThatThrownBy(call).as(constraint).hasStackTraceContaining(constraint);
        em.clear();
    }

    @Test
    @DisplayName("TC-001 submission_key 생성 컬럼: 회차가 없으면 ADV:{그룹}:{주차}, 있으면 STUDY:{그룹}:{회차}. 저장 직후 version은 0이다")
    void submissionKey() {
        ActivityGroup study = fx.generalStudy(period, "SQL 스터디");

        AttendanceSubmission adv = pending();
        AttendanceSubmission round = fx.studySubmission(study, week, 3, LocalDate.of(2026, 7, 8),
                AttendanceSubmission.Status.CONFIRMED, member);

        assertThat(adv.getSubmissionKey()).isEqualTo("ADV:" + team.getId() + ":" + week.getId());
        assertThat(adv.getVersion()).isZero();
        assertThat(round.getSubmissionKey()).isEqualTo("STUDY:" + study.getId() + ":3");
    }

    @Test
    @DisplayName("TC-002 [예외] 같은 팀·주차 ADV 제출 두 건, 주차가 달라도 같은 그룹·회차 스터디 제출 두 건 → uk_submission_key 위반")
    void submissionUnique() {
        ActivityGroup study = fx.generalStudy(period, "SQL 스터디");
        SeasonWeek nextWeek = fx.week(period, 2);
        pending();
        fx.studySubmission(study, week, 1, LocalDate.of(2026, 7, 8), AttendanceSubmission.Status.PENDING, member);

        assertViolates(this::pending, "uk_submission_key");
        assertViolates(() -> fx.studySubmission(study, nextWeek, 1, LocalDate.of(2026, 7, 15),
                AttendanceSubmission.Status.PENDING, member), "uk_submission_key");
    }

    @Test
    @DisplayName("TC-003 [예외] 없는 그룹·주차, 정하지 않은 제출 상태 → fk_submission_group, fk_submission_week, ck_submission_status 위반")
    void submissionReferences() {
        String insert = "INSERT INTO attendance_submission (group_id, week_id, status) VALUES (%d, %d, '%s')";

        assertViolates(() -> sql(insert.formatted(999_999L, week.getId(), "PENDING")), "fk_submission_group");
        assertViolates(() -> sql(insert.formatted(team.getId(), 999_999L, "PENDING")), "fk_submission_week");
        assertViolates(() -> sql(insert.formatted(team.getId(), week.getId(), "REJECTED")), "ck_submission_status");
    }

    @Test
    @DisplayName("TC-004 [예외] 한 제출의 같은 칸에 같은 회원 두 번 → uk_submission_item_slot_enrollment 위반, 정하지 않은 출결 상태 → "
            + "ck_submission_item_status 위반")
    void itemConstraints() {
        Long submissionId = pending().getId();
        em.persistAndFlush(item(submissionId, member.getId()));

        assertViolates(() -> em.persistAndFlush(item(submissionId, member.getId())),
                "uk_submission_item_slot_enrollment");
        assertViolates(() -> sql("UPDATE submission_item SET status = 'UNKNOWN' WHERE submission_id = " + submissionId),
                "ck_submission_item_status");
    }

    @Test
    @DisplayName("TC-005 제출마다 종류별 현재 증빙은 하나다. 교체한(replaced_at 있음) 증빙은 여러 개 남고, 사진과 PDF는 따로 센다. "
            + "[예외] 같은 종류의 현재 증빙 두 개 → uk_submission_evidence_current 위반")
    void currentEvidenceUnique() {
        Long submissionId = pending().getId();
        em.persistAndFlush(evidence(submissionId, EvidenceType.PHOTO, NOW));
        em.persistAndFlush(evidence(submissionId, EvidenceType.PHOTO, NOW.plusDays(1)));
        SubmissionEvidence photo = em.persistFlushFind(evidence(submissionId, EvidenceType.PHOTO, null));
        em.persistAndFlush(evidence(submissionId, EvidenceType.PDF, null));

        assertThat(photo.getCurrentEvidenceType()).isEqualTo(EvidenceType.PHOTO);
        assertViolates(() -> em.persistAndFlush(evidence(submissionId, EvidenceType.PHOTO, null)),
                "uk_submission_evidence_current");
    }

    @Test
    @DisplayName("TC-006 [예외] 같은 그룹·회차의 회차 행 두 개, 없는 그룹의 회차 → uk_study_round_group_round, fk_study_round_group 위반. "
            + "진행일은 비워 둘 수 있고 다른 그룹은 같은 번호를 쓴다")
    void studyRoundConstraints() {
        ActivityGroup study = fx.generalStudy(period, "SQL 스터디");
        fx.studyRound(study, 1, null);
        fx.studyRound(fx.generalStudy(period, "통계 스터디"), 1, null);

        assertViolates(() -> fx.studyRound(study, 1, LocalDate.of(2026, 7, 8)), "uk_study_round_group_round");
        assertViolates(() -> sql("INSERT INTO study_round (group_id, round_no) VALUES (999999, 1)"),
                "fk_study_round_group");
    }
}
