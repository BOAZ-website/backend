package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.request.EnrollmentCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentDeleteRequest;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.EnrollmentCreateResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.service.RosterCommandService;
import com.boaz.backend.domain.attendance.service.RosterQueryService;
import com.boaz.backend.global.common.ApiResponse;
import com.boaz.backend.global.common.enums.Track;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

/** 반기 명단(출결-03). 조회의 {@code @PreAuthorize}는 관련 권한 중 하나라도 있는지만 본다. 쓰기는 명단 권한만 받는다. */
@Tag(name = "Attendance Roster", description = "반기 명단 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance")
public class SeasonEnrollmentController {

    static final String ROSTER_READ = "hasAnyAuthority('ATTENDANCE_ROSTER_WRITE','ATTENDANCE_BASE_READ',"
            + "'ATTENDANCE_ADV_READ','ATTENDANCE_STUDY_READ','ATTENDANCE_EVENT_READ','ATTENDANCE_SCORE_READ')";

    static final String ROSTER_WRITE = "hasAuthority('ATTENDANCE_ROSTER_WRITE')";

    private final RosterQueryService rosterQueryService;
    private final RosterCommandService rosterCommandService;

    @Operation(summary = "반기 명단 조회 (ATT-18)",
            description = "필터 term·season_role·track은 여러 값을 받는다(반복 또는 쉼표). keyword는 이름 부분 일치. "
                    + "summary는 필터와 관계없이 반기 전체 기준. 소속 그룹(groups)은 삭제한 그룹을 빼고 group_type → name 순이다.")
    @PreAuthorize(ROSTER_READ)
    @GetMapping("/seasons/{seasonId}/enrollments")
    public ResponseEntity<ApiResponse<RosterResponse>> getRoster(
            @PathVariable Long seasonId,
            @Parameter(description = "기수") @RequestParam(required = false) Set<Integer> term,
            @Parameter(description = "구분") @RequestParam(name = "season_role", required = false)
            Set<MemberEnrollment.SeasonRole> seasonRole,
            @Parameter(description = "회원 본래 부문") @RequestParam(required = false) Set<Track> track,
            @Parameter(description = "이름 부분 일치") @RequestParam(required = false) String keyword,
            @Parameter(description = "등록 취소 행 포함. 기본 false")
            @RequestParam(name = "include_cancelled", defaultValue = "false") boolean includeCancelled
    ) {
        RosterQueryService.Filter filter =
                new RosterQueryService.Filter(term, seasonRole, track, keyword, includeCancelled);
        return ResponseEntity.ok(ApiResponse.ok(rosterQueryService.getRoster(seasonId, filter)));
    }

    @Operation(summary = "반기 명단 추가 (ATT-19)",
            description = "기존 회원을 반기 명단에 넣는다. 한 명이라도 실패하면 아무도 등록하지 않는다. 회원 때문에 난 에러"
                    + "(MEMBER_NOT_FOUND, MEMBER_WITHDRAWN, MEMBER_EXPELLED, DUPLICATE_ENROLLMENT, PARALLEL_NOT_ALLOWED)는 "
                    + "data.member_ids에 "
                    + "걸린 회원 id를 오름차순으로 담는다. 취소한 등록이 있으면 되살리고 is_rejoined=true다.")
    @PreAuthorize(ROSTER_WRITE)
    @PostMapping("/seasons/{seasonId}/enrollments")
    public ResponseEntity<ApiResponse<EnrollmentCreateResponse>> addEnrollments(
            @PathVariable Long seasonId,
            @Valid @RequestBody EnrollmentCreateRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.created(rosterCommandService.addEnrollments(seasonId, request)));
    }

    @Operation(summary = "반기 등록 수정 (ATT-21)",
            description = "생략한 필드는 유지한다. leave_on·parallel_track·parallel_quit_on·parallel_quit_type·"
                    + "parallel_quit_reason·note에 null을 보내면 지운다. 병행 포기 세 값은 모두 있거나 모두 null이어야 한다. "
                    + "출결 기록이나 제출 "
                    + "항목이 있으면 season_role을, 병행 부문의 출결 기록이나 제출 항목이 있거나 ADV 두 팀에 "
                    + "속하면 parallel_track을 바꿀 수 없다"
                    + "(409 ENROLLMENT_IN_USE). 이전 반기에 병행 감점을 받은 회원의 parallel_track을 새로 넣거나 바꾸면 409 "
                    + "PARALLEL_NOT_ALLOWED.")
    @PreAuthorize(ROSTER_WRITE)
    @PatchMapping("/enrollments/{enrollmentId}")
    public ResponseEntity<ApiResponse<RosterResponse.Enrollment>> updateEnrollment(
            @PathVariable Long enrollmentId,
            @Valid @RequestBody EnrollmentUpdateRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.ok(rosterCommandService.updateEnrollment(enrollmentId, request)));
    }

    @Operation(summary = "반기 등록 취소 (ATT-22)",
            description = "행은 지우지 않고 취소 표시만 한다. 출결 기록, 제출 항목, 그룹장 이력(현재·과거)이 있으면 취소할 수 없다.")
    @PreAuthorize(ROSTER_WRITE)
    @DeleteMapping("/enrollments/{enrollmentId}")
    public ResponseEntity<ApiResponse<Void>> cancelEnrollment(
            @PathVariable Long enrollmentId,
            @Valid @RequestBody EnrollmentDeleteRequest request
    ) {
        rosterCommandService.cancelEnrollment(enrollmentId, request.getVersion());
        return ResponseEntity.ok(ApiResponse.ok(null));
    }
}
