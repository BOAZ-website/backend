package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.TeamMemberRow;
import com.boaz.backend.domain.attendance.service.SeasonSchedule.Week;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 스터디 그룹 하나의 회차 현황: 1회차부터 계획 회차까지의 진행일·주차·표시 상태와 구성원별 집계. {@link StudyBoardLoader}가 저장된
 * 회차·제출·기록을 읽어 만들고, 조회(ATT-48·49·67·70)와 쓰기(ATT-32·46·50·71)가 같은 판정을 쓴다. 저장하지 않는다.
 *
 * <p><b>공식 회차.</b> 제출이 한 번이라도 승인됐거나, 직접 입력으로 판정 행({@link #mainRow()})이 현재 구성원 전원에게 채워진
 * 회차다. 승인된 회차를 정정 제출하면 제출은 다시 PENDING이 되지만 공식 기록은 그대로라 공식 회차로 남는다. 이때 제출의
 * {@code reviewed_at}이 남아 있어 구분된다.
 */
final class StudyBoard {

    /** 놓일 주차가 없는 멘멘 회차의 {@code blocked_reason}. 에러 코드가 아니다. */
    static final String ROUND_WEEK_NOT_ASSIGNED = "ROUND_WEEK_NOT_ASSIGNED";

    /** 이수 기준 출석률(%). */
    private static final int COMPLETE_PERCENT = 70;

    /** HOST와 운영진이 고를 수 있는 스터디 출결 상태. */
    static final List<AttendanceRecord.Status> ALLOWED_STATUSES =
            AttendanceSession.ActivityType.STUDY.allowedStatuses();

    /**
     * 회차 하나.
     *
     * @param studyRound 회차 행. 없으면 null
     * @param submission 제출. 미제출이면 null
     * @param pendingHeldOn 승인 대기 제출의 진행일(일반 스터디). 없으면 null
     * @param heldOn     표시할 진행일. 모르면 null
     * @param week       진행일의 주차. 모르거나 놓일 주차가 없으면 null
     * @param sessions   출결 행 → 출석부
     * @param records    출결 행 → 등록 id → 공식 기록
     * @param official   공식 회차인지
     */
    record Round(int roundNo, StudyRound studyRound, AttendanceSubmission submission, LocalDate pendingHeldOn,
                 LocalDate heldOn, Week week, boolean closed, Map<StudyRow, AttendanceSession> sessions,
                 Map<StudyRow, Map<Long, AttendanceRecord>> records, boolean official, StudyDisplayStatus displayStatus) {

        boolean isPending() {
            return submission != null && submission.getStatus() == AttendanceSubmission.Status.PENDING;
        }

        AttendanceRecord record(StudyRow row, Long enrollmentId) {
            return records.getOrDefault(row, Map.of()).get(enrollmentId);
        }

        boolean hasRecord() {
            return records.values().stream().anyMatch(rows -> !rows.isEmpty());
        }
    }

    private final StudyCalendar calendar;
    private final ActivityGroup group;
    private final ActivitySeason.Status seasonStatus;
    private final boolean evaluated;
    private final List<TeamMemberRow> members;
    private final List<Round> rounds;

    /**
     * @param members        정렬한 현재 구성원
     * @param pendingHeldOns 제출 id → 항목의 진행일
     */
    StudyBoard(StudyCalendar calendar, ActivityGroup group, ActivitySeason.Status seasonStatus,
               List<TeamMemberRow> members, Collection<StudyRound> studyRounds,
               Collection<AttendanceSubmission> submissions, Map<Long, LocalDate> pendingHeldOns,
               Collection<AttendanceSession> sessions, Collection<AttendanceRecord> records) {
        this.calendar = calendar;
        this.group = group;
        this.seasonStatus = seasonStatus;
        this.evaluated = calendar.isOperationEnded() || seasonStatus == ActivitySeason.Status.ARCHIVED;
        this.members = members;
        Map<Integer, StudyRound> roundByNo = studyRounds.stream()
                .collect(Collectors.toMap(StudyRound::getRoundNo, r -> r));
        Map<Integer, AttendanceSubmission> submissionByNo = submissions.stream()
                .collect(Collectors.toMap(AttendanceSubmission::getRoundNo, s -> s));
        Map<Long, List<AttendanceSession>> sessionsByRound = sessions.stream()
                .collect(Collectors.groupingBy(AttendanceSession::getStudyRoundId));
        Map<Long, List<AttendanceRecord>> recordsBySession = records.stream()
                .collect(Collectors.groupingBy(AttendanceRecord::getSessionId));
        this.rounds = IntStream.rangeClosed(1, group.getPlannedSessions()).mapToObj(no -> {
            StudyRound studyRound = roundByNo.get(no);
            AttendanceSubmission submission = submissionByNo.get(no);
            return round(no, studyRound, submission, submission == null ? null : pendingHeldOns.get(submission.getId()),
                    studyRound == null ? List.of() : sessionsByRound.getOrDefault(studyRound.getId(), List.of()),
                    recordsBySession);
        }).toList();
    }

    private Round round(int no, StudyRound studyRound, AttendanceSubmission submission, LocalDate submittedHeldOn,
                        List<AttendanceSession> sessions, Map<Long, List<AttendanceRecord>> recordsBySession) {
        Map<StudyRow, AttendanceSession> sessionByRow = new HashMap<>();
        Map<StudyRow, Map<Long, AttendanceRecord>> records = new HashMap<>();
        for (AttendanceSession session : sessions) {
            sessionByRow.put(session.getStudyRow(), session);
            records.put(session.getStudyRow(), recordsBySession.getOrDefault(session.getId(), List.of()).stream()
                    .collect(Collectors.toMap(AttendanceRecord::getEnrollmentId, r -> r)));
        }
        boolean pending = submission != null && submission.getStatus() == AttendanceSubmission.Status.PENDING;
        LocalDate pendingHeldOn = pending ? submittedHeldOn : null;
        boolean recorded = records.values().stream().anyMatch(rows -> !rows.isEmpty());
        boolean directCompleted = !members.isEmpty()
                && recordedCount(records.getOrDefault(mainRow(), Map.of())) == members.size();
        boolean official = submission != null && (!pending || submission.getReviewedAt() != null) || directCompleted;
        LocalDate heldOn = heldOn(no, fixedHeldOn(studyRound, official || recorded), submission, pendingHeldOn);
        Week week = heldOn == null ? null : calendar.weekOf(heldOn).orElse(null);
        boolean closed = week != null && calendar.isClosed(week);
        StudyDisplayStatus status;
        if (pending) {
            status = StudyDisplayStatus.PENDING;
        } else if (submission != null) {
            status = StudyDisplayStatus.CONFIRMED;
        } else if (directCompleted) {
            status = StudyDisplayStatus.DIRECT_COMPLETED;
        } else if (recorded) {
            status = StudyDisplayStatus.DIRECT_PARTIAL;
        } else {
            status = closed ? StudyDisplayStatus.NOT_SUBMITTED : StudyDisplayStatus.PLANNED;
        }
        return new Round(no, studyRound, submission, pendingHeldOn, heldOn, week, closed, sessionByRow, records,
                official, status);
    }

    /** 정해진 진행일이 먼저다. 멘멘은 정해지지 않았어도 제출한 주차나 회차 순번의 주차로 계산한다. */
    private LocalDate heldOn(int no, LocalDate fixed, AttendanceSubmission submission, LocalDate pendingHeldOn) {
        if (fixed != null) {
            return fixed;
        }
        if (!calendar.isMenmen()) {
            return pendingHeldOn;
        }
        if (submission != null) {
            return calendar.menmenDate(calendar.weekById(submission.getWeekId()));
        }
        return calendar.menmenWeek(no).map(calendar::menmenDate).orElse(null);
    }

    /**
     * 회차에 정해진 진행일. 없으면 null이다. 기록을 모두 지워 기록도 승인한 제출도 없는 멘멘 회차는 회차 행에 옛 진행일이 남아 있어도
     * 정해지지 않은 회차다. 처음 낸 제출이 승인 대기여도 같다. 휴강·부문 변경은 쓰지 않은 회차를 막지 않으므로, 옛 날짜를 쓰면 휴강
     * 주차에 묶여 다시 입력하거나 제출할 수 없다.
     */
    LocalDate fixedHeldOn(Round round) {
        return fixedHeldOn(round.studyRound(), round.official() || round.hasRecord());
    }

    private LocalDate fixedHeldOn(StudyRound studyRound, boolean used) {
        return studyRound == null || calendar.isMenmen() && !used ? null : studyRound.getHeldOn();
    }

    StudyCalendar calendar() {
        return calendar;
    }

    ActivitySeason.Status seasonStatus() {
        return seasonStatus;
    }

    List<TeamMemberRow> members() {
        return members;
    }

    /** 1회차부터 계획 회차까지. */
    List<Round> rounds() {
        return rounds;
    }

    /** 계획 회차 밖이면 400 {@code INVALID_INPUT_VALUE}다. */
    Round round(int roundNo) {
        if (roundNo < 1 || roundNo > rounds.size()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        return rounds.get(roundNo - 1);
    }

    /** 그룹 종류의 출결 행. 화면 순서다. */
    List<StudyRow> rows() {
        return rows(group.getStudyKind());
    }

    static List<StudyRow> rows(ActivityGroup.StudyKind kind) {
        return kind == ActivityGroup.StudyKind.MENMEN ? List.of(StudyRow.MENMEN, StudyRow.CHINBA)
                : List.of(StudyRow.GENERAL);
    }

    /** 회차 완료와 출석 횟수를 판정하는 출결 행. 멘멘의 친바 행은 보지 않는다. */
    StudyRow mainRow() {
        return rows().get(0);
    }

    /** 현재 구성원 가운데 기록이 있는 사람 수. */
    int recordedCount(Map<Long, AttendanceRecord> rowRecords) {
        return (int) members.stream().filter(m -> rowRecords.containsKey(m.getEnrollmentId())).count();
    }

    int confirmedRoundCount() {
        return (int) rounds.stream().filter(Round::official).count();
    }

    /** 멘멘 회차의 주차가 휴강인지. 일반 스터디는 휴강 주차에도 진행할 수 있어 항상 false다. */
    boolean isVoided(Round round) {
        return calendar.isMenmen() && round.week() != null && round.week().isVoid();
    }

    /** 운영진이 직접 입력할 수 있는 회차인지. 미래 회차도 된다. 일반 스터디의 진행일은 입력할 때 본다. */
    boolean canDirectEdit(Round round) {
        return seasonStatus == ActivitySeason.Status.ACTIVE && !round.isPending()
                && !(calendar.isMenmen() && (round.week() == null || round.week().isVoid()));
    }

    /** 마감 뒤 기록도 승인 대기 제출도 없어 결석으로 계산하는 칸인지. */
    boolean isMissingSubmission(Round round, StudyRow row, Long enrollmentId) {
        return round.closed() && !isVoided(round) && !round.isPending() && round.record(row, enrollmentId) == null;
    }

    int presentCount(Long enrollmentId) {
        return (int) rounds.stream().filter(Round::official).filter(r -> isPresent(r, enrollmentId)).count();
    }

    /** 운영 기간 중에는 공식 회차와 마감 뒤 미제출 회차 가운데 출석하지 않은 수, 끝난 뒤에는 계획 회차에서 출석을 뺀 수다. */
    int absentCount(Long enrollmentId) {
        if (evaluated) {
            return Math.max(0, rounds.size() - presentCount(enrollmentId));
        }
        return (int) rounds.stream().filter(r -> r.official() ? !isPresent(r, enrollmentId) : isUnsubmitted(r)).count();
    }

    int missingSubmissionCount(Long enrollmentId) {
        return (int) rounds.stream().filter(r -> isMissingSubmission(r, mainRow(), enrollmentId)).count();
    }

    /** 표시용 출석률(%). 소수 둘째 자리까지 반올림한다. */
    double attendanceRate(Long enrollmentId) {
        return Math.round(presentCount(enrollmentId) * 10_000.0 / rounds.size()) / 100.0;
    }

    /**
     * 반올림하지 않은 값으로 판정한다. 운영 기간 중인데 판정할 회차가 아직 없으면 {@code NOT_EVALUATED}다. 운영 기간이 끝났는데 공식
     * 회차가 최소 횟수보다 적으면 출석률과 관계없이 {@code FAIL}이다. 운영 기간이 끝나기 전에 휴동한 구성원은 언제나
     * {@code NOT_EVALUATED}다.
     */
    StudyResult studyResult(Long enrollmentId) {
        if (leftDuringOperation(enrollmentId) || !evaluated && rounds.stream().noneMatch(r -> r.official() || isUnsubmitted(r))) {
            return StudyResult.NOT_EVALUATED;
        }
        if (evaluated && confirmedRoundCount() < requiredRoundCount()) {
            return StudyResult.FAIL;
        }
        int present = presentCount(enrollmentId);
        if (present >= rounds.size()) {
            return StudyResult.PERFECT;
        }
        return present * 100 >= rounds.size() * COMPLETE_PERCENT ? StudyResult.COMPLETE : StudyResult.FAIL;
    }

    private boolean leftDuringOperation(Long enrollmentId) {
        return members.stream().filter(member -> member.getEnrollmentId().equals(enrollmentId))
                .anyMatch(member -> member.getLeaveOn() != null
                        && !member.getLeaveOn().isAfter(calendar.operationEnd()));
    }

    /** 이수하려면 진행해야 하는 최소 회차 수. 휴강 때문에 놓일 주차가 없어진 멘멘 회차는 뺀다. */
    private int requiredRoundCount() {
        return ActivityGroup.minPlannedSessions(calendar.periodType())
                - calendar.menmenRoundsLostToVoidWeeks(rounds.size());
    }

    private boolean isPresent(Round round, Long enrollmentId) {
        AttendanceRecord record = round.record(mainRow(), enrollmentId);
        return record != null && record.getStatus() == AttendanceRecord.Status.PRESENT;
    }

    private boolean isUnsubmitted(Round round) {
        return round.displayStatus() == StudyDisplayStatus.NOT_SUBMITTED && !isVoided(round);
    }

    /** 다음에 입력할 회차: 회차 행과 제출이 쓰지 않은 가장 작은 번호. 모두 썼으면 null이다. */
    Integer suggestedRoundNo() {
        return rounds.stream().filter(r -> r.studyRound() == null && r.submission() == null)
                .map(Round::roundNo).findFirst().orElse(null);
    }

    /**
     * HOST 입력 화면에 보여 줄 진행일. 승인 대기 제출이 있으면 공식 진행일이 아니라 제출한 날짜다. 화면의 항목이 제출한 값이라 날짜도
     * 맞춰야 그대로 다시 냈을 때 옛 날짜로 돌아가지 않는다. 모르면 null이다.
     */
    LocalDate inputHeldOn(Round round) {
        return round.pendingHeldOn() != null ? round.pendingHeldOn() : round.heldOn();
    }

    /** HOST 입력 화면에 보여 줄 주차. 진행일을 모르는 일반 스터디 회차는 이번 주(기간 사이 빈 주면 null)다. */
    Week inputWeek(Round round) {
        if (round.pendingHeldOn() != null) {
            return calendar.weekOf(round.pendingHeldOn()).orElse(null);
        }
        if (round.week() != null || calendar.isMenmen()) {
            return round.week();
        }
        return calendar.weekOf(calendar.today()).orElse(null);
    }

    /**
     * HOST 제출을 막는 이유. 제출할 수 있으면 null이다. 진행일을 모르는 일반 스터디 회차는 막지 않고 제출할 때 날짜를 본다. 승인
     * 대기인 정정 제출이 있으면 공식 진행일이 아니라 제출한 주차로 본다.
     */
    String submitBlockedReason(Round round) {
        if (calendar.isMenmen() && round.week() == null) {
            return ROUND_WEEK_NOT_ASSIGNED;
        }
        if (isVoided(round)) {
            return ErrorCode.SEASON_WEEK_VOIDED.getCode();
        }
        Week week = inputWeek(round);
        return week != null && calendar.isNotStarted(week) ? ErrorCode.WEEK_NOT_STARTED.getCode() : null;
    }

    /** 멘멘은 마지막 회차가 아니면 PDF가 필요하다. */
    boolean isPdfRequired(int roundNo) {
        return calendar.isMenmen() && roundNo != rounds.size();
    }

    /**
     * 일반 스터디의 같은 날 회차 제한. 이 회차를 뺀 다른 회차의 정해진 진행일과 승인 대기 제출의 진행일을 센다. 같은 날 세 번째이거나,
     * 이미 다른 날에 두 번 진행했는데 또 두 번째가 되면 409 {@code STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED}다.
     */
    void checkSameDay(int roundNo, LocalDate heldOn) {
        Map<LocalDate, Integer> counts = new TreeMap<>();
        for (Round other : rounds) {
            if (other.roundNo() == roundNo) {
                continue;
            }
            Set<LocalDate> dates = new HashSet<>();
            if (other.studyRound() != null) {
                dates.add(other.studyRound().getHeldOn());
            }
            dates.add(other.pendingHeldOn());
            dates.stream().filter(Objects::nonNull).forEach(date -> counts.merge(date, 1, Integer::sum));
        }
        int sameDay = counts.getOrDefault(heldOn, 0);
        if (sameDay >= 2 || sameDay == 1 && counts.values().stream().anyMatch(count -> count >= 2)) {
            throw new CustomException(ErrorCode.STUDY_WEEKLY_ROUND_LIMIT_EXCEEDED);
        }
    }

    /**
     * 멘멘 주 1회 제한에 걸리는지. 같은 주차에 다른 회차가 공식 회차로 있으면 걸린다.
     *
     * @param includeSubmissions 다른 회차의 제출도 볼지. HOST 제출은 보고, 승인은 공식 회차만 본다
     */
    boolean hasOtherRoundInWeek(int roundNo, Week week, boolean includeSubmissions) {
        Long weekId = calendar.weekId(week);
        return rounds.stream().filter(other -> other.roundNo() != roundNo).anyMatch(other ->
                other.official() && other.week() != null && other.week().weekNo() == week.weekNo()
                        || includeSubmissions && other.submission() != null
                        && other.submission().getWeekId().equals(weekId));
    }
}
