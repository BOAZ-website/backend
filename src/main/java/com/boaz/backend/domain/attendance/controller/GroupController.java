package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.request.GroupCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupDeleteRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupLeaderChangeRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupMembershipRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupUpdateRequest;
import com.boaz.backend.domain.attendance.dto.request.PlannedSessionsUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupLeaderChangeResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupMembershipResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.dto.response.PlannedSessionsResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.service.GroupCommandService;
import com.boaz.backend.domain.attendance.service.GroupLeaderService;
import com.boaz.backend.domain.attendance.service.GroupMembershipService;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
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
    private final GroupMembershipService groupMembershipService;
    private final GroupLeaderService groupLeaderService;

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
                    + "같은 유형 그룹 하나에만 속한다. 병행 부문이 있는 ADV 등록만 병행 부문 팀 하나와 다른 부문 팀 하나, 두 팀까지 "
                    + "속한다. 멘멘에 menmen_joined=false 등록, ADV 팀에 season_role이 ADV가 아닌 등록이 "
                    + "있으면 그룹장이어도 400 INVALID_INPUT_VALUE. 응답은 만든 그룹의 상세(ATT-25와 같은 필드)다.")
    @PreAuthorize(GROUP_WRITE)
    @PostMapping("/seasons/{seasonId}/groups")
    public ResponseEntity<ApiResponse<GroupDetailResponse>> createGroup(
            @PathVariable Long seasonId,
            @Valid @RequestBody GroupCreateRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.created(groupCommandService.create(seasonId, request)));
    }

    @Operation(summary = "그룹 수정 (ATT-27)",
            description = "이름·부문(ADV 팀·멘멘)만 바꾼다. 생략한 필드는 유지하고 null은 400. 제출이나 공식 출결이 있으면 "
                    + "부문을 바꿀 수 없다(409 GROUP_IN_USE). 응답은 수정 뒤 상세와 새 version이다.")
    @PreAuthorize(GROUP_WRITE)
    @PatchMapping("/groups/{groupId}")
    public ResponseEntity<ApiResponse<GroupDetailResponse>> updateGroup(
            @PathVariable Long groupId,
            @Valid @RequestBody GroupUpdateRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.ok(groupCommandService.update(groupId, request)));
    }

    @Operation(summary = "스터디 계획 회차 변경 (ATT-32)",
            description = "ADV 팀이거나 기간 하한(방학 7·학기 10) 미만이거나 100을 넘으면 400. 제출이나 회차가 쓴 가장 큰 번호보다 작으면 409 "
                    + "PLANNED_SESSIONS_BELOW_ROUNDS. 진행 중인 반기에서만 되고 성공하면 version이 1 오른다.")
    @PreAuthorize(GROUP_WRITE)
    @PatchMapping("/groups/{groupId}/planned-sessions")
    public ResponseEntity<ApiResponse<PlannedSessionsResponse>> changePlannedSessions(
            @PathVariable Long groupId,
            @Valid @RequestBody PlannedSessionsUpdateRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.ok(groupCommandService.changePlannedSessions(groupId, request)));
    }

    @Operation(summary = "그룹 삭제 (ATT-28)",
            description = "삭제 표시하고 현재 그룹장을 해임한다. 승인 대기 제출이 있으면 409 GROUP_HAS_PENDING_SUBMISSIONS, "
                    + "승인한 제출이나 공식 출결이 있으면 409 GROUP_IN_USE. version은 본문으로 받는다. 성공하면 data는 null이다.")
    @PreAuthorize(GROUP_WRITE)
    @DeleteMapping("/groups/{groupId}")
    public ResponseEntity<ApiResponse<Void>> deleteGroup(
            @PathVariable Long groupId,
            @Valid @RequestBody GroupDeleteRequest request
    ) {
        groupCommandService.delete(groupId, request.getVersion());
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @Operation(summary = "그룹 구성원 배정 (ATT-29)",
            description = "한 명을 배정하고 version을 1 올린다. ADV 팀·멘멘은 반기에 같은 유형 그룹 하나만 속할 수 있다. "
                    + "병행 부문이 있는 ADV 등록은 병행 부문 팀 하나와 다른 부문 팀 하나까지 되고, 병행을 포기했으면 병행 부문 팀에 "
                    + "넣을 수 없다(409 DUPLICATE_GROUP_MEMBERSHIP, message에 회원 이름). 멘멘에 menmen_joined=false 등록, ADV 팀에 "
                    + "season_role이 ADV가 아닌 등록은 400 INVALID_INPUT_VALUE. 응답은 배정 뒤 구성원 목록과 새 version이다.")
    @PreAuthorize(GROUP_WRITE)
    @PostMapping("/groups/{groupId}/memberships")
    public ResponseEntity<ApiResponse<GroupMembershipResponse>> assignMember(
            @PathVariable Long groupId,
            @Valid @RequestBody GroupMembershipRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.created(groupMembershipService.assign(groupId, request)));
    }

    @Operation(summary = "그룹 구성원 해제 (ATT-30)",
            description = "한 명을 해제하고 version을 1 올린다. 이 그룹 구성원이 아니면 400. 이 그룹의 승인 대기 제출에 들어 있는 "
                    + "회원은 409 GROUP_HAS_PENDING_SUBMISSIONS. enrollment_id·version은 본문으로 받는다. 응답은 해제 뒤 구성원 "
                    + "목록과 새 version이다.")
    @PreAuthorize(GROUP_WRITE)
    @DeleteMapping("/groups/{groupId}/memberships")
    public ResponseEntity<ApiResponse<GroupMembershipResponse>> releaseMember(
            @PathVariable Long groupId,
            @Valid @RequestBody GroupMembershipRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.ok(groupMembershipService.release(groupId, request)));
    }

    @Operation(summary = "그룹장 교체 (ATT-31)",
            description = "이전 그룹장을 해임하고 새 그룹장을 지정한 뒤 version을 1 올린다. 해임만 하는 요청은 없어 "
                    + "enrollment_id가 필수다. 같은 등록을 다시 지정하면 changed=false이고 version은 그대로다. 탈퇴·제명 "
                    + "회원은 409. 이전 그룹장 계정 정리는 아직 연결하지 않아 previous_leader_account_removed는 항상 false다.")
    @PreAuthorize(GROUP_WRITE)
    @PutMapping("/groups/{groupId}/leader")
    public ResponseEntity<ApiResponse<GroupLeaderChangeResponse>> changeLeader(
            @PathVariable Long groupId,
            @Valid @RequestBody GroupLeaderChangeRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.ok(groupLeaderService.change(groupId, request)));
    }

    @Operation(summary = "그룹 상세 조회 (ATT-25)",
            description = "삭제한 그룹은 404 GROUP_NOT_FOUND. min_allowed는 계획 회차의 구조적 하한(지금은 기간 하한).")
    @PreAuthorize(GROUP_READ)
    @GetMapping("/groups/{groupId}")
    public ResponseEntity<ApiResponse<GroupDetailResponse>> getGroup(@PathVariable Long groupId) {
        return ResponseEntity.ok(ApiResponse.ok(groupQueryService.getGroup(groupId)));
    }
}
