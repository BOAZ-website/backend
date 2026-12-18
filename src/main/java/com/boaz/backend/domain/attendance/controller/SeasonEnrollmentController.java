package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.service.RosterQueryService;
import com.boaz.backend.global.common.ApiResponse;
import com.boaz.backend.global.common.enums.Track;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

/** 반기 명단(출결-03). {@code @PreAuthorize}는 관련 권한 중 하나라도 있는지만 본다. */
@Tag(name = "Attendance Roster", description = "반기 명단 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance")
public class SeasonEnrollmentController {

    static final String ROSTER_READ = "hasAnyAuthority('ATTENDANCE_ROSTER_WRITE','ATTENDANCE_BASE_READ',"
            + "'ATTENDANCE_ADV_READ','ATTENDANCE_STUDY_READ','ATTENDANCE_EVENT_READ','ATTENDANCE_SCORE_READ')";

    private final RosterQueryService rosterQueryService;

    @Operation(summary = "반기 명단 조회 (ATT-18)",
            description = "필터 term·season_role·track은 여러 값을 받는다(반복 또는 쉼표). keyword는 이름 부분 일치. "
                    + "summary는 필터와 관계없이 반기 전체 기준. 소속 그룹(groups)은 그룹 구성원 테이블이 아직 없어 빈 배열이다.")
    @PreAuthorize(ROSTER_READ)
    @GetMapping("/seasons/{seasonId}/enrollments")
    public ResponseEntity<ApiResponse<RosterResponse>> getRoster(
            @PathVariable Long seasonId,
            @Parameter(description = "기수") @RequestParam(required = false) Set<Integer> term,
            @Parameter(description = "구분") @RequestParam(name = "season_role", required = false)
            Set<MemberEnrollment.SeasonRole> seasonRole,
            @Parameter(description = "회원 본래 부문") @RequestParam(required = false) Set<Track> track,
            @Parameter(description = "이름 부분 일치") @RequestParam(required = false) String keyword,
            @Parameter(description = "등록 취소 행 포함. 기본 false")
            @RequestParam(name = "include_cancelled", defaultValue = "false") boolean includeCancelled
    ) {
        RosterQueryService.Filter filter =
                new RosterQueryService.Filter(term, seasonRole, track, keyword, includeCancelled);
        return ResponseEntity.ok(ApiResponse.ok(rosterQueryService.getRoster(seasonId, filter)));
    }
}
