package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * ADV·스터디 출결에서 누가 구성원인지. 출석부 조회(ATT-41·48), 직접 입력(ATT-42·50), 리더 제출(ATT-69·71), 승인(ATT-46)이 함께 쓴다.
 *
 * <p>지금 그 팀에 소속된 등록({@code group_membership}) 전원이다. 휴동하거나 병행을 포기한 회원도 소속이 남아 있으면 팀원으로
 * 본다. 그 주차에 출결을 받아야 하는 팀원인지는 {@link #isTarget}이 따로 정한다.
 */
@Component
@RequiredArgsConstructor
class AdvRosterPolicy {

    /** 기수 내림차순 → 이름 → 동명이인 표시(NULL 먼저) → 등록 id. */
    private static final Comparator<TeamMemberRow> MEMBER_ORDER = Comparator
            .comparing(TeamMemberRow::getTerm, Comparator.reverseOrder())
            .thenComparing(TeamMemberRow::getName)
            .thenComparing(TeamMemberRow::getNameSuffix, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(TeamMemberRow::getEnrollmentId);

    private final GroupMembershipRepository membershipRepository;
    private final MemberEnrollmentRepository enrollmentRepository;

    /** 팀 id → 정렬한 팀원. 팀원이 없는 팀은 결과에 없다. */
    Map<Long, List<TeamMemberRow>> membersOf(Collection<Long> groupIds) {
        if (groupIds.isEmpty()) {
            return Map.of();
        }
        return membershipRepository.findMembersByGroupIdIn(groupIds).stream().sorted(MEMBER_ORDER)
                .collect(Collectors.groupingBy(TeamMemberRow::getGroupId));
    }

    /**
     * 팀원이 그 주차의 출결 대상인지. HOST 제출(ATT-69)과 미제출 결석(ATT-41)이 함께 쓴다. 대상이 아니어도 팀원이고 이미 있는
     * 기록은 그대로 둔다.
     *
     * @param weekEndDate 공통 주차 종료일
     */
    static boolean isTarget(TeamMemberRow member, LocalDate weekEndDate) {
        return !member.getIsOnLeave()
                && !isQuit(member.getParallelQuitOn(), weekEndDate)
                && !isBeforeAssignment(member.getAssignedOn(), weekEndDate);
    }

    /** 병행 포기일이 든 주차이거나 그 뒤인지. */
    static boolean isQuit(LocalDate parallelQuitOn, LocalDate weekEndDate) {
        return parallelQuitOn != null && !weekEndDate.isBefore(parallelQuitOn);
    }

    /** 배정일이 든 주차보다 앞인지. 배정일이 없으면 false다. */
    static boolean isBeforeAssignment(LocalDate assignedOn, LocalDate weekEndDate) {
        return assignedOn != null && weekEndDate.isBefore(assignedOn);
    }

    /**
     * 팀원 전원과 {@code enrollmentIds}의 등록을 공유 잠금한 뒤 다시 읽은 팀원. 휴동·포기(ATT-21)는 등록을 배타 잠금하므로,
     * 먼저 커밋됐으면 바뀐 값을 보고 이 쓰기가 먼저면 그 요청이 기다린다. 호출 조건은 {@link #lockMembers}와 같다.
     */
    List<TeamMemberRow> lockTeam(Long groupId, Collection<Long> enrollmentIds) {
        Set<Long> ids = new TreeSet<>(enrollmentIds);
        membershipRepository.findMembersByGroupIdIn(List.of(groupId)).forEach(row -> ids.add(row.getEnrollmentId()));
        if (ids.isEmpty()) {
            return List.of();
        }
        enrollmentRepository.lockForShareByIdIn(ids);
        return membershipRepository.findMembersByGroupIdIn(List.of(groupId));
    }

    /**
     * 쓰기 전에 대상 등록을 공유 잠금(id 오름차순)하고, 팀원의 등록 id를 돌려준다. 호출하는 쪽은 READ COMMITTED로 그룹을 먼저
     * 배타 잠금한다.
     *
     * <p>그룹 쓰기(ATT-28~30)는 그룹 잠금으로 줄 선다. 등록 취소(ATT-22)는 그룹을 잠그지 않고 소속을 지우므로, 등록을 잠근
     * 뒤에 소속을 읽어야 그사이 커밋된 취소를 본다.
     */
    Set<Long> lockMembers(Long groupId, Collection<Long> enrollmentIds) {
        enrollmentRepository.lockForShareByIdIn(enrollmentIds);
        return membershipRepository.findMembersByGroupIdIn(List.of(groupId)).stream()
                .map(TeamMemberRow::getEnrollmentId).collect(Collectors.toSet());
    }
}
