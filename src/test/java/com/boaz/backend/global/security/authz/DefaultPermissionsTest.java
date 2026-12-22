package com.boaz.backend.global.security.authz;

import com.boaz.backend.domain.admin.entity.Admin.Role;
import com.boaz.backend.domain.admin.entity.Admin.TeamName;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Set;

import static com.boaz.backend.global.security.authz.Permission.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 기본 세트가 권한 매트릭스와 맞는지 본다.
 */
class DefaultPermissionsTest {

    @Nested
    @DisplayName("명시 키")
    class ExactKeys {

        @Test
        @DisplayName("TC-001 (MASTER, 서비스운영팀) 서운팀장은 다른 부문 서류 평가와 최종 합불 수정만 X, 나머지 전부 O")
        void master() {
            Set<Permission> actual = DefaultPermissions.of(Role.MASTER, TeamName.서비스운영팀);

            assertThat(actual).containsExactlyInAnyOrder(
                    ADMIN_ACCOUNT_READ, ADMIN_ACCOUNT_SELF_READ,
                    ADMIN_ACCOUNT_SELF_WRITE, ADMIN_ACCOUNT_WRITE,
                    ADMIN_ACCOUNT_CREATE_DELETE, ADMIN_PERMISSION_READ, ADMIN_PERMISSION_WRITE, AUDIT_LOG_READ,
                    CONTENT_WRITE,
                    RECRUITMENT_NOTICE_READ, RECRUITMENT_NOTICE_WRITE, APPLICANT_CSV_READ,
                    APPLICATION_DELETE_ALL, PRE_NOTIFICATION_READ, PRE_NOTIFICATION_DELETE,
                    MEMBER_PROMOTION_WRITE,
                    ATTENDANCE_BASE_READ, ATTENDANCE_BASE_WRITE,
                    ATTENDANCE_ADV_READ, ATTENDANCE_ADV_WRITE,
                    ATTENDANCE_STUDY_READ, ATTENDANCE_STUDY_WRITE,
                    ATTENDANCE_EVENT_READ, ATTENDANCE_EVENT_WRITE,
                    ATTENDANCE_SCORE_READ, ATTENDANCE_SCORE_WRITE,
                    SEASON_CONFIG_WRITE, ATTENDANCE_ROSTER_WRITE, ATTENDANCE_GROUP_WRITE,
                    ATTENDANCE_ADV_ENTRY_READ, ATTENDANCE_ADV_ENTRY_WRITE,
                    ATTENDANCE_STUDY_ENTRY_READ, ATTENDANCE_STUDY_ENTRY_WRITE,
                    HOST_ACCOUNT_READ, HOST_ACCOUNT_WRITE,
                    SCORE_RULE_READ, SCORE_RULE_WRITE,
                    EVALUATION_OWN_TRACK_WRITE, FINAL_DECISION_READ,
                    MEMBER_ALL_READ, MEMBER_ALL_WRITE, MEMBER_ACTIVE_READ, MEMBER_ACTIVE_WRITE);
        }

        @Test
        @DisplayName("TC-002 MASTER 는 최고 권한이 아니다. 다른 부문 서류 평가와 최종 합불 수정은 갖지 않는다")
        void masterHasNoAllTrackEvaluationOrFinalDecisionWrite() {
            assertThat(DefaultPermissions.of(Role.MASTER, TeamName.서비스운영팀))
                    .contains(EVALUATION_OWN_TRACK_WRITE, FINAL_DECISION_READ)
                    .doesNotContain(EVALUATION_ALL_TRACK_WRITE, FINAL_DECISION_WRITE);
        }

        @Test
        @DisplayName("TC-003 (SUPER, 대표진) 대표진")
        void representative() {
            Set<Permission> actual = DefaultPermissions.of(Role.SUPER, TeamName.대표진);

            assertThat(actual).containsExactlyInAnyOrder(
                    ADMIN_ACCOUNT_READ, ADMIN_ACCOUNT_SELF_READ, ADMIN_ACCOUNT_SELF_WRITE,
                    ADMIN_PERMISSION_READ,
                    RECRUITMENT_NOTICE_READ, PRE_NOTIFICATION_READ,
                    ATTENDANCE_BASE_READ, ATTENDANCE_ADV_READ, ATTENDANCE_STUDY_READ,
                    ATTENDANCE_EVENT_READ, ATTENDANCE_SCORE_READ,
                    ATTENDANCE_ADV_ENTRY_READ, ATTENDANCE_STUDY_ENTRY_READ,
                    HOST_ACCOUNT_READ,
                    SCORE_RULE_READ, SCORE_RULE_WRITE,
                    EVALUATION_OWN_TRACK_WRITE,
                    FINAL_DECISION_READ, FINAL_DECISION_WRITE,
                    MEMBER_ALL_READ, MEMBER_ALL_WRITE, MEMBER_ACTIVE_READ);
        }

        @Test
        @DisplayName("TC-004 (SUPER, 차기대표진)은 대표진과 다른 부문 서류 평가 1행만 다르다")
        void nextRepresentative() {
            Set<Permission> rep = DefaultPermissions.of(Role.SUPER, TeamName.대표진);
            Set<Permission> next = DefaultPermissions.of(Role.SUPER, TeamName.차기대표진);

            assertThat(next).contains(EVALUATION_ALL_TRACK_WRITE);
            assertThat(next).containsAll(rep);
            assertThat(diff(next, rep)).containsExactly(EVALUATION_ALL_TRACK_WRITE);
            assertThat(diff(rep, next)).isEmpty();
        }

        @Test
        @DisplayName("TC-005 (TEAM, 서비스운영팀)은 계정 조회, 감사 로그, 콘텐츠, 리크루팅. 출결은 전부 X")
        void serviceOperationTeam() {
            Set<Permission> actual = DefaultPermissions.of(Role.TEAM, TeamName.서비스운영팀);

            assertThat(actual).containsExactlyInAnyOrder(
                    ADMIN_ACCOUNT_READ, ADMIN_ACCOUNT_SELF_READ, ADMIN_ACCOUNT_SELF_WRITE,
                    ADMIN_PERMISSION_READ, AUDIT_LOG_READ,
                    CONTENT_WRITE,
                    RECRUITMENT_NOTICE_READ, RECRUITMENT_NOTICE_WRITE, APPLICANT_CSV_READ,
                    APPLICATION_DELETE_ALL, PRE_NOTIFICATION_READ, PRE_NOTIFICATION_DELETE,
                    MEMBER_PROMOTION_WRITE,
                    EVALUATION_OWN_TRACK_WRITE, FINAL_DECISION_READ,
                    MEMBER_ALL_READ, MEMBER_ALL_WRITE, MEMBER_ACTIVE_READ, MEMBER_ACTIVE_WRITE);

            assertThat(actual).noneMatch(p -> p.name().startsWith("ATTENDANCE_"));
            assertThat(actual).doesNotContain(ADMIN_PERMISSION_WRITE);
        }

        @Test
        @DisplayName("TC-006 (TEAM, 운영지원팀)은 출결 전반, 점수 규칙, HOST 계정 발급. 계정 목록 조회는 X")
        void operationSupportTeam() {
            Set<Permission> actual = DefaultPermissions.of(Role.TEAM, TeamName.운영지원팀);

            assertThat(actual).containsExactlyInAnyOrder(
                    ADMIN_ACCOUNT_SELF_READ, ADMIN_ACCOUNT_SELF_WRITE,
                    ADMIN_PERMISSION_READ,
                    ATTENDANCE_BASE_READ, ATTENDANCE_BASE_WRITE,
                    ATTENDANCE_ADV_READ, ATTENDANCE_ADV_WRITE,
                    ATTENDANCE_STUDY_READ, ATTENDANCE_STUDY_WRITE,
                    ATTENDANCE_EVENT_READ, ATTENDANCE_EVENT_WRITE,
                    ATTENDANCE_SCORE_READ, ATTENDANCE_SCORE_WRITE,
                    SEASON_CONFIG_WRITE, ATTENDANCE_ROSTER_WRITE, ATTENDANCE_GROUP_WRITE,
                    ATTENDANCE_ADV_ENTRY_READ, ATTENDANCE_ADV_ENTRY_WRITE,
                    ATTENDANCE_STUDY_ENTRY_READ, ATTENDANCE_STUDY_ENTRY_WRITE,
                    HOST_ACCOUNT_READ, HOST_ACCOUNT_WRITE,
                    SCORE_RULE_READ, SCORE_RULE_WRITE,
                    EVALUATION_OWN_TRACK_WRITE, FINAL_DECISION_READ,
                    MEMBER_ALL_READ, MEMBER_ALL_WRITE, MEMBER_ACTIVE_READ, MEMBER_ACTIVE_WRITE);

            assertThat(actual).doesNotContain(ADMIN_ACCOUNT_READ);
        }

        @Test
        @DisplayName("TC-007 (HOST, 그룹리더)는 스터디장과 ADV 팀장을 합친 키. 본인 계정 수정 하나뿐이고 빈 집합이 아니다")
        void groupLeader() {
            Set<Permission> actual = DefaultPermissions.of(Role.HOST, TeamName.그룹리더);

            assertThat(actual).containsExactly(ADMIN_ACCOUNT_SELF_WRITE);
            // 매트릭스 "본인 계정 정보 조회 (R)" HOST = X
            assertThat(actual).doesNotContain(ADMIN_ACCOUNT_SELF_READ);
        }

        @Test
        @DisplayName("TC-017 계정별 권한 부여(ADMIN_PERMISSION_WRITE)는 (MASTER, 서비스운영팀)만 기본으로 갖는다")
        void onlyMasterHasPermissionWrite() {
            for (Role role : Role.values()) {
                for (TeamName teamName : TeamName.values()) {
                    boolean expected = role == Role.MASTER && teamName == TeamName.서비스운영팀;
                    assertThat(DefaultPermissions.of(role, teamName).contains(ADMIN_PERMISSION_WRITE))
                            .as("(%s, %s)", role, teamName)
                            .isEqualTo(expected);
                }
            }
        }
    }

    @Nested
    @DisplayName("출결-03 반기 설정·명단 권한")
    class SeasonPermissions {

        @Test
        @DisplayName("TC-018 반기 설정(SEASON_CONFIG_WRITE)·반기 명단(ATTENDANCE_ROSTER_WRITE)은 MASTER와 운영지원팀만 기본으로 갖는다")
        void onlyMasterAndOperationSupportHaveSeasonPermissions() {
            for (Role role : Role.values()) {
                for (TeamName teamName : TeamName.values()) {
                    boolean expected = role == Role.MASTER && teamName == TeamName.서비스운영팀
                            || role == Role.TEAM && teamName == TeamName.운영지원팀;
                    Set<Permission> actual = DefaultPermissions.of(role, teamName);
                    assertThat(actual.contains(SEASON_CONFIG_WRITE)).as("(%s, %s) 반기 설정", role, teamName)
                            .isEqualTo(expected);
                    assertThat(actual.contains(ATTENDANCE_ROSTER_WRITE)).as("(%s, %s) 반기 명단", role, teamName)
                            .isEqualTo(expected);
                }
            }
        }
    }

    @Nested
    @DisplayName("출결-04 그룹 권한")
    class GroupPermissions {

        @Test
        @DisplayName("TC-019 그룹 관리(ATTENDANCE_GROUP_WRITE)는 MASTER와 운영지원팀만 기본으로 갖는다. SUPER(대표진·차기대표진)는 갖지 않는다")
        void onlyMasterAndOperationSupportHaveGroupWrite() {
            for (Role role : Role.values()) {
                for (TeamName teamName : TeamName.values()) {
                    boolean expected = role == Role.MASTER && teamName == TeamName.서비스운영팀
                            || role == Role.TEAM && teamName == TeamName.운영지원팀;
                    assertThat(DefaultPermissions.of(role, teamName).contains(ATTENDANCE_GROUP_WRITE))
                            .as("(%s, %s) 그룹 관리", role, teamName)
                            .isEqualTo(expected);
                }
            }
        }

        @Test
        @DisplayName("TC-020 그룹 관리 권한은 계정별 커스텀으로 추가·회수할 수 있다")
        void groupWriteIsCustomizable() {
            assertThat(ATTENDANCE_GROUP_WRITE.isCustomizable()).isTrue();
            assertThat(ATTENDANCE_GROUP_WRITE.getDisplayName()).isEqualTo("그룹 관리 (CUD)");
        }
    }

    @Nested
    @DisplayName("TEAM 폴백: 기타 운영진")
    class Fallback {

        @ParameterizedTest(name = "(TEAM, {0}): 기타 운영진 기본 세트")
        @EnumSource(value = TeamName.class, names = {"디자인팀", "자료연구팀", "기획팀", "대외협력팀"})
        void otherTeams(TeamName teamName) {
            assertThat(DefaultPermissions.of(Role.TEAM, teamName)).containsExactlyInAnyOrder(
                    ADMIN_ACCOUNT_SELF_READ, ADMIN_ACCOUNT_SELF_WRITE,
                    EVALUATION_OWN_TRACK_WRITE, FINAL_DECISION_READ,
                    MEMBER_ACTIVE_READ);
        }

        @Test
        @DisplayName("TC-008 명시 키가 폴백보다 먼저다. (TEAM, 운영지원팀)은 폴백을 받지 않는다")
        void exactBeatsFallback() {
            assertThat(DefaultPermissions.of(Role.TEAM, TeamName.운영지원팀))
                    .isNotEqualTo(DefaultPermissions.of(Role.TEAM, TeamName.기획팀));
        }

        @ParameterizedTest(name = "(TEAM, {0}): 권한 0")
        @DisplayName("TC-009 매트릭스에 없는 TEAM 조합은 권한 0")
        @EnumSource(value = TeamName.class, names = {"대표진", "차기대표진", "그룹리더"})
        void teamWithNonTeamName(TeamName teamName) {
            assertThat(DefaultPermissions.of(Role.TEAM, teamName)).isEmpty();
        }
    }

    @Nested
    @DisplayName("isValidCombination: 계정 저장 때 조합을 거르는 기준")
    class ValidCombination {

        @ParameterizedTest(name = "{0} + {1}")
        @DisplayName("TC-010 매트릭스에 있는 명시 키는 유효하다")
        @CsvSource({
                "MASTER, 서비스운영팀",
                "SUPER, 대표진",
                "SUPER, 차기대표진",
                "TEAM, 서비스운영팀",
                "TEAM, 운영지원팀",
                "HOST, 그룹리더"
        })
        void exactKeysAreValid(Role role, TeamName teamName) {
            assertThat(DefaultPermissions.isValidCombination(role, teamName)).isTrue();
        }

        @ParameterizedTest(name = "(TEAM, {0})")
        @DisplayName("TC-011 폴백이 닿는 네 팀도 유효하다")
        @EnumSource(value = TeamName.class, names = {"디자인팀", "자료연구팀", "기획팀", "대외협력팀"})
        void fallbackTeamsAreValid(TeamName teamName) {
            assertThat(DefaultPermissions.isValidCombination(Role.TEAM, teamName)).isTrue();
        }

        @ParameterizedTest(name = "{0} + {1}")
        @DisplayName("TC-012 매트릭스에 없는 조합은 유효하지 않다")
        @CsvSource({
                "TEAM, 대표진",
                "TEAM, 차기대표진",
                "TEAM, 그룹리더",
                "SUPER, 그룹리더",
                "SUPER, 서비스운영팀",
                "MASTER, 기획팀",
                "HOST, 기획팀"
        })
        void unknownCombinationsAreInvalid(Role role, TeamName teamName) {
            assertThat(DefaultPermissions.isValidCombination(role, teamName)).isFalse();
        }

        @Test
        @DisplayName("TC-013 유효하지 않은 조합은 언제나 권한 0이다")
        void invalidImpliesNoPermission() {
            for (Role role : Role.values()) {
                for (TeamName teamName : TeamName.values()) {
                    if (!DefaultPermissions.isValidCombination(role, teamName)) {
                        assertThat(DefaultPermissions.of(role, teamName))
                                .as("(%s, %s)", role, teamName)
                                .isEmpty();
                    }
                }
            }
        }
    }

    @Nested
    @DisplayName("표에 없는 조합은 빈 집합")
    class NoKey {

        @Test
        @DisplayName("TC-014 (SUPER, 그룹리더) 처럼 의미 없는 조합은 권한 0")
        void superGroupLeader() {
            assertThat(DefaultPermissions.of(Role.SUPER, TeamName.그룹리더)).isEmpty();
        }

        @Test
        @DisplayName("TC-015 HOST 에는 폴백이 없다. (HOST, 기획팀)은 권한 0")
        void hostWithoutGroupLeaderTeam() {
            assertThat(DefaultPermissions.of(Role.HOST, TeamName.기획팀)).isEmpty();
        }

        @Test
        @DisplayName("TC-016 MASTER 에도 폴백이 없다. (MASTER, 기획팀)은 권한 0")
        void masterWithOtherTeam() {
            assertThat(DefaultPermissions.of(Role.MASTER, TeamName.기획팀)).isEmpty();
        }
    }

    private static Set<Permission> diff(Set<Permission> a, Set<Permission> b) {
        return a.stream().filter(p -> !b.contains(p)).collect(java.util.stream.Collectors.toSet());
    }
}
