package com.boaz.backend.domain.member.controller;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.member.dto.request.MemberUpdateRequest;
import com.boaz.backend.domain.member.dto.response.MemberCompletionResponse;
import com.boaz.backend.domain.member.dto.response.MemberDetailResponse;
import com.boaz.backend.domain.member.dto.response.MemberIdResponse;
import com.boaz.backend.domain.member.dto.response.MemberOptionResponse;
import com.boaz.backend.domain.member.dto.response.MemberPageResponse;
import com.boaz.backend.domain.member.dto.response.MemberResponse;
import com.boaz.backend.domain.member.dto.response.MemberVersionResponse;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.service.MemberService;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JacksonConfig;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.TestSecurityConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@WebMvcTest(
    value = MemberController.class,
    excludeAutoConfiguration = {SecurityAutoConfiguration.class, SecurityFilterAutoConfiguration.class}
)
@Import({TestSecurityConfig.class, JacksonConfig.class})
class MemberControllerTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean MemberService memberService;

    private static final String BASE = "/api/v1/admin/members";

    private UsernamePasswordAuthenticationToken auth() {
        return AuthFixtures.adminAuth(1L, Admin.Role.MASTER, Admin.TeamName.서비스운영팀);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body).with(authentication(auth()));
    }

    private static Member member() {
        Member member = Member.builder()
                .name("김민수").nameSuffix("98").term(27).track(Track.ENGINEERING).status(Member.Status.ACTIVE)
                .phone("010-0000-0000").birthDate(LocalDate.of(1998, 3, 15))
                .build();
        ReflectionTestUtils.setField(member, "id", 100L);
        ReflectionTestUtils.setField(member, "version", 3L);
        return member;
    }

    private static Admin operator() {
        return Admin.builder().username("u").password("p").role(Admin.Role.TEAM).name("김민수")
                .track(Track.ENGINEERING).term(27).teamName(Admin.TeamName.서비스운영팀).memberId(100L).isLeader(false)
                .build();
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-01 GET /api/v1/admin/members")
    class GetMembers {

        @Test
        @DisplayName("TC-007 status는 반복과 쉼표를 모두 받고, 응답 필드는 snake_case로 나간다")
        void bindingAndResponse() throws Exception {
            when(memberService.getMembers(eq(Set.of(Member.Status.ACTIVE, Member.Status.COMPLETED)), eq(27),
                    eq(Track.ANALYSIS), any()))
                    .thenReturn(List.of(MemberDetailResponse.of(member(), Track.ANALYSIS, operator())));

            mockMvc.perform(get(BASE).param("status", "ACTIVE,COMPLETED").param("term", "27").param("track", "ANALYSIS")
                            .with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].member_id").value(100))
                    .andExpect(jsonPath("$.data[0].version").value(3))
                    .andExpect(jsonPath("$.data[0].name_suffix").value("98"))
                    .andExpect(jsonPath("$.data[0].display_name").value("김민수98"))
                    .andExpect(jsonPath("$.data[0].parallel_track").value("ANALYSIS"))
                    .andExpect(jsonPath("$.data[0].birth_date").value("1998-03-15"))
                    .andExpect(jsonPath("$.data[0].email").doesNotExist())
                    .andExpect(jsonPath("$.data[0].team_name").value("서비스운영팀"))
                    .andExpect(jsonPath("$.data[0].is_leader").value(false));

            mockMvc.perform(get(BASE).param("status", "ACTIVE").param("status", "COMPLETED")
                            .param("term", "27").param("track", "ANALYSIS").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].member_id").value(100));
        }

        @Test
        @DisplayName("TC-008 [예외] status 생략 → 400 MISSING_PARAMETER")
        void missingStatus() throws Exception {
            mockMvc.perform(get(BASE).with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("MISSING_PARAMETER"));
            verifyNoInteractions(memberService);
        }

        @Test
        @DisplayName("TC-009 [예외] enum이 아닌 status → 400 INVALID_PARAMETER_TYPE")
        void invalidStatus() throws Exception {
            mockMvc.perform(get(BASE).param("status", "ACTIVE,LEFT").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
            verifyNoInteractions(memberService);
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-07 GET /api/v1/admin/members/{memberId}")
    class GetMember {

        @Test
        @DisplayName("TC-003 HOST이거나 계정이 없으면 team_name과 is_leader는 null로 나간다")
        void nullAccountFields() throws Exception {
            when(memberService.getMember(eq(100L), any())).thenReturn(MemberDetailResponse.of(member(), null, null));

            mockMvc.perform(get(BASE + "/100").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.member_id").value(100))
                    .andExpect(jsonPath("$.data.team_name").isEmpty())
                    .andExpect(jsonPath("$.data.is_leader").isEmpty())
                    .andExpect(jsonPath("$.data.parallel_track").isEmpty());
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-06 GET /api/v1/admin/members/withdrawn")
    class GetWithdrawnMembers {

        @Test
        @DisplayName("TC-003 page를 생략하면 1페이지. 페이지 필드와 members를 돌려주고 계정 필드는 없다")
        void defaultPage() throws Exception {
            var page = new PageImpl<>(List.of(member()), PageRequest.of(0, 7), 1);
            when(memberService.getWithdrawnMembers(1))
                    .thenReturn(MemberPageResponse.of(page, List.of(MemberResponse.of(member(), null))));

            mockMvc.perform(get(BASE + "/withdrawn").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.current_page").value(1))
                    .andExpect(jsonPath("$.data.total_pages").value(1))
                    .andExpect(jsonPath("$.data.size").value(7))
                    .andExpect(jsonPath("$.data.current_size").value(1))
                    .andExpect(jsonPath("$.data.total_size").value(1))
                    .andExpect(jsonPath("$.data.has_previous").value(false))
                    .andExpect(jsonPath("$.data.has_next").value(false))
                    .andExpect(jsonPath("$.data.members[0].member_id").value(100))
                    .andExpect(jsonPath("$.data.members[0].team_name").doesNotExist())
                    .andExpect(jsonPath("$.data.members[0].is_leader").doesNotExist());
        }

        @Test
        @DisplayName("TC-004 [예외] 숫자가 아닌 page → 400 INVALID_PARAMETER_TYPE")
        void invalidPage() throws Exception {
            mockMvc.perform(get(BASE + "/withdrawn").param("page", "abc").with(authentication(auth())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_PARAMETER_TYPE"));
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-05 GET /api/v1/admin/members/options")
    class GetAccountOptions {

        @Test
        @DisplayName("TC-002 선택에 필요한 필드만 나가고 개인정보는 없다")
        void fields() throws Exception {
            when(memberService.getAccountOptions()).thenReturn(List.of(MemberOptionResponse.of(member(), 42L)));

            mockMvc.perform(get(BASE + "/options").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].member_id").value(100))
                    .andExpect(jsonPath("$.data[0].name").value("김민수"))
                    .andExpect(jsonPath("$.data[0].display_name").value("김민수98"))
                    .andExpect(jsonPath("$.data[0].term").value(27))
                    .andExpect(jsonPath("$.data[0].track").value("ENGINEERING"))
                    .andExpect(jsonPath("$.data[0].admin_id").value(42))
                    .andExpect(jsonPath("$.data[0].phone").doesNotExist())
                    .andExpect(jsonPath("$.data[0].birth_date").doesNotExist());
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-02 POST /api/v1/admin/members")
    class CreateMember {

        private static final String VALID = "{\"name\":\"김보아즈\",\"term\":25,\"track\":\"ENGINEERING\","
                + "\"status\":\"COMPLETED\",\"phone\":\"010-0000-0000\",\"email\":\"member@example.com\","
                + "\"birth_date\":\"1998-03-15\",\"university\":\"예시대학교\",\"major\":\"컴퓨터공학\"}";

        @Test
        @DisplayName("TC-009 정상 등록 → 201 + member_id")
        void success() throws Exception {
            when(memberService.createMember(any(), any())).thenReturn(new MemberIdResponse(130L));

            mockMvc.perform(json(post(BASE), VALID))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value(201))
                    .andExpect(jsonPath("$.data.member_id").value(130));
        }

        @Test
        @DisplayName("TC-010 [예외] 병행 부문(parallel_track)을 보내면 DTO에 없는 필드로 400 INVALID_INPUT_VALUE")
        void parallelTrackRejected() throws Exception {
            mockMvc.perform(json(post(BASE), VALID.replace("}", ",\"parallel_track\":\"ANALYSIS\"}")))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"))
                    .andExpect(jsonPath("$.message").value("'parallel_track'는 요청에 없는 필드입니다."));
            verifyNoInteractions(memberService);
        }

        @Test
        @DisplayName("TC-011 [예외] 공백만 있는 name, 1보다 작은 term, 이메일 형식, 빈 문자열, 길이 초과 → 400 INVALID_INPUT_VALUE")
        void validation() throws Exception {
            for (String body : List.of(
                    VALID.replace("\"김보아즈\"", "\"   \""),
                    VALID.replace("\"term\":25", "\"term\":0"),
                    VALID.replace("member@example.com", "not-an-email"),
                    VALID.replace("\"010-0000-0000\"", "\"\""),
                    VALID.replace("\"010-0000-0000\"", "\"" + "0".repeat(21) + "\""),
                    VALID.replace("\"예시대학교\"", "\"" + "가".repeat(101) + "\""))) {
                mockMvc.perform(json(post(BASE), body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(memberService);
        }

        @Test
        @DisplayName("TC-012 [예외] name, term, track, status 중 하나라도 없으면 400 INVALID_INPUT_VALUE")
        void requiredFields() throws Exception {
            for (String body : List.of(
                    VALID.replace("\"name\":\"김보아즈\",", ""),
                    VALID.replace("\"term\":25,", ""),
                    VALID.replace("\"track\":\"ENGINEERING\",", ""),
                    VALID.replace("\"status\":\"COMPLETED\",", ""))) {
                mockMvc.perform(json(post(BASE), body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(memberService);
        }

        @Test
        @DisplayName("TC-013 [예외] 날짜 형식이 아닌 birth_date, enum이 아닌 status → 400 INVALID_INPUT_VALUE")
        void formatErrors() throws Exception {
            for (String body : List.of(
                    VALID.replace("1998-03-15", "1998/03/15"),
                    VALID.replace("\"COMPLETED\"", "\"GRADUATED\""))) {
                mockMvc.perform(json(post(BASE), body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
        }

        @Test
        @DisplayName("TC-015 [예외] 정수가 아닌 기수와 숫자로 보낸 부문·상태 → 400 INVALID_INPUT_VALUE")
        void rejectsCoercedValues() throws Exception {
            for (String body : List.of(
                    VALID.replace("\"term\":25", "\"term\":25.8"),
                    VALID.replace("\"term\":25", "\"term\":\"25\""),
                    VALID.replace("\"ENGINEERING\"", "1"),
                    VALID.replace("\"COMPLETED\"", "0"),
                    VALID.replace("\"COMPLETED\"", "\"0\""))) {
                mockMvc.perform(json(post(BASE), body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(memberService);
        }

        @Test
        @DisplayName("TC-016 [예외] 생년월일에 날짜 배열·빈 문자열·존재하지 않는 날짜를 보내면 400 INVALID_INPUT_VALUE")
        void rejectsInvalidBirthDate() throws Exception {
            for (String date : List.of("[1998,3,15]", "\"\"", "\"1998-02-29\"")) {
                mockMvc.perform(json(post(BASE), VALID.replace("\"1998-03-15\"", date)))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(memberService);
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-03 PATCH /api/v1/admin/members/{memberId}")
    class UpdateMember {

        @Test
        @DisplayName("TC-018 정상 수정 → 200 + member_id, version")
        void success() throws Exception {
            when(memberService.updateMember(eq(100L), any(), any())).thenReturn(new MemberVersionResponse(100L, 4L));

            mockMvc.perform(json(patch(BASE + "/100"), "{\"version\":3,\"track\":\"ANALYSIS\",\"phone\":\"010-0000-0000\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.member_id").value(100))
                    .andExpect(jsonPath("$.data.version").value(4));
        }

        @Test
        @DisplayName("TC-019 [예외] version 누락 → 400 INVALID_INPUT_VALUE")
        void missingVersion() throws Exception {
            mockMvc.perform(json(patch(BASE + "/100"), "{\"phone\":\"010-0000-0000\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            verifyNoInteractions(memberService);
        }

        @Test
        @DisplayName("TC-020 [예외] 병행 부문(parallel_track)을 보내면 DTO에 없는 필드로 400 INVALID_INPUT_VALUE")
        void parallelTrackRejected() throws Exception {
            mockMvc.perform(json(patch(BASE + "/100"), "{\"version\":3,\"parallel_track\":\"ANALYSIS\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("'parallel_track'는 요청에 없는 필드입니다."));
            verifyNoInteractions(memberService);
        }

        @Test
        @DisplayName("TC-021 [예외] 빈 문자열, 길이 초과, 이메일 형식, 1보다 작은 term → 400 INVALID_INPUT_VALUE")
        void validation() throws Exception {
            for (String body : List.of(
                    "{\"version\":3,\"phone\":\"\"}",
                    "{\"version\":3,\"major\":\"" + "가".repeat(101) + "\"}",
                    "{\"version\":3,\"email\":\"not-an-email\"}",
                    "{\"version\":3,\"term\":0}")) {
                mockMvc.perform(json(patch(BASE + "/100"), body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(memberService);
        }

        @Test
        @DisplayName("TC-024 [예외] 소수 version·기수와 숫자로 보낸 부문·상태 → 400 INVALID_INPUT_VALUE")
        void rejectsCoercedValues() throws Exception {
            for (String body : List.of(
                    "{\"version\":3.8,\"phone\":\"010-0000-0000\"}",
                    "{\"version\":3,\"term\":25.8}",
                    "{\"version\":3,\"track\":1}",
                    "{\"version\":3,\"status\":0}",
                    "{\"version\":3,\"status\":\"\",\"phone\":\"010-0000-0000\"}")) {
                mockMvc.perform(json(patch(BASE + "/100"), body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(memberService);
        }

        @Test
        @DisplayName("TC-025 [예외] 생년월일에 빈 문자열이나 배열을 보내면 다른 수정 필드가 있어도 전체 요청을 거부한다")
        void rejectsInvalidBirthDate() throws Exception {
            for (String date : List.of("\"\"", "\" \"", "[1998,3,15]")) {
                mockMvc.perform(json(patch(BASE + "/100"),
                                "{\"version\":3,\"phone\":\"010-0000-0000\",\"birth_date\":" + date + "}"))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(memberService);
        }

        @Test
        @DisplayName("TC-026 생년월일 필드 생략·null·날짜를 구분해 서비스에 넘긴다")
        void distinguishesBirthDateValues() throws Exception {
            when(memberService.updateMember(eq(100L), any(), any())).thenReturn(new MemberVersionResponse(100L, 4L));

            for (String body : List.of(
                    "{\"version\":3,\"phone\":\"010-0000-0000\"}",
                    "{\"version\":3,\"birth_date\":null}",
                    "{\"version\":3,\"birth_date\":\"1998-03-15\"}")) {
                mockMvc.perform(json(patch(BASE + "/100"), body)).andExpect(status().isOk());
            }

            ArgumentCaptor<MemberUpdateRequest> requests = ArgumentCaptor.forClass(MemberUpdateRequest.class);
            verify(memberService, times(3)).updateMember(eq(100L), requests.capture(), any());
            assertThat(requests.getAllValues()).extracting(MemberUpdateRequest::getBirthDate)
                    .containsExactly(JsonNullable.undefined(), JsonNullable.of(null),
                            JsonNullable.of(LocalDate.of(1998, 3, 15)));
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-04 DELETE /api/v1/admin/members/{memberId}")
    class DeleteMember {

        @Test
        @DisplayName("TC-005 정상 삭제 → 200, data는 null")
        void success() throws Exception {
            mockMvc.perform(delete(BASE + "/100").with(authentication(auth())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").isEmpty());
            verify(memberService).deleteMember(eq(100L), any());
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-08 POST /api/v1/admin/members/completion")
    class CompleteTerm {

        @Test
        @DisplayName("TC-007 [예외] 소수 기수 → 400 INVALID_INPUT_VALUE")
        void rejectsFractionalTerm() throws Exception {
            mockMvc.perform(json(post(BASE + "/completion"), "{\"term\":27.8}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            verifyNoInteractions(memberService);
        }

        @Test
        @DisplayName("TC-004 정상 처리 → 200 + term, completed_count")
        void success() throws Exception {
            when(memberService.completeTerm(any())).thenReturn(new MemberCompletionResponse(27, 32));

            mockMvc.perform(json(post(BASE + "/completion"), "{\"term\":27}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.term").value(27))
                    .andExpect(jsonPath("$.data.completed_count").value(32));
        }

        @Test
        @DisplayName("TC-005 [예외] term 누락, 1보다 작은 term, DTO에 없는 필드 → 400 INVALID_INPUT_VALUE")
        void validation() throws Exception {
            for (String body : List.of("{}", "{\"term\":0}", "{\"term\":27,\"expected_count\":32}")) {
                mockMvc.perform(json(post(BASE + "/completion"), body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
            }
            verifyNoInteractions(memberService);
        }
    }
}
