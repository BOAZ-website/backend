package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseSheetResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.SeasonBaseWeekday;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.LockedRosterEnrollment;
import com.boaz.backend.domain.attendance.repository.SeasonBaseWeekdayRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Cell;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.CellResult;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.Result;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.WriteContext;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * BASE 출결 입력(ATT-38). 한 주차·부문의 바꾼 칸을 셀 단위로 저장한다. 셀 판정·저장·이력은
 * {@link AttendanceRecordService}가 하고, 이 서비스는 요청 전체 검사, 출석부 생성, 부문 BASE 명단 판정을 맡는다.
 *
 * <p><b>판정 순서.</b> 요청만으로 보는 400(부문 {@code ALL} → 셀 없음·같은 등록 중복) → 주차 404 → 반기 잠금 → 409(종료 →
 * 진행 중 아님 → BASE 1주차 전 → 휴강. 출석부 조회 ATT-37의 입력 차단 이유와 같은 {@link BaseWeekState}) → 셀 판정.
 * 409에 걸리면 출석부도 만들지 않는다. 휴강 409는 BASE 직접 입력에만 둔다. 같은 기록 쓰기 서비스를 쓰는 ADV·일반 스터디는
 * 휴강 주차를 막지 않으므로(ATT-09) 공통 서비스에는 넣지 않는다.
 *
 * <p><b>잠금 순서.</b> 반기 S → 주차 S → 셀의 반기 등록 S(id 오름차순) → 출석부(없으면 INSERT) → 기록. 전역 순서는
 * {@link SeasonWriteGuard}에 있다.
 * <ul>
 *     <li>휴강 여부는 반기를 잠근 뒤 주차를 잠금 읽기해서 본다. 주차의 반기 id를 읽은 첫 일반 읽기로 스냅숏이 고정돼, 일반
 *     읽기로는 반기 잠금을 기다리는 사이 커밋된 휴강 변경(ATT-09)을 놓친다. 휴강 변경이 먼저면 이 요청은 기다렸다가 409
 *     {@code SEASON_WEEK_VOIDED}, 이 요청이 먼저면 휴강 변경이 기다렸다가 진행한다(휴강 주차의 기록은 집계에서 빠진다)</li>
 *     <li>부문 명단(취소 안 됨, 이 반기, {@code season_role=BASE}, 회원 부문이나 병행 부문이 이 부문)은 등록을 잠금 읽기한
 *     값으로 판정한다. 휴동 회원의 셀도 {@code INVALID}다. 명단 수정(ATT-21)의 구분·병행 부문·휴동 변경과 취소(ATT-22)가
 *     먼저 커밋되면 그 셀은 {@code INVALID}다.
 *     이 요청이 먼저면 ATT-21·22가 기다렸다가 기록을 보고 판정한다(구분 변경·취소는 409 {@code ENROLLMENT_IN_USE}, 병행
 *     부문 변경은 병행 부문 기록이 있을 때만 409). 회원 부문({@code member.track})은 회원 도메인 값이라 잠그지 않고 일반 읽기로 본다</li>
 * </ul>
 *
 * <p>응답의 집계는 이 트랜잭션에서 다시 읽은 값이다. REPEATABLE READ라 이 요청이 본 스냅숏 뒤에 다른 요청이 저장한 칸은
 * 빠질 수 있다. 그런 칸은 {@code CONFLICT}의 최신 기록으로 알린다.
 */
@Service
@RequiredArgsConstructor
public class BaseRecordCommandService {

    private final SeasonWriteGuard seasonWriteGuard;
    private final SeasonWeekRepository weekRepository;
    private final SeasonQueryService seasonQueryService;
    private final SeasonBaseWeekdayRepository weekdayRepository;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final MemberRepository memberRepository;
    private final AttendanceSessionService sessionService;
    private final AttendanceRecordService recordService;
    private final AttendanceRecordRepository recordRepository;

    @Transactional
    public BaseRecordsResponse save(BaseRecordsRequest request, Long adminId) {
        Track track = request.getTrack();
        track.validateNotAll();
        List<BaseRecordsRequest.Cell> cells = request.getCells();
        validateCells(cells);

        // 반기를 잠그기 전이라 값만 읽는다(SeasonWriteGuard 호출 조건). 이 읽기로 스냅숏이 고정된다.
        Long seasonId = weekRepository.findSeasonIdById(request.getWeekId())
                .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));
        ActivitySeason season = seasonWriteGuard.lockForWrite(seasonId);
        SeasonWeek lockedWeek = weekRepository.findByIdForShare(request.getWeekId())
                .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));
        SeasonSchedule schedule = seasonQueryService.load(season).schedule();
        SeasonSchedule.Week week = schedule.weeks().stream()
                .filter(w -> w.weekNo() == lockedWeek.getWeekNo()).findFirst().orElseThrow();
        boolean beforeBaseStart = BaseWeekState.of(season.getStatus(), schedule, week).beforeBaseStart();
        ErrorCode blocked = new BaseWeekState(season.getStatus(), beforeBaseStart, lockedWeek.isVoided())
                .blockedReason();
        if (blocked != null) {
            throw new CustomException(blocked);
        }

        try {
            Set<Long> roster = lockRoster(enrollmentRepository, memberRepository, seasonId,
                    MemberEnrollment.SeasonRole.BASE, track, cells);
            AttendanceSession session = sessionService.getOrCreate(
                    AttendanceSession.base(seasonId, lockedWeek.getId(), track, heldOn(seasonId, track, week)));
            List<BaseRecordsResponse.Result> results = write(recordService, session,
                    WriteContext.direct(adminId), roster, cells);
            return new BaseRecordsResponse(new BaseRecordsResponse.Session(session.getId(), session.getHeldOn()),
                    summary(seasonId, track, session), results);
        } catch (PessimisticLockingFailureException e) {
            // 교착 상태나 잠금 대기 시간 초과. MySQL이 트랜잭션을 이미 되돌렸을 수 있어 이어 가지 않는다.
            throw new CustomException(ErrorCode.CONCURRENT_REQUEST_CONFLICT);
        }
    }

    /** 셀이 없거나 같은 등록이 두 번 나오면 400이다. ADV·스터디 입력(ATT-42·50)도 쓴다. */
    static void validateCells(List<BaseRecordsRequest.Cell> cells) {
        if (cells.isEmpty()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        Set<Long> seen = new HashSet<>();
        for (BaseRecordsRequest.Cell cell : cells) {
            if (!seen.add(cell.getEnrollmentId())) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }
    }

    /**
     * 셀의 등록 가운데 이 부문의 {@code role} 명단이고 휴동이 아닌 id. 있는 등록만 잠근다(없는 키 갭 잠금 방지). ADV 부문
     * 입력(ATT-86)도 쓴다.
     */
    static Set<Long> lockRoster(MemberEnrollmentRepository enrollmentRepository, MemberRepository memberRepository,
                                Long seasonId, MemberEnrollment.SeasonRole role, Track track,
                                List<BaseRecordsRequest.Cell> cells) {
        List<Long> existing = enrollmentRepository.findExistingIds(
                cells.stream().map(BaseRecordsRequest.Cell::getEnrollmentId).toList());
        if (existing.isEmpty()) {
            return Set.of();
        }
        List<LockedRosterEnrollment> locked = enrollmentRepository.lockRosterForShareByIdIn(existing);
        Map<Long, Track> memberTracks = memberRepository.findAllById(
                        locked.stream().map(LockedRosterEnrollment::getMemberId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Member::getId, Member::getTrack));
        return locked.stream()
                .filter(e -> !e.isCancelled() && !e.isOnLeave() && seasonId.equals(e.getActivitySeasonId())
                        && role.name().equals(e.getSeasonRole())
                        && (memberTracks.get(e.getMemberId()) == track || track.name().equals(e.getParallelTrack())))
                .map(LockedRosterEnrollment::getId)
                .collect(Collectors.toSet());
    }

    /** 출석부를 처음 만들 때의 진행일. BASE 1주차 이후 주차만 오므로 부문 활동 요일이 그 주차 안에 있다. */
    private LocalDate heldOn(Long seasonId, Track track, SeasonSchedule.Week week) {
        DayOfWeek weekday = weekdayRepository.findByActivitySeasonId(seasonId).stream()
                .filter(w -> w.getTrack() == track).map(SeasonBaseWeekday::getDayOfWeek).findFirst()
                .orElseThrow(() -> new IllegalStateException("반기의 BASE 활동 요일이 없다: " + seasonId + ", " + track));
        return week.dateOf(weekday)
                .orElseThrow(() -> new IllegalStateException("주차에 BASE 활동 요일이 없다: " + week.weekNo()));
    }

    /**
     * 명단 밖 등록과 {@code status}·{@code record_id}·{@code version} 중 하나라도 필드를 뺀 셀은 기록 쓰기 서비스에 넘기지
     * 않고 {@code INVALID}로 둔다(셀 판정 1단계). 필드를 뺀 칸을 새 칸으로 보면 다른 화면이 저장한 기록을 덮어쓸 수 있다.
     * 나머지는 한 번에 넘기고, 결과를 요청 순서로 합친다. ADV·스터디 입력(ATT-42·50)도 쓴다.
     */
    static List<BaseRecordsResponse.Result> write(AttendanceRecordService recordService, AttendanceSession session,
                                                  WriteContext context, Set<Long> roster,
                                                  List<BaseRecordsRequest.Cell> cells) {
        List<Cell> passed = new ArrayList<>();
        for (BaseRecordsRequest.Cell cell : cells) {
            if (roster.contains(cell.getEnrollmentId()) && cell.getStatus().isPresent()
                    && cell.getRecordId().isPresent() && cell.getVersion().isPresent()) {
                passed.add(Cell.ofEnrollment(cell.getEnrollmentId(), cell.getStatus().get(), cell.getRecordId().get(),
                        cell.getVersion().get(), cell.getReason()));
            }
        }
        Map<Long, CellResult> written = passed.isEmpty() ? Map.of()
                : recordService.write(session, context, passed).stream()
                .collect(Collectors.toMap(CellResult::enrollmentId, Function.identity()));
        return cells.stream().map(cell -> {
            CellResult result = written.get(cell.getEnrollmentId());
            if (result == null) {
                return new BaseRecordsResponse.Result(cell.getEnrollmentId(), Result.INVALID,
                        ErrorCode.INVALID_INPUT_VALUE.getCode(), null);
            }
            return new BaseRecordsResponse.Result(cell.getEnrollmentId(), result.result(),
                    result.errorCode() == null ? null : result.errorCode().getCode(), toRecord(result.record()));
        }).toList();
    }

    static BaseSheetResponse.Record toRecord(AttendanceRecord record) {
        return record == null ? null : new BaseSheetResponse.Record(record.getId(), record.getStatus(),
                record.getSource(), record.getVersion());
    }

    private BaseSheetResponse.Summary summary(Long seasonId, Track track, AttendanceSession session) {
        Map<Long, AttendanceRecord> records = recordRepository.findBySessionIdIn(List.of(session.getId())).stream()
                .filter(r -> r.getEnrollmentId() != null)
                .collect(Collectors.toMap(AttendanceRecord::getEnrollmentId, Function.identity()));
        return BaseSheetQueryService.summary(records,
                BaseSheetQueryService.idsOf(enrollmentRepository.findTrackRoster(seasonId,
                        MemberEnrollment.SeasonRole.BASE, track)),
                AttendanceSession.ActivityType.BASE);
    }
}
