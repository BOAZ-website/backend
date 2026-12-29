package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.EnrollmentCreateResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.ParallelQuitType;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.repository.AttendanceRecordRepository;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.EnrollmentKey;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.EnrollmentState;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.RosterRow;
import com.boaz.backend.domain.attendance.repository.SeasonPeriodRepository;
import com.boaz.backend.domain.attendance.repository.SubmissionItemRepository;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 반기 명단 쓰기(ATT-19 추가, ATT-21 수정, ATT-22 취소).
 *
 * <p><b>잠금 순서.</b> {@link SeasonWriteGuard}의 전역 순서를 따른다: 반기({@code FOR SHARE}) → 회원({@code FOR SHARE},
 * id 오름차순) → 반기 등록({@code FOR UPDATE}, 등록 id 오름차순) → 출결 기록·제출 항목·그룹장 이력 확인({@code FOR SHARE}).
 * 재참여도 등록 id 오름차순으로 잠근다. 출결 기록 쓰기가 등록을 id 오름차순 {@code FOR SHARE}로 잠그므로, 회원 id
 * 순서로 잠그면 두 요청이 서로의 잠금을 기다리는 교착 상태가 된다.
 *
 * <p><b>동시 요청.</b>
 * <ul>
 *     <li>같은 회원을 동시에 새로 등록: 없는 행을 잠그지 않고 INSERT해 {@code uk_member_enrollment_season_member}로
 *         막는다. 나중 요청은 409 {@code DUPLICATE_ENROLLMENT}이고 요청 전체를 롤백한다. 없는 행을 잠그면 InnoDB가 갭
 *         잠금을 걸어, 같은 범위에 INSERT하는 요청끼리 교착 상태가 된다</li>
 *     <li>같은 취소 행을 동시에 재참여: 그 행을 {@code FOR UPDATE}로 잠근 뒤 다시 보므로 나중 요청은 살아 있는 등록을
 *         보고 409 {@code DUPLICATE_ENROLLMENT}다</li>
 *     <li>같은 등록을 동시에 수정·취소: 행을 {@code FOR UPDATE}로 잠근 뒤 요청 {@code version}과 비교한다. 나중 요청은
 *         409 {@code OPTIMISTIC_LOCK_CONFLICT}다</li>
 * </ul>
 *
 * <p><b>그룹 소속.</b> 수정은 ADV 팀·멘멘 소속이 있으면 그 소속과 맞지 않게 바꾸지 못하고(409), 취소는 소속을 함께
 * 지운다. 병행 회원이 ADV 두 팀에 속하면 병행 부문을 바꾸거나 지우지 못한다. 소속을 넣거나 지우는 그룹 쓰기(ATT-26·29·30)도 등록 행을 먼저 잠그므로 등록 잠금으로 줄 선다.
 *
 * <p><b>출결과 제출.</b> 출결 기록이나 제출 항목이 있으면 구분을 바꾸거나 취소하지 못한다. 병행 부문은 그 부문의 기록이나
 * 제출 항목이 있을 때만 바꾸거나 지우지 못한다. 병행을 지워 감점을 피하는 일을 막기 위해서다(출결 담당 결정 2026-12-22).
 *
 * <p><b>재병행 금지.</b> 이전 반기에 병행 감점을 받은 회원에게는 병행 부문을 새로 넣거나 바꾸지 못한다
 * ({@link ParallelEligibilityPolicy}). 이전 반기의 등록과 출결은 잠그지 않고 읽는다.
 *
 * <p><b>아직 하지 않는 일.</b> 행사 참여(event_participation) 테이블이 없어, 취소 때 행사 참여를 함께 정리하는 일은 테이블이
 * 생기면 더한다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class RosterCommandService {

    static final String IN_USE_ON_CANCEL = "출결 기록이나 그룹장 이력이 있어 취소할 수 없습니다.";

    private static final String MEMBER_IDS = "member_ids";
    private static final String ENROLLMENT_UNIQUE = "uk_member_enrollment_season_member";

    private final SeasonWriteGuard seasonWriteGuard;
    private final MemberRepository memberRepository;
    private final MemberEnrollmentRepository enrollmentRepository;
    private final AttendanceRecordRepository attendanceRecordRepository;
    private final SubmissionItemRepository submissionItemRepository;
    private final AdminGroupLeaderRepository adminGroupLeaderRepository;
    private final GroupMembershipRepository membershipRepository;
    private final SeasonPeriodRepository periodRepository;
    private final ParallelEligibilityPolicy parallelEligibilityPolicy;
    private final RosterAssembler rosterAssembler;
    private final Clock clock;

    /** ATT-19. 한 명이라도 실패하면 아무도 등록하지 않는다. 결과는 요청 순서다. */
    public EnrollmentCreateResponse addEnrollments(Long seasonId, EnrollmentCreateRequest request) {
        List<EnrollmentCreateRequest.Item> items = request.getEnrollments();
        validateItems(items);

        ActivitySeason season = seasonWriteGuard.lockForWrite(seasonId);
        Set<Long> requested = items.stream().map(EnrollmentCreateRequest.Item::getMemberId)
                .collect(Collectors.toSet());
        Map<Long, Member> members = memberRepository.findAllLiveByIdInForShare(requested).stream()
                .collect(Collectors.toMap(Member::getId, Function.identity()));

        rejectMembers(ErrorCode.MEMBER_NOT_FOUND, requested, id -> !members.containsKey(id));
        rejectMembers(ErrorCode.MEMBER_WITHDRAWN, requested,
                id -> members.get(id).getStatus() == Member.Status.WITHDRAWN);
        rejectMembers(ErrorCode.MEMBER_EXPELLED, requested,
                id -> members.get(id).getStatus() == Member.Status.EXPELLED);

        Map<Long, EnrollmentState> existing = enrollmentRepository.findStates(seasonId, requested).stream()
                .collect(Collectors.toMap(EnrollmentState::getMemberId, Function.identity()));
        rejectMembers(ErrorCode.DUPLICATE_ENROLLMENT, requested,
                id -> existing.containsKey(id) && existing.get(id).getDeletedAt() == null);

        for (EnrollmentCreateRequest.Item item : items) {
            checkParallelTrack(item.getSeasonRole(), item.getParallelTrack(), members.get(item.getMemberId()));
        }
        Set<Long> blocked = parallelEligibilityPolicy.findBlockedMembers(season, items.stream()
                .filter(item -> item.getParallelTrack() != null)
                .map(EnrollmentCreateRequest.Item::getMemberId).toList());
        rejectMembers(ErrorCode.PARALLEL_NOT_ALLOWED, requested, blocked::contains);

        Map<Long, MemberEnrollment> saved = new HashMap<>();
        Set<Long> rejoined = new HashSet<>();
        List<EnrollmentCreateRequest.Item> byMemberId = items.stream()
                .sorted(Comparator.comparing(EnrollmentCreateRequest.Item::getMemberId))
                .toList();
        // 취소 행을 먼저 등록 id 오름차순으로 잠그고(전역 규칙: 같은 테이블은 PK 오름차순), 그다음 새 행을 회원 id
        // 오름차순으로 넣는다. 같은 회원은 어느 요청이든 같은 쪽(재참여·새 등록)으로 분류되므로, 요청끼리 잠금을 잡는
        // 순서가 엇갈리지 않는다. 새 행은 넣기 전에 잠그는 행이 없다.
        List<EnrollmentCreateRequest.Item> rejoinByEnrollmentId = items.stream()
                .filter(item -> existing.containsKey(item.getMemberId()))
                .sorted(Comparator.comparing(item -> existing.get(item.getMemberId()).getId()))
                .toList();
        for (EnrollmentCreateRequest.Item item : rejoinByEnrollmentId) {
            saved.put(item.getMemberId(), rejoin(existing.get(item.getMemberId()).getId(), item));
            rejoined.add(item.getMemberId());
        }
        for (EnrollmentCreateRequest.Item item : byMemberId) {
            if (!existing.containsKey(item.getMemberId())) {
                saved.put(item.getMemberId(), insert(seasonId, item));
            }
        }
        enrollmentRepository.flush();

        List<RosterRow> rows = items.stream()
                .map(item -> new RosterRow(saved.get(item.getMemberId()), members.get(item.getMemberId())))
                .toList();
        List<RosterResponse.Enrollment> enrollments = rosterAssembler.toResponses(rows);
        List<EnrollmentCreateResponse.Item> result = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            result.add(new EnrollmentCreateResponse.Item(enrollments.get(i),
                    rejoined.contains(items.get(i).getMemberId())));
        }
        return new EnrollmentCreateResponse(result);
    }

    /**
     * ATT-21. 생략한 필드는 유지한다. 값 오류 400 → 409 {@code ENROLLMENT_IN_USE} → 409 {@code PARALLEL_NOT_ALLOWED} 순서로
     * 판정한다. READ COMMITTED로 실행한다: 소속은 등록을 배타 잠금한 뒤의 일반 읽기로 확인하므로,
     * 잠금을 기다리는 동안 커밋된 배정(ATT-26·29)까지 봐야 한다. 소속 확인은 그룹 행을 잠그지 않는다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RosterResponse.Enrollment updateEnrollment(Long enrollmentId, EnrollmentUpdateRequest request) {
        if (isExplicitNull(request.getSeasonRole()) || isExplicitNull(request.getMenmenJoined())
                || isExplicitNull(request.getBaseSessionPresented())) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        EnrollmentKey key = enrollmentRepository.findLiveKey(enrollmentId)
                .orElseThrow(() -> new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND));
        ActivitySeason season = seasonWriteGuard.lockForWrite(key.getActivitySeasonId());
        Member member = memberRepository.findLiveByIdForShare(key.getMemberId())
                .orElseThrow(() -> new CustomException(ErrorCode.MEMBER_NOT_FOUND));
        MemberEnrollment enrollment = lockLive(enrollmentId, request.getVersion());

        SeasonRole role = valueOr(request.getSeasonRole(), enrollment.getSeasonRole());
        Boolean menmenJoined = valueOr(request.getMenmenJoined(), enrollment.getMenmenJoined());
        Track parallelTrack = valueOr(request.getParallelTrack(), enrollment.getParallelTrack());
        String note = valueOr(request.getNote(), enrollment.getNote());
        Boolean presented = valueOr(request.getBaseSessionPresented(), enrollment.getBaseSessionPresented());
        LocalDate leaveOn = valueOr(request.getLeaveOn(), enrollment.getLeaveOn());
        LocalDate quitOn = valueOr(request.getParallelQuitOn(), enrollment.getParallelQuitOn());
        ParallelQuitType quitType = valueOr(request.getParallelQuitType(), enrollment.getParallelQuitType());
        String quitReason = valueOr(request.getParallelQuitReason(), enrollment.getParallelQuitReason());
        checkParallelTrack(role, parallelTrack, member);
        if (presented && role != SeasonRole.ADV || leaveOn != null && role == SeasonRole.COMPLETED) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        checkParallelQuit(parallelTrack, quitOn, quitType, quitReason);
        checkInSeason(key.getActivitySeasonId(), request.getLeaveOn(), request.getParallelQuitOn());

        if (role != enrollment.getSeasonRole() && hasAttendance(enrollmentId)) {
            throw new CustomException(ErrorCode.ENROLLMENT_IN_USE);
        }
        if (enrollment.getParallelTrack() != null && parallelTrack != enrollment.getParallelTrack()
                && (countGroups(enrollmentId, ActivityGroup.Kind.ADV_TEAM) > 1
                || hasAttendanceIn(enrollmentId, enrollment.getParallelTrack()))) {
            throw new CustomException(ErrorCode.ENROLLMENT_IN_USE);
        }
        if (role != enrollment.getSeasonRole() && role != SeasonRole.ADV
                && belongsTo(enrollmentId, ActivityGroup.Kind.ADV_TEAM)) {
            throw new CustomException(ErrorCode.ENROLLMENT_IN_USE);
        }
        if (Boolean.FALSE.equals(menmenJoined) && Boolean.TRUE.equals(enrollment.getMenmenJoined())
                && belongsTo(enrollmentId, ActivityGroup.Kind.MENMEN)) {
            throw new CustomException(ErrorCode.ENROLLMENT_IN_USE);
        }
        if (parallelTrack != null && parallelTrack != enrollment.getParallelTrack()
                && !parallelEligibilityPolicy.findBlockedMembers(season, List.of(member.getId())).isEmpty()) {
            throw new CustomException(ErrorCode.PARALLEL_NOT_ALLOWED);
        }
        enrollment.change(role, menmenJoined, parallelTrack, note);
        enrollment.changeActivity(presented, leaveOn, quitOn, quitType, quitReason == null ? null : quitReason.strip());
        enrollmentRepository.flush();
        return rosterAssembler.toResponse(new RosterRow(enrollment, member));
    }

    /**
     * ATT-22. 행은 지우지 않고 취소 표시만 하고, 그 등록의 그룹 소속은 지운다.
     *
     * <p>알려진 대기: REPEATABLE READ의 소속 DELETE는 그 등록 id 주변(소속이 없으면 다음 소속 행까지) 갭을 잠가, 같은 범위에
     * 소속을 넣는 그룹 생성·배정(ATT-26·29)이 이 취소가 커밋할 때까지 기다릴 수 있다(교착 아님).
     */
    public void cancelEnrollment(Long enrollmentId, Long version) {
        EnrollmentKey key = enrollmentRepository.findLiveKey(enrollmentId)
                .orElseThrow(() -> new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND));
        seasonWriteGuard.lockForWrite(key.getActivitySeasonId());
        MemberEnrollment enrollment = lockLive(enrollmentId, version);

        if (hasAttendance(enrollmentId)) {
            throw CustomException.withMessage(ErrorCode.ENROLLMENT_IN_USE, IN_USE_ON_CANCEL);
        }
        // 소속은 배정일 뿐이라 막지 않고 함께 지운다. 그룹장 이력 확인(잠금 읽기)보다 먼저 지운다. 인덱스로 지우면 다른
        // 등록의 소속 행에는 갭 전용 잠금만 걸려 순서와 관계없이 기다리지 않지만, 실행 계획이 바뀌어 다른 등록의 커밋 안 된
        // 소속 행까지 잠그면 소속을 넣은 뒤 그룹장을 넣는 그룹 생성(ATT-26)과 엇갈릴 수 있어 그 순서를 지킨다. 그룹장
        // 이력 때문에 409로 끝나면 함께 롤백된다.
        membershipRepository.deleteByEnrollmentId(enrollmentId);
        if (!adminGroupLeaderRepository.lockAnyByEnrollmentForShare(enrollmentId).isEmpty()) {
            throw CustomException.withMessage(ErrorCode.ENROLLMENT_IN_USE, IN_USE_ON_CANCEL);
        }
        enrollment.cancel(LocalDateTime.now(clock));
        enrollmentRepository.flush();
    }

    /** 등록에 출결 기록이나 제출 항목이 있는지. 등록 행을 배타 잠금한 뒤 부른다. */
    private boolean hasAttendance(Long enrollmentId) {
        return !attendanceRecordRepository.lockAnyByEnrollmentForShare(enrollmentId).isEmpty()
                || !submissionItemRepository.lockAnyByEnrollmentForShare(enrollmentId).isEmpty();
    }

    /** 등록에 그 부문의 출결 기록이나 제출 항목이 있는지. 등록 행을 배타 잠금한 뒤 READ COMMITTED로 부른다. */
    private boolean hasAttendanceIn(Long enrollmentId, Track track) {
        return !attendanceRecordRepository.lockAnyByEnrollmentAndTrackForShare(enrollmentId, track.name()).isEmpty()
                || !submissionItemRepository.lockAnyByEnrollmentAndTrackForShare(enrollmentId, track.name()).isEmpty();
    }

    private boolean belongsTo(Long enrollmentId, ActivityGroup.Kind kind) {
        return countGroups(enrollmentId, kind) > 0;
    }

    private int countGroups(Long enrollmentId, ActivityGroup.Kind kind) {
        return membershipRepository.findSameKind(List.of(enrollmentId), kind).size();
    }

    private static void validateItems(List<EnrollmentCreateRequest.Item> items) {
        Set<Long> seen = new HashSet<>();
        for (EnrollmentCreateRequest.Item item : items) {
            if (!seen.add(item.getMemberId())) {
                throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
            }
        }
    }

    /** 조건에 걸린 회원이 있으면 그 id를 오름차순으로 모두 담아 던진다. */
    private static void rejectMembers(ErrorCode errorCode, Set<Long> memberIds, Predicate<Long> rejected) {
        List<Long> hit = memberIds.stream().filter(rejected).sorted().toList();
        if (!hit.isEmpty()) {
            throw CustomException.withData(errorCode, Map.of(MEMBER_IDS, hit));
        }
    }

    /** 병행 부문은 BASE·ADV에만, 본래 부문이 아닌 부문 하나만 받는다. */
    private static void checkParallelTrack(SeasonRole role, Track parallelTrack, Member member) {
        if (parallelTrack == null) {
            return;
        }
        if (role == SeasonRole.COMPLETED || parallelTrack == Track.ALL || parallelTrack == member.getTrack()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    /** 병행 포기 세 값은 모두 있거나 모두 null이고, 병행 부문이 있는 등록에만 넣는다. */
    private static void checkParallelQuit(Track parallelTrack, LocalDate quitOn, ParallelQuitType quitType,
                                          String quitReason) {
        if (quitOn == null && quitType == null && quitReason == null) {
            return;
        }
        if (parallelTrack == null || quitOn == null || quitType == null
                || !AttendanceRecordService.isValidReason(quitReason)) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    /** 요청에 온 날짜가 반기 기간(방학 시작일~학기 종료일) 안인지. 저장돼 있던 날짜는 다시 보지 않는다. */
    @SafeVarargs
    private void checkInSeason(Long seasonId, JsonNullable<LocalDate>... requested) {
        List<LocalDate> dates = Stream.of(requested).filter(JsonNullable::isPresent).map(JsonNullable::get)
                .filter(Objects::nonNull).toList();
        if (dates.isEmpty()) {
            return;
        }
        List<SeasonPeriod> periods = periodRepository.findByActivitySeasonIdOrderByStartDateAsc(seasonId);
        if (periods.isEmpty() || dates.stream().anyMatch(date -> date.isBefore(periods.get(0).getStartDate())
                || date.isAfter(periods.get(periods.size() - 1).getEndDate()))) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    private MemberEnrollment rejoin(Long enrollmentId, EnrollmentCreateRequest.Item item) {
        MemberEnrollment enrollment = enrollmentRepository.findByIdForUpdate(enrollmentId)
                .orElseThrow(() -> new IllegalStateException("반기 등록은 지우지 않는다: " + enrollmentId));
        if (!enrollment.isCancelled()) {
            // 잠금을 기다리는 사이 다른 요청이 먼저 되살렸다.
            throw CustomException.withData(ErrorCode.DUPLICATE_ENROLLMENT,
                    Map.of(MEMBER_IDS, List.of(item.getMemberId())));
        }
        enrollment.rejoin(item.getSeasonRole(), menmenJoinedOf(item), item.getParallelTrack(), item.getNote());
        return enrollment;
    }

    private MemberEnrollment insert(Long seasonId, EnrollmentCreateRequest.Item item) {
        MemberEnrollment enrollment = MemberEnrollment.builder()
                .memberId(item.getMemberId())
                .activitySeasonId(seasonId)
                .seasonRole(item.getSeasonRole())
                .menmenJoined(menmenJoinedOf(item))
                .parallelTrack(item.getParallelTrack())
                .note(item.getNote())
                .build();
        try {
            return enrollmentRepository.saveAndFlush(enrollment);
        } catch (DataIntegrityViolationException e) {
            // 위 검사를 동시에 통과한 요청이 먼저 넣은 경우다. 회원 id 순서로 하나씩 넣으므로 걸린 회원을 안다.
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains(ENROLLMENT_UNIQUE)) {
                throw CustomException.withData(ErrorCode.DUPLICATE_ENROLLMENT,
                        Map.of(MEMBER_IDS, List.of(item.getMemberId())));
            }
            throw e;
        }
    }

    private static Boolean menmenJoinedOf(EnrollmentCreateRequest.Item item) {
        return item.getMenmenJoined() == null || item.getMenmenJoined();
    }

    /** 등록 행을 잠그고 최신 커밋 값으로 취소 여부와 version을 본다. */
    private MemberEnrollment lockLive(Long enrollmentId, Long version) {
        MemberEnrollment enrollment = enrollmentRepository.findByIdForUpdate(enrollmentId)
                .filter(e -> !e.isCancelled())
                .orElseThrow(() -> new CustomException(ErrorCode.ENROLLMENT_NOT_FOUND));
        if (!Objects.equals(enrollment.getVersion(), version)) {
            throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }
        return enrollment;
    }

    private static boolean isExplicitNull(JsonNullable<?> value) {
        return value.isPresent() && value.get() == null;
    }

    private static <T> T valueOr(JsonNullable<T> value, T current) {
        return value.isPresent() ? value.get() : current;
    }
}
