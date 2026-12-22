package com.boaz.backend.domain.admin.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.security.JwtProvider;
import com.boaz.backend.support.TestcontainersBase;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.AutoConfigureTestEntityManager;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 그룹 리더 계정 조회를 실제 보안 설정·JWT·MySQL로 끝까지 확인한다. 출결 데이터({@link AttendanceFixtures})의 반기는 다른
 * 테스트와 겹치지 않게 2091년을 쓴다. 기간이 미래라 스터디도 실제 시계로 진행 중이다. 다른 테스트가 남긴 행과 섞이지 않게
 * 응답은 이 테스트가 만든 회원의 행만 JSONPath 필터로 본다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureTestEntityManager
@Transactional
@ActiveProfiles("test")
@DisplayName("그룹 리더 계정 조회 통합 테스트")
class HostAccountIntegrationTest extends TestcontainersBase {

    private static final String BASE = "/api/v1/admin/host-accounts";

    @Autowired MockMvc mockMvc;
    @Autowired AdminRepository adminRepository;
    @Autowired JwtProvider jwtProvider;
    @Autowired EntityManager em;
    @Autowired TestEntityManager tem;

    private AttendanceFixtures fx;
    private ActivitySeason active;
    private Admin master;
    private Admin support;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(tem);
        active = fx.season(2091, ActivitySeason.Half.H1, ActivitySeason.Status.ACTIVE);
        master = saveAdmin("it_master", Admin.Role.MASTER, Admin.TeamName.서비스운영팀, null);
        support = saveAdmin("it_support", Admin.Role.TEAM, Admin.TeamName.운영지원팀, null);
    }

    private Admin saveAdmin(String username, Admin.Role role, Admin.TeamName team, Long memberId) {
        return adminRepository.save(Admin.builder()
                .username(username).password("ENC").role(role).name("관리자").track(Track.ANALYSIS).term(25)
                .teamName(team).memberId(memberId).isLeader(false)
                .build());
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, Admin as) throws Exception {
        em.flush();
        String token = jwtProvider.generateAdminAccessToken(as.getId(), as.getUsername(), as.getRole().name());
        return mockMvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private static String rowsOf(Member member) {
        return "$.data[?(@.member_id == " + member.getId() + ")]";
    }

    @Nested
    @DisplayName("ADMIN-09 계정이 있는 그룹 리더 목록 조회")
    class GetHostAccounts {

        @Test
        @DisplayName("TC-010 운영진 겸임 리더는 ADMIN-01과 이 목록에 모두 나오고, HOST 리더는 이 목록에만, 계정 없는 리더는 어디에도 나오지 않는다")
        void operatorInBothLists() throws Exception {
            Member opMember = fx.member("겸임", null, 91, Track.ANALYSIS, Member.Status.ACTIVE);
            Admin op = saveAdmin("it_op", Admin.Role.TEAM, Admin.TeamName.기획팀, opMember.getId());
            Member hostMember = fx.member("리더", null, 91, Track.VISUALIZATION, Member.Status.ACTIVE);
            Admin host = fx.admin(hostMember);
            Member noAccount = fx.member("발급전", null, 91, Track.ENGINEERING, Member.Status.ACTIVE);
            ActivityGroup team = fx.advTeam(active, "it ADV");
            ActivityGroup study = fx.generalStudy(fx.period(active, SeasonPeriod.Type.SEMESTER), "it 스터디");
            MemberEnrollment opEnrollment = fx.enroll(opMember, active);
            fx.assignLeader(team, opEnrollment);
            fx.assignLeader(study, opEnrollment);
            fx.assignLeader(fx.advTeam(active, "it ADV 2"), fx.enroll(hostMember, active));
            fx.assignLeader(fx.advTeam(active, "it ADV 3"), fx.enroll(noAccount, active));

            perform(get(BASE), master)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(rowsOf(opMember) + ".admin_id").value(contains(op.getId().intValue())))
                    .andExpect(jsonPath(rowsOf(opMember) + ".role").value(contains("TEAM")))
                    .andExpect(jsonPath(rowsOf(opMember) + ".team_name").value(contains("기획팀")))
                    .andExpect(jsonPath(rowsOf(opMember) + ".adv_teams[*].group_id")
                            .value(contains(team.getId().intValue())))
                    .andExpect(jsonPath(rowsOf(opMember) + ".study_teams[*].group_id")
                            .value(contains(study.getId().intValue())))
                    .andExpect(jsonPath(rowsOf(hostMember) + ".admin_id").value(contains(host.getId().intValue())))
                    .andExpect(jsonPath(rowsOf(hostMember) + ".role").value(contains("HOST")))
                    .andExpect(jsonPath(rowsOf(hostMember) + ".is_leader").value(contains(false)))
                    .andExpect(jsonPath(rowsOf(noAccount)).value(empty()));

            perform(get("/api/v1/admin/accounts"), master)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(rowsOf(opMember) + ".admin_id").value(contains(op.getId().intValue())))
                    .andExpect(jsonPath(rowsOf(hostMember)).value(empty()));
        }
    }

    @Nested
    @DisplayName("ADMIN-13 그룹 리더 계정 현황 조회")
    class GetGroupLeaderAccounts {

        @Test
        @DisplayName("TC-013 운영지원팀이 ADV·스터디 탭을 각각 조회하면 그 종류의 진행 중 그룹 행이 나오고 계정 없는 리더도 포함한다. HOST 계정은 403")
        void tabsAndPermission() throws Exception {
            Member advLeader = fx.member("팀장", null, 91, Track.ANALYSIS, Member.Status.ACTIVE);
            Admin advAccount = fx.admin(advLeader);
            Member studyLeader = fx.member("스터디장", null, 91, Track.ANALYSIS, Member.Status.ACTIVE);
            ActivityGroup team = fx.advTeam(active, "it ADV");
            ActivityGroup study = fx.generalStudy(fx.period(active, SeasonPeriod.Type.SEMESTER), "it 스터디");
            fx.assignLeader(team, fx.enroll(advLeader, active));
            fx.assignLeader(study, fx.enroll(studyLeader, active));

            perform(get(BASE + "/groups").param("group_type", "ADV_TEAM"), support)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(rowsOf(advLeader) + ".group_id").value(contains(team.getId().intValue())))
                    .andExpect(jsonPath(rowsOf(advLeader) + ".admin_id")
                            .value(contains(advAccount.getId().intValue())))
                    .andExpect(jsonPath(rowsOf(advLeader) + ".username").value(contains(advAccount.getUsername())))
                    .andExpect(jsonPath(rowsOf(studyLeader)).value(empty()));
            perform(get(BASE + "/groups").param("group_type", "STUDY"), support)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(rowsOf(studyLeader) + ".group_id").value(contains(study.getId().intValue())))
                    .andExpect(jsonPath(rowsOf(studyLeader) + ".study_kind").value(contains("GENERAL")))
                    .andExpect(jsonPath(rowsOf(studyLeader) + ".admin_id").value(contains((Object) null)))
                    .andExpect(jsonPath(rowsOf(studyLeader) + ".username").value(contains((Object) null)))
                    .andExpect(jsonPath(rowsOf(studyLeader) + ".role").value(contains((Object) null)))
                    .andExpect(jsonPath(rowsOf(advLeader)).value(empty()));

            perform(get(BASE + "/groups").param("group_type", "STUDY"), advAccount)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }
    }
}
