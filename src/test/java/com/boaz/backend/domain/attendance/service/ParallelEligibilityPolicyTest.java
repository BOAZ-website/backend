package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.repository.ActivitySeasonRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 재병행 금지 판정 가운데 DB로 재현하기 어려운 경쟁 상황. 나머지 규칙은 {@code RosterCommandServiceTest}가 실제 DB로 본다.
 */
@DisplayName("재병행 금지 판정")
class ParallelEligibilityPolicyTest {

    private final MemberEnrollmentRepository enrollmentRepository = mock(MemberEnrollmentRepository.class);
    private final ActivitySeasonRepository seasonRepository = mock(ActivitySeasonRepository.class);
    private final ParallelAbsenceCalculator absenceCalculator = mock(ParallelAbsenceCalculator.class);
    private final ParallelEligibilityPolicy policy =
            new ParallelEligibilityPolicy(enrollmentRepository, seasonRepository, absenceCalculator);

    @Test
    @DisplayName("ATT-21 TC-029 이전 반기 등록을 읽은 뒤 그 반기가 삭제(ATT-83)되어 찾지 못하면 그 반기는 보지 않고 막지 않는다")
    void deletedPreviousSeason() {
        ActivitySeason season = mock(ActivitySeason.class);
        when(season.getId()).thenReturn(1L);
        MemberEnrollment previous = mock(MemberEnrollment.class);
        when(previous.getActivitySeasonId()).thenReturn(9L);
        when(previous.getMemberId()).thenReturn(3L);
        when(previous.getParallelQuitType()).thenReturn(MemberEnrollment.ParallelQuitType.GIVE_UP);
        when(enrollmentRepository.findLiveParallelEnrollmentsInOtherSeasons(any(), any()))
                .thenReturn(List.of(previous));
        when(seasonRepository.findAllById(any())).thenReturn(List.of());

        Set<Long> blocked = policy.findBlockedMembers(season, List.of(3L));

        assertThat(blocked).isEmpty();
        verifyNoInteractions(absenceCalculator);
    }
}
