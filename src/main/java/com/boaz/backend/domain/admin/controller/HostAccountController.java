package com.boaz.backend.domain.admin.controller;

import com.boaz.backend.domain.admin.dto.response.GroupLeaderAccountResponse;
import com.boaz.backend.domain.admin.dto.response.HostAccountResponse;
import com.boaz.backend.domain.admin.service.HostAccountService;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Admin", description = "관리자 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/host-accounts")
public class HostAccountController {
    // 2층 — permission 보유 여부만 본다. 권한 이름 문자열의 오타는 AdminPermissionGridTest가 잡는다.

    private final HostAccountService hostAccountService;

    @Operation(summary = "계정이 있는 그룹 리더 목록 조회",
            description = "HOST_ACCOUNT_READ 보유자만 호출 가능. 진행 중 그룹의 현재 리더 중 삭제되지 않은 계정이 있는 사람을 "
                    + "한 사람당 한 행으로 반환한다. role로 거르지 않아 운영진 겸임도 포함하고, 맡은 ADV 팀·스터디는 각각 배열이다. "
                    + "기수 → 부문 → 이름 순으로 정렬한 배열.")
    @PreAuthorize("hasAuthority('HOST_ACCOUNT_READ')")
    @GetMapping
    public ResponseEntity<ApiResponse<List<HostAccountResponse>>> getHostAccounts() {
        return ResponseEntity.ok(ApiResponse.ok(hostAccountService.getHostAccounts()));
    }

    @Operation(summary = "그룹 리더 계정 현황 조회",
            description = "HOST_ACCOUNT_READ 보유자만 호출 가능. 고른 종류의 진행 중 그룹마다 현재 리더와 그 계정을 한 행씩 반환한다. "
                    + "계정이 없는 리더는 admin_id·username·role이 null이다. 리더의 기수 → 부문 → 이름 → 그룹 이름 순으로 정렬한 배열.")
    @PreAuthorize("hasAuthority('HOST_ACCOUNT_READ')")
    @GetMapping("/groups")
    public ResponseEntity<ApiResponse<List<GroupLeaderAccountResponse>>> getGroupLeaderAccounts(
            @Parameter(description = "그룹 종류. ADV_TEAM(ADV 탭), STUDY(스터디 탭)", required = true)
            @RequestParam(name = "group_type") ActivityGroup.GroupType groupType
    ) {
        return ResponseEntity.ok(ApiResponse.ok(hostAccountService.getGroupLeaderAccounts(groupType)));
    }
}
