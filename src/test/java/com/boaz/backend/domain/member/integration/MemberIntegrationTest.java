package com.boaz.backend.domain.member.integration;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.entity.Member.Status;
import com.boaz.backend.domain.member.repository.MemberRepository;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 다른 테스트 데이터와 섞이지 않도록 기수는 90번대를 쓴다. MEM-06은 기수 필터가 없어서 1, 2기를 써서 목록 앞에 오게 한다.
 * 출결 데이터({@link AttendanceFixtures})의 반기는 다른 테스트와 겹치지 않게 2090년대를 쓴다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureTestEntityManager
@Transactional
@ActiveProfiles("test")
@DisplayName("동아리원 통합 테스트")
class MemberIntegrationTest extends TestcontainersBase {

    @Autowired MockMvc mockMvc;
    @Autowired MemberRepository memberRepository;
    @Autowired AdminRepository adminRepository;
    @Autowired JwtProvider jwtProvider;
    @Autowired EntityManager em;
    @Autowired TestEntityManager tem;

    private static final String BASE = "/api/v1/admin/members";

    private Admin master;

    @BeforeEach
    void setUp() {
        master = saveAdmin("it_master", Admin.Role.MASTER, Admin.TeamName.서비스운영팀, null);
    }

    private Admin saveAdmin(String username, Admin.Role role, Admin.TeamName team, Long memberId) {
        return adminRepository.save(Admin.builder()
                .username(username).password("ENC").role(role).name("관리자").track(Track.ANALYSIS).term(25)
                .teamName(team).memberId(memberId).isLeader(false)
                .build());
    }

    private Member saveMember(String name, int term, Track track, Status status) {
        return saveMember(name, term, track, status, null, null);
    }

    private Member saveMember(String name, int term, Track track, Status status, String suffix, LocalDate birthDate) {
        return memberRepository.save(Member.builder()
                .name(name).term(term).track(track).status(status).nameSuffix(suffix).birthDate(birthDate)
                .build());
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, Admin as) throws Exception {
        String token = jwtProvider.generateAdminAccessToken(as.getId(), as.getUsername(), as.getRole().name());
        return mockMvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return perform(request, master);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private AttendanceFixtures attendance() {
        em.flush();
        return new AttendanceFixtures(tem);
    }

    /** ACTIVE 반기에 등록하고 병행 부문을 넣는다. 등록 API가 없어 병행 부문은 SQL로 넣는다. */
    private MemberEnrollment enrollWithParallelTrack(Member member, ActivitySeason season, Track parallelTrack) {
        MemberEnrollment enrollment = attendance().enroll(member, season);
        em.createNativeQuery("UPDATE member_enrollment SET parallel_track = ?1 WHERE id = ?2")
                .setParameter(1, parallelTrack.name()).setParameter(2, enrollment.getId()).executeUpdate();
        return enrollment;
    }

    private Member reload(Member member) {
        em.flush();
        em.clear();
        return memberRepository.findById(member.getId()).orElseThrow();
    }

    @Nested
    @DisplayName("MEM-01 동아리원 목록 조회")
    class GetMembers {

        @Test
        @DisplayName("TC-010 삭제되지 않은 요청 상태의 회원을 track(enum 순서) → name 순서로 돌려주고, 운영진 계정의 팀을 채운다")
        void filterAndSort() throws Exception {
            Member eng = saveMember("가", 91, Track.ENGINEERING, Status.ACTIVE);
            Member anaB = saveMember("나", 91, Track.ANALYSIS, Status.ACTIVE);
            Member vis = saveMember("다", 91, Track.VISUALIZATION, Status.ACTIVE);
            Member anaA = saveMember("가", 91, Track.ANALYSIS, Status.ACTIVE);
            saveMember("수료", 91, Track.ANALYSIS, Status.COMPLETED);
            saveMember("다른기수", 92, Track.ANALYSIS, Status.ACTIVE);
            saveMember("삭제", 91, Track.ANALYSIS, Status.ACTIVE).softDelete();
            saveAdmin("it_team", Admin.Role.TEAM, Admin.TeamName.기획팀, anaA.getId());

            perform(get(BASE).param("status", "ACTIVE").param("term", "91"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[*].member_id").value(contains(
                            anaA.getId().intValue(), anaB.getId().intValue(), vis.getId().intValue(), eng.getId().intValue())))
                    .andExpect(jsonPath("$.data[0].team_name").value("기획팀"))
                    .andExpect(jsonPath("$.data[0].is_leader").value(false))
                    .andExpect(jsonPath("$.data[1].team_name").isEmpty());
        }

        @Test
        @DisplayName("TC-011 [예외] 기타 운영진(활동 기수 조회만 보유)은 ACTIVE 목록은 보고, 다른 상태가 섞이면 403 ACCESS_DENIED")
        void fallbackTeam() throws Exception {
            Admin planner = saveAdmin("it_planner", Admin.Role.TEAM, Admin.TeamName.기획팀, null);

            perform(get(BASE).param("status", "ACTIVE"), planner).andExpect(status().isOk());
            perform(get(BASE).param("status", "ACTIVE,COMPLETED"), planner)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error_code").value("ACCESS_DENIED"));
        }

        @Test
        @DisplayName("TC-015 parallel_track은 ACTIVE 반기 등록의 병행 부문이고, 다른 반기에만 등록했거나 병행하지 않으면 null")
        void parallelTrack() throws Exception {
            Member parallel = saveMember("가", 91, Track.ANALYSIS, Status.ACTIVE);
            Member archivedOnly = saveMember("나", 91, Track.ANALYSIS, Status.ACTIVE);
            Member notParallel = saveMember("다", 91, Track.ANALYSIS, Status.ACTIVE);
            ActivitySeason active = attendance().season(2090, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
            ActivitySeason archived = attendance().season(2090, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            enrollWithParallelTrack(parallel, active, Track.ENGINEERING);
            enrollWithParallelTrack(archivedOnly, archived, Track.ENGINEERING);
            attendance().enroll(notParallel, active);

            perform(get(BASE).param("status", "ACTIVE").param("term", "91"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[*].member_id").value(contains(
                            parallel.getId().intValue(), archivedOnly.getId().intValue(), notParallel.getId().intValue())))
                    .andExpect(jsonPath("$.data[0].parallel_track").value("ENGINEERING"))
                    .andExpect(jsonPath("$.data[1].parallel_track").isEmpty())
                    .andExpect(jsonPath("$.data[2].parallel_track").isEmpty());
        }
    }

    @Nested
    @DisplayName("MEM-07 동아리원 단건 조회")
    class GetMember {

        @Test
        @DisplayName("TC-004 [예외] 기타 운영진이 수료 회원을 조회하면 403, ACTIVE 회원은 200")
        void targetStatus() throws Exception {
            Admin planner = saveAdmin("it_planner", Admin.Role.TEAM, Admin.TeamName.기획팀, null);
            Member completed = saveMember("수료", 91, Track.ANALYSIS, Status.COMPLETED);
            Member active = saveMember("활동", 91, Track.ANALYSIS, Status.ACTIVE);

            perform(get(BASE + "/" + completed.getId()), planner).andExpect(status().isForbidden());
            perform(get(BASE + "/" + active.getId()), planner)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.member_id").value(active.getId()));
        }

        @Test
        @DisplayName("TC-007 parallel_track은 ACTIVE 반기 등록의 병행 부문이다")
        void parallelTrack() throws Exception {
            Member member = saveMember("가", 91, Track.ANALYSIS, Status.ACTIVE);
            ActivitySeason season = attendance().season(2090, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
            enrollWithParallelTrack(member, season, Track.VISUALIZATION);

            perform(get(BASE + "/" + member.getId()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.parallel_track").value("VISUALIZATION"));
        }
    }

    @Nested
    @DisplayName("MEM-06 탈퇴, 미수료, 제명 동아리원 목록 조회")
    class GetWithdrawnMembers {

        @Test
        @DisplayName("TC-005 세 상태만 term → track → name 순서로 7명씩 돌려주고, 범위 밖 페이지는 빈 목록이다")
        void pagination() throws Exception {
            for (int i = 0; i < 7; i++) {
                saveMember("탈퇴" + i, 2, Track.ANALYSIS, Status.WITHDRAWN);
            }
            Member first = saveMember("미수료", 1, Track.ENGINEERING, Status.NOT_COMPLETED);
            saveMember("제명", 2, Track.VISUALIZATION, Status.EXPELLED);
            saveMember("활동", 1, Track.ANALYSIS, Status.ACTIVE);
            saveMember("수료", 1, Track.ANALYSIS, Status.COMPLETED);

            perform(get(BASE + "/withdrawn"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total_size").value(9))
                    .andExpect(jsonPath("$.data.total_pages").value(2))
                    .andExpect(jsonPath("$.data.current_size").value(7))
                    .andExpect(jsonPath("$.data.has_next").value(true))
                    .andExpect(jsonPath("$.data.members[0].member_id").value(first.getId()))
                    .andExpect(jsonPath("$.data.members[1].name").value("탈퇴0"));
            perform(get(BASE + "/withdrawn").param("page", "2"))
                    .andExpect(jsonPath("$.data.current_size").value(2))
                    .andExpect(jsonPath("$.data.members[1].name").value("제명"));
            perform(get(BASE + "/withdrawn").param("page", "5"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.current_page").value(5))
                    .andExpect(jsonPath("$.data.members").isEmpty());
        }

        @Test
        @DisplayName("TC-009 parallel_track은 ACTIVE 반기 등록의 병행 부문이다")
        void parallelTrack() throws Exception {
            Member member = saveMember("탈퇴", 1, Track.ANALYSIS, Status.WITHDRAWN);
            ActivitySeason season = attendance().season(2090, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
            enrollWithParallelTrack(member, season, Track.ENGINEERING);

            perform(get(BASE + "/withdrawn"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.members[?(@.member_id == " + member.getId() + ")].parallel_track")
                            .value(contains("ENGINEERING")));
        }
    }

    @Nested
    @DisplayName("MEM-05 운영진 계정 생성용 동아리원 목록 조회")
    class GetAccountOptions {

        @Test
        @DisplayName("TC-003 ACTIVE 회원을 term → track → name 순서로 돌려주고, 운영진 계정 보유자는 빼고, HOST는 admin_id를 채운다")
        void options() throws Exception {
            Member later = saveMember("가", 92, Track.ANALYSIS, Status.ACTIVE);
            Member host = saveMember("나", 91, Track.ENGINEERING, Status.ACTIVE);
            Member early = saveMember("다", 91, Track.ANALYSIS, Status.ACTIVE);
            Member operator = saveMember("라", 91, Track.ANALYSIS, Status.ACTIVE);
            saveMember("수료", 91, Track.ANALYSIS, Status.COMPLETED);
            Admin hostAdmin = saveAdmin("it_host", Admin.Role.HOST, Admin.TeamName.그룹리더, host.getId());
            saveAdmin("it_super", Admin.Role.SUPER, Admin.TeamName.대표진, operator.getId());

            perform(get(BASE + "/options"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[?(@.term >= 91)].member_id").value(contains(
                            early.getId().intValue(), host.getId().intValue(), later.getId().intValue())))
                    .andExpect(jsonPath("$.data[?(@.member_id == " + host.getId() + ")].admin_id")
                            .value(contains(hostAdmin.getId().intValue())));
        }
    }

    @Nested
    @DisplayName("MEM-02 동아리원 직접 등록")
    class CreateMember {

        @Test
        @DisplayName("TC-014 같은 기수, 부문, 이름의 회원이 있으면 두 회원 모두 suffix가 붙고, 기존 회원의 version이 오른다")
        void duplicateName() throws Exception {
            Member existing = saveMember("김보아즈", 91, Track.ANALYSIS, Status.COMPLETED, null, LocalDate.of(1998, 3, 15));
            em.flush();

            perform(json(post(BASE), "{\"name\":\"김보아즈\",\"term\":91,\"track\":\"ANALYSIS\","
                    + "\"status\":\"ACTIVE\",\"birth_date\":\"2003-01-01\"}"))
                    .andExpect(status().isCreated());

            Member reloaded = reload(existing);
            assertThat(reloaded.getNameSuffix()).isEqualTo("98");
            assertThat(reloaded.getVersion()).isEqualTo(1L);
            assertThat(memberRepository.findSameIdentityForUpdate(91, Track.ANALYSIS, "김보아즈"))
                    .extracting(Member::getDisplayName).containsExactly("김보아즈98", "김보아즈03");
        }
    }

    @Nested
    @DisplayName("MEM-03 동아리원 정보 수정")
    class UpdateMember {

        @Test
        @DisplayName("TC-022 저장하면 version이 1 오르고, 같은 값만 보내면 version이 그대로다")
        void version() throws Exception {
            Member member = saveMember("가", 91, Track.ANALYSIS, Status.ACTIVE);
            em.flush();

            perform(json(patch(BASE + "/" + member.getId()), "{\"version\":0,\"phone\":\"010-0000-0000\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.version").value(1));
            perform(json(patch(BASE + "/" + member.getId()), "{\"version\":1,\"phone\":\"010-0000-0000\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.version").value(1));
            perform(json(patch(BASE + "/" + member.getId()), "{\"version\":0,\"phone\":\"010-1111-1111\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("OPTIMISTIC_LOCK_CONFLICT"));
        }

        @Test
        @DisplayName("TC-023 수료 회원의 이름과 부문을 정정하면 활성 HOST 계정의 복사본도 바뀌고, 삭제된 계정은 그대로다")
        void identityCorrection() throws Exception {
            Member member = saveMember("가", 91, Track.ANALYSIS, Status.COMPLETED);
            Admin deleted = saveAdmin("it_old", Admin.Role.TEAM, Admin.TeamName.기획팀, member.getId());
            deleted.softDelete();
            em.flush();
            Admin host = saveAdmin("it_host", Admin.Role.HOST, Admin.TeamName.그룹리더, member.getId());
            em.flush();

            perform(json(patch(BASE + "/" + member.getId()), "{\"version\":0,\"name\":\"나\",\"track\":\"ENGINEERING\"}"))
                    .andExpect(status().isOk());

            em.flush();
            em.clear();
            Admin reloadedHost = adminRepository.findById(host.getId()).orElseThrow();
            Admin reloadedDeleted = adminRepository.findById(deleted.getId()).orElseThrow();
            assertThat(reloadedHost.getName()).isEqualTo("나");
            assertThat(reloadedHost.getTrack()).isEqualTo(Track.ENGINEERING);
            assertThat(reloadedDeleted.getName()).isEqualTo("관리자");
            assertThat(reloadedDeleted.getTrack()).isEqualTo(Track.ANALYSIS);
        }

        @Test
        @DisplayName("TC-029 [예외] 진행 중·시작 전 그룹의 현재 그룹장을 탈퇴·제명으로 바꾸면 활성 계정보다 먼저 409 MEMBER_IS_GROUP_LEADER")
        void currentGroupLeader() throws Exception {
            Member activeLeader = saveMember("가", 91, Track.ANALYSIS, Status.ACTIVE);
            Member draftLeader = saveMember("나", 91, Track.ANALYSIS, Status.COMPLETED);
            saveAdmin("it_host", Admin.Role.HOST, Admin.TeamName.그룹리더, activeLeader.getId());
            AttendanceFixtures fx = attendance();
            ActivitySeason active = fx.season(2090, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
            ActivitySeason draft = fx.season(2091, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            fx.assignLeader(fx.advTeam(active, "ADV 팀"), fx.enroll(activeLeader, active));
            fx.assignLeader(fx.advTeam(draft, "다음 반기 ADV 팀"), fx.enroll(draftLeader, draft));

            perform(json(patch(BASE + "/" + activeLeader.getId()), "{\"version\":0,\"status\":\"WITHDRAWN\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("MEMBER_IS_GROUP_LEADER"));
            perform(json(patch(BASE + "/" + draftLeader.getId()), "{\"version\":0,\"status\":\"EXPELLED\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("MEMBER_IS_GROUP_LEADER"));
            assertThat(reload(activeLeader).getStatus()).isEqualTo(Status.ACTIVE);
        }

        @Test
        @DisplayName("TC-030 종료된 그룹(ARCHIVED 반기)의 그룹장은 리더 조건에서 빠져 탈퇴로 바꿀 수 있고, 활성 HOST가 남아 있으면 409 MEMBER_HAS_ACTIVE_ADMIN")
        void endedGroupLeader() throws Exception {
            Member member = saveMember("가", 91, Track.ANALYSIS, Status.COMPLETED);
            Member withHost = saveMember("나", 91, Track.ANALYSIS, Status.COMPLETED);
            saveAdmin("it_host", Admin.Role.HOST, Admin.TeamName.그룹리더, withHost.getId());
            AttendanceFixtures fx = attendance();
            ActivitySeason archived = fx.season(2090, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            fx.assignLeader(fx.advTeam(archived, "지난 반기 ADV 팀"), fx.enroll(member, archived));
            fx.assignLeader(fx.advTeam(archived, "지난 반기 ADV 팀 2"), fx.enroll(withHost, archived));

            perform(json(patch(BASE + "/" + member.getId()), "{\"version\":0,\"status\":\"WITHDRAWN\"}"))
                    .andExpect(status().isOk());
            perform(json(patch(BASE + "/" + withHost.getId()), "{\"version\":0,\"status\":\"WITHDRAWN\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("MEMBER_HAS_ACTIVE_ADMIN"));
            assertThat(reload(member).getStatus()).isEqualTo(Status.WITHDRAWN);
        }
    }

    @Nested
    @DisplayName("MEM-04 동아리원 오등록 삭제")
    class DeleteMember {

        @Test
        @DisplayName("TC-006 삭제하면 단건 조회가 404이고, 삭제된 계정이라도 참조가 있으면 409 MEMBER_HAS_ADMIN_REFERENCES")
        void deleteAndReference() throws Exception {
            Member target = saveMember("가", 91, Track.ANALYSIS, Status.COMPLETED);
            Member referenced = saveMember("나", 91, Track.ANALYSIS, Status.COMPLETED);
            saveAdmin("it_old", Admin.Role.TEAM, Admin.TeamName.기획팀, referenced.getId()).softDelete();
            em.flush();

            perform(delete(BASE + "/" + target.getId())).andExpect(status().isOk());
            perform(get(BASE + "/" + target.getId()))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error_code").value("MEMBER_NOT_FOUND"));
            perform(delete(BASE + "/" + target.getId())).andExpect(status().isNotFound());
            perform(delete(BASE + "/" + referenced.getId()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("MEMBER_HAS_ADMIN_REFERENCES"));
        }

        @Test
        @DisplayName("TC-010 [예외] 지난 반기라도 취소되지 않은 반기 등록이 있으면 409 MEMBER_HAS_ENROLLMENTS이고, 등록을 취소하면 삭제된다")
        void liveEnrollment() throws Exception {
            Member member = saveMember("가", 91, Track.ANALYSIS, Status.COMPLETED);
            ActivitySeason archived = attendance().season(2090, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            MemberEnrollment enrollment = attendance().enroll(member, archived);

            perform(delete(BASE + "/" + member.getId()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("MEMBER_HAS_ENROLLMENTS"));

            em.createNativeQuery("UPDATE member_enrollment SET deleted_at = NOW() WHERE id = ?1")
                    .setParameter(1, enrollment.getId()).executeUpdate();
            perform(delete(BASE + "/" + member.getId())).andExpect(status().isOk());
        }
    }

    @Nested
    @DisplayName("MEM-08 기수 일괄 수료 처리")
    class CompleteTerm {

        @Test
        @DisplayName("TC-006 해당 기수의 ACTIVE 회원만 COMPLETED로 바꾸고 version을 올린다. 다른 상태나 다른 기수의 회원은 그대로다")
        void completesOnlyTargets() throws Exception {
            Member a = saveMember("가", 91, Track.ANALYSIS, Status.ACTIVE);
            Member b = saveMember("나", 91, Track.ENGINEERING, Status.ACTIVE);
            Member withdrawn = saveMember("다", 91, Track.ANALYSIS, Status.WITHDRAWN);
            Member otherTerm = saveMember("라", 92, Track.ANALYSIS, Status.ACTIVE);
            em.flush();

            perform(json(post(BASE + "/completion"), "{\"term\":91}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.completed_count").value(2));

            assertThat(reload(a).getStatus()).isEqualTo(Status.COMPLETED);
            assertThat(reload(a).getVersion()).isEqualTo(1L);
            assertThat(reload(b).getStatus()).isEqualTo(Status.COMPLETED);
            assertThat(reload(withdrawn).getStatus()).isEqualTo(Status.WITHDRAWN);
            assertThat(reload(otherTerm).getStatus()).isEqualTo(Status.ACTIVE);

            perform(json(post(BASE + "/completion"), "{\"term\":91}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error_code").value("MEMBER_NO_ACTIVE_IN_TERM"));
        }
    }
}
