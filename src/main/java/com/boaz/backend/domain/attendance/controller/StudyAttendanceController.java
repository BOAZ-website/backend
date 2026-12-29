package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.response.StudyRoundsResponse;
import com.boaz.backend.domain.attendance.dto.response.StudySheetResponse;
import com.boaz.backend.domain.attendance.service.StudySheetQueryService;
import com.boaz.backend.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 운영진의 스터디 출결(출결-06). */
@Tag(name = "Attendance Study", description = "스터디 회차 출결 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance/study")
public class StudyAttendanceController {

    static final String STUDY_READ = "hasAuthority('ATTENDANCE_STUDY_READ')";

    private final StudySheetQueryService studySheetQueryService;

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
}
