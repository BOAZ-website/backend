package com.boaz.backend.domain.admin.service;

import com.boaz.backend.domain.admin.dto.response.GroupLeaderAccountResponse;
import com.boaz.backend.domain.admin.dto.response.HostAccountResponse;
import com.boaz.backend.domain.admin.dto.response.HostAccountResponse.GroupRef;
import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.GroupLeaderAccountRepository;
import com.boaz.backend.domain.admin.repository.GroupLeaderAccountRepository.LeaderAccountRow;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.StudyKind;
import com.boaz.backend.domain.attendance.service.GroupProgressPolicy;
import com.boaz.backend.global.common.enums.Track;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HostAccountServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 1);

    @InjectMocks HostAccountService hostAccountService;

    @Mock GroupLeaderAccountRepository groupLeaderAccountRepository;
    @Mock GroupProgressPolicy groupProgressPolicy;

    @BeforeEach
    void setUp() {
        when(groupProgressPolicy.today()).thenReturn(TODAY);
    }

    /** 쿼리 한 행. 리더와 계정 칸은 사람마다 같은 값을 넣는다. */
    private record Row(Long groupId, String groupName, GroupType groupType, StudyKind studyKind,
                       Long memberId, String name, String nameSuffix, Integer term, Track track,
                       Long adminId, String username, Admin.Role role, Admin.TeamName teamName, Boolean isLeader)
            implements LeaderAccountRow {

        @Override public Long getGroupId() { return groupId; }
        @Override public String getGroupName() { return groupName; }
        @Override public GroupType getGroupType() { return groupType; }
        @Override public StudyKind getStudyKind() { return studyKind; }
        @Override public Long getMemberId() { return memberId; }
        @Override public String getName() { return name; }
        @Override public String getNameSuffix() { return nameSuffix; }
        @Override public Integer getTerm() { return term; }
        @Override public Track getTrack() { return track; }
        @Override public Long getAdminId() { return adminId; }
        @Override public String getUsername() { return username; }
        @Override public Admin.Role getRole() { return role; }
        @Override public Admin.TeamName getTeamName() { return teamName; }
        @Override public Boolean getIsLeader() { return isLeader; }
    }

    private static Row advRow(Long groupId, String groupName, Long memberId, String name, Long adminId,
                              Admin.Role role, Admin.TeamName team, boolean isLeader) {
        return new Row(groupId, groupName, GroupType.ADV_TEAM, null, memberId, name, null, 27, Track.ANALYSIS,
                adminId, adminId == null ? null : "user" + adminId, adminId == null ? null : role,
                adminId == null ? null : team, adminId == null ? null : isLeader);
    }

    private static Row studyRow(Long groupId, String groupName, StudyKind kind, Long memberId, String name,
                                Long adminId, Admin.Role role, Admin.TeamName team, boolean isLeader) {
        return new Row(groupId, groupName, GroupType.STUDY, kind, memberId, name, null, 27, Track.ANALYSIS,
                adminId, adminId == null ? null : "user" + adminId, adminId == null ? null : role,
                adminId == null ? null : team, adminId == null ? null : isLeader);
    }

    @Nested
    @DisplayName("ADMIN-09 계정이 있는 그룹 리더 목록 조회")
    class GetHostAccounts {

        @Test
        @DisplayName("TC-001 한 사람의 여러 그룹을 한 행으로 묶어 ADV 팀·스터디 배열로 나누고, 쿼리의 사람·그룹 순서를 지킨다")
        void groupByMember() {
            when(groupLeaderAccountRepository.findInProgressLeadersWithAccount(TODAY)).thenReturn(List.of(
                    advRow(10L, "A팀", 100L, "김민수", 42L, Admin.Role.TEAM, Admin.TeamName.서비스운영팀, true),
                    studyRow(21L, "K8s 스터디", StudyKind.GENERAL, 100L, "김민수", 42L,
                            Admin.Role.TEAM, Admin.TeamName.서비스운영팀, true),
                    studyRow(20L, "SQL 스터디", StudyKind.MENMEN, 100L, "김민수", 42L,
                            Admin.Role.TEAM, Admin.TeamName.서비스운영팀, true),
                    advRow(11L, "B팀", 101L, "이서연", 43L, Admin.Role.HOST, Admin.TeamName.그룹리더, false)));

            List<HostAccountResponse> result = hostAccountService.getHostAccounts();

            assertThat(result).extracting(HostAccountResponse::getMemberId).containsExactly(100L, 101L);
            HostAccountResponse minsu = result.get(0);
            assertThat(minsu.getAdvTeams()).containsExactly(new GroupRef(10L, "A팀"));
            assertThat(minsu.getStudyTeams())
                    .containsExactly(new GroupRef(21L, "K8s 스터디"), new GroupRef(20L, "SQL 스터디"));
            assertThat(result.get(1).getAdvTeams()).containsExactly(new GroupRef(11L, "B팀"));
            assertThat(result.get(1).getStudyTeams()).isEmpty();
        }

        @Test
        @DisplayName("TC-002 운영진 겸임은 팀 이름·팀장 여부를 채우고, HOST는 team_name null·is_leader false다")
        void operatorAndHostFields() {
            when(groupLeaderAccountRepository.findInProgressLeadersWithAccount(TODAY)).thenReturn(List.of(
                    advRow(10L, "A팀", 100L, "김민수", 42L, Admin.Role.TEAM, Admin.TeamName.서비스운영팀, true),
                    advRow(11L, "B팀", 101L, "이서연", 43L, Admin.Role.HOST, Admin.TeamName.그룹리더, false)));

            List<HostAccountResponse> result = hostAccountService.getHostAccounts();

            assertThat(result)
                    .extracting(HostAccountResponse::getAdminId, HostAccountResponse::getUsername,
                            HostAccountResponse::getRole, HostAccountResponse::getTeamName,
                            HostAccountResponse::getIsLeader)
                    .containsExactly(
                            tuple(42L, "user42", Admin.Role.TEAM, Admin.TeamName.서비스운영팀, true),
                            tuple(43L, "user43", Admin.Role.HOST, null, false));
        }

        @Test
        @DisplayName("TC-003 진행 중 그룹 리더가 없으면 빈 배열")
        void empty() {
            when(groupLeaderAccountRepository.findInProgressLeadersWithAccount(TODAY)).thenReturn(List.of());

            assertThat(hostAccountService.getHostAccounts()).isEmpty();
        }
    }

    @Nested
    @DisplayName("ADMIN-13 그룹 리더 계정 현황 조회")
    class GetGroupLeaderAccounts {

        @Test
        @DisplayName("TC-001 그룹 종류와 오늘 날짜로 조회해 그룹마다 한 행을 순서대로 돌려주고, 계정이 없는 리더는 계정 칸이 null이다")
        void rowPerGroup() {
            when(groupLeaderAccountRepository.findInProgressLeaders(GroupType.STUDY, TODAY)).thenReturn(List.of(
                    studyRow(20L, "A조", StudyKind.MENMEN, 101L, "이서연", 43L,
                            Admin.Role.TEAM, Admin.TeamName.운영지원팀, false),
                    studyRow(24L, "쿠버네티스 스터디", StudyKind.GENERAL, 102L, "박지훈", null, null, null, false)));

            List<GroupLeaderAccountResponse> result = hostAccountService.getGroupLeaderAccounts(GroupType.STUDY);

            assertThat(result)
                    .extracting(GroupLeaderAccountResponse::getGroupId, GroupLeaderAccountResponse::getGroupName,
                            GroupLeaderAccountResponse::getGroupType, GroupLeaderAccountResponse::getStudyKind,
                            GroupLeaderAccountResponse::getMemberId, GroupLeaderAccountResponse::getAdminId,
                            GroupLeaderAccountResponse::getUsername, GroupLeaderAccountResponse::getRole)
                    .containsExactly(
                            tuple(20L, "A조", GroupType.STUDY, StudyKind.MENMEN, 101L, 43L, "user43", Admin.Role.TEAM),
                            tuple(24L, "쿠버네티스 스터디", GroupType.STUDY, StudyKind.GENERAL, 102L, null, null, null));
        }

        @Test
        @DisplayName("TC-002 display_name은 이름에 suffix를 구분자 없이 붙이고, suffix가 없으면 이름 그대로다")
        void displayName() {
            when(groupLeaderAccountRepository.findInProgressLeaders(GroupType.ADV_TEAM, TODAY)).thenReturn(List.of(
                    new Row(10L, "A팀", GroupType.ADV_TEAM, null, 100L, "김민수", "98", 27, Track.ENGINEERING,
                            null, null, null, null, null),
                    advRow(11L, "B팀", 101L, "이서연", null, null, null, false)));

            assertThat(hostAccountService.getGroupLeaderAccounts(GroupType.ADV_TEAM))
                    .extracting(GroupLeaderAccountResponse::getName, GroupLeaderAccountResponse::getDisplayName,
                            GroupLeaderAccountResponse::getStudyKind)
                    .containsExactly(tuple("김민수", "김민수98", null), tuple("이서연", "이서연", null));
        }

        @Test
        @DisplayName("TC-003 진행 중 그룹이 없으면 빈 배열")
        void empty() {
            when(groupLeaderAccountRepository.findInProgressLeaders(ActivityGroup.GroupType.ADV_TEAM, TODAY))
                    .thenReturn(List.of());

            assertThat(hostAccountService.getGroupLeaderAccounts(GroupType.ADV_TEAM)).isEmpty();
        }
    }
}
