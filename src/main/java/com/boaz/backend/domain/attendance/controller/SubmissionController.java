package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.response.EvidenceUrlResponse;
import com.boaz.backend.domain.attendance.dto.response.SubmissionDetailResponse;
import com.boaz.backend.domain.attendance.service.SubmissionQueryService;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 운영진의 리더 제출 확인(출결-05). {@code @PreAuthorize}는 ADV·스터디 출결 권한 중 하나가 있는지만 보고, 실제 제출 그룹의 종류에
 * 맞는 권한은 서비스가 본다.
 */
@Tag(name = "Attendance Submission", description = "리더 제출 확인 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance/submissions")
public class SubmissionController {

    static final String SUBMISSION_READ = "hasAnyAuthority('ATTENDANCE_ADV_READ','ATTENDANCE_STUDY_READ')";

    private final SubmissionQueryService submissionQueryService;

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
}
