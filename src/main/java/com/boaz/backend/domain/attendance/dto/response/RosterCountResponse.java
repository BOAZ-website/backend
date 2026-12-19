package com.boaz.backend.domain.attendance.dto.response;

import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.TermRoleCount;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Comparator;
import java.util.List;

/** 기수·구분별 명단 인원(등록 취소 제외). 반기 상세(ATT-02)의 roster_summary, 명단(ATT-18)의 summary. */
public record RosterCountResponse(
        @Schema(description = "기수(member.term)", example = "28") Integer term,
        @Schema(description = "구분", example = "BASE") MemberEnrollment.SeasonRole seasonRole,
        @Schema(description = "인원", example = "2") Integer count
) {

    /** 기수 내림차순 → 구분(BASE → ADV → COMPLETED) 순으로 정렬한다. */
    public static List<RosterCountResponse> sorted(List<TermRoleCount> counts) {
        return counts.stream()
                .sorted(Comparator.comparing(TermRoleCount::getTerm, Comparator.reverseOrder())
                        .thenComparing(TermRoleCount::getSeasonRole))
                .map(c -> new RosterCountResponse(c.getTerm(), c.getSeasonRole(), c.getCount().intValue()))
                .toList();
    }
}
