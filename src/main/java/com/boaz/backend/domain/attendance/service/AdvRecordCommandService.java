package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.request.AdvRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.AdvWeekSheetResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.WriteContext;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * ADV 출결 직접 입력(ATT-42). 한 팀·주차의 바꾼 칸을 셀 단위로 저장한다. 셀 판정·저장·이력은
 * {@link AttendanceRecordService}가 하고, 이 서비스는 요청 전체 검사, 출석부 생성, 팀원 판정을 맡는다. 제출은 만들지 않는다.
 *
 * <p><b>판정 순서.</b> 요청만으로 보는 400(셀 없음·같은 등록 중복) → 주차 404 → 그룹 404 → 409 {@code SEASON_ARCHIVED} → 400(ADV
 * 팀이 아님, 주차와 그룹의 반기가 다름) → 409(진행 중 아님 → 부문 입력 주차 → 승인 대기 제출) → 셀 판정. 409에 걸리면 출석부도 만들지 않는다. 출석부 조회(ATT-41)의
 * {@code direct_edit_blocked_reason}과 같은 {@link AdvWeekState}로 막는다. 미래 주차와 휴강 주차는 막지 않는다. 휴강
 * 변경(ATT-09)은 입력 구간을 바꿀 수 있어, 반기를 잠근 뒤에 읽은 일정으로 판정한다.
 *
 * <p><b>잠금 순서.</b> 반기 S → 그룹 X({@link GroupWriteGuard}) → 팀원과 셀의 반기 등록 S(id 오름차순) → 출석부(없으면 INSERT) →
 * 기록. 그룹 X라 같은 팀의 직접 입력, 그룹 수정·삭제(ATT-27·28), 구성원 변경(ATT-29·30)과 한 줄로 선다. 잠금을 기다리는
 * 동안 커밋된 제출·소속을 일반 읽기로 보려고 READ COMMITTED로 실행한다. 격리 수준은 새 트랜잭션에서만 적용되므로 다른
 * 트랜잭션 안에서 부르지 않는다.
 *
 * <p>교착이나 잠금 대기 시간 초과는 {@code GlobalExceptionHandler}가 요청 전체 409 {@code CONCURRENT_REQUEST_CONFLICT}로
 * 바꾼다. 그룹 {@code version}은 올리지 않는다.
 */
@Service
@RequiredArgsConstructor
public class AdvRecordCommandService {

    private final SeasonWeekRepository weekRepository;
    private final GroupWriteGuard groupWriteGuard;
    private final SeasonQueryService seasonQueryService;
    private final AttendanceSubmissionRepository submissionRepository;
    private final AdvRosterPolicy rosterPolicy;
    private final AttendanceSessionService sessionService;
    private final AttendanceRecordService recordService;
    private final AttendanceRecordRepository recordRepository;
    private final Clock clock;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdvRecordsResponse save(AdvRecordsRequest request, Long adminId) {
        List<BaseRecordsRequest.Cell> cells = request.getCells();
        BaseRecordCommandService.validateCells(cells);
        Long weekId = request.getWeekId();
        Long groupId = request.getGroupId();
        Long weekSeasonId = weekRepository.findSeasonIdById(weekId)
                .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));

        GroupWriteGuard.LockedGroup locked = groupWriteGuard.lock(groupId);
        ActivityGroup group = locked.group();
        if (group.getGroupType() != ActivityGroup.GroupType.ADV_TEAM
                || !group.getActivitySeasonId().equals(weekSeasonId)) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        ErrorCode blocked = AdvWeekState
                .of(seasonQueryService.load(locked.season()), weekId, LocalDate.now(clock))
                .directEditBlockedReason(locked.season().getStatus(),
                        submissionRepository.existsByGroupIdAndWeekIdAndRoundNoIsNullAndStatus(groupId, weekId,
                                AttendanceSubmission.Status.PENDING));
        if (blocked != null) {
            throw new CustomException(blocked);
        }

        List<TeamMemberRow> roster = rosterPolicy.lockTeam(groupId,
                cells.stream().map(BaseRecordsRequest.Cell::getEnrollmentId).toList());
        // 휴동 회원의 셀만 거부한다. 배정 전 주차와 병행 포기 뒤 주차는 운영진이 입력할 수 있다.
        Set<Long> editable = roster.stream().filter(row -> !row.getIsOnLeave())
                .map(TeamMemberRow::getEnrollmentId).collect(Collectors.toSet());
        AttendanceSession session = sessionService.getOrCreate(
                AttendanceSession.adv(group.getActivitySeasonId(), weekId, groupId));
        List<BaseRecordsResponse.Result> results =
                BaseRecordCommandService.write(recordService, session, WriteContext.direct(adminId), editable, cells);

        LocalDate weekEndDate = weekRepository.findById(weekId).orElseThrow().getEndDate();
        Map<Long, AttendanceRecord> records = recordRepository.findBySessionId(session.getId()).stream()
                .collect(Collectors.toMap(AttendanceRecord::getEnrollmentId, Function.identity()));
        return new AdvRecordsResponse(new AdvWeekSheetResponse.Session(session.getId(), null),
                AdvSheetQueryService.isTeamRemote(records, roster, weekEndDate),
                AdvSheetQueryService.summary(records, roster), results);
    }
}
