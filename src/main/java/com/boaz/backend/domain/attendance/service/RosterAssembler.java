package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.RosterRow;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.TermEnrollment;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 명단 행 응답(ATT-18 {@code enrollments[]})을 만든다. 명단 조회(ATT-18)와 명단 쓰기(ATT-19·21)가 같은 모양으로 돌려준다.
 *
 * <p>소속 그룹(group_membership)은 테이블이 아직 없어 빈 배열로 준다. 트랜잭션은 호출한 쪽 것을 쓴다.
 */
@Component
@RequiredArgsConstructor
class RosterAssembler {

    private final MemberEnrollmentRepository enrollmentRepository;

    /** 행 순서를 그대로 지킨다. 병행 회원의 BASE·ADV 등록은 한 번에 읽는다. */
    List<RosterResponse.Enrollment> toResponses(List<RosterRow> rows) {
        Map<Long, List<TermEnrollment>> termEnrollments = termEnrollmentsOf(rows);
        return rows.stream()
                .map(row -> toResponse(row, termEnrollments.getOrDefault(row.member().getId(), List.of())))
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

    private static RosterResponse.Enrollment toResponse(RosterRow row, List<TermEnrollment> termEnrollments) {
        MemberEnrollment enrollment = row.enrollment();
        Member member = row.member();
        return new RosterResponse.Enrollment(enrollment.getId(), member.getId(), member.getName(),
                member.getNameSuffix(), member.getTerm(), member.getTrack(), member.getStatus(),
                enrollment.getSeasonRole(), enrollment.getMenmenJoined(), enrollment.getParallelTrack(),
                isParallelCompleted(enrollment.getParallelTrack(), member, termEnrollments), enrollment.getNote(),
                List.of(), enrollment.isCancelled(), enrollment.getVersion());
    }

    /**
     * 병행 수료 여부. 병행하지 않으면 null이다. 같은 회원의 BASE·ADV 등록이 모두 같은 병행 부문으로 있고, 두 반기가 모두
     * ARCHIVED이며, 회원이 COMPLETED이면 true다.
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
                && e.getSeasonStatus() == ActivitySeason.Status.ARCHIVED);
    }
}
