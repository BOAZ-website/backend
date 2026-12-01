package com.boaz.backend.domain.admin.controller;

import com.boaz.backend.domain.admin.dto.request.AdminPermissionUpdateRequest;
import com.boaz.backend.domain.admin.dto.response.AdminPermissionDefaultsResponse;
import com.boaz.backend.domain.admin.dto.response.AdminPermissionResponse;
import com.boaz.backend.domain.admin.service.AdminPermissionService;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin Permission", description = "관리자 권한 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin")
public class AdminPermissionController {
    // 2층 — permission 보유 여부만 본다. 대상 계정의 role·본인 여부는 3층 ScopeGuard 몫이다.
    // 문자열 오타는 컴파일 타임에 안 잡힌다. AdminPermissionGridTest 가 사실상 컴파일러 역할을 한다.

    private final AdminPermissionService adminPermissionService;

    // @PreAuthorize 를 붙이지 않는다 — 서버 코드의 기본 권한 표라 로그인한 관리자 누구나 본다.
    @Operation(summary = "기본 권한 매트릭스 조회",
            description = "유효한 역할·팀 조합별 기본 권한(combinations)과 전체 권한 목록(catalog). "
                    + "계정별 커스텀은 반영하지 않는다. 로그인한 관리자 누구나 호출 가능.")
    @GetMapping("/permissions/defaults")
    public ResponseEntity<ApiResponse<AdminPermissionDefaultsResponse>> getDefaults() {
        return ResponseEntity.ok(ApiResponse.ok(adminPermissionService.getDefaults()));
    }

    @Operation(summary = "계정별 권한 조회",
            description = "ADMIN_PERMISSION_READ 보유자만 호출 가능. 대상 계정의 팀·팀장 여부와 기본 권한, 커스텀 설정, "
                    + "최종 권한을 반환한다. 본인 권한은 /accounts/me 로 본다.")
    @PreAuthorize("hasAuthority('ADMIN_PERMISSION_READ')")
    @GetMapping("/accounts/{id}/permissions")
    public ResponseEntity<ApiResponse<AdminPermissionResponse>> getPermissions(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(adminPermissionService.getPermissions(id)));
    }

    @Operation(summary = "계정별 커스텀 권한 저장",
            description = "ADMIN_PERMISSION_WRITE 보유자만 호출 가능. 대상 계정의 커스텀 설정 전체를 교체한다(빈 배열은 모두 삭제). "
                    + "다른 사람의 SUPER·TEAM 계정만 바꿀 수 있다. 기본 권한과 같은 설정, _OWN_GROUP_ 권한, 중복은 400. "
                    + "성공하면 계정별 권한 조회와 같은 응답을 반환한다.")
    @PreAuthorize("hasAuthority('ADMIN_PERMISSION_WRITE')")
    @PutMapping("/accounts/{id}/permissions")
    public ResponseEntity<ApiResponse<AdminPermissionResponse>> updatePermissions(
            @PathVariable Long id,
            @RequestBody @Valid AdminPermissionUpdateRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        AdminPermissionResponse response = adminPermissionService.updatePermissions(id, request, userDetails.getAdmin());
        return ResponseEntity.ok(ApiResponse.ok(response));
    }
}
