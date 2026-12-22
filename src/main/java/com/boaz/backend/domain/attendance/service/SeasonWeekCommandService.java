package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.WeekVoidResponse;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.SeasonPeriodRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 주차 휴강 설정·해제(ATT-09).
 *
 * <p>명세는 새 잠금 없이 기존 트랜잭션만 쓰기로 했지만, 그러면 휴강이 1개인 반기에서 서로 다른 주차를 동시에 휴강으로
 * 바꿀 때 둘 다 1개를 보고 3개가 된다. 그래서 반기 행을 {@code FOR UPDATE}로 잠가 같은 반기의 휴강 변경을 순서대로
 * 처리하고, 주차는 잠금 읽기로 최신 상태를 센다. 휴강 변경은 드물고 잠그는 시간도 짧다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class SeasonWeekCommandService {

    private final SeasonWeekRepository weekRepository;
    private final SeasonPeriodRepository periodRepository;
    private final AttendanceSessionRepository sessionRepository;
    private final AttendanceRecordRepository recordRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final SeasonWriteGuard seasonWriteGuard;

    /**
     * 목표 상태로 바꾼다. 이미 같은 상태면 바꾸지 않고 {@code changed=false}로 돌려준다. {@code dryRun}이면 같은 검사를 하고
     * 저장하지 않는다. 휴강 한도는 반기 전체 2주이고, 해제는 한도와 관계없다.
     *
     * <p>제출은 상태와 관계없이 그대로 둔다. 멘멘 회차 사용 중 검사(409 {@code SEASON_WEEK_IN_USE})는 하지 않고 스터디 회차
     * 영향 건수는 0으로 준다. 둘 다 회차 테이블이 생기는 출결-06(#284)에서 더한다.
     */
    public WeekVoidResponse changeVoid(Long weekId, boolean isVoid, boolean dryRun) {
        // 반기를 잠그기 전이라 값만 읽는다. 엔티티는 잠근 뒤 잠금 읽기로 가져온다.
        Long seasonId = weekRepository.findSeasonIdById(weekId)
                .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));
        seasonWriteGuard.lockNotArchivedForUpdate(seasonId);
        List<SeasonWeek> weeks = weekRepository.findBySeasonForUpdate(seasonId);
        SeasonWeek week = weeks.stream().filter(w -> w.getId().equals(weekId)).findFirst()
                .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));

        boolean changed = week.isVoided() != isVoid;
        if (changed && isVoid && weeks.stream().filter(SeasonWeek::isVoided).count() >= SeasonSchedule.VOID_WEEK_LIMIT) {
            throw new CustomException(ErrorCode.SEASON_VOID_WEEK_LIMIT_EXCEEDED);
        }
        // 영향 건수는 확인 창에 보여 줄 참고값이다. 일반 읽기라 반기 잠금을 기다리기 전 시점의 값일 수 있다.
        WeekVoidResponse.Impact impact = new WeekVoidResponse.Impact(
                Math.toIntExact(sessionRepository.countByWeekId(weekId)),
                Math.toIntExact(recordRepository.countByWeekId(weekId)),
                Math.toIntExact(submissionRepository.countByWeekIdAndStatus(weekId,
                        AttendanceSubmission.Status.PENDING)),
                Math.toIntExact(submissionRepository.countByWeekIdAndStatus(weekId,
                        AttendanceSubmission.Status.CONFIRMED)), 0);
        if (changed && !dryRun) {
            week.changeVoid(isVoid);
            weekRepository.flush();
        }

        SeasonPeriod period = periodRepository.findById(week.getPeriodId()).orElseThrow();
        int periodWeekNo = (int) weeks.stream()
                .filter(w -> w.getPeriodId().equals(week.getPeriodId()) && w.getWeekNo() <= week.getWeekNo())
                .count();
        return new WeekVoidResponse(week.getId(), week.getWeekNo(), period.getPeriodType(), periodWeekNo,
                week.getStartDate(), week.getEndDate(), isVoid, changed, dryRun, impact);
    }
}
