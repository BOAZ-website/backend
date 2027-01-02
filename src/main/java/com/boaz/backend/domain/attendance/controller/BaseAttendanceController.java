package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.service.BaseRecordCommandService;
import com.boaz.backend.domain.attendance.service.BaseSheetQueryService;
import com.boaz.backend.global.common.ApiResponse;
import com.boaz.backend.global.common.enums.Track;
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

/** BASE 출결(출결-04). */
@Tag(name = "Attendance BASE", description = "BASE 출석부 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance/base")
public class BaseAttendanceController {

    static final String BASE_READ = "hasAuthority('ATTENDANCE_BASE_READ')";
    static final String BASE_WRITE = "hasAuthority('ATTENDANCE_BASE_WRITE')";

    private final BaseSheetQueryService baseSheetQueryService;
    private final BaseRecordCommandService baseRecordCommandService;

    @Operation(summary = "BASE 출석부 조회 (ATT-37)",
            description = "week_id를 보내면 그 주차 하나, 생략하면 season_id 반기의 전체 주차를 준다. 둘 다 없거나 week_id의 "
                    + "반기가 season_id와 다르면 400 INVALID_PARAMETER. track=ALL은 400 INVALID_TRACK_SELECTION. "
                    + "조회만으로 출석부나 기록을 만들지 않는다(미기록은 record: null).")
    @PreAuthorize(BASE_READ)
    @GetMapping("/sheet")
    public ResponseEntity<ApiResponse<BaseSheetResponse>> getSheet(
            @Parameter(description = "반기 id. week_id를 생략하면 필수") @RequestParam(name = "season_id", required = false)
            Long seasonId,
            @Parameter(description = "공통 주차 id. 생략하면 반기 전체 주차") @RequestParam(name = "week_id", required = false)
            Long weekId,
            @Parameter(description = "부문. ALL 불가") @RequestParam Track track
    ) {
        return ResponseEntity.ok(ApiResponse.ok(baseSheetQueryService.getSheet(seasonId, weekId, track)));
    }

    @Operation(summary = "BASE 출결 입력 (ATT-38)",
            description = "한 주차·부문의 바꾼 칸만 보낸다. 칸마다 조회한 record_id·version을 함께 보내고(새 칸은 둘 다 null, "
                    + "필드를 빼거나 휴동한 회원이면 그 칸만 INVALID) "
                    + "충돌·검증 실패 칸만 빼고 저장한다. 칸 결과는 HTTP 200 안의 results(CREATED, UPDATED, DELETED, "
                    + "UNCHANGED, CONFLICT, INVALID)로 준다. 기존 기록을 바꾸거나 지우면 reason 필수. 요청 전체 오류: "
                    + "track=ALL 400 INVALID_TRACK_SELECTION, cells 없음·같은 등록 중복 400, 주차 없음 404 WEEK_NOT_FOUND, "
                    + "409 SEASON_ARCHIVED → SEASON_NOT_ACTIVE → BASE_NOT_STARTED → SEASON_WEEK_VOIDED, 교착·잠금 대기 "
                    + "시간 초과 409 CONCURRENT_REQUEST_CONFLICT. 출석부가 없으면 만든다.")
    @PreAuthorize(BASE_WRITE)
    @PutMapping("/records")
    public ResponseEntity<ApiResponse<BaseRecordsResponse>> saveRecords(
            @Valid @RequestBody BaseRecordsRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                baseRecordCommandService.save(request, userDetails.getAdmin().getId())));
    }
}
