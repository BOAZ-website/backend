package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.response.WeekVoidResponse;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.SeasonPeriodRepository;
import com.boaz.backend.domain.attendance.repository.SeasonWeekRepository;
import com.boaz.backend.domain.attendance.repository.StudyRoundRepository;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 주차 휴강 설정·해제(ATT-09).
 *
 * <p>명세는 새 잠금 없이 기존 트랜잭션만 쓰기로 했지만, 그러면 휴강이 1개인 반기에서 서로 다른 주차를 동시에 휴강으로
 * 바꿀 때 둘 다 1개를 보고 3개가 된다. 그래서 반기 행을 {@code FOR UPDATE}로 잠가 같은 반기의 휴강 변경을 순서대로
 * 처리하고, 주차는 잠금 읽기로 최신 상태를 센다. 휴강 변경은 드물고 잠그는 시간도 짧다.
 *
 * <p>READ COMMITTED인 이유: 멘멘 제출·기록을 쓰는 경로는 반기를 먼저 공유 잠금하므로, 반기를 배타 잠금한 뒤 일반 읽기로 보면
 * 그 시점까지 커밋된 제출·기록이 모두 보인다. REPEATABLE READ면 잠금을 기다리기 전 상태를 읽는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(isolation = Isolation.READ_COMMITTED)
public class SeasonWeekCommandService {

    private static final String MENMEN_ROUND_IN_USE = "이미 진행된 멘멘 회차가 있어 휴강을 바꿀 수 없습니다.";

    private final SeasonWeekRepository weekRepository;
    private final SeasonPeriodRepository periodRepository;
    private final AttendanceSessionRepository sessionRepository;
    private final AttendanceRecordRepository recordRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final StudyRoundRepository studyRoundRepository;
    private final SeasonWriteGuard seasonWriteGuard;

    /**
     * 목표 상태로 바꾼다. 이미 같은 상태면 바꾸지 않고 {@code changed=false}로 돌려준다. {@code dryRun}이면 같은 검사를 하고
     * 저장하지 않는다. 휴강 한도는 반기 전체 2주이고, 해제는 한도와 관계없다.
     *
     * <p>제출은 상태와 관계없이 그대로 둔다. 바꾸면 이미 진행한 멘멘 회차의 주차가 밀리거나 당겨질 때는 409
     * {@code SEASON_WEEK_IN_USE}다.
     */
    public WeekVoidResponse changeVoid(Long weekId, boolean isVoid, boolean dryRun) {
        // 반기를 잠그기 전이라 값만 읽는다. 엔티티는 잠근 뒤 잠금 읽기로 가져온다.
        Long seasonId = weekRepository.findSeasonIdById(weekId)
                .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));
        ActivitySeason season = seasonWriteGuard.lockNotArchivedForUpdate(seasonId);
        List<SeasonWeek> weeks = weekRepository.findBySeasonForUpdate(seasonId);
        SeasonWeek week = weeks.stream().filter(w -> w.getId().equals(weekId)).findFirst()
                .orElseThrow(() -> new CustomException(ErrorCode.WEEK_NOT_FOUND));

        boolean changed = week.isVoided() != isVoid;
        if (changed && isVoid && weeks.stream().filter(SeasonWeek::isVoided).count() >= SeasonSchedule.VOID_WEEK_LIMIT) {
            throw new CustomException(ErrorCode.SEASON_VOID_WEEK_LIMIT_EXCEEDED);
        }
        SeasonPeriod period = periodRepository.findById(week.getPeriodId()).orElseThrow();
        if (changed && shiftsUsedMenmenRound(season, period, week)) {
            throw CustomException.withMessage(ErrorCode.SEASON_WEEK_IN_USE, MENMEN_ROUND_IN_USE);
        }
        WeekVoidResponse.Impact impact = new WeekVoidResponse.Impact(
                Math.toIntExact(sessionRepository.countByWeekId(weekId)),
                Math.toIntExact(recordRepository.countByWeekId(weekId)),
                Math.toIntExact(submissionRepository.countByWeekIdAndStatus(weekId,
                        AttendanceSubmission.Status.PENDING)),
                Math.toIntExact(submissionRepository.countByWeekIdAndStatus(weekId,
                        AttendanceSubmission.Status.CONFIRMED)),
                Math.toIntExact(studyRoundRepository.countHeldBetween(seasonId, week.getStartDate(),
                        week.getEndDate())));
        if (changed && !dryRun) {
            week.changeVoid(isVoid);
            weekRepository.flush();
        }

        int periodWeekNo = (int) weeks.stream()
                .filter(w -> w.getPeriodId().equals(week.getPeriodId()) && w.getWeekNo() <= week.getWeekNo())
                .count();
        return new WeekVoidResponse(week.getId(), week.getWeekNo(), period.getPeriodType(), periodWeekNo,
                week.getStartDate(), week.getEndDate(), isVoid, changed, dryRun, impact);
    }

    /**
     * 멘멘 회차는 방학 스터디 활동 주차 순번대로 놓이므로, 방학 스터디 기간의 휴강을 바꾸면 그 주차부터 뒤 회차가 한 주씩 움직인다.
     * 그 주차부터 제출이나 공식 기록이 있는지 본다.
     */
    private boolean shiftsUsedMenmenRound(ActivitySeason season, SeasonPeriod period, SeasonWeek week) {
        return period.getPeriodType() == SeasonPeriod.Type.VACATION
                && !week.getEndDate().isBefore(season.getVacationStudyStartOn())
                && (submissionRepository.existsMenmenFrom(season.getId(), week.getStartDate())
                || studyRoundRepository.existsMenmenRecordFrom(season.getId(), week.getStartDate()));
    }
}
