package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.service.StudyRecordCommandService;
import com.boaz.backend.domain.attendance.service.StudySheetQueryService;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.PermissionTestSecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 스터디 출결 API의 {@code @PreAuthorize}(2층)만 본다. 기대값은 ATT-48·49·50의 권한에서 옮겼다. */
@ActiveProfiles("test")
@WebMvcTest(
    controllers = StudyAttendanceController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({PermissionTestSecurityConfig.class, JacksonConfig.class})
@DisplayName("스터디 출결 API 권한")
class StudyPermissionGridTest {

    private static final String BASE = "/api/v1/admin/attendance";

    @Autowired MockMvc mockMvc;

    @MockitoBean StudySheetQueryService studySheetQueryService;
    @MockitoBean StudyRecordCommandService studyRecordCommandService;

    private record Subject(String label, Admin.Role role, Admin.TeamName team) {

        UsernamePasswordAuthenticationToken auth() {
            return AuthFixtures.adminAuth(1L, role, team);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private record Endpoint(String label, Supplier<MockHttpServletRequestBuilder> request) {

        @Override
        public String toString() {
            return label;
        }
    }

    private static final List<Subject> SUBJECTS = List.of(
            new Subject("(MASTER,서비스운영팀)", Admin.Role.MASTER, Admin.TeamName.서비스운영팀),
            new Subject("(SUPER,대표진)", Admin.Role.SUPER, Admin.TeamName.대표진),
            new Subject("(SUPER,차기대표진)", Admin.Role.SUPER, Admin.TeamName.차기대표진),
            new Subject("(TEAM,서비스운영팀)", Admin.Role.TEAM, Admin.TeamName.서비스운영팀),
            new Subject("(TEAM,운영지원팀)", Admin.Role.TEAM, Admin.TeamName.운영지원팀),
            new Subject("(TEAM,기획팀)폴백", Admin.Role.TEAM, Admin.TeamName.기획팀),
            new Subject("(HOST,그룹리더)", Admin.Role.HOST, Admin.TeamName.그룹리더),
            new Subject("(SUPER,그룹리더)권한0", Admin.Role.SUPER, Admin.TeamName.그룹리더)
    );

    private static final List<Endpoint> ENDPOINTS = List.of(
            new Endpoint("ATT-48 GET /study/groups/{id}/sheet", () -> get(BASE + "/study/groups/22/sheet")),
            new Endpoint("ATT-49 GET /study/groups/{id}/rounds", () -> get(BASE + "/study/groups/22/rounds")),
            new Endpoint("ATT-50 PUT /study/records", () -> put(BASE + "/study/records")
                    .contentType(MediaType.APPLICATION_JSON).content("""
                            {"group_id": 22, "round_no": 1, "study_row": "GENERAL", "held_on": "2026-07-22",
                             "cells": [{"enrollment_id": 201, "status": "PRESENT", "record_id": null, "version": null}]}
                            """))
    );

    /** O = 2층 통과, X = 403. */
    private static final String[] GRID = {
            //                       48    49    50
            "(MASTER,서비스운영팀)       O     O     O",
            "(SUPER,대표진)             O     O     X",
            "(SUPER,차기대표진)          O     O     X",
            "(TEAM,서비스운영팀)         X     X     X",
            "(TEAM,운영지원팀)           O     O     O",
            "(TEAM,기획팀)폴백           X     X     X",
            "(HOST,그룹리더)            X     X     X",
            "(SUPER,그룹리더)권한0       X     X     X",
    };

    static Stream<Arguments> grid() {
        return IntStream.range(0, SUBJECTS.size())
                .boxed()
                .flatMap(row -> {
                    Subject subject = SUBJECTS.get(row);
                    String[] cells = GRID[row].trim().split("\\s+");
                    if (!cells[0].equals(subject.label())) {
                        throw new IllegalStateException("격자 라벨 불일치: " + cells[0] + " != " + subject.label());
                    }
                    if (cells.length != ENDPOINTS.size() + 1) {
                        throw new IllegalStateException("격자 칸 수 불일치: " + subject.label());
                    }
                    return IntStream.range(0, ENDPOINTS.size())
                            .mapToObj(col -> Arguments.of(subject, ENDPOINTS.get(col), "O".equals(cells[col + 1])));
                });
    }

    /** 2xx면 "통과", 403이면 "거부", 그 밖이면 상태 코드. */
    private String outcomeOf(Endpoint endpoint, UsernamePasswordAuthenticationToken auth) throws Exception {
        int status = mockMvc.perform(endpoint.request().get().with(authentication(auth))).andReturn().getResponse()
                .getStatus();
        return status / 100 == 2 ? "통과" : status == 403 ? "거부" : String.valueOf(status);
    }

    private static String expected(boolean allowed) {
        return allowed ? "통과" : "거부";
    }

    private void verifyNoServiceCalls() {
        verifyNoInteractions(studySheetQueryService, studyRecordCommandService);
    }

    @ParameterizedTest(name = "{0}, {1}: {2}")
    @DisplayName("TC-001 스터디 출결 API 2층 격자: 기본 세트 주체와 엔드포인트")
    @MethodSource("grid")
    void grid(Subject subject, Endpoint endpoint, boolean allowed) throws Exception {
        var result = mockMvc.perform(endpoint.request().get().with(authentication(subject.auth())));

        if (allowed) {
            result.andExpect(status().is2xxSuccessful());
        } else {
            result.andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
            verifyNoServiceCalls();
        }
    }

    @Test
    @DisplayName("TC-002 권한 하나만 가진 계정: 스터디 조회 권한은 조회만, 쓰기 권한은 입력만 통과하고, 다른 권한으로는 모두 못 한다")
    void singlePermission() throws Exception {
        Admin admin = AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.운영지원팀);
        UsernamePasswordAuthenticationToken studyRead =
                AuthFixtures.adminAuth(admin, Set.of(Permission.ATTENDANCE_STUDY_READ));
        UsernamePasswordAuthenticationToken studyWrite =
                AuthFixtures.adminAuth(admin, Set.of(Permission.ATTENDANCE_STUDY_WRITE));
        UsernamePasswordAuthenticationToken others = AuthFixtures.adminAuth(admin,
                Set.of(Permission.ATTENDANCE_ADV_READ, Permission.ATTENDANCE_GROUP_WRITE,
                        Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ));

        for (Endpoint endpoint : ENDPOINTS) {
            boolean write = endpoint.label().startsWith("ATT-50");
            assertThat(outcomeOf(endpoint, studyRead)).as("스터디 조회 %s", endpoint).isEqualTo(expected(!write));
            assertThat(outcomeOf(endpoint, studyWrite)).as("스터디 쓰기 %s", endpoint).isEqualTo(expected(write));
            assertThat(outcomeOf(endpoint, others)).as("다른 권한 %s", endpoint).isEqualTo("거부");
        }
    }

    @Test
    @DisplayName("TC-003 [예외] 토큰 없음 → 401")
    void unauthenticated() throws Exception {
        for (Endpoint endpoint : ENDPOINTS) {
            mockMvc.perform(endpoint.request().get())
                    .andExpect(status().isUnauthorized());
        }
        verifyNoServiceCalls();
    }

    @Test
    @DisplayName("TC-004 [예외] 권한이 하나도 없는 계정 → 모든 엔드포인트 403 ACCESS_DENIED, 서비스는 부르지 않는다")
    void noPermission() throws Exception {
        UsernamePasswordAuthenticationToken none = AuthFixtures.adminAuth(
                AuthFixtures.admin(1L, Admin.Role.TEAM, Admin.TeamName.운영지원팀), Set.of());

        for (Endpoint endpoint : ENDPOINTS) {
            mockMvc.perform(endpoint.request().get().with(authentication(none)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }
        verifyNoServiceCalls();
    }
}
