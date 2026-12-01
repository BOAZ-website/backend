package com.boaz.backend.domain.admin.controller;

import com.boaz.backend.domain.admin.dto.request.AdminCreateRequest;
import com.boaz.backend.domain.admin.dto.request.AdminPasswordResetRequest;
import com.boaz.backend.domain.admin.dto.request.AdminUpdateRequest;
import com.boaz.backend.domain.admin.dto.response.AdminAccountResponse;
import com.boaz.backend.domain.admin.dto.response.AdminIdResponse;
import com.boaz.backend.domain.admin.dto.response.AdminMeResponse;
import com.boaz.backend.domain.admin.service.AdminService;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Admin", description = "관리자 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin")
public class AdminController {
    // 2층 — permission 보유 여부만 본다. DB 조회 없음. 대상이 누구냐(본인/타인)는 3층 ScopeGuard 몫이다.
    // hasRole 이 아니라 hasAuthority 다 — permission 이름에는 ROLE_ 접두사가 없어서, 틀리면 조용히 전부 거부된다.
    // 문자열 오타는 컴파일 타임에 안 잡힌다. AdminPermissionGridTest 가 사실상 컴파일러 역할을 한다.

    private final AdminService adminService;

    @Operation(summary = "계정 생성",
            description = "ADMIN_ACCOUNT_CREATE_DELETE 보유자만 호출 가능. ACTIVE 회원에게 운영진 계정(SUPER·TEAM)을 만든다. "
                    + "이름·기수·부문은 회원에서 복사하고, 역할은 팀으로 정한다(대표진·차기대표진은 SUPER, 나머지는 TEAM). "
                    + "회원에게 HOST 계정이 있으면 새로 만들지 않고 그 계정을 운영진 계정으로 바꾼다. "
                    + "이때 username·password는 보내지 않으며, 커스텀 권한과 RefreshToken을 삭제한다.")
    @PreAuthorize("hasAuthority('ADMIN_ACCOUNT_CREATE_DELETE')")
    @PostMapping("/accounts")
    public ResponseEntity<ApiResponse<AdminIdResponse>> createAccount(
            @RequestBody @Valid AdminCreateRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        AdminIdResponse response = adminService.createAccount(request, userDetails.getAdmin());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(response));
    }

    @Operation(summary = "모든 계정 조회",
            description = "ADMIN_ACCOUNT_READ 보유자만 호출 가능. 팀 → 팀장 먼저 → 부문 → 이름 순으로 정렬한 배열.")
    @PreAuthorize("hasAuthority('ADMIN_ACCOUNT_READ')")
    @GetMapping("/accounts")
    public ResponseEntity<ApiResponse<List<AdminAccountResponse>>> getAccounts() {
        List<AdminAccountResponse> response = adminService.getAccounts();
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    // @PreAuthorize 를 붙이지 않는다 — 주체 자신을 그대로 돌려주는 엔드포인트라 대상 판정이 없다.
    // 권한 0인 계정도 자기 정보는 볼 수 있어야 한다.
    @Operation(summary = "내 계정 정보 조회", description = "인증된 본인의 계정 ID, 이름, 표시 이름, 소속, 최종 권한을 반환.")
    @GetMapping("/accounts/me")
    public ResponseEntity<ApiResponse<AdminMeResponse>> getMe(
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        AdminMeResponse response = adminService.getMe(userDetails.getAdmin(), userDetails.getPermissions());
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @Operation(summary = "id별 계정 조회",
            description = "본인 계정은 ADMIN_ACCOUNT_SELF_READ, 운영진(MASTER·SUPER·TEAM) 계정은 ADMIN_ACCOUNT_READ, "
                    + "HOST 계정은 HOST_ACCOUNT_READ가 필요하다. 대상 계정의 role로 판정한다.")
    @PreAuthorize("hasAnyAuthority('ADMIN_ACCOUNT_SELF_READ','ADMIN_ACCOUNT_READ','HOST_ACCOUNT_READ')")
    @GetMapping("/accounts/{id}")
    public ResponseEntity<ApiResponse<AdminAccountResponse>> getAccount(
            @PathVariable Long id,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        AdminAccountResponse response = adminService.getAccount(id, userDetails.getAdmin(), userDetails.getPermissions());
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @Operation(summary = "id별 계정 수정",
            description = "ADMIN_ACCOUNT_WRITE 보유자만 호출 가능. 운영진 계정의 팀과 팀장 여부만 바꾼다. "
                    + "생략한 필드는 유지하고, 팀을 실제로 바꿀 때는 is_leader도 함께 보내야 한다. "
                    + "팀이 바뀌면 커스텀 권한과 RefreshToken을 삭제한다(재로그인). "
                    + "본인 계정은 바꿀 수 없고(CANNOT_MODIFY_OWN_ROLE), MASTER·HOST 계정은 ACCESS_DENIED.")
    @PreAuthorize("hasAuthority('ADMIN_ACCOUNT_WRITE')")
    @PatchMapping("/accounts/{id}")
    public ResponseEntity<ApiResponse<AdminIdResponse>> updateAccount(
            @PathVariable Long id,
            @RequestBody AdminUpdateRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        AdminIdResponse response = adminService.updateAccount(id, request, userDetails.getAdmin());
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @Operation(summary = "id별 계정 삭제",
            description = "ADMIN_ACCOUNT_CREATE_DELETE 보유자만 호출 가능. soft delete. "
                    + "마지막 활성 MASTER 계정은 삭제 불가(LAST_MASTER). "
                    + "삭제 시 RefreshToken과 커스텀 권한도 함께 삭제.")
    @PreAuthorize("hasAuthority('ADMIN_ACCOUNT_CREATE_DELETE')")
    @DeleteMapping("/accounts/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteAccount(@PathVariable Long id) {
        adminService.deleteAccount(id);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @Operation(summary = "비밀번호 변경",
            description = "ADMIN_ACCOUNT_WRITE는 모든 계정, HOST_ACCOUNT_WRITE는 role이 HOST인 계정, "
                    + "ADMIN_ACCOUNT_SELF_WRITE는 본인 계정. 대상 계정의 role로 판정한다. "
                    + "본인 비밀번호 변경 시 current_password 필수. 타인 초기화 시 current_password 불필요. "
                    + "변경 후 해당 계정의 RefreshToken 삭제(재로그인 강제).")
    @PreAuthorize("hasAnyAuthority('ADMIN_ACCOUNT_SELF_WRITE','ADMIN_ACCOUNT_WRITE','HOST_ACCOUNT_WRITE')")
    @PatchMapping("/accounts/{id}/password")
    public ResponseEntity<ApiResponse<Void>> resetPassword(
            @PathVariable Long id,
            @RequestBody @Valid AdminPasswordResetRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        adminService.resetPassword(id, request, userDetails.getAdmin(), userDetails.getPermissions());
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    // @PreAuthorize 를 붙이지 않는다 — 응답이 서버 enum의 팀 이름뿐이라 보호할 정보가 없다. 관리자 토큰은 URL 규칙이 요구한다.
    @Operation(summary = "운영진 팀 목록 조회",
            description = "그룹리더를 뺀 운영진 팀 이름 배열. 계정 생성·수정의 team_name 선택지. 로그인한 관리자 누구나 호출 가능.")
    @GetMapping("/teams")
    public ResponseEntity<ApiResponse<List<String>>> getTeams() {
        return ResponseEntity.ok(ApiResponse.ok(adminService.getTeams()));
    }
}
