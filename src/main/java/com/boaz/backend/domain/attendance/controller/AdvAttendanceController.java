package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.request.AdvRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvSheetResponse;
import com.boaz.backend.domain.attendance.service.AdvRecordCommandService;
import com.boaz.backend.domain.attendance.service.AdvSheetQueryService;
import com.boaz.backend.global.common.ApiResponse;
import com.boaz.backend.global.security.AdminUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 운영진의 ADV 출결(출결-05). */
@Tag(name = "Attendance ADV", description = "ADV 출석부 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance/adv")
public class AdvAttendanceController {

    static final String ADV_READ = "hasAuthority('ATTENDANCE_ADV_READ')";
    static final String ADV_WRITE = "hasAuthority('ATTENDANCE_ADV_WRITE')";

    private final AdvSheetQueryService advSheetQueryService;
    private final AdvRecordCommandService advRecordCommandService;

    @Operation(summary = "ADV 출석부 조회 (ATT-41)",
            description = "week_id를 보내면 그 주차의 팀별 출석부(season_id는 보지 않음), 생략하면 season_id 반기의 전체 주차 "
                    + "대시보드를 준다. 두 응답의 모양이 다르다. 둘 다 없으면 400 INVALID_INPUT_VALUE. 리더 입력 구간이 마감됐는데 "
                    + "기록과 승인 대기 제출이 모두 없는 칸은 저장하지 않고 effective_status=UNEXCUSED_ABSENCE로 계산한다(휴강 "
                    + "주차와 휴동, 병행 포기, 배정 전 팀원 제외). 조회만으로 출석부나 기록을 만들지 않는다.")
    @PreAuthorize(ADV_READ)
    @GetMapping("/sheet")
    public ResponseEntity<ApiResponse<AdvSheetResponse>> getSheet(
            @Parameter(description = "공통 주차 id. 생략하면 전체 주차 대시보드") @RequestParam(name = "week_id", required = false)
            Long weekId,
            @Parameter(description = "반기 id. week_id를 생략하면 필수") @RequestParam(name = "season_id", required = false)
            Long seasonId
    ) {
        return ResponseEntity.ok(ApiResponse.ok(advSheetQueryService.getSheet(seasonId, weekId)));
    }

    @Operation(summary = "ADV 출결 입력 (ATT-42)",
            description = "한 팀·주차의 바꾼 칸만 보낸다. 셀 형식과 칸 결과(results)는 BASE 출결 입력(ATT-38)과 같고 REMOTE도 받는다. "
                    + "팀원이 아니거나 휴동한 등록의 칸은 INVALID다. 미래 주차와 휴강 주차도 입력할 수 있다. 요청 전체 오류: cells 없음·같은 등록 "
                    + "중복·ADV 팀이 아닌 그룹·주차와 팀의 반기가 다름 400 INVALID_INPUT_VALUE, 404 WEEK_NOT_FOUND·GROUP_NOT_FOUND, "
                    + "409 SEASON_ARCHIVED·SEASON_NOT_ACTIVE, 같은 팀·주차에 승인 대기 제출이 있으면 409 SUBMISSION_PENDING, 교착·잠금 "
                    + "대기 시간 초과 409 CONCURRENT_REQUEST_CONFLICT. 출석부가 없으면 만든다.")
    @PreAuthorize(ADV_WRITE)
    @PutMapping("/records")
    public ResponseEntity<ApiResponse<AdvRecordsResponse>> saveRecords(
            @Valid @RequestBody AdvRecordsRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                advRecordCommandService.save(request, userDetails.getAdmin().getId())));
    }
}
