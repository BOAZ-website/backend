package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.RosterCountResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.RosterRow;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.TermEnrollment;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 반기 명단 조회(ATT-18). 반기 명단은 100명 안팎이라 반기의 등록을 한 번에 읽고 필터·정렬은 여기서 한다.
 *
 * <p>소속 그룹(group_membership)은 테이블이 아직 없어 빈 배열로 준다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RosterQueryService {

    /** 구분(BASE → ADV → COMPLETED) → 기수 내림차순 → 이름 → 동명이인 표시(NULL 먼저). */
    private static final Comparator<RosterRow> ROSTER_ORDER = Comparator
            .comparing((RosterRow r) -> r.enrollment().getSeasonRole())
            .thenComparing(r -> r.member().getTerm(), Comparator.reverseOrder())
            .thenComparing(r -> r.member().getName())
            .thenComparing(r -> r.member().getNameSuffix(), Comparator.nullsFirst(Comparator.naturalOrder()));

    private final ActivitySeasonRepository seasonRepository;
    private final MemberEnrollmentRepository enrollmentRepository;

    /**
     * 명단 필터. 빈 집합이면 그 조건을 걸지 않는다. {@code keyword}는 앞뒤 공백을 뺀 뒤 비어 있으면 무시한다.
     */
    public record Filter(Set<Integer> terms, Set<SeasonRole> seasonRoles, Set<Track> tracks, String keyword,
                         boolean includeCancelled) {

        Predicate<RosterRow> predicate() {
            String trimmed = keyword == null ? "" : keyword.strip();
            return row -> (includeCancelled || row.enrollment().getDeletedAt() == null)
                    && matches(terms, row.member().getTerm())
                    && matches(seasonRoles, row.enrollment().getSeasonRole())
                    && matches(tracks, row.member().getTrack())
                    && (trimmed.isEmpty() || row.member().getName().contains(trimmed));
        }

        private static <T> boolean matches(Collection<T> allowed, T value) {
            return allowed == null || allowed.isEmpty() || allowed.contains(value);
        }
    }

    public RosterResponse getRoster(Long seasonId, Filter filter) {
        if (!seasonRepository.existsById(seasonId)) {
            throw new CustomException(ErrorCode.SEASON_NOT_FOUND);
        }
        List<RosterRow> rows = enrollmentRepository.findRoster(seasonId).stream()
                .filter(filter.predicate())
                .sorted(ROSTER_ORDER)
                .toList();
        Map<Long, List<TermEnrollment>> termEnrollments = termEnrollmentsOf(rows);

        List<RosterResponse.Enrollment> enrollments = rows.stream()
                .map(row -> toResponse(row, termEnrollments.getOrDefault(row.member().getId(), List.of())))
                .toList();
        return new RosterResponse(
                RosterCountResponse.sorted(enrollmentRepository.countLiveByTermAndRole(seasonId)),
                enrollments.size(), enrollments);
    }

    /** 병행 회원의 BASE·ADV 등록을 한 번에 읽는다. 회원마다 따로 조회하지 않는다. */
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
                List.of(), enrollment.getDeletedAt() != null, enrollment.getVersion());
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
