package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.response.CurrentSeasonResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonSummaryResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonWeekResponse;
import com.boaz.backend.domain.attendance.dto.response.TermOptionResponse;
import com.boaz.backend.domain.attendance.service.SeasonQueryService;
import com.boaz.backend.global.common.ApiResponse;
import com.boaz.backend.global.security.AdminUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 반기 설정·조회(출결-03). {@code @PreAuthorize}는 관련 권한 중 하나라도 있는지만 본다. */
@Tag(name = "Attendance Season", description = "반기 설정·조회 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance/seasons")
public class SeasonController {

    /** 반기 조회 권한. 출결 화면마다 반기 선택에 쓰므로 출결 조회 권한 중 하나면 된다. */
    static final String SEASON_READ = "hasAnyAuthority('SEASON_CONFIG_WRITE','ATTENDANCE_BASE_READ',"
            + "'ATTENDANCE_ADV_READ','ATTENDANCE_STUDY_READ','ATTENDANCE_EVENT_READ','ATTENDANCE_SCORE_READ')";

    /** 주차 목록은 ADV HOST 입력 화면도 쓴다. HOST 담당 그룹 권한의 그룹장 검사는 서비스가 한다. */
    static final String WEEK_READ = "hasAnyAuthority('SEASON_CONFIG_WRITE','ATTENDANCE_BASE_READ',"
            + "'ATTENDANCE_ADV_READ','ATTENDANCE_STUDY_READ','ATTENDANCE_EVENT_READ','ATTENDANCE_SCORE_READ',"
            + "'ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ')";

    private final SeasonQueryService seasonQueryService;

    @Operation(summary = "반기 목록 조회 (ATT-01)",
            description = "전체 반기. 상태(DRAFT → ACTIVE → ARCHIVED) → 연도 내림차순 → 반기 내림차순. 페이지 없음.")
    @PreAuthorize(SEASON_READ)
    @GetMapping
    public ResponseEntity<ApiResponse<List<SeasonSummaryResponse>>> getSeasons() {
        return ResponseEntity.ok(ApiResponse.ok(seasonQueryService.getSeasons()));
    }

    @Operation(summary = "현재 반기·주차 조회 (ATT-06)",
            description = "오늘(Asia/Seoul) 기준 ACTIVE 반기와 현재 주차. ACTIVE 반기가 없어도 200, state=NO_ACTIVE_SEASON.")
    @PreAuthorize(SEASON_READ)
    @GetMapping("/current")
    public ResponseEntity<ApiResponse<CurrentSeasonResponse>> getCurrentSeason() {
        return ResponseEntity.ok(ApiResponse.ok(seasonQueryService.getCurrentSeason()));
    }

    @Operation(summary = "반기 상세 조회 (ATT-02)",
            description = "반기 설정, 활동별 1주차, ADV 리더 입력 시작 주차, 기간, 휴강 주차, 명단 인원. "
                    + "점수 규칙 버전(score_rule_set)은 점수 규칙 테이블이 아직 없어 null이다.")
    @PreAuthorize(SEASON_READ)
    @GetMapping("/{seasonId}")
    public ResponseEntity<ApiResponse<SeasonDetailResponse>> getSeason(@PathVariable Long seasonId) {
        return ResponseEntity.ok(ApiResponse.ok(seasonQueryService.getSeason(seasonId)));
    }

    @Operation(summary = "기수 필터 목록 조회 (ATT-07)",
            description = "반기 명단에 등록된 기수(member.term)와 구분별 인원. 등록 취소 제외. 기수 내림차순.")
    @PreAuthorize(SEASON_READ)
    @GetMapping("/{seasonId}/term-options")
    public ResponseEntity<ApiResponse<List<TermOptionResponse>>> getTermOptions(@PathVariable Long seasonId) {
        return ResponseEntity.ok(ApiResponse.ok(seasonQueryService.getTermOptions(seasonId)));
    }

    @Operation(summary = "주차 목록 조회 (ATT-08)",
            description = "공통 주차 전체. week_no 오름차순. group_id를 보내면 그 그룹 기준 activity_week_no를 넣는다. "
                    + "반기 조회 권한 없이 ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ만 있으면 group_id가 필수이고 "
                    + "요청 계정이 그 그룹의 현재 그룹장이어야 한다. 아니면 403.")
    @PreAuthorize(WEEK_READ)
    @GetMapping("/{seasonId}/weeks")
    public ResponseEntity<ApiResponse<List<SeasonWeekResponse>>> getWeeks(
            @PathVariable Long seasonId,
            @Parameter(description = "그룹 id") @RequestParam(name = "group_id", required = false) Long groupId,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(seasonQueryService.getWeeks(
                seasonId, groupId, userDetails.getAdmin().getId(), userDetails.getPermissions())));
    }
}
