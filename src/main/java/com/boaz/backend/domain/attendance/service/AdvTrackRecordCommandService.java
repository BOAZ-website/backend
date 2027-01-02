package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.request.AdvTrackRecordsRequest;
import com.boaz.backend.domain.attendance.dto.request.BaseRecordsRequest;
import com.boaz.backend.domain.attendance.dto.response.AdvTrackRecordsResponse;
import com.boaz.backend.domain.attendance.dto.response.BaseRecordsResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.service.AttendanceRecordService.WriteContext;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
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
 * ADV 부문 출결 입력(ATT-86). 부문 입력 주차의 한 주차·부문에서 바꾼 칸을 셀 단위로 저장한다. 팀 소속은 확인하지도 저장하지도 않고,
 * 팀장 제출도 보지 않는다. 셀 판정·저장·이력은 {@link AttendanceRecordService}가 한다.
 *
 * <p><b>판정 순서.</b> 요청만으로 보는 400(부문 {@code ALL} → 셀 없음·같은 등록 중복) → 주차 404 → 반기 잠금 → 409(종료 → 진행 중
 * 아님 → 팀 입력 주차. 부문 출석 현황 ATT-85의 입력 차단 이유와 같은 {@link AdvWeekState}) → 셀 판정. 409에 걸리면 출석부도
 * 만들지 않는다.
 *
 * <p><b>잠금 순서.</b> 반기 S → 셀의 반기 등록 S(id 오름차순) → 출석부(없으면 INSERT) → 기록. 전역 순서는 {@link SeasonWriteGuard}에
 * 있다. 휴강 변경(ATT-09)은 입력 구간을 바꿀 수 있고 반기를 배타 잠금하므로 이 요청과 줄 선다. 잠금을 기다리는 동안 커밋된 휴강·명단
 * 변경을 일반 읽기로 보려고 READ COMMITTED로 실행한다. 격리 수준은 새 트랜잭션에서만 적용되므로 다른 트랜잭션 안에서 부르지 않는다.
 *
 * <p>교착이나 잠금 대기 시간 초과는 {@code GlobalExceptionHandler}가 요청 전체 409 {@code CONCURRENT_REQUEST_CONFLICT}로 바꾼다.
 */
@Service
@RequiredArgsConstructor
public class AdvTrackRecordCommandService {

    private final SeasonWriteGuard seasonWriteGuard;
    private final SeasonWeekRepository weekRepository;
    private final SeasonQueryService seasonQueryService;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final MemberRepository memberRepository;
    private final AttendanceSessionService sessionService;
    private final AttendanceRecordService recordService;
    private final AttendanceRecordRepository recordRepository;
    private final Clock clock;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AdvTrackRecordsResponse save(AdvTrackRecordsRequest request, Long adminId) {
        Track track = request.getTrack();
        track.validateNotAll();
        List<BaseRecordsRequest.Cell> cells = request.getCells();
        BaseRecordCommandService.validateCells(cells);

        Long weekId = request.getWeekId();
        // 반기를 잠그기 전이라 값만 읽는다(SeasonWriteGuard 호출 조건).
        Long seasonId = weekRepository.findSeasonIdById(weekId)
                .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));
        ActivitySeason season = seasonWriteGuard.lockForWrite(seasonId);
        ErrorCode blocked = AdvWeekState.of(seasonQueryService.load(season), weekId, LocalDate.now(clock))
                .trackEditBlockedReason(season.getStatus());
        if (blocked != null) {
            throw new CustomException(blocked);
        }

        Set<Long> roster = BaseRecordCommandService.lockRoster(enrollmentRepository, memberRepository, seasonId,
                SeasonRole.ADV, track, cells);
        AttendanceSession session = sessionService.getOrCreate(AttendanceSession.advTrack(seasonId, weekId, track));
        List<BaseRecordsResponse.Result> results =
                BaseRecordCommandService.write(recordService, session, WriteContext.direct(adminId), roster, cells);

        Map<Long, AttendanceRecord> records = recordRepository.findBySessionId(session.getId()).stream()
                .collect(Collectors.toMap(AttendanceRecord::getEnrollmentId, Function.identity()));
        return new AdvTrackRecordsResponse(BaseSheetQueryService.summary(records,
                BaseSheetQueryService.idsOf(enrollmentRepository.findTrackRoster(seasonId, SeasonRole.ADV, track)),
                AttendanceSession.ActivityType.ADV), results);
    }
}
