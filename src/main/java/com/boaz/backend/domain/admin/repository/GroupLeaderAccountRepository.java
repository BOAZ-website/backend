package com.boaz.backend.domain.admin.repository;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.service.GroupProgressPolicy;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

/**
 * 그룹 리더 계정 조회(ADMIN-09, ADMIN-13) 전용 쿼리. 쓰기가 없는 조회 전용 리포지토리다.
 *
 * <p>진행 중 그룹의 현재 그룹장을 그룹장 → 반기 등록 → 동아리원 → 관리자 계정 순서로 찾는다. 해임·등록 취소·그룹 삭제를
 * 거르는 조건은 MEM-03 관계 검사({@code MemberAttendanceRelationRepository.countNotEndedLeaderships})와 같다. 진행 상태
 * 조건은 다르다. MEM-03은 시작 전(DRAFT 반기) 그룹장까지 세는 {@link GroupProgressPolicy#NOT_ENDED_JPQL}을 쓰고,
 * ADMIN-09·13은 진행 중 그룹으로 한정하는 {@link GroupProgressPolicy#IN_PROGRESS_JPQL}을 쓴다.
 * <ul>
 *   <li>해임되지 않은 그룹장({@code revoked_at IS NULL})</li>
 *   <li>취소되지 않은 반기 등록({@code member_enrollment.deleted_at IS NULL})</li>
 *   <li>삭제되지 않은 그룹({@code activity_group.deleted_at IS NULL})</li>
 *   <li>진행 중 그룹({@link GroupProgressPolicy#IN_PROGRESS_JPQL}, {@code :today}는 {@link GroupProgressPolicy#today()})</li>
 * </ul>
 * 관리자 계정은 삭제되지 않은 계정만 본다. 회원당 삭제되지 않은 계정은 하나(UNIQUE {@code uk_admin_live_member})이고
 * 그룹당 현재 그룹장은 한 명(UNIQUE {@code uk_current_group_leader})이라 그룹마다 한 행이 나온다.
 *
 * <p>정렬은 리더의 기수 → 부문(enum 선언 순서) → 이름 → member id → 그룹 이름 → 그룹 id다.
 */
public interface GroupLeaderAccountRepository extends Repository<AdminGroupLeader, Long> {

    String SELECT_ROW = "SELECT g.id AS groupId, g.name AS groupName, g.groupType AS groupType,"
            + " g.studyKind AS studyKind,"
            + " m.id AS memberId, m.name AS name, m.nameSuffix AS nameSuffix, m.term AS term, m.track AS track,"
            + " a.id AS adminId, a.username AS username, a.role AS role, a.teamName AS teamName,"
            + " a.isLeader AS isLeader";

    String FROM_CURRENT_LEADER = " FROM AdminGroupLeader l"
            + " JOIN MemberEnrollment e ON e.id = l.enrollmentId AND e.deletedAt IS NULL"
            + " JOIN Member m ON m.id = e.memberId"
            + " JOIN ActivityGroup g ON g.id = l.groupId AND g.deletedAt IS NULL"
            + " JOIN ActivitySeason s ON s.id = g.activitySeasonId"
            + " LEFT JOIN SeasonPeriod p ON p.id = g.seasonPeriodId";

    String ORDER = " ORDER BY m.term, " + MemberRepository.TRACK_ORDER + ", m.name, m.id, g.name, g.id";

    /** ADMIN-13: 고른 종류의 진행 중 그룹마다 현재 그룹장과 그 계정. 계정이 없는 그룹장은 계정 칸이 NULL이다. */
    @Query(SELECT_ROW + FROM_CURRENT_LEADER
            + " LEFT JOIN Admin a ON a.memberId = m.id AND a.deletedAt IS NULL"
            + " WHERE l.revokedAt IS NULL AND g.groupType = :groupType"
            + " AND " + GroupProgressPolicy.IN_PROGRESS_JPQL
            + ORDER)
    List<LeaderAccountRow> findInProgressLeaders(@Param("groupType") ActivityGroup.GroupType groupType,
                                                 @Param("today") LocalDate today);

    /** ADMIN-09: 모든 진행 중 그룹의 현재 그룹장 중 계정이 있는 사람. 그룹 하나당 한 행이라 한 사람이 여러 행일 수 있다. */
    @Query(SELECT_ROW + FROM_CURRENT_LEADER
            + " JOIN Admin a ON a.memberId = m.id AND a.deletedAt IS NULL"
            + " WHERE l.revokedAt IS NULL"
            + " AND " + GroupProgressPolicy.IN_PROGRESS_JPQL
            + ORDER)
    List<LeaderAccountRow> findInProgressLeadersWithAccount(@Param("today") LocalDate today);

    interface LeaderAccountRow {
        Long getGroupId();

        String getGroupName();

        ActivityGroup.GroupType getGroupType();

        /** ADV 팀이면 NULL. */
        ActivityGroup.StudyKind getStudyKind();

        Long getMemberId();

        String getName();

        String getNameSuffix();

        Integer getTerm();

        Track getTrack();

        /** 이하 계정 칸은 계정이 없으면 NULL이다(ADMIN-13). */
        Long getAdminId();

        String getUsername();

        Admin.Role getRole();

        Admin.TeamName getTeamName();

        Boolean getIsLeader();

        default String getDisplayName() {
            return getNameSuffix() == null ? getName() : getName() + getNameSuffix();
        }
    }
}
