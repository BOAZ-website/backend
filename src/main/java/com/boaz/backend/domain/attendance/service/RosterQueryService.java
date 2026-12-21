package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.RosterCountResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.RosterRow;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 반기 명단 조회(ATT-18). 반기 명단은 100명 안팎이라 반기의 등록을 한 번에 읽고 필터·정렬은 여기서 한다.
 *
 * <p>행 응답은 {@link RosterAssembler}가 만든다.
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
    private final RosterAssembler rosterAssembler;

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
        List<RosterResponse.Enrollment> enrollments = rosterAssembler.toResponses(rows);
        return new RosterResponse(
                RosterCountResponse.sorted(enrollmentRepository.countLiveByTermAndRole(seasonId)),
                enrollments.size(), enrollments);
    }
}
