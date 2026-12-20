package com.boaz.backend.domain.attendance;

import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * local 프로필처럼 Flyway 없이 Hibernate가 만든 테이블({@code ddl-auto: create})에도 그룹·그룹장·그룹 구성원 테이블의
 * 인덱스와 생성 컬럼 UNIQUE가 마이그레이션과 같게 생기는지 본다. 그룹 생성·수정(ATT-26·27)과 그룹장 교체(ATT-31)는
 * 동시 요청의 중복을 UNIQUE 위반의 제약 이름으로 409로 바꾸므로, 엔티티 선언이 빠지면 local에서만 다르게 동작한다.
 *
 * <p>공용 MySQL 컨테이너 안에 이 테스트 전용 데이터베이스 두 개를 만든다. 하나는 Hibernate가, 하나는 Flyway가 만든다.
 * 다른 테스트가 쓰는 Flyway 스키마({@code boaz_test})는 건드리지 않는다. 여러 기능이 쓰는 테이블이라 클래스 안에서
 * TC-001부터 매긴다.
 */
@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("그룹 테이블 — local 프로필(Hibernate가 만든 테이블)의 인덱스와 생성 컬럼 UNIQUE")
class GroupLocalSchemaTest {

    private static final String HIBERNATE_DB = "boaz_local_group";
    private static final String FLYWAY_DB = "boaz_flyway_group";

    /** UNIQUE를 비교하는 테이블. */
    private static final List<String> UNIQUE_TABLES = List.of("activity_group", "admin_group_leader",
            "group_membership");

    /**
     * 일반 인덱스까지 비교하는 테이블. 다른 두 테이블은 마이그레이션에 적은 일반 인덱스({@code ix_activity_group_period},
     * {@code ix_admin_group_leader_*})를 엔티티에 선언하지 않아 Flyway 쪽에만 있으므로 UNIQUE만 비교한다.
     */
    private static final String INDEX_TABLE = "group_membership";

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
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("TC-001 Hibernate가 만든 그룹·그룹장 테이블의 UNIQUE와 그룹 구성원 테이블의 모든 인덱스가 마이그레이션과 "
            + "이름·컬럼 순서까지 같다")
    void keysMatchMigrations() {
        JdbcTemplate server = new JdbcTemplate(rootDataSource(""));
        server.execute("DROP DATABASE IF EXISTS `" + FLYWAY_DB + "`");
        server.execute("CREATE DATABASE `" + FLYWAY_DB + "`");
        Flyway.configure().dataSource(rootDataSource(FLYWAY_DB)).locations("classpath:db/migration").load().migrate();

        Map<String, List<String>> migrated = keysOf(server, FLYWAY_DB);
        Map<String, List<String>> hibernate = keysOf(server, HIBERNATE_DB);

        // 스키마 이름을 잘못 읽어 양쪽이 모두 비는 경우를 막는다.
        assertThat(migrated.get("activity_group")).contains(
                "uk_activity_group_live_name(activity_season_id,group_type,period_key,track_key,live_name)");
        assertThat(migrated.get("group_membership")).contains("ix_group_membership_group(group_id,activity_season_id)");
        assertThat(hibernate).isEqualTo(migrated);
    }

    @Test
    @DisplayName("TC-002 Hibernate가 만든 테이블에서도 살아 있는 같은 이름 그룹은 uk_activity_group_live_name 위반이고, "
            + "삭제한 그룹의 이름은 다시 쓸 수 있다")
    void liveNameUniqueOnLocalSchema() {
        AttendanceFixtures fx = new AttendanceFixtures(em);
        ActivitySeason season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        SeasonPeriod semester = fx.period(season, SeasonPeriod.Type.SEMESTER);
        ActivityGroup deleted = fx.generalStudy(semester, "SQL 스터디");
        jdbc.update("UPDATE activity_group SET deleted_at = NOW(6) WHERE id = ?", deleted.getId());

        ActivityGroup reused = fx.generalStudy(semester, "SQL 스터디");

        assertThat(reused.getId()).isNotEqualTo(deleted.getId());
        assertThatThrownBy(() -> fx.generalStudy(semester, "SQL 스터디"))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_activity_group_live_name");
    }

    @Test
    @DisplayName("TC-003 Hibernate가 만든 테이블에서도 현재 그룹장 두 명은 uk_current_group_leader 위반이고, "
            + "해임한 뒤에는 새 그룹장을 지정할 수 있다")
    void currentLeaderUniqueOnLocalSchema() {
        AttendanceFixtures fx = new AttendanceFixtures(em);
        ActivitySeason season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        ActivityGroup group = fx.advTeam(season, "ADV A");
        AdminGroupLeader first = fx.assignLeader(group, fx.enroll(fx.member("철수"), season));
        MemberEnrollment younghee = fx.enroll(fx.member("영희"), season);

        assertThatThrownBy(() -> fx.assignLeader(group, younghee))
                .isInstanceOf(PersistenceException.class)
                .rootCause().hasMessageContaining("uk_current_group_leader");
        em.clear();

        AdminGroupLeader second = fx.changeLeader(first, younghee);

        assertThat(jdbc.queryForObject("SELECT current_group_id FROM admin_group_leader WHERE id = ?", Long.class,
                second.getId())).isEqualTo(group.getId());
        assertThat(jdbc.queryForObject("SELECT current_group_id FROM admin_group_leader WHERE id = ?", Long.class,
                first.getId())).isNull();
    }

    /** 테이블마다 "인덱스 이름(컬럼,…)" 목록. PRIMARY는 빼고, {@link #INDEX_TABLE} 밖은 UNIQUE만 본다. */
    private static Map<String, List<String>> keysOf(JdbcTemplate server, String schema) {
        Map<String, List<String>> result = new TreeMap<>();
        UNIQUE_TABLES.forEach(table -> result.put(table, new ArrayList<>()));
        List<Map<String, Object>> rows = server.queryForList("""
                SELECT TABLE_NAME AS t, INDEX_NAME AS i, MAX(NON_UNIQUE) AS n,
                       GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX SEPARATOR ',') AS c
                FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = ? AND INDEX_NAME <> 'PRIMARY'
                GROUP BY TABLE_NAME, INDEX_NAME
                ORDER BY TABLE_NAME, INDEX_NAME""", schema);
        for (Map<String, Object> row : rows) {
            String table = (String) row.get("t");
            List<String> keys = result.get(table);
            boolean unique = ((Number) row.get("n")).intValue() == 0;
            if (keys != null && (unique || INDEX_TABLE.equals(table))) {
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
