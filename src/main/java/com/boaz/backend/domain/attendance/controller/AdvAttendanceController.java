package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.request.AdvRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.AdvTrackRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvSheetResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvTrackRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvTrackSheetResponse;
import com.boaz.backend.domain.attendance.service.AdvRecordCommandService;
import com.boaz.backend.domain.attendance.service.AdvSheetQueryService;
import com.boaz.backend.domain.attendance.service.AdvTrackRecordCommandService;
import com.boaz.backend.domain.attendance.service.AdvTrackSheetQueryService;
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
    private final AdvTrackSheetQueryService advTrackSheetQueryService;
    private final AdvTrackRecordCommandService advTrackRecordCommandService;

    @Operation(summary = "ADV 출석부 조회 (ATT-41)",
            description = "week_id를 보내면 그 주차의 팀별 출석부(season_id는 보지 않음), 생략하면 season_id 반기의 전체 주차 "
                    + "대시보드를 준다. 두 응답의 모양이 다르다. 둘 다 없으면 400 INVALID_INPUT_VALUE. 리더 입력 구간이 마감됐는데 "
                    + "기록과 승인 대기 제출이 모두 없는 칸은 저장하지 않고 effective_status=UNEXCUSED_ABSENCE로 계산한다(휴강 "
                    + "주차와 휴동, 병행 포기, 배정 전 팀원 제외). 부문 입력 주차(entry_mode=DIRECT)는 부문 출석부의 기록을 "
                    + "보여 주기만 하고 can_direct_edit=false다. 조회만으로 출석부나 기록을 만들지 않는다.")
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
                    + "409 SEASON_ARCHIVED·SEASON_NOT_ACTIVE, 부문 입력 주차면 409 ADV_TRACK_ENTRY_WEEK, 같은 팀·주차에 "
                    + "승인 대기 제출이 있으면 409 SUBMISSION_PENDING, 교착·잠금 "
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

    @Operation(summary = "ADV 부문 출석 현황 조회 (ATT-85)",
            description = "부문의 ADV 회원 전원의 주차별 출결. 팀이 없는 회원도 나온다. week_id를 보내면 그 주차 하나, 생략하면 "
                    + "season_id 반기의 전체 주차를 준다. 둘 다 없거나 week_id의 반기가 season_id와 다르면 400 INVALID_PARAMETER. "
                    + "track=ALL은 400 INVALID_TRACK_SELECTION. 부문 입력 주차(entry_mode=DIRECT)의 칸은 부문 기록이고, 팀 입력 "
                    + "주차의 칸은 현재 소속 팀의 기록이며 미제출 결석은 ADV 출석부 조회(ATT-41)와 같게 계산한다. 조회만으로 "
                    + "출석부나 기록을 만들지 않는다.")
    @PreAuthorize(ADV_READ)
    @GetMapping("/track-sheet")
    public ResponseEntity<ApiResponse<AdvTrackSheetResponse>> getTrackSheet(
            @Parameter(description = "반기 id. week_id를 생략하면 필수") @RequestParam(name = "season_id", required = false)
            Long seasonId,
            @Parameter(description = "공통 주차 id. 생략하면 반기 전체 주차") @RequestParam(name = "week_id", required = false)
            Long weekId,
            @Parameter(description = "부문. ALL 불가") @RequestParam Track track
    ) {
        return ResponseEntity.ok(ApiResponse.ok(advTrackSheetQueryService.getSheet(seasonId, weekId, track)));
    }

    @Operation(summary = "ADV 부문 출결 입력 (ATT-86)",
            description = "부문 입력 주차(entry_mode=DIRECT)의 한 주차·부문에서 바꾼 칸만 보낸다. 팀이 없는 회원도 입력한다. 셀 형식과 "
                    + "칸 결과(results)는 BASE 출결 입력(ATT-38)과 같고 REMOTE도 받는다. 부문 명단에 없거나 휴동한 등록의 칸은 "
                    + "INVALID다. 미래·휴강·마감된 주차도 입력할 수 있다. 요청 전체 오류: track=ALL 400 INVALID_TRACK_SELECTION, "
                    + "cells 없음·같은 등록 중복 400 INVALID_INPUT_VALUE, 404 WEEK_NOT_FOUND, 409 SEASON_ARCHIVED → "
                    + "SEASON_NOT_ACTIVE → ADV_TEAM_ENTRY_WEEK(팀 입력 주차), 교착·잠금 대기 시간 초과 409 "
                    + "CONCURRENT_REQUEST_CONFLICT. 출석부가 없으면 만든다.")
    @PreAuthorize(ADV_WRITE)
    @PutMapping("/track-records")
    public ResponseEntity<ApiResponse<AdvTrackRecordsResponse>> saveTrackRecords(
            @Valid @RequestBody AdvTrackRecordsRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                advTrackRecordCommandService.save(request, userDetails.getAdmin().getId())));
    }
}
