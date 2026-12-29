package com.boaz.backend.domain.attendance.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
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
 * HOST 스터디 회차 제출(ATT-70·71)부터 운영진 확인·승인(ATT-44·46)과 출결표(ATT-48)까지를 실제 필터·컨트롤러·서비스·MySQL로 잇는다.
 * S3만 목이다. 계정과 권한을 넣는 방법은 {@link SubmissionIntegrationTest}와 같다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureTestEntityManager
@Transactional
@ActiveProfiles("test")
@DisplayName("스터디 제출·승인 통합 테스트")
class StudySubmissionIntegrationTest extends TestcontainersBase {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13};

    @Autowired MockMvc mockMvc;
    @Autowired TestEntityManager em;
    @Autowired JwtProvider jwtProvider;
    @Autowired ObjectMapper objectMapper;
    @MockitoBean S3Service s3Service;

    private MemberEnrollment jihun;
    private MemberEnrollment seoyeon;
    private Admin host;
    private ActivityGroup study;
    private String leaderPath;

    @BeforeEach
    void setUp() {
        AttendanceFixtures fx = new AttendanceFixtures(em);
        ActivitySeason season = fx.season(ActivitySeason.builder()
                .name("26-2").baseTerm(28).advTerm(27)
                .baseStartOn(LocalDate.of(2026, 7, 6)).advStartOn(LocalDate.of(2026, 7, 13))
                .vacationStudyStartOn(LocalDate.of(2026, 7, 20)).semesterStudyStartOn(LocalDate.of(2026, 9, 7))
                .year(2026).half(ActivitySeason.Half.H2).status(ActivitySeason.Status.ACTIVE)
                .advLeaderEntryFromWeekNo(3).scoreRuleSetId(fx.ruleSetId())
                .build());
        AttendanceFixtures.Schedule s = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 23),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 13), 5);
        fx.baseWeekdays(season);
        study = fx.generalStudy(s.period(SeasonPeriod.Type.VACATION), "SQL 스터디");
        Member jihunMember = fx.member("박지훈");
        jihun = fx.enroll(jihunMember, season);
        seoyeon = fx.enroll(fx.member("이서연"), season);
        fx.addMember(study, jihun);
        fx.addMember(study, seoyeon);
        fx.assignLeader(study, jihun);
        host = admin("study_it_host", Admin.Role.HOST, Admin.TeamName.그룹리더, jihunMember.getId());
        leaderPath = "/api/v1/admin/attendance/leader/groups/" + study.getId() + "/rounds/1/submission";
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

    private ResultActions submit(String version, String heldOn, String jihunStatus) throws Exception {
        String data = """
                {"version": %s, "held_on": "%s", "items": [
                  {"enrollment_id": %d, "study_row": "GENERAL", "status": "%s"},
                  {"enrollment_id": %d, "study_row": "GENERAL", "status": "PRESENT"}]}
                """.formatted(version, heldOn, jihun.getId(), jihunStatus, seoyeon.getId());
        return perform(multipart(HttpMethod.PUT, leaderPath)
                .file(new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE, data.getBytes()))
                .file(new MockMultipartFile("photo", "evidence.png", "image/png", PNG))
                .with(authentication(AuthFixtures.adminAuth(host,
                        Set.of(Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE)))));
    }

    private MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, Admin admin) {
        return request.header("Authorization", "Bearer " + jwtProvider.generateAdminAccessToken(admin.getId(),
                admin.getUsername(), admin.getRole().name()));
    }

    private ResultActions approve(Admin admin, long submissionId, String body) throws Exception {
        return perform(withToken(patch(submissionPath(submissionId) + "/approve"), admin)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String submissionPath(long submissionId) {
        return "/api/v1/admin/attendance/submissions/" + submissionId;
    }

    private static JsonNode data(ResultActions actions, ObjectMapper mapper) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsString()).get("data");
    }

    /** 출결표(ATT-48)의 1회차 상태와 박지훈의 출석 횟수를 확인한다. */
    private void assertSheet(Admin admin, String displayStatus, int confirmedRounds) throws Exception {
        perform(withToken(get("/api/v1/admin/attendance/study/groups/" + study.getId() + "/rounds"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rounds[0].display_status").value(displayStatus));
        assertThat(confirmed()).isEqualTo(confirmedRounds);
    }

    private int confirmed() {
        return ((Number) em.getEntityManager().createNativeQuery("SELECT COUNT(*) FROM study_round WHERE group_id = ?1")
                .setParameter(1, study.getId()).getSingleResult()).intValue();
    }

    private List<?> records() {
        em.flush();
        em.clear();
        return em.getEntityManager().createNativeQuery("SELECT CONCAT(d.held_on, '/', r.status, '/', r.source)"
                        + " FROM attendance_record r JOIN attendance_session s ON s.id = r.session_id"
                        + " JOIN study_round d ON d.id = s.study_round_id WHERE d.group_id = ?1 ORDER BY r.enrollment_id")
                .setParameter(1, study.getId()).getResultList();
    }

    @Test
    @DisplayName("ATT-46 TC-045 HOST 지각 제출 → 사유와 함께 승인 → 정정 제출 → 승인까지 실제 요청으로 잇는다. 회차는 하나이고 공식 기록은 승인할 "
            + "때만 바뀐다")
    void submitApproveCorrect() throws Exception {
        Admin operator = admin("study_it_oper", Admin.Role.TEAM, Admin.TeamName.운영지원팀, null);
        long submissionId = data(submit("null", "2026-07-31", "ABSENT_STUDY").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.week.week_no").value(4)), objectMapper).get("submission_id").asLong();
        assertSheet(operator, "PENDING", 0);

        perform(withToken(get(submissionPath(submissionId)), operator)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.held_on").value("2026-07-31"))
                .andExpect(jsonPath("$.data.round_no").value(1));
        approve(operator, submissionId, "{\"version\": 0}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error_code").value("INVALID_INPUT_VALUE"));
        assertThat(records()).isEmpty();
        approve(operator, submissionId, "{\"version\": 0, \"reason\": \"보강 일정 사전 연락 확인\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.study_round.round_no").value(1))
                .andExpect(jsonPath("$.data.study_round.held_on").value("2026-07-31"))
                .andExpect(jsonPath("$.data.sessions[0].study_row").value("GENERAL"));
        assertSheet(operator, "CONFIRMED", 1);

        submit("1", "2026-07-29", "PRESENT").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.version").value(2));
        assertThat(records()).isEqualTo(List.of("2026-07-31/ABSENT_STUDY/SUBMISSION", "2026-07-31/PRESENT/SUBMISSION"));

        approve(operator, submissionId, "{\"version\": 2, \"reason\": \"진행 사진으로 출석 확인\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(3));
        assertThat(records()).isEqualTo(List.of("2026-07-29/PRESENT/SUBMISSION", "2026-07-29/PRESENT/SUBMISSION"));
        assertSheet(operator, "CONFIRMED", 1);
        perform(get(leaderPath).with(authentication(AuthFixtures.adminAuth(host,
                Set.of(Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ))))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.can_submit").value(true))
                .andExpect(jsonPath("$.data.suggested_round_no").value(2));
    }

    @Test
    @DisplayName("ATT-46 TC-046 [예외] 실제 토큰의 유효 권한으로 막는다: 대표진은 상세 조회만 되고 승인은 403, 서비스운영팀과 HOST는 모두 "
            + "403, 토큰이 없으면 401이다")
    void authorization() throws Exception {
        Admin representative = admin("study_it_rep", Admin.Role.SUPER, Admin.TeamName.대표진, null);
        Admin service = admin("study_it_serv", Admin.Role.TEAM, Admin.TeamName.서비스운영팀, null);
        long submissionId = data(submit("null", "2026-07-31", "PRESENT").andExpect(status().isOk()), objectMapper)
                .get("submission_id").asLong();

        perform(withToken(get(submissionPath(submissionId)), representative)).andExpect(status().isOk());
        approve(representative, submissionId, "{\"version\": 0}").andExpect(status().isForbidden());
        for (Admin denied : List.of(service, host)) {
            perform(withToken(get(submissionPath(submissionId)), denied)).andExpect(status().isForbidden());
            approve(denied, submissionId, "{\"version\": 0}").andExpect(status().isForbidden());
        }
        perform(get(submissionPath(submissionId))).andExpect(status().isUnauthorized());
        assertThat(records()).isEmpty();
    }
}
