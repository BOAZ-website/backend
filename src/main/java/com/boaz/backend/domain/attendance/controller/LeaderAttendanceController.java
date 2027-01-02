package com.boaz.backend.domain.attendance.controller;

import com.boaz.backend.domain.attendance.dto.request.AdvLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.request.StudyLeaderSubmissionRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvLeaderWeekResponse;
import com.boaz.backend.domain.attendance.dto.response.LeaderGroupResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyLeaderRoundResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyLeaderSubmissionResponse;
import com.boaz.backend.domain.attendance.service.AdvLeaderSubmissionService;
import com.boaz.backend.domain.attendance.service.AdvLeaderWeekQueryService;
import com.boaz.backend.domain.attendance.service.LeaderGroupQueryService;
import com.boaz.backend.domain.attendance.service.StudyLeaderRoundQueryService;
import com.boaz.backend.domain.attendance.service.StudyLeaderSubmissionService;
import com.boaz.backend.global.common.ApiResponse;
import com.boaz.backend.global.security.AdminUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Encoding;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.SchemaProperty;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * HOST(그룹장)의 리더 입력(출결-05). {@code @PreAuthorize}는 담당 그룹 권한이 있는지만 본다. 요청 계정이 그 그룹의 현재
 * 그룹장인지는 서비스가 본다.
 */
@Tag(name = "Attendance Leader", description = "HOST 리더 입력 API")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin/attendance/leader")
public class LeaderAttendanceController {

    static final String LEADER_READ = "hasAnyAuthority('ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ',"
            + "'ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ')";
    static final String ADV_LEADER_READ = "hasAuthority('ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ')";
    static final String STUDY_LEADER_READ = "hasAuthority('ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ')";
    static final String ADV_LEADER_WRITE = "hasAuthority('ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE')";
    static final String STUDY_LEADER_WRITE = "hasAuthority('ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE')";

    private final LeaderGroupQueryService leaderGroupQueryService;
    private final AdvLeaderWeekQueryService advLeaderWeekQueryService;
    private final AdvLeaderSubmissionService advLeaderSubmissionService;
    private final StudyLeaderRoundQueryService studyLeaderRoundQueryService;
    private final StudyLeaderSubmissionService studyLeaderSubmissionService;

    @Operation(summary = "담당 그룹 목록 조회 (ATT-67)",
            description = "요청 계정이 지금 그룹장인 ACTIVE 반기의 그룹. 종류(ADV_TEAM → STUDY) → 이름 순, 없으면 []. ADV 팀은 이번 주 "
                    + "입력 대상(current_target)을 넣는다. 이번 주가 기간 사이 빈 주면 null이다. 스터디는 다음 추천 "
                    + "회차(suggested_round_no)와 그 회차의 입력 대상을 넣고, 계획 회차를 모두 썼으면 둘 다 null이다.")
    @PreAuthorize(LEADER_READ)
    @GetMapping("/groups")
    public ResponseEntity<ApiResponse<List<LeaderGroupResponse>>> getGroups(
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(leaderGroupQueryService.getGroups(userDetails.getAdmin().getId())));
    }

    @Operation(summary = "ADV 주차 입력 화면 조회 (ATT-68)",
            description = "담당 ADV 팀의 주차 제출, 현재 팀원, 현재 증빙(5분 조회 URL). 리더 입력 시작 전·미래 주차·승인된 제출은 200으로 "
                    + "주고 can_submit=false와 blocked_reason(LEADER_ENTRY_NOT_OPEN, WEEK_NOT_STARTED, "
                    + "SUBMISSION_ALREADY_CONFIRMED)으로 알린다. 휴강·마감 주차는 막지 않는다. 담당 팀이 아니거나 반기가 ACTIVE가 "
                    + "아니면 403, 주차가 없거나 다른 반기 주차면 404 WEEK_NOT_FOUND.")
    @PreAuthorize(ADV_LEADER_READ)
    @GetMapping("/groups/{groupId}/weeks/{weekId}/submission")
    public ResponseEntity<ApiResponse<AdvLeaderWeekResponse>> getAdvWeek(
            @PathVariable Long groupId,
            @PathVariable Long weekId,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                advLeaderWeekQueryService.getWeek(userDetails.getAdmin(), userDetails.getPermissions(), groupId,
                        weekId)));
    }

    @Operation(summary = "ADV 주차 출결 제출 (ATT-69)",
            description = "multipart: data(JSON), photo(첫 제출 필수, jpg·jpeg·png·webp), pdf(선택). 재제출 때 파일 파트를 보내면 같은 "
                    + "종류의 현재 파일을 교체하고, 생략하면 유지한다. 첫 제출은 version null, 재제출은 조회한 version. items는 그 "
                    + "주차 출결 대상 팀원 전원이고(휴동, 병행 포기, 배정 전 팀원 제외) 상태는 ADV "
                    + "8종에서 인정결석을 뺀 7종이다. 마감 뒤 제출은 막지 않는다(지각 제출). "
                    + "409: LEADER_ENTRY_NOT_OPEN, WEEK_NOT_STARTED, SUBMISSION_ALREADY_CONFIRMED, OPTIMISTIC_LOCK_CONFLICT. "
                    + "400: SUBMISSION_ITEM_NOT_MEMBER, SUBMISSION_EVIDENCE_REQUIRED, INVALID_FILE_TYPE, FILE_SIZE_EXCEEDED, "
                    + "INVALID_INPUT_VALUE(대상 팀원 누락, 대상이 아닌 팀원 포함, 같은 회원 중복, version 누락, 같은 종류 파일 "
                    + "2개), MISSING_PARAMETER(data 없음). "
                    + "담당 팀이 아니거나 반기가 ACTIVE가 아니면 403, 주차가 없거나 다른 반기 주차면 404 WEEK_NOT_FOUND.")
    @RequestBody(content = @Content(
            mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
            schemaProperties = {
                    @SchemaProperty(name = "data", schema = @Schema(implementation = AdvLeaderSubmissionRequest.class)),
                    @SchemaProperty(name = "photo", schema = @Schema(type = "string", format = "binary")),
                    @SchemaProperty(name = "pdf", schema = @Schema(type = "string", format = "binary"))
            },
            encoding = @Encoding(name = "data", contentType = MediaType.APPLICATION_JSON_VALUE)
    ))
    @PreAuthorize(ADV_LEADER_WRITE)
    @PutMapping(value = "/groups/{groupId}/weeks/{weekId}/submission", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<AdvLeaderSubmissionResponse>> submitAdvWeek(
            @PathVariable Long groupId,
            @PathVariable Long weekId,
            @Valid @RequestPart("data") AdvLeaderSubmissionRequest request,
            @RequestPart(value = "photo", required = false) List<MultipartFile> photos,
            @RequestPart(value = "pdf", required = false) List<MultipartFile> pdfs,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(advLeaderSubmissionService.submit(userDetails.getAdmin(),
                userDetails.getPermissions(), groupId, weekId, request, photos, pdfs)));
    }

    @Operation(summary = "스터디 회차 입력 화면 조회 (ATT-70)",
            description = "담당 스터디의 회차 제출, 현재 구성원과 누적 출석 횟수, 현재 증빙(5분 조회 URL). 진행일을 모르는 일반 스터디 회차는 "
                    + "이번 주를 준다. 제출할 수 없는 회차도 200으로 주고 can_submit=false와 blocked_reason(WEEK_NOT_STARTED, "
                    + "멘멘은 SEASON_WEEK_VOIDED·ROUND_WEEK_NOT_ASSIGNED도)으로 알린다. 마감됐거나 이미 공식 인정된 회차는 막지 않는다. "
                    + "담당 스터디가 아니거나 반기가 ACTIVE가 아니면 403, 회차가 계획 회차 밖이면 400 INVALID_INPUT_VALUE.")
    @PreAuthorize(STUDY_LEADER_READ)
    @GetMapping("/groups/{groupId}/rounds/{roundNo}/submission")
    public ResponseEntity<ApiResponse<StudyLeaderRoundResponse>> getStudyRound(
            @PathVariable Long groupId,
            @PathVariable Integer roundNo,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(
                studyLeaderRoundQueryService.getRound(userDetails.getAdmin(), userDetails.getPermissions(), groupId,
                        roundNo)));
    }

    @Operation(summary = "스터디 회차 출결 제출 (ATT-71)",
            description = "multipart: data(JSON), photo(첫 제출과 승인된 제출의 정정에 필수), pdf(멘멘은 마지막 회차를 빼고 필수). 파일 "
                    + "형식과 교체 방식, version은 ADV 제출(ATT-69)과 같다. items는 현재 구성원 전원의 출결 행별 항목이다. 마감 뒤 제출은 "
                    + "막지 않고(지각 제출), 이미 공식 인정된 회차도 다시 낼 수 있다(정정 제출, 승인 전까지 공식 기록은 그대로). 409: "
                    + "WEEK_NOT_STARTED, SEASON_WEEK_VOIDED(멘멘), MENMEN_WEEKLY_ROUND_EXCEEDED, "
                    + "STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED, OPTIMISTIC_LOCK_CONFLICT. 400: SUBMISSION_ITEM_NOT_MEMBER, "
                    + "SUBMISSION_EVIDENCE_REQUIRED, INVALID_FILE_TYPE, FILE_SIZE_EXCEEDED, INVALID_INPUT_VALUE(회차 범위 밖, "
                    + "진행일 오류, 놓일 주차가 없는 멘멘 회차, 항목 누락·중복, version 누락, 같은 종류 파일 2개), MISSING_PARAMETER(data "
                    + "없음). 담당 스터디가 아니거나 반기가 ACTIVE가 아니면 403.")
    @RequestBody(content = @Content(
            mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
            schemaProperties = {
                    @SchemaProperty(name = "data",
                            schema = @Schema(implementation = StudyLeaderSubmissionRequest.class)),
                    @SchemaProperty(name = "photo", schema = @Schema(type = "string", format = "binary")),
                    @SchemaProperty(name = "pdf", schema = @Schema(type = "string", format = "binary"))
            },
            encoding = @Encoding(name = "data", contentType = MediaType.APPLICATION_JSON_VALUE)
    ))
    @PreAuthorize(STUDY_LEADER_WRITE)
    @PutMapping(value = "/groups/{groupId}/rounds/{roundNo}/submission",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<StudyLeaderSubmissionResponse>> submitStudyRound(
            @PathVariable Long groupId,
            @PathVariable Integer roundNo,
            @Valid @RequestPart("data") StudyLeaderSubmissionRequest request,
            @RequestPart(value = "photo", required = false) List<MultipartFile> photos,
            @RequestPart(value = "pdf", required = false) List<MultipartFile> pdfs,
            @AuthenticationPrincipal AdminUserDetails userDetails
    ) {
        return ResponseEntity.ok(ApiResponse.ok(studyLeaderSubmissionService.submit(userDetails.getAdmin(),
                userDetails.getPermissions(), groupId, roundNo, request, photos, pdfs)));
    }
}
