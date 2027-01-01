package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.request.SubmissionApproveRequest;
import com.boaz.backend.domain.attendance.dto.response.EvidenceUrlResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionApproveResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionDetailResponse;
import com.boaz.backend.domain.attendance.service.SubmissionApprovalService;
import com.boaz.backend.domain.attendance.service.SubmissionQueryService;
import com.boaz.backend.global.common.ApiResponse;
import com.boaz.backend.global.security.AdminUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 운영진의 리더 제출 확인·승인(출결-05). {@code @PreAuthorize}는 ADV·스터디 출결 권한(조회는 READ, 승인은 WRITE) 중 하나가 있는지만 보고, 실제 제출 그룹의 종류에
 * 맞는 권한은 서비스가 본다.
 */
@Tag(name = "Attendance Submission", description = "리더 제출 확인 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance/submissions")
public class SubmissionController {

    static final String SUBMISSION_READ = "hasAnyAuthority('ATTENDANCE_ADV_READ','ATTENDANCE_STUDY_READ')";
    static final String SUBMISSION_WRITE = "hasAnyAuthority('ATTENDANCE_ADV_WRITE','ATTENDANCE_STUDY_WRITE')";

    private final SubmissionQueryService submissionQueryService;
    private final SubmissionApprovalService submissionApprovalService;

    @Operation(summary = "제출 상세 조회 (ATT-44)",
            description = "제출 항목, 같은 위치의 현재 공식 기록과 직접 입력 충돌(has_direct_conflict, direct_conflict_count), "
                    + "지각 제출(is_late), 승인 가능 여부(is_reviewable), 현재 증빙의 5분 조회 URL. 보관 기간이 지나 파일이 없으면 "
                    + "url은 null, is_expired는 true. 제출 그룹이 ADV 팀이면 ATTENDANCE_ADV_READ, 스터디면 "
                    + "ATTENDANCE_STUDY_READ가 없을 때 403. 제출이 없으면 404 SUBMISSION_NOT_FOUND.")
    @PreAuthorize(SUBMISSION_READ)
    @GetMapping("/{submissionId}")
    public ResponseEntity<ApiResponse<SubmissionDetailResponse>> getDetail(
            @PathVariable Long submissionId,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                submissionQueryService.getDetail(submissionId, userDetails.getPermissions())));
    }

    @Operation(summary = "증빙 URL 다시 받기 (ATT-45)",
            description = "증빙 하나의 5분 조회 URL. 교체된 과거 파일도 주고 is_current로 구분한다. 제출이 없으면 404 "
                    + "SUBMISSION_NOT_FOUND, 증빙이 없거나 다른 제출의 증빙이면 404 EVIDENCE_NOT_FOUND, 보관 기간이 지나 파일이 "
                    + "없으면 410 EVIDENCE_EXPIRED. 권한은 ATT-44와 같다.")
    @PreAuthorize(SUBMISSION_READ)
    @GetMapping("/{submissionId}/evidences/{evidenceId}/url")
    public ResponseEntity<ApiResponse<EvidenceUrlResponse>> getEvidenceUrl(
            @PathVariable Long submissionId,
            @PathVariable Long evidenceId,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                submissionQueryService.getEvidenceUrl(submissionId, evidenceId, userDetails.getPermissions())));
    }

    @Operation(summary = "제출 승인 (ATT-46)",
            description = "제출 항목을 공식 출결로 반영하고 제출을 CONFIRMED로 바꾼다. 같은 칸의 직접 입력 "
                    + "기록과 상태가 다르면 overwrite=true가 아닐 때 409 SESSION_HAS_DIRECT_RECORDS, 상태가 같으면 그 기록을 그대로 "
                    + "둔다. 기존 공식 기록의 상태가 바뀌거나 스터디 지각 제출이면 reason 필수(없거나 형식 오류면 400 "
                    + "INVALID_INPUT_VALUE). 제출이 없으면 404 SUBMISSION_NOT_FOUND, 제출 그룹이 ADV 팀이면 "
                    + "ATTENDANCE_ADV_WRITE, 스터디면 ATTENDANCE_STUDY_WRITE가 없을 때 403, 종료된 반기는 409 SEASON_ARCHIVED, 승인 대기가 아니면 409 SUBMISSION_NOT_PENDING, version이 다르면 409 "
                    + "OPTIMISTIC_LOCK_CONFLICT, 현재 사진(멘멘은 마지막 회차를 빼고 PDF도)이 없으면 400 "
                    + "SUBMISSION_EVIDENCE_REQUIRED. 스터디는 회차·진행일이 맞지 않으면 400 INVALID_INPUT_VALUE, 멘멘 제출 "
                    + "주차가 휴강이면 409 SEASON_WEEK_VOIDED, 멘멘 같은 주 2회차는 409 MENMEN_WEEKLY_ROUND_EXCEEDED, 일반 "
                    + "스터디 같은 날 제한을 넘으면 409 STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED.")
    @PreAuthorize(SUBMISSION_WRITE)
    @PatchMapping("/{submissionId}/approve")
    public ResponseEntity<ApiResponse<SubmissionApproveResponse>> approve(
            @PathVariable Long submissionId,
            @Valid @RequestBody SubmissionApproveRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(submissionApprovalService.approve(submissionId, request,
                userDetails.getAdmin().getId(), userDetails.getPermissions())));
    }
}
