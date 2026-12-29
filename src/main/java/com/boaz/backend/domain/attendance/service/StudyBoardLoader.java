package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSessionRepository;
import com.boaz.backend.domain.attendance.repository.AttendanceSubmissionRepository;
import com.boaz.backend.domain.attendance.repository.SeasonBaseWeekdayRepository;
import com.boaz.backend.domain.attendance.repository.StudyRoundRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 저장된 회차·제출·출석부·기록을 읽어 {@link StudyBoard}를 만든다. 트랜잭션은 호출한 쪽 것을 쓴다. 쓰기는 그룹을 배타 잠금한 뒤 READ
 * COMMITTED로 부른다. 회차·제출·기록을 쓰는 경로가 모두 그룹을 먼저 배타 잠금하므로 읽은 값이 최신이다.
 */
@Component
@RequiredArgsConstructor
class StudyBoardLoader {

    private final StudyRoundRepository roundRepository;
    private final AttendanceSubmissionRepository submissionRepository;
    private final SubmissionItemRepository itemRepository;
    private final AttendanceSessionRepository sessionRepository;
    private final AttendanceRecordRepository recordRepository;
    private final SeasonBaseWeekdayRepository weekdayRepository;
    private final AdvRosterPolicy rosterPolicy;
    private final Clock clock;

    /** 스터디가 아니면 400 {@code INVALID_INPUT_VALUE}다. */
    StudyBoard load(StoredSeasonSchedule stored, ActivityGroup group) {
        if (group.getGroupType() != ActivityGroup.GroupType.STUDY) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        Long groupId = group.getId();
        List<StudyRound> rounds = roundRepository.findByGroupId(groupId);
        List<AttendanceSubmission> submissions = submissionRepository.findByGroupIdAndRoundNoIsNotNull(groupId);
        Map<Long, LocalDate> heldOns = itemRepository.findStudyHeldDates(groupId).stream()
                .collect(Collectors.toMap(SubmissionItemRepository.SubmissionHeldDate::getSubmissionId,
                        SubmissionItemRepository.SubmissionHeldDate::getHeldOn, (first, second) -> first));
        List<AttendanceSession> sessions = rounds.isEmpty() ? List.of()
                : sessionRepository.findByStudyRoundIdIn(rounds.stream().map(StudyRound::getId).toList());
        List<AttendanceRecord> records = sessions.isEmpty() ? List.of()
                : recordRepository.findBySessionIdIn(sessions.stream().map(AttendanceSession::getId).toList());
        return new StudyBoard(calendar(stored, group), group, stored.season().getStatus(),
                rosterPolicy.membersOf(List.of(groupId)).getOrDefault(groupId, List.of()),
                rounds, submissions, heldOns, sessions, records);
    }

    StudyCalendar calendar(StoredSeasonSchedule stored, ActivityGroup group) {
        return StudyCalendar.of(stored, group, weekdayRepository.findByActivitySeasonId(stored.season().getId()),
                LocalDate.now(clock));
    }
}
