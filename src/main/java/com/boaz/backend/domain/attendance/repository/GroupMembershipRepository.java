package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.global.common.enums.Track;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface GroupMembershipRepository extends JpaRepository<GroupMembership, Long> {

    /** 그룹별 구성원 수(ATT-24). 구성원이 없는 그룹은 결과에 없다. */
    @Query("""
            SELECT gm.groupId AS groupId, COUNT(gm) AS memberCount
            FROM GroupMembership gm
            WHERE gm.groupId IN :groupIds
            GROUP BY gm.groupId
            """)
    List<MemberCount> countByGroupIdIn(@Param("groupIds") Collection<Long> groupIds);

    interface MemberCount {
        Long getGroupId();

        Long getMemberCount();
    }

    /**
     * 등록들이 이미 속한 같은 유형(ADV 팀 또는 멘멘)의 살아 있는 그룹 소속. 등록 id 오름차순. 그룹 생성(ATT-26)·구성원
     * 배정(ATT-29)·등록 수정(ATT-21)이 등록을 배타 잠금한 뒤 READ COMMITTED 일반 읽기로 부른다. 잠금 읽기로 바꾸면 다른 그룹 행을 공유 잠금해
     * 맞바꾸기 배정끼리 교착된다(그룹 X → 다른 그룹 S).
     */
    default List<MembershipOwner> findSameKind(Collection<Long> enrollmentIds, ActivityGroup.Kind kind) {
        return switch (kind) {
            case ADV_TEAM -> findInLiveGroups(enrollmentIds, ActivityGroup.GroupType.ADV_TEAM, null);
            case MENMEN -> findInLiveGroups(enrollmentIds, ActivityGroup.GroupType.STUDY, ActivityGroup.StudyKind.MENMEN);
            case GENERAL -> throw new IllegalArgumentException("일반 스터디는 여러 그룹에 속할 수 있다");
        };
    }

    @Query("""
            SELECT gm.enrollmentId AS enrollmentId, m.name AS name, m.nameSuffix AS nameSuffix, g.track AS track
            FROM GroupMembership gm
            JOIN ActivityGroup g ON g.id = gm.groupId AND g.deletedAt IS NULL
            JOIN MemberEnrollment e ON e.id = gm.enrollmentId
            JOIN Member m ON m.id = e.memberId
            WHERE gm.enrollmentId IN :enrollmentIds AND g.groupType = :groupType
              AND (:studyKind IS NULL OR g.studyKind = :studyKind)
            ORDER BY gm.enrollmentId
            """)
    List<MembershipOwner> findInLiveGroups(@Param("enrollmentIds") Collection<Long> enrollmentIds,
                                           @Param("groupType") ActivityGroup.GroupType groupType,
                                           @Param("studyKind") ActivityGroup.StudyKind studyKind);

    interface MembershipOwner {
        Long getEnrollmentId();

        String getName();

        String getNameSuffix();

        /** 소속 그룹의 부문. */
        Track getTrack();

        /** 명단(ATT-18)과 같은 표기: 이름 뒤에 동명이인 표시. */
        default String displayName() {
            return getNameSuffix() == null ? getName() : getName() + getNameSuffix();
        }
    }

    /**
     * 이 그룹의 구성원인지(ATT-29). 그룹과 대상 등록을 배타 잠금한 뒤 READ COMMITTED 일반 읽기로 부른다. 이 그룹에 넣고
     * 빼는 쪽(ATT-29·30)은 그룹 X로, 등록 기준으로 지우는 쪽(등록 취소)은 등록 X로 직렬화되므로 읽은 값이 최신이다.
     */
    boolean existsByGroupIdAndEnrollmentId(Long groupId, Long enrollmentId);

    /**
     * 구성원 해제(ATT-30). 지운 행 수를 돌려준다. 호출하는 쪽은 그룹 행을 배타 잠금하고 대상 등록을 공유 잠금한 뒤
     * 부른다(이유는 {@code GroupMembershipService.release}).
     */
    @Modifying
    @Query("DELETE FROM GroupMembership gm WHERE gm.groupId = :groupId AND gm.enrollmentId = :enrollmentId")
    int deleteMember(@Param("groupId") Long groupId, @Param("enrollmentId") Long enrollmentId);

    /**
     * 등록 취소(ATT-22)가 그 등록의 소속을 모두 지운다. 지운 행 수를 돌려준다. 호출하는 쪽은 등록 행을 먼저 배타 잠금하고,
     * 그룹장 이력 확인(잠금 읽기)보다 먼저 부른다(이유는 {@code RosterCommandService.cancelEnrollment}).
     */
    @Modifying
    @Query("DELETE FROM GroupMembership gm WHERE gm.enrollmentId = :enrollmentId")
    int deleteByEnrollmentId(@Param("enrollmentId") Long enrollmentId);

    /** 반기 삭제(ATT-83)가 그 반기 그룹들(삭제 표시한 그룹 포함)의 소속을 지운다. 호출하는 쪽은 반기를 배타 잠금한다. */
    @Modifying
    @Query("DELETE FROM GroupMembership gm WHERE gm.groupId IN :groupIds")
    int deleteByGroupIdIn(@Param("groupIds") Collection<Long> groupIds);

    /**
     * 등록들이 속한 살아 있는 그룹(ATT-18 {@code groups[]}, 병행 결석 계산). 정렬은 호출하는 쪽이 한다. 삭제 표시한 그룹은 뺀다.
     */
    @Query("""
            SELECT gm.enrollmentId AS enrollmentId, g.id AS groupId, g.name AS name, g.groupType AS groupType,
                   g.studyKind AS studyKind, g.track AS track, gm.assignedOn AS assignedOn
            FROM GroupMembership gm
            JOIN ActivityGroup g ON g.id = gm.groupId AND g.deletedAt IS NULL
            WHERE gm.enrollmentId IN :enrollmentIds
            """)
    List<EnrollmentGroup> findLiveGroupsOf(@Param("enrollmentIds") Collection<Long> enrollmentIds);

    interface EnrollmentGroup {
        Long getEnrollmentId();

        Long getGroupId();

        String getName();

        ActivityGroup.GroupType getGroupType();

        ActivityGroup.StudyKind getStudyKind();

        Track getTrack();

        /** 배정일. 컬럼을 추가하기 전에 배정했으면 null. */
        LocalDate getAssignedOn();
    }

    /** 그룹 구성원과 회원 이름·기수·구분(ATT-25). 정렬은 호출하는 쪽이 한다. */
    @Query("""
            SELECT gm.id AS membershipId, e.id AS enrollmentId, m.id AS memberId, m.name AS name,
                   m.nameSuffix AS nameSuffix, m.term AS term, e.seasonRole AS seasonRole
            FROM GroupMembership gm
            JOIN MemberEnrollment e ON e.id = gm.enrollmentId
            JOIN Member m ON m.id = e.memberId
            WHERE gm.groupId = :groupId
            """)
    List<MemberRow> findMembers(@Param("groupId") Long groupId);

    /**
     * {@link #findMembers}를 여러 그룹에 한 번에 한다({@code AdvRosterPolicy}). 병행 포기일은 그룹 부문이 등록의 병행 부문일 때만
     * 준다. 같은 회원이 본래 부문 팀에도 있으면 그 행은 null이다.
     */
    @Query("""
            SELECT gm.groupId AS groupId, gm.id AS membershipId, e.id AS enrollmentId, m.id AS memberId,
                   m.name AS name, m.nameSuffix AS nameSuffix, m.term AS term, e.seasonRole AS seasonRole,
                   gm.assignedOn AS assignedOn, e.isOnLeave AS isOnLeave,
                   CASE WHEN g.track = e.parallelTrack THEN e.parallelQuitOn ELSE NULL END AS parallelQuitOn
            FROM GroupMembership gm
            JOIN ActivityGroup g ON g.id = gm.groupId
            JOIN MemberEnrollment e ON e.id = gm.enrollmentId
            JOIN Member m ON m.id = e.memberId
            WHERE gm.groupId IN :groupIds
            """)
    List<TeamMemberRow> findMembersByGroupIdIn(@Param("groupIds") Collection<Long> groupIds);

    interface TeamMemberRow extends MemberRow {
        Long getGroupId();

        /** 배정일. 컬럼을 추가하기 전에 배정했으면 null. */
        LocalDate getAssignedOn();

        Boolean getIsOnLeave();

        /** 병행 부문 그룹의 병행 포기일. 포기하지 않았거나 본래 부문 그룹이면 null. */
        LocalDate getParallelQuitOn();
    }

    interface MemberRow {
        Long getMembershipId();

        Long getEnrollmentId();

        Long getMemberId();

        String getName();

        String getNameSuffix();

        Integer getTerm();

        MemberEnrollment.SeasonRole getSeasonRole();
    }
}
