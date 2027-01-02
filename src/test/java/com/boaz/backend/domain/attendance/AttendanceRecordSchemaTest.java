package com.boaz.backend.domain.attendance;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import jakarta.persistence.PersistenceException;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 출결-02(#280) 테이블(V2.5.6~V2.5.8)이 Flyway로 만들어지고 DB 제약이 동작하는지 실제 MySQL에서 확인한다.
 * 컨텍스트가 뜨는 것 자체가 엔티티 매핑 검증이다(Hibernate {@code validate}). TC 번호는
 * {@code AttendanceRecordServiceTest}에 이어 매긴다.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("출결 기록·출석부·변경 이력 마이그레이션과 제약")
class AttendanceRecordSchemaTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired AttendanceSessionRepository sessionRepository;
    @Autowired AttendanceRecordRepository recordRepository;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private MemberEnrollment enrollment;
    /** 출석부 {@code week_id}에 쓰는 실제 주차 id. */
    private String week;
    /** 출석부 {@code study_round_id}에 쓰는 실제 회차 id. */
    private String round;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        enrollment = fx.enroll(fx.member("철수"), season);
        SeasonPeriod period = fx.period(season, SeasonPeriod.Type.SEMESTER);
        week = fx.week(period, 3).getId().toString();
        round = fx.studyRound(fx.generalStudy(period, "SQL 스터디"), 5, LocalDate.of(2026, 9, 20)).getId().toString();
    }

    private void sql(String sql) {
        em.getEntityManager().createNativeQuery(sql).executeUpdate();
    }

    private Long insertSession(String type, String weekId, String groupId, String eventId, String eventColumnId,
                               String studyRoundId, String track, String studyRow, String heldOn) {
        sessionRepository.insertIfAbsent(season.getId(), type, toLong(weekId), toLong(groupId), toLong(eventId),
                toLong(eventColumnId), toLong(studyRoundId), track, studyRow,
                heldOn == null ? null : LocalDate.parse(heldOn));
        return ((Number) em.getEntityManager()
                .createNativeQuery("SELECT MAX(id) FROM attendance_session").getSingleResult()).longValue();
    }

    private static Long toLong(String value) {
        return value == null ? null : Long.valueOf(value);
    }

    private String keyOf(Long sessionId) {
        return (String) em.getEntityManager()
                .createNativeQuery("SELECT session_key FROM attendance_session WHERE id = " + sessionId)
                .getSingleResult();
    }

    @Test
    @DisplayName("TC-019 session_key 생성 컬럼: BASE:{주차}:{부문}, ADV:{주차}:{팀}(부문 출석부는 ADV:{주차}:{부문}), STUDY:{회차}:{행}, EVENT:{행사}:{열}")
    void sessionKey() {
        ActivityGroup team = fx.advTeam(season, "ADV A");

        Long base = insertSession("BASE", week, null, null, null, null, "ANALYSIS", null, "2026-07-18");
        Long adv = insertSession("ADV", week, team.getId().toString(), null, null, null, null, null, null);
        Long advTrack = insertSession("ADV", week, null, null, null, null, "ANALYSIS", null, null);
        Long study = insertSession("STUDY", null, null, null, null, round, null, "CHINBA", null);
        Long event = insertSession("EVENT", null, null, "8", "9", null, null, null, null);

        assertThat(keyOf(base)).isEqualTo("BASE:" + week + ":ANALYSIS");
        assertThat(keyOf(adv)).isEqualTo("ADV:" + week + ":" + team.getId());
        assertThat(keyOf(advTrack)).isEqualTo("ADV:" + week + ":ANALYSIS");
        assertThat(keyOf(study)).isEqualTo("STUDY:" + round + ":CHINBA");
        assertThat(keyOf(event)).isEqualTo("EVENT:8:9");
    }

    @Test
    @DisplayName("TC-020 같은 키의 출석부를 다시 넣음 → 새 행 없이 그대로(ON DUPLICATE KEY)")
    void insertIfAbsentKeepsOne() {
        insertSession("STUDY", null, null, null, null, round, null, "MENMEN", null);
        insertSession("STUDY", null, null, null, null, round, null, "MENMEN", null);

        assertThat(((Number) em.getEntityManager()
                .createNativeQuery("SELECT COUNT(*) FROM attendance_session WHERE session_key = 'STUDY:" + round + ":MENMEN'")
                .getSingleResult()).longValue()).isEqualTo(1L);
    }

    @Test
    @DisplayName("TC-021 [예외] 활동별 칸: 진행일 없는 BASE, 팀과 부문을 모두 채운 ADV, 부문이 있는 STUDY → ck_attendance_session_columns_by_type 위반."
            + " 키 칸이 빠진 STUDY와 팀·부문이 모두 빠진 ADV는 session_key가 NULL이라 NOT NULL에서 먼저 막힌다")
    void sessionColumnsByType() {
        ActivityGroup team = fx.advTeam(season, "ADV A");

        assertThatThrownBy(() -> insertSession("BASE", week, null, null, null, null, "ANALYSIS", null, null))
                .hasMessageContaining("ck_attendance_session_columns_by_type");
        assertThatThrownBy(() -> insertSession("ADV", week, team.getId().toString(), null, null, null,
                "ANALYSIS", null, null))
                .hasMessageContaining("ck_attendance_session_columns_by_type");
        assertThatThrownBy(() -> insertSession("STUDY", null, null, null, null, round, "ANALYSIS", "GENERAL", null))
                .hasMessageContaining("ck_attendance_session_columns_by_type");
        assertThatThrownBy(() -> insertSession("STUDY", null, null, null, null, round, null, null, null))
                .hasMessageContaining("session_key");
        assertThatThrownBy(() -> insertSession("ADV", week, null, null, null, null, null, null, null))
                .hasMessageContaining("session_key");
    }

    @Test
    @DisplayName("TC-022 [예외] 다른 반기의 ADV 팀으로 출석부 → fk_attendance_session_group 위반")
    void sessionGroupOtherSeason() {
        ActivitySeason other = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
        ActivityGroup otherTeam = fx.advTeam(other, "ADV B");

        assertThatThrownBy(() -> insertSession("ADV", week, otherTeam.getId().toString(), null, null, null,
                null, null, null))
                .hasMessageContaining("fk_attendance_session_group");
    }

    @Test
    @DisplayName("TC-027 [예외] 없는 회차의 스터디 출석부 → fk_attendance_session_study_round 위반")
    void sessionUnknownRound() {
        assertThatThrownBy(() -> insertSession("STUDY", null, null, null, null, "999999", null, "GENERAL", null))
                .hasMessageContaining("fk_attendance_session_study_round");
    }

    @Test
    @DisplayName("TC-023 [예외] 기록에 회원·외부 참가자를 둘 다 채우거나 둘 다 비움 → ck_attendance_record_subject 위반")
    void recordSubject() {
        Long session = insertSession("EVENT", null, null, "8", "9", null, null, null, null);

        assertThatThrownBy(() -> em.persistAndFlush(AttendanceRecord.builder()
                .sessionId(session).enrollmentId(enrollment.getId()).guestId(1L)
                .status(AttendanceRecord.Status.PRESENT).source(AttendanceRecord.Source.DIRECT).build()))
                .isInstanceOf(PersistenceException.class)
                .hasMessageContaining("ck_attendance_record_subject");
        em.clear();
        assertThatThrownBy(() -> em.persistAndFlush(AttendanceRecord.builder()
                .sessionId(session)
                .status(AttendanceRecord.Status.PRESENT).source(AttendanceRecord.Source.DIRECT).build()))
                .isInstanceOf(PersistenceException.class)
                .hasMessageContaining("ck_attendance_record_subject");
    }

    @Test
    @DisplayName("TC-024 [예외] 한 출석부에 같은 회원 기록 두 개 → uk_attendance_record_session_enrollment 위반")
    void recordUniquePerSession() {
        Long session = insertSession("BASE", week, null, null, null, null, "ANALYSIS", null, "2026-07-18");
        em.persistAndFlush(AttendanceRecord.builder()
                .sessionId(session).enrollmentId(enrollment.getId())
                .status(AttendanceRecord.Status.PRESENT).source(AttendanceRecord.Source.DIRECT).build());

        assertThatThrownBy(() -> em.persistAndFlush(AttendanceRecord.builder()
                .sessionId(session).enrollmentId(enrollment.getId())
                .status(AttendanceRecord.Status.LATE).source(AttendanceRecord.Source.DIRECT).build()))
                .isInstanceOf(PersistenceException.class)
                .hasMessageContaining("uk_attendance_record_session_enrollment");
    }

    @Test
    @DisplayName("TC-025 기록 저장 → version 0, updated_at 채움, 출석부·회원으로 다시 찾음")
    void recordSaveAndFind() {
        Long session = insertSession("BASE", week, null, null, null, null, "ANALYSIS", null, "2026-07-18");
        AttendanceRecord saved = em.persistFlushFind(AttendanceRecord.builder()
                .sessionId(session).enrollmentId(enrollment.getId())
                .status(AttendanceRecord.Status.EXCUSED_ABSENCE).source(AttendanceRecord.Source.SUBMISSION).build());
        em.clear();

        AttendanceRecord found = recordRepository.findBySessionIdAndEnrollmentId(session, enrollment.getId())
                .orElseThrow();
        assertThat(found.getId()).isEqualTo(saved.getId());
        assertThat(found.getVersion()).isZero();
        assertThat(found.getUpdatedAt()).isNotNull();
        assertThat(found.getSource()).isEqualTo(AttendanceRecord.Source.SUBMISSION);
    }

    @Test
    @DisplayName("TC-026 [예외] 이력 action과 JSON이 맞지 않음(UPDATE인데 이전 값 없음) → ck_attendance_record_history_json 위반")
    void historyJsonByAction() {
        assertThatThrownBy(() -> sql("""
                INSERT INTO attendance_record_history (record_id, session_id, enrollment_id, action, after_json)
                VALUES (1, 1, 1, 'UPDATE', JSON_OBJECT('status', 'PRESENT'))
                """))
                .hasMessageContaining("ck_attendance_record_history_json");
    }
}
