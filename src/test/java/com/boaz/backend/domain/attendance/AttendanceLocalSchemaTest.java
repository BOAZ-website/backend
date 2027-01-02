package com.boaz.backend.domain.attendance;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord.Status;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Cell;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.WriteContext;
import com.boaz.backend.domain.attendance.service.AttendanceSessionService;
import com.boaz.backend.domain.attendance.service.SeasonWriteGuard;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 출결-02(#280) local 프로필처럼 Flyway 없이 Hibernate가 테이블을 만들어도({@code ddl-auto: create}) 출석부와 출결
 * 기록을 쓸 수 있는지 본다. 생성 컬럼·UNIQUE를 엔티티에도 적어 두었는지 확인하는 테스트다.
 *
 * <p>테스트용 MySQL 컨테이너 안에 이 테스트 전용 데이터베이스를 따로 만들어 쓴다. 다른 테스트가 쓰는 Flyway 스키마는
 * 건드리지 않는다. TC 번호는 {@code AttendanceRecordServiceTest}에 이어 매긴다.
 */
@DataJpaTest(properties = {"spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AttendanceRecordService.class, AttendanceSessionService.class, SeasonWriteGuard.class})
@ActiveProfiles("test")
@DisplayName("출결 테이블 — local 프로필(Hibernate가 만든 테이블)")
class AttendanceLocalSchemaTest {

    /** 공용 컨테이너를 꺼내 쓰려고 둔 하위 클래스. */
    private static final class SharedMysql extends TestcontainersBase {
        static MySQLContainer<?> container() {
            return MYSQL;
        }
    }

    /** 데이터베이스를 새로 만들어야 해서 root 계정(비밀번호는 테스트 계정과 같다)으로 연결한다. */
    @DynamicPropertySource
    static void localDatabase(DynamicPropertyRegistry registry) {
        MySQLContainer<?> mysql = SharedMysql.container();
        registry.add("spring.datasource.url", () -> "jdbc:mysql://%s:%d/boaz_local_ddl?createDatabaseIfNotExist=true"
                .formatted(mysql.getHost(), mysql.getMappedPort(MySQLContainer.MYSQL_PORT)));
        registry.add("spring.datasource.username", () -> "root");
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.datasource.driver-class-name", mysql::getDriverClassName);
    }

    @Autowired TestEntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired AttendanceSessionService sessionService;
    @Autowired AttendanceSessionRepository sessionRepository;
    @Autowired AttendanceRecordService recordService;

    @Test
    @DisplayName("TC-032 Hibernate가 만든 테이블에서 출석부 생성 → session_key가 생성 컬럼이라 넣을 수 있고 같은 출석부는 한 행, 같은 칸 최초 입력 두 번 → CONFLICT")
    void localSchema() {
        assertThat(jdbc.queryForObject("SELECT EXTRA FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()"
                + " AND TABLE_NAME = 'attendance_session' AND COLUMN_NAME = 'session_key'", String.class))
                .containsIgnoringCase("STORED GENERATED");

        AttendanceFixtures fx = new AttendanceFixtures(em);
        ActivitySeason season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        LocalDate heldOn = LocalDate.of(2026, 7, 11);
        AttendanceSession session = sessionService.getOrCreate(
                AttendanceSession.base(season.getId(), 3L, Track.ANALYSIS, heldOn));
        AttendanceSession again = sessionService.getOrCreate(
                AttendanceSession.base(season.getId(), 3L, Track.ANALYSIS, heldOn.plusDays(1)));
        sessionRepository.insertIfAbsent(season.getId(), "BASE", 3L, null, null, null, null, "ANALYSIS", null, heldOn);

        assertThat(session.getSessionKey()).isEqualTo("BASE:3:ANALYSIS");
        assertThat(again.getId()).isEqualTo(session.getId());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance_session", Long.class)).isEqualTo(1L);

        assertThat(sessionService.getOrCreate(AttendanceSession.advTrack(season.getId(), 3L, Track.ANALYSIS))
                .getSessionKey()).as("ADV 부문 출석부").isEqualTo("ADV:3:ANALYSIS");

        Member member = fx.member("김로컬");
        MemberEnrollment enrollment = fx.enroll(member, season);
        Admin operator = fx.admin(member);
        WriteContext direct = WriteContext.direct(operator.getId());
        Result first = recordService.write(session, direct,
                List.of(Cell.ofEnrollment(enrollment.getId(), Status.PRESENT, null, null, null))).get(0).result();
        Result second = recordService.write(session, direct,
                List.of(Cell.ofEnrollment(enrollment.getId(), Status.LATE, null, null, null))).get(0).result();

        assertThat(first).isEqualTo(Result.CREATED);
        assertThat(second).as("UNIQUE(session_id, enrollment_id)").isEqualTo(Result.CONFLICT);
    }
}
