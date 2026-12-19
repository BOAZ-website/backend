package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.request.GroupCreateRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.service.GroupCommandService;
import com.boaz.backend.domain.attendance.service.GroupQueryService;
import com.boaz.backend.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

/** 그룹 편성(출결-04). 조회의 {@code @PreAuthorize}는 관련 권한 중 하나라도 있는지만 본다. */
@Tag(name = "Attendance Group", description = "그룹 편성 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance")
public class GroupController {

    static final String GROUP_READ =
            "hasAnyAuthority('ATTENDANCE_GROUP_WRITE','ATTENDANCE_ADV_READ','ATTENDANCE_STUDY_READ')";
    static final String GROUP_WRITE = "hasAuthority('ATTENDANCE_GROUP_WRITE')";

    private final GroupQueryService groupQueryService;
    private final GroupCommandService groupCommandService;

    @Operation(summary = "그룹 목록 조회 (ATT-24)",
            description = "삭제한 그룹은 뺀다. 필터 group_type·study_kind·season_period_id는 여러 값을 받는다(반복 또는 "
                    + "쉼표). 정렬은 종류 → 스터디 종류 → 기간(방학 → 학기) → 이름. 페이지 없이 전체 배열이다.")
    @PreAuthorize(GROUP_READ)
    @GetMapping("/seasons/{seasonId}/groups")
    public ResponseEntity<ApiResponse<List<GroupResponse>>> getGroups(
            @PathVariable Long seasonId,
            @Parameter(description = "그룹 종류") @RequestParam(name = "group_type", required = false)
            Set<ActivityGroup.GroupType> groupType,
            @Parameter(description = "스터디 종류. 주면 ADV 팀은 빠진다") @RequestParam(name = "study_kind", required = false)
            Set<ActivityGroup.StudyKind> studyKind,
            @Parameter(description = "스터디 기간 id. 주면 ADV 팀은 빠진다")
            @RequestParam(name = "season_period_id", required = false) Set<Long> seasonPeriodId
    ) {
        GroupQueryService.Filter filter = new GroupQueryService.Filter(groupType, studyKind, seasonPeriodId);
        return ResponseEntity.ok(ApiResponse.ok(groupQueryService.getGroups(seasonId, filter)));
    }

    @Operation(summary = "그룹 생성 (ATT-26)",
            description = "그룹·구성원·그룹장을 한 번에 만든다. 종료 반기는 409, 준비 반기는 허용. ADV 팀·멘멘은 한 회원이 반기에 "
                    + "같은 유형 그룹 하나에만 속한다. 응답은 만든 그룹의 상세(ATT-25와 같은 필드)다.")
    @PreAuthorize(GROUP_WRITE)
    @PostMapping("/seasons/{seasonId}/groups")
    public ResponseEntity<ApiResponse<GroupDetailResponse>> createGroup(
            @PathVariable Long seasonId,
            @Valid @RequestBody GroupCreateRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.created(groupCommandService.create(seasonId, request)));
    }

    @Operation(summary = "그룹 상세 조회 (ATT-25)",
            description = "삭제한 그룹은 404 GROUP_NOT_FOUND. min_allowed는 계획 회차의 구조적 하한(지금은 기간 하한).")
    @PreAuthorize(GROUP_READ)
    @GetMapping("/groups/{groupId}")
    public ResponseEntity<ApiResponse<GroupDetailResponse>> getGroup(@PathVariable Long groupId) {
        return ResponseEntity.ok(ApiResponse.ok(groupQueryService.getGroup(groupId)));
    }
}
