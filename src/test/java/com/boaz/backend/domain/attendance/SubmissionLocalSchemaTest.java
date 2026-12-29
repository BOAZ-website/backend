package com.boaz.backend.domain.attendance;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.entity.SubmissionEvidence;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import jakarta.persistence.PersistenceException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * local 프로필처럼 Flyway 없이 Hibernate가 만든 테이블({@code ddl-auto: create})에도 제출 테이블 세 개와 스터디 회차 테이블의 인덱스와 생성 컬럼
 * UNIQUE가 마이그레이션과 같게 생기는지 본다. 방식은 {@link GroupLocalSchemaTest}와 같다.
 */
@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("제출 테이블 — local 프로필(Hibernate가 만든 테이블)의 인덱스와 생성 컬럼 UNIQUE")
class SubmissionLocalSchemaTest {

    private static final String HIBERNATE_DB = "boaz_local_submission";
    private static final String FLYWAY_DB = "boaz_flyway_submission";

    private static final List<String> TABLES = List.of("attendance_submission", "submission_item",
            "submission_evidence", "study_round");

    /** 공용 컨테이너를 꺼내 쓰려고 둔 하위 클래스. */
    private static final class SharedMysql extends TestcontainersBase {
        static MySQLContainer<?> container() {
            return MYSQL;
        }
    }

    /** 데이터베이스를 새로 만들어야 해서 root 계정(비밀번호는 테스트 계정과 같다)으로 연결한다. */
    @DynamicPropertySource
    static void localDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> urlOf(HIBERNATE_DB) + "?createDatabaseIfNotExist=true");
        registry.add("spring.datasource.username", () -> "root");
        registry.add("spring.datasource.password", () -> SharedMysql.container().getPassword());
        registry.add("spring.datasource.driver-class-name", () -> SharedMysql.container().getDriverClassName());
    }

    @Autowired TestEntityManager em;

    @Test
    @DisplayName("TC-001 Hibernate가 만든 제출 테이블 세 개와 스터디 회차 테이블의 모든 인덱스가 마이그레이션과 이름·컬럼 순서까지 같다")
    void keysMatchMigrations() {
        JdbcTemplate server = new JdbcTemplate(rootDataSource(""));
        server.execute("DROP DATABASE IF EXISTS `" + FLYWAY_DB + "`");
        server.execute("CREATE DATABASE `" + FLYWAY_DB + "`");
        Flyway.configure().dataSource(rootDataSource(FLYWAY_DB)).locations("classpath:db/migration").load().migrate();

        Map<String, List<String>> migrated = keysOf(server, FLYWAY_DB);
        Map<String, List<String>> hibernate = keysOf(server, HIBERNATE_DB);

        // 스키마 이름을 잘못 읽어 양쪽이 모두 비는 경우를 막는다.
        assertThat(migrated.get("attendance_submission")).contains("uk_submission_key(submission_key)",
                "ix_submission_group_week(group_id,week_id)", "ix_submission_group_round(group_id,round_no)");
        assertThat(migrated.get("submission_item"))
                .contains("uk_submission_item_slot_enrollment(submission_id,slot_key,enrollment_id)");
        assertThat(migrated.get("submission_evidence"))
                .contains("uk_submission_evidence_current(submission_id,current_evidence_type)");
        assertThat(migrated.get("study_round")).contains("uk_study_round_group_round(group_id,round_no)");
        assertThat(hibernate).isEqualTo(migrated);
    }

    @Test
    @DisplayName("TC-002 Hibernate가 만든 테이블에서도 같은 팀·주차 제출 두 건은 uk_submission_key 위반이고, 종류별 현재 증빙 두 개는 "
            + "uk_submission_evidence_current 위반이다")
    void generatedKeysOnLocalSchema() {
        AttendanceFixtures fx = new AttendanceFixtures(em);
        ActivitySeason season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        SeasonWeek week = fx.week(fx.period(season, SeasonPeriod.Type.VACATION), 1);
        ActivityGroup team = fx.advTeam(season, "ADV A");
        MemberEnrollment member = fx.enroll(fx.member("철수"), season);
        AttendanceSubmission submission = fx.advSubmission(team, week, AttendanceSubmission.Status.PENDING, member);

        assertThat(submission.getSubmissionKey()).isEqualTo("ADV:" + team.getId() + ":" + week.getId());
        assertThatThrownBy(() -> fx.advSubmission(team, week, AttendanceSubmission.Status.PENDING))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_submission_key");
        em.clear();
        em.persistAndFlush(photo(submission.getId()));
        assertThatThrownBy(() -> em.persistAndFlush(photo(submission.getId())))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_submission_evidence_current");
    }

    private static SubmissionEvidence photo(Long submissionId) {
        return SubmissionEvidence.builder().submissionId(submissionId)
                .evidenceType(SubmissionEvidence.EvidenceType.PHOTO).s3Key("key").contentType("image/png")
                .fileSize(1L).createdAt(LocalDateTime.of(2026, 8, 1, 21, 10)).build();
    }

    /** 테이블마다 "인덱스 이름(컬럼,…)" 목록. PRIMARY는 뺀다. */
    private static Map<String, List<String>> keysOf(JdbcTemplate server, String schema) {
        Map<String, List<String>> result = new TreeMap<>();
        TABLES.forEach(table -> result.put(table, new ArrayList<>()));
        List<Map<String, Object>> rows = server.queryForList("""
                SELECT TABLE_NAME AS t, INDEX_NAME AS i,
                       GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX SEPARATOR ',') AS c
                FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = ? AND INDEX_NAME <> 'PRIMARY'
                GROUP BY TABLE_NAME, INDEX_NAME
                ORDER BY TABLE_NAME, INDEX_NAME""", schema);
        for (Map<String, Object> row : rows) {
            List<String> keys = result.get((String) row.get("t"));
            if (keys != null) {
                keys.add(row.get("i") + "(" + row.get("c") + ")");
            }
        }
        return result;
    }

    private static String urlOf(String database) {
        MySQLContainer<?> mysql = SharedMysql.container();
        return "jdbc:mysql://%s:%d/%s".formatted(mysql.getHost(), mysql.getMappedPort(MySQLContainer.MYSQL_PORT),
                database);
    }

    private static DataSource rootDataSource(String database) {
        MySQLContainer<?> mysql = SharedMysql.container();
        return new DriverManagerDataSource(urlOf(database), "root", mysql.getPassword());
    }
}
