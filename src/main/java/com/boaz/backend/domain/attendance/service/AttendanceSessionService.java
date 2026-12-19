package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 출석부 조회·생성. 출결 화면 이슈(출결-04~06)가 출석부를 얻을 때 쓴다. */
@Service
@RequiredArgsConstructor
public class AttendanceSessionService {

    private final AttendanceSessionRepository attendanceSessionRepository;
    private final SeasonWriteGuard seasonWriteGuard;

    /**
     * {@code draft}와 같은 키의 출석부를 돌려주고, 없으면 만든다. 반기 쓰기 검사를 먼저 거친다.
     *
     * <p>주차·그룹·회차가 그 반기의 것인지는 호출하는 쪽이 확인한다(ADV 팀은 복합 FK가 한 번 더 막는다).
     * 같은 출석부를 동시에 만들어도 중복 키 예외 없이 한 행만 남는다. 이미 있으면 기존 행을 그대로 쓰고
     * {@code draft}의 진행일 등 다른 값으로 덮어쓰지 않는다.
     */
    @Transactional
    public AttendanceSession getOrCreate(AttendanceSession draft) {
        seasonWriteGuard.lockForWrite(draft.getActivitySeasonId());
        return attendanceSessionRepository.findBySessionKey(draft.key())
                .orElseGet(() -> insert(draft));
    }

    private AttendanceSession insert(AttendanceSession draft) {
        attendanceSessionRepository.insertIfAbsent(
                draft.getActivitySeasonId(), draft.getActivityType().name(), draft.getWeekId(), draft.getGroupId(),
                draft.getEventId(), draft.getEventColumnId(), draft.getStudyRoundId(),
                draft.getTrack() == null ? null : draft.getTrack().name(),
                draft.getStudyRow() == null ? null : draft.getStudyRow().name(),
                draft.getHeldOn());
        return attendanceSessionRepository.findBySessionKeyForShare(draft.key())
                .orElseThrow(() -> new IllegalStateException(
                        "출석부를 넣었지만 키로 찾지 못했다. 행사 출결 열이 다른 행사에 이미 쓰였을 수 있다: " + draft.key()));
    }
}
