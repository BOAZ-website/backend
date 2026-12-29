package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.StudyRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.StudyRecordsResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.StudyRoundRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.WriteContext;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 운영지원팀의 스터디 출결 입력·정정·삭제(ATT-50). 한 회차·출결 행의 바꾼 칸만 받는다. 셀 판정·저장·이력은
 * {@link AttendanceRecordService}가 하고, 이 서비스는 요청 전체 검사, 회차와 출석부 생성, 진행일을 맡는다. 제출은 만들지 않는다.
 *
 * <p><b>판정 순서.</b> 요청만으로 보는 400(셀 없음·같은 등록 중복) → 그룹 404 → 409 {@code SEASON_ARCHIVED} → 400(스터디가 아님,
 * 회차 범위, 종류에 없는 출결 행, 멘멘에 진행일) → 409(진행 중 아님 → 승인 대기 제출) → 진행일(멘멘은 400 놓일 주차 없음 → 409 휴강,
 * 일반은 400 → 409 같은 날 제한) → 셀 판정. 미래 회차는 막지 않는다.
 *
 * <p><b>진행일 변경.</b> 일반 스터디에서 정해진 날짜와 다른 날짜를 보내면, 기록이 있는 구성원의 칸이 모두 바뀌어야 한다. 칸이 빠지거나
 * 사유가 없으면 400이고, 그 칸이 하나라도 저장되지 않으면(충돌·검증 실패) 그 칸의 에러 코드로 요청 전체를 되돌린다. 진행일만 바뀌고 이력이
 * 없는 기록이 남지 않게 하기 위해서다.
 *
 * <p><b>잠금 순서.</b> 반기 S → 그룹 X({@link GroupWriteGuard}) → 셀의 반기 등록 S → 회차·출석부(없으면 INSERT) → 기록. 회차를
 * 쓰는 경로가 모두 그룹을 먼저 배타 잠금하므로 회차는 찾아서 없으면 넣는다. 잠금을 기다리는 동안 커밋된 제출·회차를 일반 읽기로 보려고 READ
 * COMMITTED로 실행한다. 휴강 변경(ATT-09)은 반기를 배타 잠금하므로 주차의 휴강 여부도 최신이다. 격리 수준은 새 트랜잭션에서만 적용되므로
 * 다른 트랜잭션 안에서 부르지 않는다.
 */
@Service
@RequiredArgsConstructor
public class StudyRecordCommandService {

    private static final Set<Result> SAVED = EnumSet.of(Result.CREATED, Result.UPDATED, Result.DELETED);

    private final GroupWriteGuard groupWriteGuard;
    private final SeasonQueryService seasonQueryService;
    private final StudyBoardLoader boardLoader;
    private final AdvRosterPolicy rosterPolicy;
    private final StudyRoundRepository roundRepository;
    private final AttendanceSessionRepository sessionRepository;
    private final AttendanceSessionService sessionService;
    private final AttendanceRecordService recordService;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StudyRecordsResponse save(StudyRecordsRequest request, Long adminId) {
        List<BaseRecordsRequest.Cell> cells = request.getCells();
        BaseRecordCommandService.validateCells(cells);
        StudyRow row = request.getStudyRow();

        GroupWriteGuard.LockedGroup locked = groupWriteGuard.lock(request.getGroupId());
        ActivityGroup group = locked.group();
        StoredSeasonSchedule stored = seasonQueryService.load(locked.season());
        StudyBoard board = boardLoader.load(stored, group);
        StudyBoard.Round round = board.round(request.getRoundNo());
        if (!board.rows().contains(row) || board.calendar().isMenmen() && request.getHeldOn() != null) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (locked.season().getStatus() != ActivitySeason.Status.ACTIVE) {
            throw new CustomException(ErrorCode.SEASON_NOT_ACTIVE);
        }
        if (round.isPending()) {
            throw new CustomException(ErrorCode.SUBMISSION_PENDING);
        }
        LocalDate before = round.studyRound() == null ? null : round.studyRound().getHeldOn();
        LocalDate heldOn = heldOn(board, round, before, request.getHeldOn());

        Set<Long> members = rosterPolicy.lockMembers(group.getId(),
                cells.stream().map(BaseRecordsRequest.Cell::getEnrollmentId).toList());
        boolean dateChanged = before != null && !before.equals(heldOn);
        Set<Long> recorded = dateChanged ? recordedMembers(round, row, members) : Set.of();
        if (dateChanged) {
            checkDateChangeCells(cells, recorded);
        }

        StudyRound studyRound = round.studyRound() != null ? round.studyRound()
                : roundRepository.saveAndFlush(StudyRound.builder().groupId(group.getId()).roundNo(round.roundNo())
                .heldOn(heldOn).build());
        AttendanceSession session = sessionService.getOrCreate(
                AttendanceSession.study(group.getActivitySeasonId(), studyRound.getId(), row));
        List<BaseRecordsResponse.Result> results = BaseRecordCommandService.write(recordService, session,
                WriteContext.studyDirect(adminId, before, heldOn), members, cells);
        checkAllSaved(results, recorded);

        if (results.stream().anyMatch(result -> SAVED.contains(result.result()))) {
            studyRound.changeHeldOn(heldOn);
        } else {
            discardCreated(round, row, studyRound, session);
        }
        return toResponse(boardLoader.load(stored, group), round.roundNo(), row, results);
    }

    /** 이 요청 뒤의 진행일. 멘멘은 서버가 정하고, 일반 스터디는 요청값(생략하면 정해진 값)이다. */
    private static LocalDate heldOn(StudyBoard board, StudyBoard.Round round, LocalDate before, LocalDate requested) {
        if (board.calendar().isMenmen()) {
            if (round.week() == null) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
            if (board.isVoided(round)) {
                throw new CustomException(ErrorCode.SEASON_WEEK_VOIDED);
            }
            return round.heldOn();
        }
        LocalDate heldOn = requested != null ? requested : before;
        if (heldOn == null) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (!heldOn.equals(before)) {
            if (board.calendar().operatingWeekOf(heldOn).isEmpty()) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
            board.checkSameDay(round.roundNo(), heldOn);
        }
        return heldOn;
    }

    private static Set<Long> recordedMembers(StudyBoard.Round round, StudyRow row, Set<Long> members) {
        return round.records().getOrDefault(row, Map.of()).keySet().stream().filter(members::contains)
                .collect(Collectors.toSet());
    }

    private static void checkDateChangeCells(List<BaseRecordsRequest.Cell> cells, Set<Long> recorded) {
        Set<Long> requested = cells.stream().map(BaseRecordsRequest.Cell::getEnrollmentId).collect(Collectors.toSet());
        if (!requested.containsAll(recorded)
                || !cells.stream().allMatch(cell -> AttendanceRecordService.isValidReason(cell.getReason()))) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    /** 진행일을 바꾸는데 기존 기록의 칸이 저장되지 않았으면 그 칸의 에러 코드로 전체를 되돌린다. */
    private static void checkAllSaved(List<BaseRecordsResponse.Result> results, Set<Long> recorded) {
        results.stream().filter(result -> recorded.contains(result.enrollmentId()) && result.errorCode() != null)
                .findFirst().ifPresent(result -> {
                    throw new CustomException(ErrorCode.valueOf(result.errorCode()));
                });
    }

    /** 저장한 칸이 없으면 이번 요청이 만든 출석부와 회차를 지운다. 회차 번호를 쓴 것으로 남지 않게 한다. */
    private void discardCreated(StudyBoard.Round round, StudyRow row, StudyRound studyRound, AttendanceSession session) {
        if (!round.sessions().containsKey(row)) {
            sessionRepository.delete(session);
            sessionRepository.flush();
        }
        if (round.studyRound() == null) {
            roundRepository.delete(studyRound);
            roundRepository.flush();
        }
    }

    private static StudyRecordsResponse toResponse(StudyBoard board, int roundNo, StudyRow row,
                                                    List<BaseRecordsResponse.Result> results) {
        StudyBoard.Round round = board.round(roundNo);
        AttendanceSession session = round.sessions().get(row);
        int required = board.members().size();
        int recorded = board.recordedCount(round.records().getOrDefault(board.mainRow(), Map.of()));
        return new StudyRecordsResponse(
                new StudyRecordsResponse.Round(round.studyRound() == null ? null : round.studyRound().getId(), roundNo,
                        round.heldOn()),
                new StudyRecordsResponse.Session(session == null ? null : session.getId(), row),
                required > 0 && recorded == required, required, recorded, results);
    }
}
