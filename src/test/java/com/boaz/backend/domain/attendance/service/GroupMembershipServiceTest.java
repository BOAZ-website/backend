package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.service.HostAccountCleaner;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.request.GroupLeaderChangeRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupMembershipRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupMembershipResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.ParallelQuitType;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.MutableClock;
import com.boaz.backend.support.TestcontainersBase;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 그룹 구성원 배정·해제(ATT-29·30). 실제 MySQL에서 소속 UNIQUE·FK와 함께 확인한다. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, GroupMembershipService.class, GroupLeaderService.class, GroupWriteGuard.class,
        GroupAssembler.class, SeasonWriteGuard.class, HostAccountCleaner.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("그룹 구성원 배정·해제")
class GroupMembershipServiceTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired GroupMembershipService service;
    @Autowired GroupLeaderService leaderService;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule schedule;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        schedule = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 30),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 20));
        clock.setToday(LocalDate.of(2026, 9, 1));
    }

    private MemberEnrollment enroll(String name, int term, Track track) {
        return enroll(season, name, term, track, null);
    }

    private MemberEnrollment enroll(ActivitySeason target, String name, int term, Track track, Track parallel) {
        return fx.enroll(fx.member(name, null, term, track, Member.Status.ACTIVE), target, SeasonRole.ADV, parallel);
    }

    private MemberEnrollment enroll(String name, Track track, SeasonRole role, boolean menmenJoined) {
        Member member = fx.member(name, null, 28, track, Member.Status.ACTIVE);
        return em.persistFlushFind(MemberEnrollment.builder()
                .memberId(member.getId()).activitySeasonId(season.getId())
                .seasonRole(role).menmenJoined(menmenJoined)
                .build());
    }

    private static GroupMembershipRequest request(Long enrollmentId, Long version) {
        GroupMembershipRequest request = new GroupMembershipRequest();
        ReflectionTestUtils.setField(request, "enrollmentId", enrollmentId);
        ReflectionTestUtils.setField(request, "version", version);
        return request;
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOf(CustomException.class)
                .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(code);
    }

    private static void assertError(ThrowingCallable call, ErrorCode code, String message) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo(code);
            assertThat(e.getMessage()).isEqualTo(message);
        });
    }

    private void markDeleted(ActivityGroup group) {
        em.clear();
        em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = :now WHERE id = :id")
                .setParameter("now", LocalDateTime.now()).setParameter("id", group.getId()).executeUpdate();
        em.clear();
    }

    private LocalDate storedAssignedOn(ActivityGroup group, MemberEnrollment enrollment) {
        em.clear();
        return em.getEntityManager().createQuery(
                        "SELECT gm FROM GroupMembership gm WHERE gm.groupId = :groupId AND gm.enrollmentId = :enrollmentId",
                        GroupMembership.class)
                .setParameter("groupId", group.getId()).setParameter("enrollmentId", enrollment.getId())
                .getSingleResult().getAssignedOn();
    }

    private ActivityGroup vacationMenmen(String name, Track track) {
        return fx.menmen(schedule.period(SeasonPeriod.Type.VACATION), name, track);
    }

    @Nested
    @DisplayName("ATT-29 구성원 배정")
    class Assign {

        @Test
        @DisplayName("TC-001 배정하면 응답은 배정 뒤 구성원 전체(term 내림차순 → 이름 순)와 1 오른 version이다")
        void assign() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment senior = enroll("박지훈", 26, Track.ENGINEERING);
            fx.addMember(adv, senior);
            MemberEnrollment junior = enroll("이서연", 27, Track.ENGINEERING);

            GroupMembershipResponse response = service.assign(adv.getId(), request(junior.getId(), 0L));

            assertThat(response.groupId()).isEqualTo(adv.getId());
            assertThat(response.memberCount()).isEqualTo(2);
            assertThat(response.members()).extracting(GroupDetailResponse.Member::enrollmentId)
                    .containsExactly(junior.getId(), senior.getId());
            assertThat(response.members().get(0).membershipId()).isNotNull();
            assertThat(response.version()).isEqualTo(1L);
            em.clear();
            assertThat(em.find(ActivityGroup.class, adv.getId()).getVersion()).isEqualTo(1L);
        }

        @Test
        @DisplayName("TC-025 배정일에 배정한 날(Asia/Seoul)을 넣는다: 자정 직전과 직후는 날짜가 다르고, 이미 있던 구성원의 "
                + "배정일(NULL 포함)은 바뀌지 않는다")
        void assignedOn() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment undated = enroll("박지훈", 26, Track.ENGINEERING);
            fx.addMember(adv, undated);
            MemberEnrollment beforeMidnight = enroll("이서연", 27, Track.ENGINEERING);
            MemberEnrollment afterMidnight = enroll("김민수", 27, Track.ENGINEERING);

            clock.setNow(LocalDateTime.of(2026, 9, 13, 23, 59, 59));
            service.assign(adv.getId(), request(beforeMidnight.getId(), 0L));
            clock.setNow(LocalDateTime.of(2026, 9, 14, 0, 0));
            service.assign(adv.getId(), request(afterMidnight.getId(), 1L));

            assertThat(storedAssignedOn(adv, undated)).isNull();
            assertThat(storedAssignedOn(adv, beforeMidnight)).isEqualTo(LocalDate.of(2026, 9, 13));
            assertThat(storedAssignedOn(adv, afterMidnight)).isEqualTo(LocalDate.of(2026, 9, 14));
        }

        @Test
        @DisplayName("TC-026 해제했다가 같은 그룹에 다시 배정하면 배정일은 다시 배정한 날이다")
        void reassignedOn() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment member = enroll("이서연", 27, Track.ENGINEERING);
            clock.setToday(LocalDate.of(2026, 9, 14));
            service.assign(adv.getId(), request(member.getId(), 0L));
            service.release(adv.getId(), request(member.getId(), 1L));

            clock.setToday(LocalDate.of(2026, 10, 5));
            service.assign(adv.getId(), request(member.getId(), 2L));

            assertThat(storedAssignedOn(adv, member)).isEqualTo(LocalDate.of(2026, 10, 5));
        }

        @Test
        @DisplayName("TC-002 [예외] 없는 그룹·삭제한 그룹 → 404 GROUP_NOT_FOUND")
        void groupNotFound() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment member = enroll("이서연", 27, Track.ENGINEERING);
            markDeleted(adv);

            assertError(() -> service.assign(999_999L, request(member.getId(), 0L)), ErrorCode.GROUP_NOT_FOUND);
            assertError(() -> service.assign(adv.getId(), request(member.getId(), 0L)), ErrorCode.GROUP_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-003 [예외] 없는 등록·취소한 등록 → 404 ENROLLMENT_NOT_FOUND(version 409 뒤)")
        void enrollmentNotFound() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment cancelled = enroll("이서연", 27, Track.ENGINEERING);
            fx.cancel(cancelled);

            assertError(() -> service.assign(adv.getId(), request(999_999L, 0L)), ErrorCode.ENROLLMENT_NOT_FOUND);
            assertError(() -> service.assign(adv.getId(), request(cancelled.getId(), 0L)),
                    ErrorCode.ENROLLMENT_NOT_FOUND);
            assertError(() -> service.assign(adv.getId(), request(999_999L, 3L)), ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }

        @Test
        @DisplayName("TC-004 [예외] 다른 반기 등록 → 400 ENROLLMENT_SEASON_MISMATCH")
        void seasonMismatch() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            ActivitySeason other = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ACTIVE);
            MemberEnrollment elsewhere = enroll(other, "이서연", 27, Track.ENGINEERING, null);

            assertError(() -> service.assign(adv.getId(), request(elsewhere.getId(), 0L)),
                    ErrorCode.ENROLLMENT_SEASON_MISMATCH);
        }

        @Test
        @DisplayName("TC-005 [예외] 멘멘 그룹에 본래·병행 부문이 모두 그룹 부문과 다른 회원 → 400 MEMBER_TRACK_MISMATCH(다른 멘멘 "
                + "소속 409보다 먼저, 다른 반기 400보다 뒤). 병행 부문이 같으면 허용")
        void trackMismatch() {
            ActivityGroup menmen = vacationMenmen("멘멘 A", Track.ANALYSIS);
            ActivityGroup otherMenmen = vacationMenmen("멘멘 B", Track.ENGINEERING);
            MemberEnrollment other = enroll("이서연", 27, Track.ENGINEERING);
            fx.addMember(otherMenmen, other);
            ActivitySeason otherSeason = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ACTIVE);
            MemberEnrollment elsewhere = enroll(otherSeason, "김민수", 27, Track.ENGINEERING, null);
            MemberEnrollment parallel = enroll(season, "최유진", 27, Track.ENGINEERING, Track.ANALYSIS);

            assertError(() -> service.assign(menmen.getId(), request(other.getId(), 0L)),
                    ErrorCode.MEMBER_TRACK_MISMATCH);
            assertError(() -> service.assign(menmen.getId(), request(elsewhere.getId(), 0L)),
                    ErrorCode.ENROLLMENT_SEASON_MISMATCH);
            assertThat(service.assign(menmen.getId(), request(parallel.getId(), 0L)).memberCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("TC-006 [예외] 같은 반기 같은 유형의 다른 그룹 소속(ADV 팀·멘멘) → 409 DUPLICATE_GROUP_MEMBERSHIP, message에 "
                + "회원 이름. 일반 스터디는 여러 그룹 허용")
        void otherGroup() {
            ActivityGroup first = fx.advTeam(season, "ADV 1팀");
            ActivityGroup second = fx.advTeam(season, "ADV 2팀");
            ActivityGroup menmenA = vacationMenmen("멘멘 A", Track.ENGINEERING);
            ActivityGroup menmenB = vacationMenmen("멘멘 B", Track.ENGINEERING);
            ActivityGroup studyA = fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "스터디 A");
            ActivityGroup studyB = fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "스터디 B");
            MemberEnrollment member = enroll("이서연", 27, Track.ENGINEERING);
            fx.addMember(first, member);
            fx.addMember(menmenA, member);
            fx.addMember(studyA, member);
            String message = "이서연 회원은 이미 같은 종류의 다른 그룹에 속해 있습니다.";

            assertError(() -> service.assign(second.getId(), request(member.getId(), 0L)),
                    ErrorCode.DUPLICATE_GROUP_MEMBERSHIP, message);
            assertError(() -> service.assign(menmenB.getId(), request(member.getId(), 0L)),
                    ErrorCode.DUPLICATE_GROUP_MEMBERSHIP, message);
            assertThat(service.assign(studyB.getId(), request(member.getId(), 0L)).memberCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("TC-007 [예외] 이미 이 그룹 구성원 → 409 DUPLICATE_GROUP_MEMBERSHIP(이 그룹 문구, 다른 그룹 판정보다 먼저)")
        void alreadyInThisGroup() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            ActivityGroup study = fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "스터디 A");
            Member member = fx.member("이서연", "B", 27, Track.ENGINEERING, Member.Status.ACTIVE);
            MemberEnrollment enrollment = fx.enroll(member, season, SeasonRole.ADV, null);
            fx.addMember(adv, enrollment);
            fx.addMember(study, enrollment);

            assertError(() -> service.assign(adv.getId(), request(enrollment.getId(), 0L)),
                    ErrorCode.DUPLICATE_GROUP_MEMBERSHIP, "이서연B 회원은 이미 이 그룹의 구성원입니다.");
            assertError(() -> service.assign(study.getId(), request(enrollment.getId(), 0L)),
                    ErrorCode.DUPLICATE_GROUP_MEMBERSHIP, "이서연B 회원은 이미 이 그룹의 구성원입니다.");
        }

        @Test
        @DisplayName("TC-008 [예외] 요청 version이 현재 값과 다르면 409 OPTIMISTIC_LOCK_CONFLICT")
        void staleVersion() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment member = enroll("이서연", 27, Track.ENGINEERING);

            assertError(() -> service.assign(adv.getId(), request(member.getId(), 1L)),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }

        @Test
        @DisplayName("TC-024 [예외] 그룹에 승인 대기 제출이 있으면 409 GROUP_HAS_PENDING_SUBMISSIONS(배정 문구, version 409 뒤)이고 "
                + "소속과 version은 그대로다. 승인한 제출만 있거나 다른 그룹에만 승인 대기 제출이 있으면 배정한다")
        void pendingSubmission() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            ActivityGroup other = fx.advTeam(season, "ADV 2팀");
            MemberEnrollment submitted = enroll("박지훈", 27, Track.ENGINEERING);
            MemberEnrollment newcomer = enroll("이서연", 27, Track.ENGINEERING);
            MemberEnrollment otherMember = enroll("정하늘", 27, Track.ENGINEERING);
            fx.addMember(adv, submitted);
            fx.addMember(other, otherMember);
            AttendanceSubmission pending = fx.advSubmission(adv, schedule.week(1), AttendanceSubmission.Status.PENDING,
                    submitted);
            fx.advSubmission(adv, schedule.week(2), AttendanceSubmission.Status.CONFIRMED, submitted);
            fx.advSubmission(other, schedule.week(1), AttendanceSubmission.Status.PENDING, otherMember);

            assertError(() -> service.assign(adv.getId(), request(newcomer.getId(), 1L)),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            assertError(() -> service.assign(adv.getId(), request(newcomer.getId(), 0L)),
                    ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS, "승인 대기 중인 제출이 있어 구성원을 추가할 수 없습니다. 먼저 검토해 주세요.");
            em.clear();
            assertThat(em.find(ActivityGroup.class, adv.getId()).getVersion()).isZero();
            assertThat(em.getEntityManager().createQuery("SELECT COUNT(m) FROM GroupMembership m WHERE m.groupId = :id",
                    Long.class).setParameter("id", adv.getId()).getSingleResult()).isEqualTo(1L);

            em.getEntityManager().createQuery("UPDATE AttendanceSubmission s SET s.status = :v WHERE s.id = :id")
                    .setParameter("v", AttendanceSubmission.Status.CONFIRMED).setParameter("id", pending.getId())
                    .executeUpdate();
            em.clear();
            assertThat(service.assign(adv.getId(), request(newcomer.getId(), 0L)).memberCount()).isEqualTo(2);
        }

        @Test
        @DisplayName("TC-009 삭제한 그룹의 소속은 같은 유형 중복 검사에서 뺀다")
        void ignoresDeletedGroup() {
            ActivityGroup deleted = fx.advTeam(season, "ADV 1팀");
            ActivityGroup live = fx.advTeam(season, "ADV 2팀");
            MemberEnrollment member = enroll("이서연", 27, Track.ENGINEERING);
            fx.addMember(deleted, member);
            markDeleted(deleted);

            assertThat(service.assign(live.getId(), request(member.getId(), 0L)).memberCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("TC-010 [예외] 종료(ARCHIVED) 반기의 그룹 → 409 SEASON_ARCHIVED(version 409보다 먼저)")
        void archived() {
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            ActivityGroup adv = fx.advTeam(archived, "ADV 1팀");
            MemberEnrollment member = enroll(archived, "이서연", 27, Track.ENGINEERING, null);

            assertError(() -> service.assign(adv.getId(), request(member.getId(), 0L)), ErrorCode.SEASON_ARCHIVED);
            assertError(() -> service.assign(adv.getId(), request(member.getId(), 5L)), ErrorCode.SEASON_ARCHIVED);
        }

        @Test
        @DisplayName("TC-019 [예외] 배정 자격: 멘멘에 menmen_joined=false 등록, ADV 팀에 season_role이 ADV가 아닌 등록(BASE·"
                + "COMPLETED) → 400 INVALID_INPUT_VALUE(다른 반기 400 뒤, 멘멘 부문 불일치·이 그룹 구성원 409보다 먼저). "
                + "version은 그대로다. 일반 스터디는 막지 않는다")
        void assignable() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            ActivityGroup menmen = vacationMenmen("멘멘", Track.ENGINEERING);
            ActivityGroup general = fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "스터디 A");
            MemberEnrollment base = enroll("김민수", Track.ENGINEERING, SeasonRole.BASE, true);
            MemberEnrollment completed = enroll("최유진", Track.ENGINEERING, SeasonRole.COMPLETED, false);
            MemberEnrollment notJoined = enroll("이서연", Track.ENGINEERING, SeasonRole.BASE, false);
            MemberEnrollment notJoinedOther = enroll("정하늘", Track.ANALYSIS, SeasonRole.ADV, false);
            ActivitySeason other = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            MemberEnrollment otherBase = fx.enroll(fx.member("한지민", null, 28, Track.ENGINEERING,
                    Member.Status.ACTIVE), other, SeasonRole.BASE, null);
            fx.addMember(menmen, notJoined);

            assertError(() -> service.assign(adv.getId(), request(base.getId(), 0L)), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.assign(adv.getId(), request(completed.getId(), 0L)),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.assign(adv.getId(), request(otherBase.getId(), 0L)),
                    ErrorCode.ENROLLMENT_SEASON_MISMATCH);
            assertError(() -> service.assign(menmen.getId(), request(notJoinedOther.getId(), 0L)),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.assign(menmen.getId(), request(notJoined.getId(), 0L)),
                    ErrorCode.INVALID_INPUT_VALUE);
            em.clear();
            assertThat(em.find(ActivityGroup.class, adv.getId()).getVersion()).isZero();
            assertThat(em.find(ActivityGroup.class, menmen.getId()).getVersion()).isZero();

            assertThat(service.assign(menmen.getId(), request(base.getId(), 0L)).memberCount()).isEqualTo(2);
            assertThat(service.assign(general.getId(), request(notJoined.getId(), 0L)).memberCount()).isEqualTo(1);
            assertThat(service.assign(general.getId(), request(completed.getId(), 1L)).memberCount()).isEqualTo(2);
        }
    }

    /** ADV 병행 회원(본래 부문 엔지니어링, 병행 부문 분석)의 두 팀 소속. */
    @Nested
    @DisplayName("ATT-29 병행 회원의 두 번째 ADV 팀")
    class SecondAdvTeam {

        private static final String MESSAGE = "이서연 회원은 이미 같은 종류의 다른 그룹에 속해 있습니다.";

        private ActivityGroup own;
        private ActivityGroup parallelTeam;
        private MemberEnrollment member;

        @BeforeEach
        void teams() {
            own = fx.advTeam(season, "ADV 1팀", Track.ENGINEERING);
            parallelTeam = fx.advTeam(season, "ADV 1팀", Track.ANALYSIS);
            member = enroll(season, "이서연", 27, Track.ENGINEERING, Track.ANALYSIS);
        }

        private void assertRejected(ActivityGroup group, MemberEnrollment enrollment) {
            assertError(() -> service.assign(group.getId(), request(enrollment.getId(), 0L)),
                    ErrorCode.DUPLICATE_GROUP_MEMBERSHIP, MESSAGE);
        }

        @Test
        @DisplayName("TC-020 병행 부문 팀과 다른 부문 팀에 하나씩, 어느 쪽을 먼저 넣어도 두 팀에 속한다. [예외] 세 번째 팀은 부문과 "
                + "관계없이 409 DUPLICATE_GROUP_MEMBERSHIP")
        void twoTeams() {
            MemberEnrollment reversed = enroll(season, "이서연", 26, Track.ENGINEERING, Track.ANALYSIS);

            service.assign(own.getId(), request(member.getId(), 0L));
            assertThat(service.assign(parallelTeam.getId(), request(member.getId(), 0L)).memberCount()).isEqualTo(1);
            service.assign(parallelTeam.getId(), request(reversed.getId(), 1L));
            assertThat(service.assign(own.getId(), request(reversed.getId(), 1L)).memberCount()).isEqualTo(2);

            for (Track track : List.of(Track.ANALYSIS, Track.ENGINEERING, Track.VISUALIZATION)) {
                assertRejected(fx.advTeam(season, "ADV 3팀", track), member);
            }
        }

        @Test
        @DisplayName("TC-021 [예외] 둘 다 병행 부문이거나 둘 다 아님, 병행하지 않는 회원 → 409 DUPLICATE_GROUP_MEMBERSHIP. 삭제한 팀은 "
                + "세지 않는다")
        void onlyOneParallelTeam() {
            MemberEnrollment inParallel = enroll(season, "이서연", 26, Track.ENGINEERING, Track.ANALYSIS);
            MemberEnrollment single = enroll("이서연", 25, Track.ENGINEERING);
            fx.addMember(own, member);
            fx.addMember(own, single);
            fx.addMember(parallelTeam, inParallel);
            ActivityGroup secondParallel = fx.advTeam(season, "ADV 2팀", Track.ANALYSIS);

            assertRejected(fx.advTeam(season, "ADV 2팀", Track.ENGINEERING), member);
            assertRejected(fx.advTeam(season, "ADV 2팀", Track.VISUALIZATION), member);
            assertRejected(secondParallel, inParallel);
            assertRejected(parallelTeam, single);

            markDeleted(parallelTeam);
            assertThat(service.assign(secondParallel.getId(), request(inParallel.getId(), 0L)).memberCount())
                    .isEqualTo(1);
        }

        @Test
        @DisplayName("TC-022 [예외] 병행을 포기한 등록(종류와 관계없음)은 다른 팀이 없어도 병행 부문 팀에 넣지 못한다 → 409 "
                + "DUPLICATE_GROUP_MEMBERSHIP. 다른 부문 팀에는 넣는다")
        void quitMember() {
            MemberEnrollment forced = enroll(season, "이서연", 26, Track.ENGINEERING, Track.ANALYSIS);
            fx.quitParallel(member, LocalDate.of(2026, 9, 14), ParallelQuitType.GIVE_UP);
            fx.quitParallel(forced, LocalDate.of(2026, 9, 14), ParallelQuitType.FORCE_MAJEURE);

            assertRejected(parallelTeam, member);
            assertRejected(parallelTeam, forced);
            assertThat(service.assign(own.getId(), request(member.getId(), 0L)).memberCount()).isEqualTo(1);
            assertRejected(parallelTeam, member);
        }

        @Test
        @DisplayName("TC-023 [예외] 멘멘에는 예외가 없다: 병행 회원도 부문이 다른 두 번째 멘멘은 409 DUPLICATE_GROUP_MEMBERSHIP")
        void menmenHasNoException() {
            fx.addMember(vacationMenmen("멘멘 A", Track.ENGINEERING), member);

            assertRejected(vacationMenmen("멘멘 B", Track.ANALYSIS), member);
        }

        @Test
        @DisplayName("ATT-30 TC-015 두 팀 가운데 한 팀만 해제하면 다른 팀 소속과 두 팀의 출결 기록은 남고, 같은 부문의 다른 팀에 다시 넣을 "
                + "수 있다")
        void releaseOne() {
            fx.addMember(own, member);
            fx.addMember(parallelTeam, member);
            Long ownRecord = fx.advRecord(own, schedule.week(1), member, AttendanceRecord.Status.PRESENT).getId();
            Long parallelRecord = fx.advRecord(parallelTeam, schedule.week(1), member, AttendanceRecord.Status.LATE)
                    .getId();

            assertThat(service.release(parallelTeam.getId(), request(member.getId(), 0L)).memberCount()).isZero();

            em.clear();
            assertThat(em.getEntityManager().createQuery("SELECT gm.groupId FROM GroupMembership gm"
                    + " WHERE gm.enrollmentId = :id", Long.class).setParameter("id", member.getId()).getResultList())
                    .containsExactly(own.getId());
            assertThat(em.find(AttendanceRecord.class, ownRecord)).isNotNull();
            assertThat(em.find(AttendanceRecord.class, parallelRecord)).isNotNull();
            ActivityGroup next = fx.advTeam(season, "ADV 2팀", Track.ANALYSIS);
            assertThat(service.assign(next.getId(), request(member.getId(), 0L)).memberCount()).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("ATT-30 구성원 해제")
    class Release {

        @Test
        @DisplayName("TC-001 해제하면 소속 행이 지워지고 응답은 해제 뒤 구성원과 1 오른 version이다")
        void release() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment stay = enroll("박지훈", 27, Track.ENGINEERING);
            MemberEnrollment leave = enroll("이서연", 27, Track.ENGINEERING);
            fx.addMember(adv, stay);
            fx.addMember(adv, leave);

            GroupMembershipResponse response = service.release(adv.getId(), request(leave.getId(), 0L));

            assertThat(response.memberCount()).isEqualTo(1);
            assertThat(response.members()).extracting(GroupDetailResponse.Member::enrollmentId)
                    .containsExactly(stay.getId());
            assertThat(response.version()).isEqualTo(1L);
            assertThat(((Number) em.getEntityManager()
                    .createNativeQuery("SELECT COUNT(*) FROM group_membership WHERE enrollment_id = :id")
                    .setParameter("id", leave.getId()).getSingleResult()).intValue()).isZero();
        }

        @Test
        @DisplayName("TC-002 [예외] 없는 그룹·삭제한 그룹 → 404 GROUP_NOT_FOUND")
        void groupNotFound() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment member = enroll("이서연", 27, Track.ENGINEERING);
            fx.addMember(adv, member);
            markDeleted(adv);

            assertError(() -> service.release(999_999L, request(member.getId(), 0L)), ErrorCode.GROUP_NOT_FOUND);
            assertError(() -> service.release(adv.getId(), request(member.getId(), 0L)), ErrorCode.GROUP_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-003 [예외] 이 그룹 구성원이 아닌 등록 → 400 INVALID_INPUT_VALUE(다른 그룹 구성원이어도)")
        void notMember() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            ActivityGroup other = fx.advTeam(season, "ADV 2팀");
            MemberEnrollment member = enroll("이서연", 27, Track.ENGINEERING);
            fx.addMember(other, member);

            assertError(() -> service.release(adv.getId(), request(member.getId(), 0L)),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.release(adv.getId(), request(999_999L, 0L)), ErrorCode.INVALID_INPUT_VALUE);
        }

        @Test
        @DisplayName("TC-004 스터디 구성원이 2명 미만이 돼도 해제를 막지 않는다")
        void studyBelowTwo() {
            ActivityGroup study = fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "스터디 A");
            MemberEnrollment first = enroll("박지훈", 27, Track.ENGINEERING);
            MemberEnrollment second = enroll("이서연", 27, Track.ENGINEERING);
            fx.addMember(study, first);
            fx.addMember(study, second);

            service.release(study.getId(), request(first.getId(), 0L));
            GroupMembershipResponse response = service.release(study.getId(), request(second.getId(), 1L));

            assertThat(response.memberCount()).isZero();
            assertThat(response.version()).isEqualTo(2L);
        }

        @Test
        @DisplayName("TC-005 [예외] 요청 version이 현재 값과 다르면 409 OPTIMISTIC_LOCK_CONFLICT(구성원 아님 400보다 먼저)")
        void staleVersion() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment member = enroll("이서연", 27, Track.ENGINEERING);
            fx.addMember(adv, member);

            assertError(() -> service.release(adv.getId(), request(member.getId(), 1L)),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            assertError(() -> service.release(adv.getId(), request(999_999L, 1L)),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }

        @Test
        @DisplayName("TC-006 [예외] 종료(ARCHIVED) 반기의 그룹 → 409 SEASON_ARCHIVED")
        void archived() {
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            ActivityGroup adv = fx.advTeam(archived, "ADV 1팀");
            MemberEnrollment member = enroll(archived, "이서연", 27, Track.ENGINEERING, null);
            fx.addMember(adv, member);

            assertError(() -> service.release(adv.getId(), request(member.getId(), 0L)), ErrorCode.SEASON_ARCHIVED);
        }

        @Test
        @DisplayName("TC-011 [예외] 해제 대상이 이 그룹의 현재 그룹장이면 409 GROUP_LEADER_NOT_REMOVABLE(version 409 뒤). 소속과 "
                + "version은 그대로다")
        void currentLeader() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment leader = enroll("박지훈", 27, Track.ENGINEERING);
            fx.addMember(adv, leader);
            fx.assignLeader(adv, leader);

            assertError(() -> service.release(adv.getId(), request(leader.getId(), 1L)),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            assertError(() -> service.release(adv.getId(), request(leader.getId(), 0L)),
                    ErrorCode.GROUP_LEADER_NOT_REMOVABLE, "그룹장은 구성원에서 뺄 수 없습니다. 그룹장을 먼저 바꿔 주세요.");

            em.clear();
            assertThat(em.find(ActivityGroup.class, adv.getId()).getVersion()).isZero();
            assertThat(((Number) em.getEntityManager()
                    .createNativeQuery("SELECT COUNT(*) FROM group_membership WHERE group_id = :id")
                    .setParameter("id", adv.getId()).getSingleResult()).intValue()).isEqualTo(1);
        }

        @Test
        @DisplayName("TC-012 그룹장을 바꾼 뒤(ATT-31)에는 이전 그룹장을 해제할 수 있다. 다른 그룹의 그룹장인 것은 이 그룹 해제를 "
                + "막지 않는다")
        void previousLeaderAfterChange() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment previous = enroll("박지훈", 27, Track.ENGINEERING);
            MemberEnrollment next = enroll("이서연", 27, Track.ENGINEERING);
            fx.addMember(adv, previous);
            fx.addMember(adv, next);
            fx.assignLeader(adv, previous);
            ActivityGroup study = fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "스터디 A");
            fx.addMember(study, next);
            fx.addMember(study, previous);
            fx.assignLeader(study, next);

            GroupLeaderChangeRequest change = new GroupLeaderChangeRequest();
            ReflectionTestUtils.setField(change, "enrollmentId", next.getId());
            ReflectionTestUtils.setField(change, "version", 0L);
            leaderService.change(adv.getId(), change);
            GroupMembershipResponse response = service.release(adv.getId(), request(previous.getId(), 1L));
            GroupMembershipResponse studyResponse = service.release(study.getId(), request(previous.getId(), 0L));

            assertThat(response.members()).extracting(GroupDetailResponse.Member::enrollmentId)
                    .containsExactly(next.getId());
            assertThat(response.version()).isEqualTo(2L);
            assertThat(studyResponse.members()).extracting(GroupDetailResponse.Member::enrollmentId)
                    .containsExactly(next.getId());
        }

        @Test
        @DisplayName("TC-014 [예외] 이 그룹의 승인 대기 제출에 든 회원 → 409 GROUP_HAS_PENDING_SUBMISSIONS(회원 문구). 소속은 그대로다. "
                + "제출에 없는 회원, 승인한 제출이나 다른 그룹의 제출에만 든 회원은 해제한다")
        void inPendingSubmission() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            ActivityGroup other = fx.advTeam(season, "ADV 2팀");
            MemberEnrollment submitted = enroll("박지훈", 27, Track.ENGINEERING);
            MemberEnrollment confirmed = enroll("이서연", 27, Track.ENGINEERING);
            MemberEnrollment elsewhere = enroll("정하늘", 27, Track.ENGINEERING);
            for (MemberEnrollment member : List.of(submitted, confirmed, elsewhere)) {
                fx.addMember(adv, member);
            }
            fx.advSubmission(adv, schedule.week(1), AttendanceSubmission.Status.PENDING, submitted);
            fx.advSubmission(adv, schedule.week(2), AttendanceSubmission.Status.CONFIRMED, confirmed);
            fx.advSubmission(other, schedule.week(1), AttendanceSubmission.Status.PENDING, elsewhere);

            assertError(() -> service.release(adv.getId(), request(submitted.getId(), 0L)),
                    ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS, "승인 대기 중인 제출에 포함된 회원입니다. 먼저 검토해 주세요.");
            service.release(adv.getId(), request(confirmed.getId(), 0L));
            GroupMembershipResponse response = service.release(adv.getId(), request(elsewhere.getId(), 1L));

            assertThat(response.memberCount()).isEqualTo(1);
        }
    }
}
