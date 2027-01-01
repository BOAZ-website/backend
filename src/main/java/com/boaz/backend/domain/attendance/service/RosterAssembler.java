package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.EnrollmentGroup;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.RosterRow;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.TermEnrollment;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 명단 행 응답(ATT-18 {@code enrollments[]})을 만든다. 명단 조회(ATT-18)와 명단 쓰기(ATT-19·21)가 같은 모양으로 돌려준다.
 *
 * <p>소속 그룹은 삭제한 그룹을 빼고 종류(ADV 팀 → 스터디) → 이름 순으로 준다. 트랜잭션은 호출한 쪽 것을 쓴다.
 */
@Component
@RequiredArgsConstructor
class RosterAssembler {

    /** ATT-18 {@code groups[]}: 종류(ADV_TEAM → STUDY) → 이름 → 그룹 id. */
    private static final Comparator<EnrollmentGroup> GROUP_ORDER = Comparator
            .comparing(EnrollmentGroup::getGroupType)
            .thenComparing(EnrollmentGroup::getName)
            .thenComparing(EnrollmentGroup::getGroupId);

    private final MemberEnrollmentRepository enrollmentRepository;
    private final GroupMembershipRepository membershipRepository;

    /** 행 순서를 그대로 지킨다. 병행 회원의 BASE·ADV 등록과 소속 그룹은 한 번에 읽는다. */
    List<RosterResponse.Enrollment> toResponses(List<RosterRow> rows) {
        Map<Long, List<TermEnrollment>> termEnrollments = termEnrollmentsOf(rows);
        Map<Long, List<RosterResponse.Group>> groups = groupsOf(rows);
        return rows.stream()
                .map(row -> toResponse(row, termEnrollments.getOrDefault(row.member().getId(), List.of()),
                        groups.getOrDefault(row.enrollment().getId(), List.of())))
                .toList();
    }

    RosterResponse.Enrollment toResponse(RosterRow row) {
        return toResponses(List.of(row)).get(0);
    }

    private Map<Long, List<TermEnrollment>> termEnrollmentsOf(List<RosterRow> rows) {
        List<Long> parallelMemberIds = rows.stream()
                .filter(r -> r.enrollment().getParallelTrack() != null)
                .map(r -> r.member().getId())
                .distinct()
                .toList();
        if (parallelMemberIds.isEmpty()) {
            return Map.of();
        }
        return enrollmentRepository.findLiveTermEnrollments(parallelMemberIds).stream()
                .collect(Collectors.groupingBy(TermEnrollment::getMemberId));
    }

    private Map<Long, List<RosterResponse.Group>> groupsOf(List<RosterRow> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        List<Long> enrollmentIds = rows.stream().map(r -> r.enrollment().getId()).toList();
        return membershipRepository.findLiveGroupsOf(enrollmentIds).stream()
                .sorted(GROUP_ORDER)
                .collect(Collectors.groupingBy(EnrollmentGroup::getEnrollmentId,
                        Collectors.mapping(g -> new RosterResponse.Group(g.getGroupId(), g.getName(), g.getGroupType(),
                                g.getStudyKind()), Collectors.toList())));
    }

    private static RosterResponse.Enrollment toResponse(RosterRow row, List<TermEnrollment> termEnrollments,
                                                        List<RosterResponse.Group> groups) {
        MemberEnrollment enrollment = row.enrollment();
        Member member = row.member();
        return new RosterResponse.Enrollment(enrollment.getId(), member.getId(), member.getName(),
                member.getNameSuffix(), member.getTerm(), member.getTrack(), member.getStatus(),
                enrollment.getSeasonRole(), enrollment.getMenmenJoined(),
                enrollment.getBaseSessionPresented(), enrollment.getIsOnLeave(), enrollment.getParallelTrack(),
                enrollment.getParallelQuitOn(), enrollment.getParallelQuitType(), enrollment.getParallelQuitReason(),
                isParallelCompleted(enrollment.getParallelTrack(), member, termEnrollments), enrollment.getNote(),
                groups, enrollment.isCancelled(), enrollment.getVersion());
    }

    /**
     * 병행 수료 여부. 병행하지 않으면 null이다. 같은 회원의 BASE·ADV 등록이 모두 같은 병행 부문으로 있고, 두 반기가 모두
     * ARCHIVED이며, 회원이 COMPLETED이면 true다. 두 등록 가운데 하나라도 병행을 포기했으면 false다.
     *
     * <p>병행 결석 초과 감점({@code PARALLEL_ABSENCE})을 받은 반기도 false여야 하지만, 점수 고정본이 아직 없어 보지 않는다.
     * 반기 종료(ATT-11)를 만들 때 더한다. 지금은 반기를 ARCHIVED로 바꾸는 API가 없다.
     */
    static Boolean isParallelCompleted(Track parallelTrack, Member member, List<TermEnrollment> termEnrollments) {
        if (parallelTrack == null) {
            return null;
        }
        return member.getStatus() == Member.Status.COMPLETED
                && hasArchived(termEnrollments, SeasonRole.BASE, parallelTrack)
                && hasArchived(termEnrollments, SeasonRole.ADV, parallelTrack);
    }

    private static boolean hasArchived(List<TermEnrollment> termEnrollments, SeasonRole role, Track parallelTrack) {
        return termEnrollments.stream().anyMatch(e -> e.getSeasonRole() == role
                && e.getParallelTrack() == parallelTrack
                && e.getParallelQuitOn() == null
                && e.getSeasonStatus() == ActivitySeason.Status.ARCHIVED);
    }
}
