package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.request.HostAccountIssueRequest;
import com.boaz.backend.domain.attendance.dto.response.HostAccountIssueResponse;
import com.boaz.backend.domain.attendance.service.HostAccountIssueService;
import com.boaz.backend.global.common.ApiResponse;
import com.boaz.backend.global.security.AdminUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 그룹장 HOST 계정 발급(ATT-81). 그룹 계정 관리 표 조회(ADMIN-13)와 HOST 계정 비밀번호 재설정(ADMIN-06)은 admin 쪽 API다.
 * 2층은 permission 보유 여부만 본다. 대상 그룹·그룹장 판정은 서비스가 한다.
 */
@Tag(name = "Attendance Group", description = "그룹 편성 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance")
public class HostAccountIssueController {

    static final String HOST_ACCOUNT_WRITE = "hasAuthority('HOST_ACCOUNT_WRITE')";

    private final HostAccountIssueService hostAccountIssueService;

    @Operation(summary = "HOST 계정 발급 (ATT-81)",
            description = "경로 그룹의 현재 그룹장에게 HOST 전용 계정(role=HOST, team_name=그룹리더)을 만든다. ACTIVE 반기 "
                    + "그룹만(DRAFT 409 SEASON_NOT_ACTIVE, ARCHIVED 409 SEASON_ARCHIVED). enrollment_id가 현재 그룹장과 "
                    + "다르면 409 LEADER_CHANGED. 그룹장이 탈퇴·제명이면 409, 활성 계정이 이미 있으면 409 "
                    + "DUPLICATE_MEMBER_ACCOUNT. 이름·기수·부문은 회원에서 복사한다. 응답에 비밀번호를 담지 않는다.")
    @PreAuthorize(HOST_ACCOUNT_WRITE)
    @PostMapping("/groups/{groupId}/leader/account")
    public ResponseEntity<ApiResponse<HostAccountIssueResponse>> issueHostAccount(
            @PathVariable Long groupId,
            @Valid @RequestBody HostAccountIssueRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(
                hostAccountIssueService.issue(groupId, request, userDetails.getAdmin())));
    }
}
