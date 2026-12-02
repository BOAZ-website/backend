package com.boaz.backend.domain.member.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.member.dto.response.MemberCompletionResponse;
import com.boaz.backend.domain.member.dto.response.MemberIdResponse;
import com.boaz.backend.domain.member.dto.response.MemberVersionResponse;
import com.boaz.backend.domain.member.service.MemberService;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.PermissionTestSecurityConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code @PreAuthorize}만 본다. 대상 회원 상태로 갈리는 판정은 {@code ScopeGuardTest}가 본다.
 * 기대값은 명세서(MEM-01~08)의 "기본으로 가진 계정"에서 옮겼다.
 */
@ActiveProfiles("test")
@WebMvcTest(
    value = MemberController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({PermissionTestSecurityConfig.class, JacksonConfig.class})
class MemberPermissionGridTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean MemberService memberService;

    private static final String BASE = "/api/v1/admin/members";
    private static final String CREATE_BODY =
            "{\"name\":\"김보아즈\",\"term\":25,\"track\":\"ENGINEERING\",\"status\":\"COMPLETED\"}";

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
            new Endpoint("GET /members", () -> get(BASE).param("status", "ACTIVE")),
            new Endpoint("GET /members/{id}", () -> get(BASE + "/2")),
            new Endpoint("GET /members/withdrawn", () -> get(BASE + "/withdrawn")),
            new Endpoint("GET /members/options", () -> get(BASE + "/options")),
            new Endpoint("POST /members", () -> post(BASE)
                    .contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY)),
            new Endpoint("PATCH /members/{id}", () -> patch(BASE + "/2")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"phone\":\"010\"}")),
            new Endpoint("DELETE /members/{id}", () -> delete(BASE + "/2")),
            new Endpoint("POST /members/completion", () -> post(BASE + "/completion")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"term\":27}"))
    );

    /** O = 2층 통과, X = 403. */
    private static final String[] GRID = {
            //                      목록  단건  탈퇴  선택  등록  수정  삭제  수료
            "(MASTER,서비스운영팀)      O     O     O     O     O     O     O     O",
            "(SUPER,대표진)            O     O     O     X     O     O     O     X",
            "(SUPER,차기대표진)         O     O     O     X     O     O     O     X",
            "(TEAM,서비스운영팀)        O     O     O     X     O     O     O     O",
            "(TEAM,운영지원팀)          O     O     O     X     O     O     O     O",
            "(TEAM,기획팀)폴백          O     O     X     X     X     X     X     X",
            "(HOST,그룹리더)           X     X     X     X     X     X     X     X",
            "(SUPER,그룹리더)권한0      X     X     X     X     X     X     X     X",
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

    @BeforeEach
    void stubService() {
        when(memberService.getMembers(any(), any(), any(), any())).thenReturn(List.of());
        when(memberService.getAccountOptions()).thenReturn(List.of());
        when(memberService.createMember(any(), any())).thenReturn(new MemberIdResponse(2L));
        when(memberService.updateMember(any(), any(), any())).thenReturn(new MemberVersionResponse(2L, 1L));
        when(memberService.completeTerm(any())).thenReturn(new MemberCompletionResponse(27, 1));
    }

    @ParameterizedTest(name = "{0}, {1}: {2}")
    @DisplayName("TC-001 동아리원 API 2층 격자: 기본 세트 주체와 엔드포인트")
    @MethodSource("grid")
    void grid(Subject subject, Endpoint endpoint, boolean allowed) throws Exception {
        var result = mockMvc.perform(endpoint.request().get().with(authentication(subject.auth())));

        if (allowed) {
            result.andExpect(status().is2xxSuccessful());
        } else {
            result.andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
            verifyNoInteractions(memberService);
        }
    }
}
