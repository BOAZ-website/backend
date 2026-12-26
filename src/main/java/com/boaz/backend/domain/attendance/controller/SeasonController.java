package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.request.SeasonActivateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonPreviewRequest;
import com.boaz.backend.domain.attendance.dto.request.SeasonUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.CurrentSeasonResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonActivateResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonCreateResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonPreviewResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonSummaryResponse;
import com.boaz.backend.domain.attendance.dto.response.SeasonWeekResponse;
import com.boaz.backend.domain.attendance.dto.response.TermOptionResponse;
import com.boaz.backend.domain.attendance.service.SeasonCommandService;
import com.boaz.backend.domain.attendance.service.SeasonQueryService;
import com.boaz.backend.global.common.ApiResponse;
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

/** 반기 설정·조회(출결-03). {@code @PreAuthorize}는 관련 권한 중 하나라도 있는지만 본다. */
@Tag(name = "Attendance Season", description = "반기 설정·조회 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance/seasons")
public class SeasonController {

    /** 반기 조회 권한. 출결 화면마다 반기 선택에 쓰므로 출결 조회 권한 중 하나면 된다. */
    static final String SEASON_READ = "hasAnyAuthority('SEASON_CONFIG_WRITE','ATTENDANCE_BASE_READ',"
            + "'ATTENDANCE_ADV_READ','ATTENDANCE_STUDY_READ','ATTENDANCE_EVENT_READ','ATTENDANCE_SCORE_READ')";

    /** 주차 목록은 ADV HOST 입력 화면도 쓴다. HOST 담당 그룹 권한의 그룹장 검사는 서비스가 한다. */
    static final String WEEK_READ = "hasAnyAuthority('SEASON_CONFIG_WRITE','ATTENDANCE_BASE_READ',"
            + "'ATTENDANCE_ADV_READ','ATTENDANCE_STUDY_READ','ATTENDANCE_EVENT_READ','ATTENDANCE_SCORE_READ',"
            + "'ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ')";

    /** 반기 설정 쓰기. 대표진·차기대표진은 기본으로 갖지 않는다. */
    static final String SEASON_CONFIG_WRITE = "hasAuthority('SEASON_CONFIG_WRITE')";

    private final SeasonQueryService seasonQueryService;
    private final SeasonCommandService seasonCommandService;

    @Operation(summary = "반기 목록 조회 (ATT-01)",
            description = "전체 반기. 상태(DRAFT → ACTIVE → ARCHIVED) → 연도 내림차순 → 반기 내림차순. 페이지 없음.")
    @PreAuthorize(SEASON_READ)
    @GetMapping
    public ResponseEntity<ApiResponse<List<SeasonSummaryResponse>>> getSeasons() {
        return ResponseEntity.ok(ApiResponse.ok(seasonQueryService.getSeasons()));
    }

    @Operation(summary = "현재 반기·주차 조회 (ATT-06)",
            description = "오늘(Asia/Seoul) 기준 ACTIVE 반기와 현재 주차. ACTIVE 반기가 없어도 200, state=NO_ACTIVE_SEASON.")
    @PreAuthorize(SEASON_READ)
    @GetMapping("/current")
    public ResponseEntity<ApiResponse<CurrentSeasonResponse>> getCurrentSeason() {
        return ResponseEntity.ok(ApiResponse.ok(seasonQueryService.getCurrentSeason()));
    }

    @Operation(summary = "반기 상세 조회 (ATT-02)",
            description = "반기 설정, 활동별 1주차, ADV 리더 입력 시작 주차, 점수 규칙 버전, 기간, 휴강 주차, 명단 인원.")
    @PreAuthorize(SEASON_READ)
    @GetMapping("/{seasonId}")
    public ResponseEntity<ApiResponse<SeasonDetailResponse>> getSeason(@PathVariable Long seasonId) {
        return ResponseEntity.ok(ApiResponse.ok(seasonQueryService.getSeason(seasonId)));
    }

    @Operation(summary = "기수 필터 목록 조회 (ATT-07)",
            description = "반기 명단에 등록된 기수(member.term)와 구분별 인원. 등록 취소 제외. 기수 내림차순.")
    @PreAuthorize(SEASON_READ)
    @GetMapping("/{seasonId}/term-options")
    public ResponseEntity<ApiResponse<List<TermOptionResponse>>> getTermOptions(@PathVariable Long seasonId) {
        return ResponseEntity.ok(ApiResponse.ok(seasonQueryService.getTermOptions(seasonId)));
    }

    @Operation(summary = "주차 목록 조회 (ATT-08)",
            description = "공통 주차 전체. week_no 오름차순. group_id를 보내면 그 그룹 기준 activity_week_no를 넣는다. "
                    + "반기 조회 권한 없이 ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ만 있으면 group_id가 필수이고 "
                    + "요청 계정이 그 그룹의 현재 그룹장이어야 한다. 아니면 403.")
    @PreAuthorize(WEEK_READ)
    @GetMapping("/{seasonId}/weeks")
    public ResponseEntity<ApiResponse<List<SeasonWeekResponse>>> getWeeks(
            @PathVariable Long seasonId,
            @Parameter(description = "그룹 id") @RequestParam(name = "group_id", required = false) Long groupId,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(seasonQueryService.getWeeks(
                seasonId, groupId, userDetails.getAdmin().getId(), userDetails.getPermissions())));
    }

    @Operation(summary = "반기 설정 미리보기 (ATT-82)",
            description = "저장하지 않고 공통 주차·활동별 1주차·ADV 리더 입력 시작 주차·자동 명단을 계산한다. 같은 연도·반기나 "
                    + "BASE 기수의 반기가 이미 있어도 거부하지 않고 conflicts로 알린다. score_rule_set_id는 받지 않는다.")
    @PreAuthorize(SEASON_CONFIG_WRITE)
    @PostMapping("/preview")
    public ResponseEntity<ApiResponse<SeasonPreviewResponse>> previewSeason(
            @Valid @RequestBody SeasonPreviewRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.ok(seasonCommandService.preview(request)));
    }

    @Operation(summary = "반기 확정 (ATT-03)",
            description = "반기(DRAFT)·기간·공통 주차·BASE 요일·명단(BASE·ADV 기수의 ACTIVE 회원)을 한 번에 저장한다. "
                    + "점수 규칙 버전이 없으면 404 SCORE_RULE_SET_NOT_FOUND, 필수 점수 키가 빠졌으면 409 "
                    + "SCORE_RULE_SET_INCOMPLETE(data.missing_rule_keys)다.")
    @PreAuthorize(SEASON_CONFIG_WRITE)
    @PostMapping
    public ResponseEntity<ApiResponse<SeasonCreateResponse>> createSeason(
            @Valid @RequestBody SeasonCreateRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.created(seasonCommandService.create(request)));
    }

    @Operation(summary = "반기 수정 (ATT-04)",
            description = "DRAFT 반기만 고친다. 생략한 필드는 유지하고, adv_leader_entry_from_week_no에 null을 보내면 해제한다. "
                    + "기간을 바꾸면 같은 달력 주의 주차는 id·휴강을 유지하고 번호만 다시 매긴다. 없어지는 주차를 출석부나 "
                    + "제출이 가리키면 409 SEASON_WEEK_IN_USE, 승인 대기 제출의 진행일이 새 기간을 벗어나면 409 "
                    + "SEASON_SCHEDULE_OUT_OF_RANGE다. 점수 규칙 버전은 지금 값과 다를 때만 필수 키를 검사한다.")
    @PreAuthorize(SEASON_CONFIG_WRITE)
    @PatchMapping("/{seasonId}")
    public ResponseEntity<ApiResponse<SeasonDetailResponse>> updateSeason(
            @PathVariable Long seasonId,
            @Valid @RequestBody SeasonUpdateRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.ok(seasonCommandService.update(seasonId, request)));
    }

    @Operation(summary = "반기 활성화 (ATT-05)",
            description = "DRAFT 반기를 ACTIVE로 바꾼다. 대상이 DRAFT가 아니면(ACTIVE·ARCHIVED) 409 SEASON_NOT_DRAFT를 "
                    + "먼저 주고, 대상이 DRAFT인데 다른 반기가 ACTIVE면 409 ACTIVE_SEASON_EXISTS"
                    + "(data.active_season_id·active_season_name)다. 본문은 받지 않고, 필드를 보내면 400이다.")
    @PreAuthorize(SEASON_CONFIG_WRITE)
    @PatchMapping("/{seasonId}/activate")
    public ResponseEntity<ApiResponse<SeasonActivateResponse>> activateSeason(
            @PathVariable Long seasonId,
            @RequestBody(required = false) SeasonActivateRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.ok(seasonCommandService.activate(seasonId)));
    }

    @Operation(summary = "반기 삭제 (ATT-83)",
            description = "DRAFT 반기와 딸린 기간·주차·BASE 요일·명단·그룹·그룹장 이력을 물리 삭제한다. 없거나 이미 지운 "
                    + "반기는 404 SEASON_NOT_FOUND, DRAFT가 아니거나(ACTIVE·ARCHIVED) 출석부·출결 기록·제출이 남았으면 409 "
                    + "SEASON_NOT_DELETABLE이다. 지운 뒤 같은 연도·반기·기수로 다시 확정할 수 있다.")
    @PreAuthorize(SEASON_CONFIG_WRITE)
    @DeleteMapping("/{seasonId}")
    public ResponseEntity<ApiResponse<Void>> deleteSeason(@PathVariable Long seasonId) {
        seasonCommandService.delete(seasonId);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }
}
