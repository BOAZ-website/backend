package com.boaz.backend.domain.attendance;

import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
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

/**
 * local 프로필처럼 Flyway 없이 Hibernate가 만든 테이블({@code ddl-auto: create})에도 반기 설정·명단 테이블의 UNIQUE가
 * 마이그레이션과 같은 이름·컬럼 순서로 생기는지 본다. 반기 확정(ATT-03)과 명단 추가(ATT-19)는 동시 요청의 중복을 UNIQUE
 * 위반의 제약 이름으로 409로 바꾸므로, 엔티티 {@code @Table(uniqueConstraints)}가 빠지면 local에서만 다르게 동작한다.
 *
 * <p>공용 MySQL 컨테이너 안에 이 테스트 전용 데이터베이스 두 개를 만든다. 하나는 Hibernate가, 하나는 Flyway가 만든다.
 * 다른 테스트가 쓰는 Flyway 스키마({@code boaz_test})는 건드리지 않는다. 여러 기능이 쓰는 테이블이라 클래스 안에서
 * TC-001부터 매긴다.
 */
@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("반기 설정·명단 테이블 — local 프로필(Hibernate가 만든 테이블)의 UNIQUE")
class SeasonLocalSchemaTest {

    private static final String HIBERNATE_DB = "boaz_local_unique";
    private static final String FLYWAY_DB = "boaz_flyway_unique";

    /** 이 PR이 UNIQUE 위반을 쓰거나 만든 테이블. {@code score_rule_set}은 UNIQUE가 없어 빈 목록이어야 한다. */
    private static final List<String> TABLES = List.of("activity_season", "member_enrollment", "season_period",
            "season_week", "season_base_weekday", "score_rule", "score_rule_set");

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

    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("TC-001 Hibernate가 만든 반기·기간·주차·BASE 요일·반기 등록·점수 규칙 테이블의 UNIQUE가 마이그레이션과 "
            + "이름·컬럼 순서까지 같다")
    void uniqueKeysMatchMigrations() {
        JdbcTemplate server = new JdbcTemplate(rootDataSource(""));
        server.execute("DROP DATABASE IF EXISTS `" + FLYWAY_DB + "`");
        server.execute("CREATE DATABASE `" + FLYWAY_DB + "`");
        Flyway.configure().dataSource(rootDataSource(FLYWAY_DB)).locations("classpath:db/migration").load().migrate();

        Map<String, List<String>> migrated = uniqueKeysOf(server, FLYWAY_DB);
        Map<String, List<String>> hibernate = uniqueKeysOf(server, HIBERNATE_DB);

        // 스키마 이름을 잘못 읽어 양쪽이 모두 비는 경우를 막는다(표마다 빈 목록을 미리 넣으므로 키 검사로는 못 막는다).
        assertThat(migrated.get("activity_season")).contains("uk_activity_season_year_half(year,half)");
        assertThat(migrated.get("score_rule_set")).isEmpty();
        assertThat(hibernate).isEqualTo(migrated);
    }

    /** 테이블마다 "제약 이름(컬럼,…)" 목록. PRIMARY는 뺀다. 컬럼은 인덱스 안 순서다. */
    private static Map<String, List<String>> uniqueKeysOf(JdbcTemplate server, String schema) {
        Map<String, List<String>> result = new TreeMap<>();
        TABLES.forEach(table -> result.put(table, new ArrayList<>()));
        List<Map<String, Object>> rows = server.queryForList("""
                SELECT TABLE_NAME AS t, INDEX_NAME AS i,
                       GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX SEPARATOR ',') AS c
                FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = ? AND NON_UNIQUE = 0 AND INDEX_NAME <> 'PRIMARY'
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
