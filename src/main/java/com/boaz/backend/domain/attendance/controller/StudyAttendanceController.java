package com.boaz.backend.domain.attendance.controller;

import jakarta.validation.Valid;
import com.boaz.backend.domain.attendance.dto.request.StudyRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.StudyRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyRoundsResponse;
import com.boaz.backend.domain.attendance.dto.response.StudySheetResponse;
import com.boaz.backend.domain.attendance.service.StudyRecordCommandService;
import com.boaz.backend.domain.attendance.service.StudySheetQueryService;
import com.boaz.backend.global.common.ApiResponse;
import com.boaz.backend.global.security.AdminUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 운영진의 스터디 출결(출결-06). */
@Tag(name = "[Admin] Attendance Study", description = "스터디 회차 출결 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance/study")
public class StudyAttendanceController {

    static final String STUDY_READ = "hasAuthority('ATTENDANCE_STUDY_READ')";
    static final String STUDY_WRITE = "hasAuthority('ATTENDANCE_STUDY_WRITE')";

    private final StudySheetQueryService studySheetQueryService;
    private final StudyRecordCommandService studyRecordCommandService;

    @Operation(summary = "스터디 출결표 조회 (ATT-48)",
            description = "한 그룹의 구성원 × 회차 칸과 구성원별 집계, 승인 대기 제출을 준다. 마감됐는데 기록과 승인 대기 제출이 모두 없는 "
                    + "칸은 저장하지 않고 effective_status=ABSENT_STUDY로 계산한다(휴강 주차의 멘멘 회차 제외). ADV 팀이면 400 "
                    + "INVALID_INPUT_VALUE, 없거나 삭제한 그룹은 404 GROUP_NOT_FOUND.")
    @PreAuthorize(STUDY_READ)
    @GetMapping("/groups/{groupId}/sheet")
    public ResponseEntity<ApiResponse<StudySheetResponse>> getSheet(@PathVariable Long groupId) {
        return ResponseEntity.ok(ApiResponse.ok(studySheetQueryService.getSheet(groupId)));
    }

    @Operation(summary = "스터디 회차 목록 조회 (ATT-49)",
            description = "1회차부터 계획 회차까지의 진행일·주차·표시 상태·제출. 오류는 ATT-48과 같다.")
    @PreAuthorize(STUDY_READ)
    @GetMapping("/groups/{groupId}/rounds")
    public ResponseEntity<ApiResponse<StudyRoundsResponse>> getRounds(@PathVariable Long groupId) {
        return ResponseEntity.ok(ApiResponse.ok(studySheetQueryService.getRounds(groupId)));
    }

    @Operation(summary = "스터디 출결 입력 (ATT-50)",
            description = "한 회차·출결 행의 바꾼 칸만 보낸다. 셀 형식과 칸 결과(results)는 BASE 출결 입력(ATT-38)과 같다. 결석을 출석으로 "
                    + "바꾸는 칸은 증빙이 필요해 INVALID(SUBMISSION_EVIDENCE_REQUIRED)다. 미래 회차도 입력할 수 있다. 요청 전체 오류: "
                    + "cells 없음·같은 등록 중복·스터디가 아닌 그룹·회차 범위 밖·종류에 없는 출결 행·잘못된 진행일 400 INVALID_INPUT_VALUE, 404 "
                    + "GROUP_NOT_FOUND, 409 SEASON_ARCHIVED·SEASON_NOT_ACTIVE, 같은 회차에 승인 대기 제출이 있으면 409 "
                    + "SUBMISSION_PENDING, 휴강 주차의 멘멘 회차 409 SEASON_WEEK_VOIDED, 일반 스터디의 같은 날 제한 409 "
                    + "STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED, 교착·잠금 대기 시간 초과 409 CONCURRENT_REQUEST_CONFLICT. 진행일 "
                    + "변경은 기록이 있는 칸이 모두 저장돼야 하고 하나라도 실패하면 전체를 되돌린다.")
    @PreAuthorize(STUDY_WRITE)
    @PutMapping("/records")
    public ResponseEntity<ApiResponse<StudyRecordsResponse>> saveRecords(
            @Valid @RequestBody StudyRecordsRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                studyRecordCommandService.save(request, userDetails.getAdmin().getId())));
    }
}
