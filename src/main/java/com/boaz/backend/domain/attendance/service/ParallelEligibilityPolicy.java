package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.ParallelQuitType;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.service.ParallelAbsenceCalculator.ParallelAbsence;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 재병행 금지(ATT-19·21). 이전 반기에 병행 감점을 받은 회원은 다시 병행할 수 없다.
 *
 * <p>이전 반기는 연도·반기 순서로 앞선 반기다. 그 반기의 취소하지 않은 병행 등록 가운데 하나라도 병행을 포기했거나
 * ({@code GIVE_UP}) 병행 결석 조건에 해당하면({@link ParallelAbsenceCalculator}) 막는다. 불가항력으로 인정한 포기
 * ({@code FORCE_MAJEURE})는 결석 조건에 해당해도 막지 않는다.
 *
 * <p>결석 조건은 이전 반기가 진행 중({@code ACTIVE})일 때만 본다. 준비 중({@code DRAFT}) 반기는 직접 입력과 HOST 제출을 할 수
 * 없고 점수도 계산하지 않으므로(ATT-72) 마감 뒤 미제출을 결석으로 세지 않는다. 종료({@code ARCHIVED})된 반기의 결석 조건은 점수
 * 고정본의 {@code PARALLEL_ABSENCE}로 봐야 하는데 고정본이 아직 없어 보지 않는다. 반기 종료(ATT-11)를 만들 때 더한다. 지금은
 * 반기를 ARCHIVED로 바꾸는 API가 없다. 병행 포기({@code GIVE_UP})는 반기 상태와 관계없이 본다.
 */
@Component
@RequiredArgsConstructor
class ParallelEligibilityPolicy {

    private static final Comparator<ActivitySeason> SEASON_ORDER = Comparator
            .comparing(ActivitySeason::getYear).thenComparing(ActivitySeason::getHalf);

    private final MemberEnrollmentRepository enrollmentRepository;
    private final ActivitySeasonRepository seasonRepository;
    private final ParallelAbsenceCalculator absenceCalculator;

    /** {@code memberIds} 가운데 {@code season}에서 병행할 수 없는 회원. */
    Set<Long> findBlockedMembers(ActivitySeason season, Collection<Long> memberIds) {
        if (memberIds.isEmpty()) {
            return Set.of();
        }
        Map<Long, List<MemberEnrollment>> bySeason = enrollmentRepository
                .findLiveParallelEnrollmentsInOtherSeasons(memberIds, season.getId()).stream()
                .collect(Collectors.groupingBy(MemberEnrollment::getActivitySeasonId));
        Map<Long, ActivitySeason> seasons = seasonRepository.findAllById(bySeason.keySet()).stream()
                .collect(Collectors.toMap(ActivitySeason::getId, Function.identity()));
        Set<Long> blocked = new HashSet<>();
        bySeason.forEach((seasonId, enrollments) -> {
            // 등록을 읽은 뒤 반기 삭제(ATT-83)가 커밋되면 반기를 찾지 못한다. 지운 반기는 이전 반기로 보지 않는다.
            ActivitySeason previous = seasons.get(seasonId);
            if (previous != null && SEASON_ORDER.compare(previous, season) < 0) {
                blocked.addAll(penalizedMembers(previous, enrollments));
            }
        });
        return blocked;
    }

    private Set<Long> penalizedMembers(ActivitySeason season, List<MemberEnrollment> enrollments) {
        List<MemberEnrollment> notQuit = enrollments.stream().filter(e -> e.getParallelQuitOn() == null).toList();
        Map<Long, ParallelAbsence> absences = season.getStatus() == ActivitySeason.Status.ACTIVE
                ? absenceCalculator.calculate(season, notQuit) : Map.of();
        return enrollments.stream()
                .filter(e -> e.getParallelQuitType() == ParallelQuitType.GIVE_UP
                        || absences.containsKey(e.getId()) && absences.get(e.getId()).isExceeded())
                .map(MemberEnrollment::getMemberId).collect(Collectors.toSet());
    }
}
