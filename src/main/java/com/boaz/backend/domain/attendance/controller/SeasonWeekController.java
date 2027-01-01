package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.request.WeekVoidRequest;
import com.boaz.backend.domain.attendance.dto.response.WeekVoidResponse;
import com.boaz.backend.domain.attendance.service.SeasonWeekCommandService;
import com.boaz.backend.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Attendance Season", description = "반기 설정·조회 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance/weeks")
public class SeasonWeekController {

    private final SeasonWeekCommandService seasonWeekCommandService;

    @Operation(summary = "주차 휴강 설정·해제 (ATT-09)",
            description = "공통 주차 하나를 휴강으로 표시하거나 해제한다. 이미 같은 상태면 바꾸지 않고 changed=false다. "
                    + "휴강은 반기 전체 2주까지다. dry_run=true면 같은 검사를 하고 저장하지 않는다. "
                    + "바꾸려는 주차부터 이미 진행한 멘멘 회차가 있으면 SEASON_WEEK_IN_USE다.")
    @PreAuthorize(SeasonController.SEASON_CONFIG_WRITE)
    @PatchMapping("/{weekId}/void")
    public ResponseEntity<ApiResponse<WeekVoidResponse>> changeVoid(
            @PathVariable Long weekId,
            @Parameter(description = "true면 저장하지 않고 영향 건수만 계산. 기본 false")
            @RequestParam(name = "dry_run", defaultValue = "false") boolean dryRun,
            @Valid @RequestBody WeekVoidRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                seasonWeekCommandService.changeVoid(weekId, request.getIsVoid(), dryRun)));
    }
}
