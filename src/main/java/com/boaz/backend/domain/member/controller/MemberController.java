package com.boaz.backend.domain.member.controller;

import com.boaz.backend.domain.member.dto.request.MemberCompletionRequest;
import com.boaz.backend.domain.member.dto.request.MemberCreateRequest;
import com.boaz.backend.domain.member.dto.request.MemberUpdateRequest;
import com.boaz.backend.domain.member.dto.response.MemberCompletionResponse;
import com.boaz.backend.domain.member.dto.response.MemberDetailResponse;
import com.boaz.backend.domain.member.dto.response.MemberIdResponse;
import com.boaz.backend.domain.member.dto.response.MemberOptionResponse;
import com.boaz.backend.domain.member.dto.response.MemberPageResponse;
import com.boaz.backend.domain.member.dto.response.MemberVersionResponse;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.service.MemberService;
import com.boaz.backend.global.common.ApiResponse;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.security.AdminUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

/** {@code @PreAuthorize}는 관련 권한 중 하나라도 있는지만 본다. 대상 회원 상태에 따른 판정은 서비스가 한다. */
@Tag(name = "Member", description = "동아리원 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/members")
public class MemberController {

    private final MemberService memberService;

    @Operation(summary = "동아리원 목록 조회 (MEM-01)",
            description = "status는 필수이고 여러 값을 받는다(status=A&status=B 또는 status=A,B). "
                    + "ACTIVE만 조회하면 MEMBER_ACTIVE_READ 또는 MEMBER_ALL_READ, 그 외 상태가 있으면 MEMBER_ALL_READ. "
                    + "track → name 순서로 정렬한 전체 배열을 반환한다.")
    @PreAuthorize("hasAnyAuthority('MEMBER_ACTIVE_READ','MEMBER_ALL_READ')")
    @GetMapping
    public ResponseEntity<ApiResponse<List<MemberDetailResponse>>> getMembers(
            @Parameter(description = "회원 상태. 하나 이상") @RequestParam Set<Member.Status> status,
            @Parameter(description = "입부 기수") @RequestParam(required = false) Integer term,
            @Parameter(description = "부문 (ALL 제외)") @RequestParam(required = false) Track track,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        List<MemberDetailResponse> response =
                memberService.getMembers(status, term, track, userDetails.getPermissions());
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @Operation(summary = "운영진 계정 생성용 동아리원 목록 조회 (MEM-05)",
            description = "ADMIN_ACCOUNT_CREATE_DELETE 보유자만 호출 가능. 운영진 계정이 없는 ACTIVE 회원 전체. "
                    + "HOST 계정이 있으면 admin_id에 그 ID를 넣는다.")
    @PreAuthorize("hasAuthority('ADMIN_ACCOUNT_CREATE_DELETE')")
    @GetMapping("/options")
    public ResponseEntity<ApiResponse<List<MemberOptionResponse>>> getAccountOptions() {
        return ResponseEntity.ok(ApiResponse.ok(memberService.getAccountOptions()));
    }

    @Operation(summary = "탈퇴, 미수료, 제명 동아리원 목록 조회 (MEM-06)",
            description = "MEMBER_ALL_READ 보유자만 호출 가능. 한 페이지 7명, page는 1부터.")
    @PreAuthorize("hasAuthority('MEMBER_ALL_READ')")
    @GetMapping("/withdrawn")
    public ResponseEntity<ApiResponse<MemberPageResponse>> getWithdrawnMembers(
            @Parameter(description = "페이지 번호. 1부터, 생략하면 1") @RequestParam(defaultValue = "1") int page
    ) {
        return ResponseEntity.ok(ApiResponse.ok(memberService.getWithdrawnMembers(page)));
    }

    @Operation(summary = "동아리원 단건 조회 (MEM-07)",
            description = "대상 status가 ACTIVE면 MEMBER_ACTIVE_READ 또는 MEMBER_ALL_READ, 그 외 MEMBER_ALL_READ.")
    @PreAuthorize("hasAnyAuthority('MEMBER_ACTIVE_READ','MEMBER_ALL_READ')")
    @GetMapping("/{memberId}")
    public ResponseEntity<ApiResponse<MemberDetailResponse>> getMember(
            @PathVariable Long memberId,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(memberService.getMember(memberId, userDetails.getPermissions())));
    }

    @Operation(summary = "동아리원 직접 등록 (MEM-02)",
            description = "요청 status가 ACTIVE면 MEMBER_ACTIVE_WRITE, 그 외 MEMBER_ALL_WRITE. "
                    + "같은 기수, 부문, 이름의 회원이 있으면 생년월일로 구분값(name_suffix)을 붙이고, 구분할 수 없으면 409.")
    @PreAuthorize("hasAnyAuthority('MEMBER_ACTIVE_WRITE','MEMBER_ALL_WRITE')")
    @PostMapping
    public ResponseEntity<ApiResponse<MemberIdResponse>> createMember(
            @RequestBody @Valid MemberCreateRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        MemberIdResponse response = memberService.createMember(request, userDetails.getPermissions());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.created(response));
    }

    @Operation(summary = "기수 일괄 수료 처리 (MEM-08)",
            description = "MEMBER_ACTIVE_WRITE 보유자만 호출 가능. 해당 기수의 ACTIVE 회원을 모두 COMPLETED로 바꾼다. "
                    + "대상이 없거나 운영진 계정 보유자가 있으면 409로 전체를 거부한다.")
    @PreAuthorize("hasAuthority('MEMBER_ACTIVE_WRITE')")
    @PostMapping("/completion")
    public ResponseEntity<ApiResponse<MemberCompletionResponse>> completeTerm(
            @RequestBody @Valid MemberCompletionRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.ok(memberService.completeTerm(request)));
    }

    @Operation(summary = "동아리원 정보 수정 (MEM-03)",
            description = "변경 전이나 후 status가 ACTIVE면 MEMBER_ACTIVE_WRITE, 둘 다 아니면 MEMBER_ALL_WRITE. "
                    + "version 필수. ACTIVE 회원의 이름, 기수, 부문은 바꿀 수 없다.")
    @PreAuthorize("hasAnyAuthority('MEMBER_ACTIVE_WRITE','MEMBER_ALL_WRITE')")
    @PatchMapping("/{memberId}")
    public ResponseEntity<ApiResponse<MemberVersionResponse>> updateMember(
            @PathVariable Long memberId,
            @RequestBody @Valid MemberUpdateRequest request,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        MemberVersionResponse response = memberService.updateMember(memberId, request, userDetails.getPermissions());
        return ResponseEntity.ok(ApiResponse.ok(response));
    }

    @Operation(summary = "동아리원 오등록 삭제 (MEM-04)",
            description = "대상 status가 ACTIVE면 MEMBER_ACTIVE_WRITE, 그 외 MEMBER_ALL_WRITE. soft delete. "
                    + "관리자 계정(삭제된 계정 포함)이 참조하면 409.")
    @PreAuthorize("hasAnyAuthority('MEMBER_ACTIVE_WRITE','MEMBER_ALL_WRITE')")
    @DeleteMapping("/{memberId}")
    public ResponseEntity<ApiResponse<Void>> deleteMember(
            @PathVariable Long memberId,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        memberService.deleteMember(memberId, userDetails.getPermissions());
        return ResponseEntity.ok(ApiResponse.ok(null));
    }
}
