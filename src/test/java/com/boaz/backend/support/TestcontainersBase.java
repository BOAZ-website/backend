package com.boaz.backend.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;

public abstract class TestcontainersBase {

    /**
     * 테스트 컨텍스트 캐시(최대 32개)가 컨텍스트마다 Hikari 풀(기본 10개)을 열어 두므로 MySQL 기본값(151)으로는
     * 연결이 모자란다. 풀 크기는 운영과 같게 두고 컨테이너 쪽 한도를 올린다.
     */
    @SuppressWarnings("resource")
    protected static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("boaz_test")
            .withUsername("test")
            .withPassword("test")
            .withCommand("--max_connections=500");

    static {
        MYSQL.start();
    }

    @DynamicPropertySource
    static void datasourceProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.datasource.driver-class-name", MYSQL::getDriverClassName);
    }
}
