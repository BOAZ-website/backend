package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.security.JwtProvider;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.util.S3Service;
import com.boaz.backend.support.AuthFixtures;
import com.boaz.backend.support.TestcontainersBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.AutoConfigureTestEntityManager;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HOST 제출(ATT-68·69)부터 운영진 확인·승인(ATT-44~46)까지를 실제 필터·컨트롤러·서비스·MySQL로 잇는다. S3만 목이다.
 *
 * <p>운영진은 실제 토큰으로 부른다(JWT → 유효 권한 → {@code @PreAuthorize} → 그룹 종류별 권한). HOST 요청은 담당 그룹 권한을
 * 직접 넣은 인증을 쓴다. 그 권한이 현재 그룹장에게 파생되는 것은 {@code EffectivePermissionsTest}·{@code GroupEntryScopeGridTest}가
 * 본다. 담당 그룹 판정({@code ScopeGuard#checkGroupEntry})은 실제로 거친다. 시계는 실제 시각이고, 제출 주차(2026-08-10 시작)는
 * 이미 지난 주차다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureTestEntityManager
@Transactional
@ActiveProfiles("test")
@DisplayName("ADV 제출·승인 통합 테스트")
class SubmissionIntegrationTest extends TestcontainersBase {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13};

    @Autowired MockMvc mockMvc;
    @Autowired TestEntityManager em;
    @Autowired JwtProvider jwtProvider;
    @Autowired ObjectMapper objectMapper;
    @MockitoBean S3Service s3Service;

    private MemberEnrollment jihun;
    private MemberEnrollment seoyeon;
    private Admin host;
    private String leaderPath;
    private ActivityGroup team;
    private SeasonWeek week;
    private AttendanceFixtures fx;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        ActivitySeason season = fx.season(ActivitySeason.builder()
                .name("26-2").baseTerm(28).advTerm(27)
                .baseStartOn(LocalDate.of(2026, 7, 6)).advStartOn(LocalDate.of(2026, 7, 13))
                .vacationStudyStartOn(LocalDate.of(2026, 7, 20)).semesterStudyStartOn(LocalDate.of(2026, 9, 7))
                .year(2026).half(ActivitySeason.Half.H2).status(ActivitySeason.Status.ACTIVE)
                .advLeaderEntryFromWeekNo(3).scoreRuleSetId(fx.ruleSetId())
                .build());
        AttendanceFixtures.Schedule s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 5);
        team = fx.advTeam(season, "ADV 1팀");
        Member jihunMember = fx.member("박지훈");
        jihun = fx.enroll(jihunMember, season);
        seoyeon = fx.enroll(fx.member("이서연"), season);
        fx.addMember(team, jihun);
        fx.addMember(team, seoyeon);
        fx.assignLeader(team, jihun);
        week = s.week(6);
        host = admin("sub_it_host", Admin.Role.HOST, Admin.TeamName.그룹리더, jihunMember.getId());
        leaderPath = "/api/v1/admin/attendance/leader/groups/" + team.getId() + "/weeks/" + week.getId()
                + "/submission";
        when(s3Service.createPresignedGetUrl(any(), any(), any(), any())).thenAnswer(call ->
                new S3Service.PresignedUrl("https://s3.example.com/" + call.getArgument(1),
                        OffsetDateTime.parse("2026-08-12T12:05:00+09:00")));
        when(s3Service.exists(anyString(), anyString())).thenReturn(true);
    }

    private Admin admin(String username, Admin.Role role, Admin.TeamName teamName, Long memberId) {
        return em.persistAndFlush(Admin.builder()
                .username(username).password("{noop}pw").role(role).name(username).track(Track.ANALYSIS).term(27)
                .teamName(teamName).memberId(memberId).build());
    }

    /** 요청 사이에 영속성 컨텍스트를 비워, 다음 요청이 DB 값을 읽게 한다. */
    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        em.flush();
        em.clear();
        return mockMvc.perform(request);
    }

    private ResultActions submit(String version, String jihunStatus, String seoyeonStatus) throws Exception {
        return submit("""
                {"version": %s, "items": [{"enrollment_id": %d, "status": "%s"}, {"enrollment_id": %d, "status": "%s"}]}
                """.formatted(version, jihun.getId(), jihunStatus, seoyeon.getId(), seoyeonStatus));
    }

    private ResultActions submit(String data) throws Exception {
        return perform(multipart(HttpMethod.PUT, leaderPath)
                .file(new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE, data.getBytes()))
                .file(new MockMultipartFile("photo", "evidence.png", "image/png", PNG))
                .with(authentication(AuthFixtures.adminAuth(host,
                        Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE)))));
    }

    private MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, Admin admin) {
        return request.header("Authorization", "Bearer " + jwtProvider.generateAdminAccessToken(admin.getId(),
                admin.getUsername(), admin.getRole().name()));
    }

    private ResultActions approve(Admin admin, long submissionId, long version) throws Exception {
        return perform(withToken(patch(submissionPath(submissionId) + "/approve"), admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\": " + version + "}"));
    }

    private static String submissionPath(long submissionId) {
        return "/api/v1/admin/attendance/submissions/" + submissionId;
    }

    private static JsonNode data(ResultActions actions, ObjectMapper mapper) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsString()).get("data");
    }

    private List<?> records() {
        em.flush();
        em.clear();
        return em.getEntityManager().createNativeQuery("SELECT CONCAT(r.status, '/', r.source) FROM attendance_record r"
                        + " WHERE r.enrollment_id IN (?1, ?2) ORDER BY r.enrollment_id")
                .setParameter(1, jihun.getId()).setParameter(2, seoyeon.getId()).getResultList();
    }

    @Test
    @DisplayName("ATT-46 TC-039 HOST 제출 → 재제출 → 운영지원팀 상세 확인·승인까지 실제 요청으로 잇는다. 옛 version 승인과 두 번째 승인, "
            + "승인 뒤 재제출은 409이고 공식 기록은 재제출 값으로 한 번만 생긴다")
    void submitToApprove() throws Exception {
        Admin operator = admin("sub_it_oper", Admin.Role.TEAM, Admin.TeamName.운영지원팀, null);
        long submissionId = data(submit("null", "PRESENT", "PRESENT").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING")), objectMapper).get("submission_id").asLong();
        submit("0", "PRESENT", "REMOTE").andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(1));
        assertThat(records()).isEmpty();

        JsonNode detail = data(perform(withToken(get(submissionPath(submissionId)), operator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.is_reviewable").value(true))
                .andExpect(jsonPath("$.data.items.length()").value(2)), objectMapper);
        long photoId = detail.at("/evidences/photo/evidence_id").asLong();
        perform(withToken(get(submissionPath(submissionId) + "/evidences/" + photoId + "/url"), operator))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.is_current").value(true));

        approve(operator, submissionId, 0).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error_code").value("OPTIMISTIC_LOCK_CONFLICT"));
        assertThat(records()).isEmpty();
        approve(operator, submissionId, detail.get("version").asLong()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.reviewed_by.admin_id").value(operator.getId()))
                .andExpect(jsonPath("$.data.applied_record_count").value(2));

        approve(operator, submissionId, 2).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error_code").value("SUBMISSION_NOT_PENDING"));
        submit("2", "LATE", "LATE").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error_code").value("SUBMISSION_ALREADY_CONFIRMED"));
        perform(get(leaderPath).with(authentication(AuthFixtures.adminAuth(host,
                Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ))))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.can_submit").value(false))
                .andExpect(jsonPath("$.data.blocked_reason").value("SUBMISSION_ALREADY_CONFIRMED"));
        assertThat(records()).isEqualTo(List.of("PRESENT/SUBMISSION", "REMOTE/SUBMISSION"));
    }

    @Test
    @DisplayName("ATT-69 TC-050 제출 뒤 휴동 처리(ATT-21) → HOST 조회 → 재제출 → 승인 → 출석부 조회까지 실제 요청으로 잇는다. 휴동 회원을 넣은 "
            + "재제출은 400이고, 늦게 배정된 회원은 그 주차 항목에 넣지 않는다. 둘 다 출석부에서 미제출 결석이 아니다")
    void inactiveMembers() throws Exception {
        Admin operator = admin("sub_it_oper", Admin.Role.TEAM, Admin.TeamName.운영지원팀, null);
        MemberEnrollment haneul = fx.enroll(fx.member("정하늘"), em.find(ActivitySeason.class,
                team.getActivitySeasonId()));
        fx.addMember(team, haneul, week.getEndDate().plusDays(1));
        long submissionId = data(submit("null", "PRESENT", "PRESENT").andExpect(status().isOk()), objectMapper)
                .get("submission_id").asLong();

        perform(withToken(patch("/api/v1/admin/attendance/enrollments/" + seoyeon.getId()), operator)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\": " + seoyeon.getVersion() + ", \"is_on_leave\": true}"))
                .andExpect(status().isOk());

        perform(get(leaderPath).with(authentication(AuthFixtures.adminAuth(host,
                Set.of(Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ))))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.members.length()").value(3))
                .andExpect(jsonPath("$.data.members[1].enrollment_id").value(seoyeon.getId()))
                .andExpect(jsonPath("$.data.members[1].is_on_leave").value(true))
                .andExpect(jsonPath("$.data.members[1].item.status").value("PRESENT"))
                .andExpect(jsonPath("$.data.members[2].assigned_on").value("2026-08-17"));

        submit("0", "PRESENT", "PRESENT").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        submit("{\"version\": 0, \"items\": [{\"enrollment_id\": " + jihun.getId() + ", \"status\": \"REMOTE\"}]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.item_count").value(1));
        approve(operator, submissionId, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.applied_record_count").value(1));

        assertThat(records()).isEqualTo(List.of("REMOTE/SUBMISSION"));
        JsonNode sheet = data(perform(withToken(get("/api/v1/admin/attendance/adv/sheet")
                .param("week_id", String.valueOf(week.getId())), operator)).andExpect(status().isOk()), objectMapper)
                .at("/teams/0");
        assertThat(sheet.at("/summary/total_count").asInt()).isEqualTo(3);
        assertThat(sheet.at("/summary/missing_submission_count").asInt()).isZero();
        assertThat(sheet.at("/is_team_remote").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("ATT-46 TC-040 [예외] 실제 토큰의 유효 권한으로 막는다: 대표진은 상세 조회만 되고 승인은 403, 서비스운영팀과 HOST는 조회·승인 "
            + "모두 403, 토큰이 없으면 401. 막힌 승인은 아무것도 반영하지 않는다")
    void authorization() throws Exception {
        Admin representative = admin("sub_it_rep", Admin.Role.SUPER, Admin.TeamName.대표진, null);
        Admin service = admin("sub_it_serv", Admin.Role.TEAM, Admin.TeamName.서비스운영팀, null);
        long submissionId = data(submit("null", "PRESENT", "PRESENT").andExpect(status().isOk()), objectMapper)
                .get("submission_id").asLong();

        perform(withToken(get(submissionPath(submissionId)), representative)).andExpect(status().isOk());
        approve(representative, submissionId, 0).andExpect(status().isForbidden());
        for (Admin denied : List.of(service, host)) {
            perform(withToken(get(submissionPath(submissionId)), denied)).andExpect(status().isForbidden());
            approve(denied, submissionId, 0).andExpect(status().isForbidden());
        }
        perform(get(submissionPath(submissionId))).andExpect(status().isUnauthorized());
        perform(patch(submissionPath(submissionId) + "/approve").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\": 0}")).andExpect(status().isUnauthorized());

        assertThat(records()).isEmpty();
        perform(withToken(get(submissionPath(submissionId)), representative))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }
}
