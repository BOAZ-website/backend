package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.dto.request.PlannedSessionsUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.PlannedSessionsResponse;
import com.boaz.backend.domain.attendance.entity.StudyRound;
import com.boaz.backend.domain.attendance.entity.AttendanceSession.StudyRow;
import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.admin.service.HostAccountCleaner;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.HostAccountFixtures;
import com.boaz.backend.domain.attendance.dto.request.GroupCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.GroupUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.StudyKind;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.GroupMembership;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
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
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.doThrow;

/** 그룹 생성·수정·삭제(ATT-26·27·28). 실제 MySQL에 반기·기간·회원·등록을 저장해 확인한다. 동시 요청은 {@code GroupConcurrencyTest}가 본다. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, GroupCommandService.class, GroupLeaderService.class, GroupAssembler.class,
        GroupWriteGuard.class, GroupMembershipService.class, GroupQueryService.class, SeasonWriteGuard.class,
        HostAccountCleaner.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("그룹 생성·수정·삭제")
class GroupCommandServiceTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired GroupCommandService service;
    @Autowired GroupQueryService queryService;
    @Autowired MutableClock clock;
    @MockitoSpyBean SeasonWriteGuard seasonWriteGuard;

    private AttendanceFixtures fx;
    private HostAccountFixtures accounts;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule schedule;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        accounts = new HostAccountFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        schedule = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 30),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 20));
        clock.setToday(LocalDate.of(2026, 9, 1));
    }

    private Long vacation() {
        return schedule.period(SeasonPeriod.Type.VACATION).getId();
    }

    private Long semester() {
        return schedule.period(SeasonPeriod.Type.SEMESTER).getId();
    }

    private MemberEnrollment enroll(String name, Track track) {
        return enroll(season, name, track, Member.Status.ACTIVE, null);
    }

    private MemberEnrollment enroll(ActivitySeason target, String name, Track track, Member.Status status,
                                    Track parallel) {
        return fx.enroll(fx.member(name, null, 27, track, status), target, SeasonRole.ADV, parallel);
    }

    private static GroupCreateRequest request(GroupType type, StudyKind kind, Long periodId, Track track, String name,
                                              Integer planned, Long leader, Long... members) {
        GroupCreateRequest request = new GroupCreateRequest();
        ReflectionTestUtils.setField(request, "groupType", type);
        ReflectionTestUtils.setField(request, "studyKind", kind);
        ReflectionTestUtils.setField(request, "seasonPeriodId", periodId);
        ReflectionTestUtils.setField(request, "track", track);
        ReflectionTestUtils.setField(request, "name", name);
        ReflectionTestUtils.setField(request, "plannedSessions", planned);
        ReflectionTestUtils.setField(request, "leaderEnrollmentId", leader);
        ReflectionTestUtils.setField(request, "memberEnrollmentIds", Arrays.asList(members));
        return request;
    }

    /**
     * 그룹장은 구성원 중에서 고르므로(출결 담당 결정 2026-12-19) 아래 세 헬퍼는 구성원 목록 맨 앞에 그룹장을 넣는다. 그룹장을
     * 구성원에서 빼야 하는 경우는 {@link #request}를 직접 쓴다.
     */
    private static Long[] withLeader(Long leader, Long... members) {
        Set<Long> ids = new LinkedHashSet<>(List.of(leader));
        ids.addAll(Arrays.asList(members));
        return ids.toArray(Long[]::new);
    }

    private static GroupCreateRequest adv(String name, Long leader, Long... members) {
        return request(GroupType.ADV_TEAM, null, null, Track.ENGINEERING, name, null, leader,
                withLeader(leader, members));
    }

    private GroupCreateRequest general(String name, Long leader, Long... members) {
        return request(GroupType.STUDY, StudyKind.GENERAL, vacation(), null, name, 12, leader,
                withLeader(leader, members));
    }

    private GroupCreateRequest menmen(String name, Track track, Long leader, Long... members) {
        return request(GroupType.STUDY, StudyKind.MENMEN, vacation(), track, name, 7, leader,
                withLeader(leader, members));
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

    /** 멘멘에 참여하지 않는 신입(BASE) 등록. */
    private MemberEnrollment notJoined(String name, Track track) {
        Member member = fx.member(name, null, 28, track, Member.Status.ACTIVE);
        return em.persistFlushFind(MemberEnrollment.builder()
                .memberId(member.getId()).activitySeasonId(season.getId())
                .seasonRole(SeasonRole.BASE).menmenJoined(false)
                .build());
    }

    private int count(String table, Long groupId) {
        return ((Number) em.getEntityManager()
                .createNativeQuery("SELECT COUNT(*) FROM " + table + " WHERE group_id = :id")
                .setParameter("id", groupId).getSingleResult()).intValue();
    }

    /** 제약 위반으로 끝난 요청이 남긴 영속성 컨텍스트를 먼저 비운다. 실제 요청은 트랜잭션이 롤백돼 남지 않는다. */
    private void delete(Long groupId) {
        em.clear();
        em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = :now WHERE id = :id")
                .setParameter("now", LocalDateTime.now()).setParameter("id", groupId).executeUpdate();
        em.clear();
    }

    /** 그룹 출석부(ADV 1주차)와 공식 출결 기록 하나. */
    private void officialRecord(ActivityGroup group, MemberEnrollment enrollment) {
        AttendanceSession session = em.persistFlushFind(
                AttendanceSession.adv(group.getActivitySeasonId(), schedule.week(1).getId(), group.getId()));
        em.persistFlushFind(AttendanceRecord.builder()
                .sessionId(session.getId()).enrollmentId(enrollment.getId())
                .status(AttendanceRecord.Status.PRESENT).source(AttendanceRecord.Source.DIRECT)
                .build());
    }

    private static GroupUpdateRequest update(Long version, Map<String, Object> fields) {
        GroupUpdateRequest request = new GroupUpdateRequest();
        ReflectionTestUtils.setField(request, "version", version);
        fields.forEach((field, value) -> ReflectionTestUtils.setField(request, field, JsonNullable.of(value)));
        return request;
    }

    private ActivityGroup reload(ActivityGroup group) {
        em.clear();
        return em.find(ActivityGroup.class, group.getId());
    }

    @Nested
    @DisplayName("ATT-26 그룹 생성")
    class Create {

        @Test
        @DisplayName("TC-001 ADV 팀·멘멘·일반 스터디를 만들면 그룹·소속·그룹장 행이 생기고 응답은 만든 그룹의 상세다")
        void create() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment member = enroll("이서연", Track.ENGINEERING);

            GroupDetailResponse advTeam = service.create(season.getId(), adv("ADV 1팀", leader.getId(), member.getId()));
            GroupDetailResponse mm = service.create(season.getId(),
                    menmen("멘멘 A", Track.ENGINEERING, leader.getId(), member.getId(), leader.getId()));
            GroupDetailResponse study = service.create(season.getId(),
                    general("SQL 심화 스터디", leader.getId(), member.getId()));

            assertThat(advTeam.groupType()).isEqualTo(GroupType.ADV_TEAM);
            assertThat(advTeam.seasonId()).isEqualTo(season.getId());
            assertThat(advTeam.version()).isZero();
            assertThat(advTeam.leader().enrollmentId()).isEqualTo(leader.getId());
            assertThat(advTeam.members()).extracting(GroupDetailResponse.Member::enrollmentId)
                    .containsExactly(leader.getId(), member.getId());
            assertThat(advTeam.memberCount()).isEqualTo(2);
            assertThat(mm.studyKind()).isEqualTo(StudyKind.MENMEN);
            assertThat(mm.track()).isEqualTo(Track.ENGINEERING);
            assertThat(mm.plannedSessions()).isEqualTo(7);
            assertThat(mm.memberCount()).isEqualTo(2);
            assertThat(study.name()).isEqualTo("SQL 심화 스터디");
            assertThat(study.track()).isNull();
            assertThat(study.periodType()).isEqualTo(SeasonPeriod.Type.VACATION);
            assertThat(study.activityFirstWeek().weekNo()).isEqualTo(1);
            assertThat(count("group_membership", advTeam.id())).isEqualTo(2);
            assertThat(count("group_membership", mm.id())).isEqualTo(2);
            assertThat(count("admin_group_leader", study.id())).isEqualTo(1);
        }

        @Test
        @DisplayName("TC-032 그룹장을 포함한 구성원 모두의 배정일은 그룹을 만든 날(Asia/Seoul)이다")
        void assignedOn() {
            Long leader = enroll("박지훈", Track.ENGINEERING).getId();
            Long member = enroll("이서연", Track.ENGINEERING).getId();
            clock.setNow(LocalDateTime.of(2026, 9, 14, 0, 0));

            Long groupId = service.create(season.getId(), adv("ADV 1팀", leader, member)).id();

            em.clear();
            assertThat(em.getEntityManager().createQuery(
                            "SELECT gm FROM GroupMembership gm WHERE gm.groupId = :groupId", GroupMembership.class)
                    .setParameter("groupId", groupId).getResultList())
                    .extracting(GroupMembership::getEnrollmentId, GroupMembership::getAssignedOn)
                    .containsExactlyInAnyOrder(tuple(leader, LocalDate.of(2026, 9, 14)),
                            tuple(member, LocalDate.of(2026, 9, 14)));
        }

        @Test
        @DisplayName("TC-002 [예외] 종료(ARCHIVED) 반기 → 409 SEASON_ARCHIVED")
        void archived() {
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            MemberEnrollment leader = enroll(archived, "박지훈", Track.ENGINEERING, Member.Status.ACTIVE, null);

            assertError(() -> service.create(archived.getId(), adv("ADV 1팀", leader.getId())),
                    ErrorCode.SEASON_ARCHIVED);
        }

        @Test
        @DisplayName("TC-003 [예외] 다른 반기의 기간·없는 기간 → 400 INVALID_INPUT_VALUE")
        void otherSeasonPeriod() {
            ActivitySeason other = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            Long otherPeriod = fx.period(other, SeasonPeriod.Type.VACATION).getId();
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment member = enroll("이서연", Track.ENGINEERING);

            for (Long periodId : List.of(otherPeriod, 999_999L)) {
                assertError(() -> service.create(season.getId(), request(GroupType.STUDY, StudyKind.GENERAL, periodId,
                        null, "스터디", 12, leader.getId(), leader.getId(), member.getId())),
                        ErrorCode.INVALID_INPUT_VALUE);
            }
        }

        @Test
        @DisplayName("TC-004 [예외] 요청만으로 판정하는 400(종류 조합·track 필수/금지·STUDY planned_sessions 누락)은 없는 반기여도 "
                + "404보다 먼저 나고, 기간을 읽어야 판정하는 400(다른 반기 기간·학기 멘멘)은 반기 404·409 뒤에 난다")
        void requestOnlyBadRequestBeforeNotFound() {
            Long missing = 999_999L;
            List<GroupCreateRequest> bad = List.of(
                    request(GroupType.ADV_TEAM, StudyKind.GENERAL, null, Track.ENGINEERING, "a", null, 1L, 1L),
                    request(GroupType.STUDY, null, 1L, null, "b", 12, 1L, 1L, 2L),
                    request(GroupType.ADV_TEAM, null, 1L, Track.ENGINEERING, "c", null, 1L, 1L),
                    request(GroupType.ADV_TEAM, null, null, Track.ENGINEERING, "d", 7, 1L, 1L),
                    request(GroupType.ADV_TEAM, null, null, null, "e", null, 1L, 1L),
                    request(GroupType.STUDY, StudyKind.MENMEN, 1L, null, "f", 7, 1L, 1L, 2L),
                    request(GroupType.STUDY, StudyKind.GENERAL, 1L, Track.ANALYSIS, "g", 12, 1L, 1L, 2L),
                    request(GroupType.STUDY, StudyKind.GENERAL, 1L, null, "h", null, 1L, 1L, 2L),
                    request(GroupType.STUDY, StudyKind.GENERAL, null, null, "i", 12, 1L, 1L, 2L));

            for (GroupCreateRequest request : bad) {
                assertError(() -> service.create(missing, request), ErrorCode.INVALID_INPUT_VALUE);
            }
            assertError(() -> service.create(missing, adv("ADV", 1L)), ErrorCode.SEASON_NOT_FOUND);

            assertError(() -> service.create(missing, request(GroupType.STUDY, StudyKind.GENERAL, vacation(), null,
                    "다른 반기 기간", 12, 1L, 1L, 2L)), ErrorCode.SEASON_NOT_FOUND);
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            assertError(() -> service.create(archived.getId(), request(GroupType.STUDY, StudyKind.MENMEN, semester(),
                    Track.ENGINEERING, "학기 멘멘", 10, 1L, 1L, 2L)), ErrorCode.SEASON_ARCHIVED);
        }

        @Test
        @DisplayName("TC-005 [예외] 학기 기간 멘멘 → 400 INVALID_INPUT_VALUE")
        void semesterMenmen() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment member = enroll("이서연", Track.ENGINEERING);

            assertError(() -> service.create(season.getId(), request(GroupType.STUDY, StudyKind.MENMEN, semester(),
                    Track.ENGINEERING, "멘멘", 10, leader.getId(), leader.getId(), member.getId())),
                    ErrorCode.INVALID_INPUT_VALUE);
        }

        @Test
        @DisplayName("TC-006 [예외] 멘멘 구성원의 본래·병행 부문이 모두 그룹 부문과 다르면 400 MEMBER_TRACK_MISMATCH, 병행 부문이 "
                + "같으면 허용. 그룹장도 구성원이라 같은 검사를 받는다")
        void menmenTrack() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment other = enroll("이서연", Track.ANALYSIS);
            MemberEnrollment parallel = enroll(season, "정하늘", Track.ANALYSIS, Member.Status.ACTIVE,
                    Track.ENGINEERING);

            assertError(() -> service.create(season.getId(),
                    menmen("멘멘 A", Track.ENGINEERING, leader.getId(), other.getId())), ErrorCode.MEMBER_TRACK_MISMATCH);
            assertError(() -> service.create(season.getId(),
                    menmen("멘멘 A", Track.ENGINEERING, other.getId(), leader.getId())), ErrorCode.MEMBER_TRACK_MISMATCH);
            assertThat(service.create(season.getId(), menmen("멘멘 B", Track.ENGINEERING, leader.getId(),
                    parallel.getId())).memberCount()).isEqualTo(2);
        }

        @Test
        @DisplayName("TC-007 [예외] planned_sessions가 기간 하한(방학 7·학기 10) 미만이거나 상한 100을 넘으면 400, 하한과 상한이면 "
                + "통과")
        void plannedSessionsRange() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment member = enroll("이서연", Track.ENGINEERING);
            Long l = leader.getId();
            Long m = member.getId();

            assertError(() -> service.create(season.getId(), request(GroupType.STUDY, StudyKind.GENERAL, vacation(),
                    null, "방학", 6, l, l, m)), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.create(season.getId(), request(GroupType.STUDY, StudyKind.GENERAL, semester(),
                    null, "학기", 9, l, l, m)), ErrorCode.INVALID_INPUT_VALUE);
            assertThat(service.create(season.getId(), request(GroupType.STUDY, StudyKind.GENERAL, vacation(), null,
                    "방학", 7, l, l, m)).plannedSessions()).isEqualTo(7);
            assertThat(service.create(season.getId(), request(GroupType.STUDY, StudyKind.GENERAL, semester(), null,
                    "학기", 10, l, l, m)).plannedSessions()).isEqualTo(10);
            assertError(() -> service.create(season.getId(), request(GroupType.STUDY, StudyKind.GENERAL, vacation(),
                    null, "상한", 101, l, l, m)), ErrorCode.INVALID_INPUT_VALUE);
            assertThat(service.create(season.getId(), request(GroupType.STUDY, StudyKind.GENERAL, vacation(), null,
                    "상한", 100, l, l, m)).plannedSessions()).isEqualTo(100);
        }

        @Test
        @DisplayName("TC-008 [예외] 스터디 구성원이 [그룹장]만이면 반기 조회 전에 400, [그룹장, 1명]은 허용. 인원은 "
                + "member_enrollment_ids의 서로 다른 등록 수로만 센다")
        void studyHeadcount() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment member = enroll("이서연", Track.ENGINEERING);
            Long l = leader.getId();

            for (StudyKind kind : StudyKind.values()) {
                Track track = kind == StudyKind.MENMEN ? Track.ENGINEERING : null;
                assertError(() -> service.create(999_999L, request(GroupType.STUDY, kind, vacation(), track, "혼자", 7,
                        l, l)), ErrorCode.INVALID_INPUT_VALUE);
            }
            assertThat(service.create(season.getId(), general("둘", l, member.getId())).memberCount())
                    .isEqualTo(2);
        }

        @Test
        @DisplayName("TC-009 [예외] 그룹장 회원이 탈퇴 → 409 MEMBER_WITHDRAWN")
        void leaderWithdrawn() {
            MemberEnrollment leader = enroll(season, "박지훈", Track.ENGINEERING, Member.Status.WITHDRAWN, null);

            assertError(() -> service.create(season.getId(), adv("ADV 1팀", leader.getId())),
                    ErrorCode.MEMBER_WITHDRAWN);
        }

        @Test
        @DisplayName("TC-010 [예외] 그룹장 회원이 제명 → 409 MEMBER_EXPELLED. 수료 회원은 그룹장이 될 수 있다")
        void leaderExpelled() {
            MemberEnrollment expelled = enroll(season, "박지훈", Track.ENGINEERING, Member.Status.EXPELLED, null);
            MemberEnrollment completed = enroll(season, "최유진", Track.ENGINEERING, Member.Status.COMPLETED, null);

            assertError(() -> service.create(season.getId(), adv("ADV 1팀", expelled.getId())),
                    ErrorCode.MEMBER_EXPELLED);
            assertThat(service.create(season.getId(), adv("ADV 2팀", completed.getId())).leader().enrollmentId())
                    .isEqualTo(completed.getId());
        }

        @Test
        @DisplayName("TC-011 [예외] 다른 반기 등록 → 400 ENROLLMENT_SEASON_MISMATCH, 취소한 등록·없는 등록 → 404 ENROLLMENT_NOT_FOUND")
        void enrollmentChecks() {
            ActivitySeason other = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment otherSeason = enroll(other, "이서연", Track.ENGINEERING, Member.Status.ACTIVE, null);
            MemberEnrollment cancelled = enroll("정하늘", Track.ENGINEERING);
            fx.cancel(cancelled);

            assertError(() -> service.create(season.getId(), adv("ADV 1팀", leader.getId(), otherSeason.getId())),
                    ErrorCode.ENROLLMENT_SEASON_MISMATCH);
            assertError(() -> service.create(season.getId(), adv("ADV 1팀", otherSeason.getId())),
                    ErrorCode.ENROLLMENT_SEASON_MISMATCH);
            assertError(() -> service.create(season.getId(), adv("ADV 1팀", leader.getId(), cancelled.getId())),
                    ErrorCode.ENROLLMENT_NOT_FOUND);
            assertError(() -> service.create(season.getId(), adv("ADV 1팀", cancelled.getId())),
                    ErrorCode.ENROLLMENT_NOT_FOUND);
            assertError(() -> service.create(season.getId(), adv("ADV 1팀", leader.getId(), 999_999L)),
                    ErrorCode.ENROLLMENT_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-012 [예외] 같은 반기·종류·기간에 같은 이름의 살아 있는 그룹 → 409 DUPLICATE_GROUP_NAME, 삭제한 그룹 이름은 다시 쓴다")
        void duplicateName() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment other = enroll("이서연", Track.ENGINEERING);
            Long first = service.create(season.getId(), adv("ADV 1팀", leader.getId())).id();

            assertError(() -> service.create(season.getId(), adv("ADV 1팀", other.getId())),
                    ErrorCode.DUPLICATE_GROUP_NAME);
            delete(first);
            assertThat(service.create(season.getId(), adv("ADV 1팀", leader.getId())).name()).isEqualTo("ADV 1팀");
        }

        @Test
        @DisplayName("TC-013 [예외] 같은 반기 다른 ADV 팀·멘멘 소속 → 409 DUPLICATE_GROUP_MEMBERSHIP(메시지에 이름). 삭제한 그룹 소속은 "
                + "무시하고, 일반 스터디는 여러 소속을 허용하며, 일반 스터디 소속은 멘멘을 막지 않고 그 반대도 같다")
        void duplicateMembership() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment member = fx.enroll(fx.member("김민수", "98", 28, Track.ENGINEERING, Member.Status.ACTIVE),
                    season, SeasonRole.ADV, null);
            MemberEnrollment later = enroll("최유진", Track.ENGINEERING);
            MemberEnrollment leader3 = enroll("정하늘", Track.ENGINEERING);
            MemberEnrollment leader2 = enroll("한지민", Track.ENGINEERING);
            Long first = service.create(season.getId(), adv("ADV 1팀", leader.getId(), member.getId())).id();
            service.create(season.getId(), adv("ADV 3팀", leader3.getId(), later.getId()));

            assertThatThrownBy(() -> service.create(season.getId(),
                    adv("ADV 2팀", leader2.getId(), later.getId(), member.getId())))
                    .isInstanceOf(CustomException.class)
                    .satisfies(e -> {
                        assertThat(((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
                        assertThat(e.getMessage()).isEqualTo("김민수98 회원은 이미 같은 종류의 다른 그룹에 속해 있습니다.");
                    });
            // 그룹장도 구성원이라 다른 ADV 팀의 그룹장은 같은 검사에 걸린다.
            assertError(() -> service.create(season.getId(), adv("ADV 2팀", leader.getId())),
                    ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
            service.create(season.getId(), general("스터디 A", leader.getId(), member.getId()));
            assertThat(service.create(season.getId(), general("스터디 B", leader.getId(), member.getId())).memberCount())
                    .isEqualTo(2);
            delete(first);
            assertThat(service.create(season.getId(), adv("ADV 2팀", leader2.getId(), member.getId())).memberCount())
                    .isEqualTo(2);

            // 멘멘: 일반 스터디 소속(스터디 A·B)은 멘멘 생성을 막지 않고, 다른 멘멘 소속은 막는다.
            service.create(season.getId(), menmen("멘멘 A", Track.ENGINEERING, leader.getId(), member.getId()));
            assertError(() -> service.create(season.getId(),
                    menmen("멘멘 B", Track.ENGINEERING, later.getId(), member.getId())),
                    ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
            assertThat(service.create(season.getId(), general("스터디 C", leader.getId(), member.getId())).memberCount())
                    .isEqualTo(2);
        }

        @Test
        @DisplayName("TC-031 ADV 병행 회원은 다른 부문 팀에 속해 있어도 병행 부문 팀의 구성원·그룹장으로 만들 수 있다. [예외] 같은 부문 팀, "
                + "병행을 포기한 등록은 409 DUPLICATE_GROUP_MEMBERSHIP이고 메시지는 걸린 회원 가운데 등록 id가 가장 작은 회원이다")
        void secondAdvTeamOfParallelMember() {
            MemberEnrollment leader = enroll(season, "박지훈", Track.ENGINEERING, Member.Status.ACTIVE, Track.ANALYSIS);
            MemberEnrollment quit = enroll(season, "정하늘", Track.ENGINEERING, Member.Status.ACTIVE, Track.ANALYSIS);
            MemberEnrollment member = enroll(season, "김민수", Track.ENGINEERING, Member.Status.ACTIVE, Track.ANALYSIS);
            fx.quitParallel(quit, LocalDate.of(2026, 9, 14), MemberEnrollment.ParallelQuitType.GIVE_UP);
            service.create(season.getId(), adv("ADV 1팀", leader.getId(), member.getId(), quit.getId()));

            assertDuplicate(request(GroupType.ADV_TEAM, null, null, Track.ANALYSIS, "ADV 1팀", null, member.getId(),
                    member.getId(), quit.getId()), "정하늘");
            assertDuplicate(adv("ADV 2팀", member.getId(), leader.getId()), "박지훈");
            assertThat(service.create(season.getId(), request(GroupType.ADV_TEAM, null, null, Track.ANALYSIS, "ADV 1팀",
                    null, leader.getId(), leader.getId(), member.getId())).memberCount()).isEqualTo(2);
        }

        private void assertDuplicate(GroupCreateRequest request, String name) {
            assertThatThrownBy(() -> service.create(season.getId(), request))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
                        assertThat(e.getMessage()).isEqualTo(name + " 회원은 이미 같은 종류의 다른 그룹에 속해 있습니다.");
                    });
        }

        @Test
        @DisplayName("TC-014 준비(DRAFT) 반기에도 그룹을 만들 수 있다")
        void draftSeason() {
            ActivitySeason draft = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            MemberEnrollment leader = enroll(draft, "박지훈", Track.ENGINEERING, Member.Status.ACTIVE, null);

            assertThat(service.create(draft.getId(), adv("ADV 1팀", leader.getId())).seasonId()).isEqualTo(draft.getId());
        }

        @Test
        @DisplayName("TC-015 [예외] 반기가 없으면 404 SEASON_NOT_FOUND")
        void seasonNotFound() {
            assertError(() -> service.create(999_999L, adv("ADV 1팀", 1L)), ErrorCode.SEASON_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-025 [예외] 그룹장이 member_enrollment_ids에 없으면 종류와 관계없이 반기 조회 전에 400 INVALID_INPUT_VALUE. "
                + "구성원 목록 생략·[]도 같다")
        void leaderNotInMembers() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment a = enroll("이서연", Track.ENGINEERING);
            MemberEnrollment b = enroll("정하늘", Track.ENGINEERING);
            Long l = leader.getId();
            GroupCreateRequest omitted = request(GroupType.ADV_TEAM, null, null, Track.ENGINEERING, "생략", null, l);
            ReflectionTestUtils.setField(omitted, "memberEnrollmentIds", null);

            List<GroupCreateRequest> bad = List.of(
                    request(GroupType.ADV_TEAM, null, null, Track.ENGINEERING, "ADV", null, l, a.getId()),
                    request(GroupType.ADV_TEAM, null, null, Track.ENGINEERING, "빈 목록", null, l),
                    omitted,
                    request(GroupType.STUDY, StudyKind.GENERAL, vacation(), null, "일반", 12, l, a.getId(), b.getId()),
                    request(GroupType.STUDY, StudyKind.MENMEN, vacation(), Track.ENGINEERING, "멘멘", 7, l, a.getId(),
                            b.getId()));
            for (GroupCreateRequest request : bad) {
                assertError(() -> service.create(999_999L, request), ErrorCode.INVALID_INPUT_VALUE);
                assertError(() -> service.create(season.getId(), request), ErrorCode.INVALID_INPUT_VALUE);
            }
            assertThat(((Number) em.getEntityManager().createNativeQuery("SELECT COUNT(*) FROM activity_group")
                    .getSingleResult()).intValue()).isZero();
        }

        @Test
        @DisplayName("TC-026 ADV 팀은 구성원이 [그룹장]만이어도 만들 수 있고, 그룹장이 구성원 목록과 소속 행에 들어간다")
        void advLeaderOnly() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);

            GroupDetailResponse created = service.create(season.getId(), request(GroupType.ADV_TEAM, null, null,
                    Track.ENGINEERING, "ADV 1팀", null, leader.getId(), leader.getId()));

            assertThat(created.leader().enrollmentId()).isEqualTo(leader.getId());
            assertThat(created.memberCount()).isEqualTo(1);
            assertThat(created.members()).extracting(GroupDetailResponse.Member::enrollmentId)
                    .containsExactly(leader.getId());
            assertThat(count("group_membership", created.id())).isEqualTo(1);
            assertThat(queryService.getGroups(season.getId(), new GroupQueryService.Filter(null, null, null)))
                    .singleElement().satisfies(g -> assertThat(g.memberCount()).isEqualTo(1));
        }

        @Test
        @DisplayName("TC-030 [예외] 배정 자격: 멘멘에 menmen_joined=false 등록, ADV 팀에 season_role이 ADV가 아닌 등록(BASE·"
                + "COMPLETED)이 있으면 그룹장이어도 400 INVALID_INPUT_VALUE(멘멘 부문 불일치보다 먼저). 일반 스터디는 막지 않는다")
        void assignable() {
            MemberEnrollment adv = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment base = fx.enroll(fx.member("김민수", null, 28, Track.ENGINEERING, Member.Status.ACTIVE),
                    season, SeasonRole.BASE, null);
            MemberEnrollment completed = fx.enroll(fx.member("최유진", null, 25, Track.ENGINEERING,
                    Member.Status.ACTIVE), season, SeasonRole.COMPLETED, null);
            MemberEnrollment notJoined = notJoined("이서연", Track.ENGINEERING);
            MemberEnrollment notJoinedOther = notJoined("정하늘", Track.ANALYSIS);
            Long s = season.getId();

            assertError(() -> service.create(s, adv("ADV 1팀", adv.getId(), base.getId())),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.create(s, adv("ADV 1팀", adv.getId(), completed.getId())),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.create(s, adv("ADV 1팀", base.getId(), adv.getId())),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.create(s, adv("ADV 1팀", completed.getId())), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.create(s, menmen("멘멘", Track.ENGINEERING, adv.getId(), notJoined.getId())),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.create(s, menmen("멘멘", Track.ENGINEERING, notJoined.getId(), adv.getId())),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.create(s, menmen("멘멘", Track.ENGINEERING, adv.getId(),
                    notJoinedOther.getId())), ErrorCode.INVALID_INPUT_VALUE);
            assertThat(((Number) em.getEntityManager().createNativeQuery("SELECT COUNT(*) FROM activity_group")
                    .getSingleResult()).intValue()).isZero();

            assertThat(service.create(s, general("스터디 A", base.getId(), completed.getId(), notJoined.getId()))
                    .memberCount()).isEqualTo(3);
            assertThat(service.create(s, menmen("멘멘", Track.ENGINEERING, adv.getId(), base.getId())).memberCount())
                    .isEqualTo(2);
            assertThat(service.create(s, adv("ADV 1팀", adv.getId())).memberCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("TC-029 [예외] ADV 팀·멘멘의 track=ALL → 반기 조회 전에 400 INVALID_INPUT_VALUE(DB CHECK 위반 500이 아님)")
        void trackAll() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment member = enroll("이서연", Track.ENGINEERING);
            Long l = leader.getId();

            List<GroupCreateRequest> bad = List.of(
                    request(GroupType.ADV_TEAM, null, null, Track.ALL, "ADV", null, l, l),
                    request(GroupType.STUDY, StudyKind.MENMEN, vacation(), Track.ALL, "멘멘", 7, l, l, member.getId()));
            for (GroupCreateRequest request : bad) {
                assertError(() -> service.create(999_999L, request), ErrorCode.INVALID_INPUT_VALUE);
                assertError(() -> service.create(season.getId(), request), ErrorCode.INVALID_INPUT_VALUE);
            }
            assertThat(((Number) em.getEntityManager().createNativeQuery("SELECT COUNT(*) FROM activity_group")
                    .getSingleResult()).intValue()).isZero();
        }

        @Test
        @DisplayName("TC-027 [예외] 이름 중복은 같은 반기·종류·기간·부문 안에서만 본다. 다른 부문 멘멘·ADV 팀은 같은 이름을 쓰고, "
                + "같은 부문은 409 DUPLICATE_GROUP_NAME, 부문 없는 일반 스터디끼리도 409")
        void duplicateNameByTrack() {
            MemberEnrollment analysisLeader = enroll("박지훈", Track.ANALYSIS);
            MemberEnrollment analysisMember = enroll("이서연", Track.ANALYSIS);
            MemberEnrollment engLeader = enroll("정하늘", Track.ENGINEERING);
            MemberEnrollment engMember = enroll("최유진", Track.ENGINEERING);
            MemberEnrollment engOther = enroll("한지민", Track.ENGINEERING);
            MemberEnrollment engOther2 = enroll("김민수", Track.ENGINEERING);

            service.create(season.getId(), menmen("1조", Track.ANALYSIS, analysisLeader.getId(),
                    analysisMember.getId()));
            assertThat(service.create(season.getId(), menmen("1조", Track.ENGINEERING, engLeader.getId(),
                    engMember.getId())).track()).isEqualTo(Track.ENGINEERING);
            assertError(() -> service.create(season.getId(), menmen("1조", Track.ENGINEERING, engOther.getId(),
                    engOther2.getId())), ErrorCode.DUPLICATE_GROUP_NAME);
            em.clear(); // 제약 위반으로 끝난 요청이 남긴 영속성 컨텍스트. 실제 요청은 롤백돼 남지 않는다.

            service.create(season.getId(), request(GroupType.ADV_TEAM, null, null, Track.ANALYSIS, "1팀", null,
                    analysisLeader.getId(), analysisLeader.getId()));
            assertThat(service.create(season.getId(), adv("1팀", engLeader.getId())).track())
                    .isEqualTo(Track.ENGINEERING);
            assertError(() -> service.create(season.getId(), adv("1팀", engOther.getId())),
                    ErrorCode.DUPLICATE_GROUP_NAME);
            em.clear();

            service.create(season.getId(), general("스터디", engLeader.getId(), engMember.getId()));
            assertError(() -> service.create(season.getId(), general("스터디", engOther.getId(), engOther2.getId())),
                    ErrorCode.DUPLICATE_GROUP_NAME);
        }
    }

    @Nested
    @DisplayName("ATT-27 그룹 수정")
    class Update {

        @Test
        @DisplayName("TC-001 이름·부문을 바꾸면 응답은 수정 뒤 상세이고 version이 1 오른다")
        void update() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            fx.assignLeader(adv, enroll("박지훈", Track.ENGINEERING));

            GroupDetailResponse response = service.update(adv.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("name", "ADV 새팀", "track", Track.ANALYSIS)));

            assertThat(response.name()).isEqualTo("ADV 새팀");
            assertThat(response.track()).isEqualTo(Track.ANALYSIS);
            assertThat(response.version()).isEqualTo(1L);
            assertThat(response.leader().name()).isEqualTo("박지훈");
            assertThat(reload(adv).getName()).isEqualTo("ADV 새팀");
        }

        @Test
        @DisplayName("TC-002 [예외] 종료(ARCHIVED) 반기의 그룹 → 409 SEASON_ARCHIVED(version 409보다 먼저)")
        void archived() {
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            ActivityGroup adv = fx.advTeam(archived, "ADV 1팀");

            assertError(() -> service.update(adv.getId(), GroupCommandServiceTest.update(0L, Map.of("name", "새 이름"))),
                    ErrorCode.SEASON_ARCHIVED);
            assertError(() -> service.update(adv.getId(), GroupCommandServiceTest.update(5L, Map.of("name", "새 이름"))),
                    ErrorCode.SEASON_ARCHIVED);
        }

        @Test
        @DisplayName("TC-003 생략한 필드는 유지한다: 이름만 보내면 부문은 그대로, 부문만 보내면 이름은 그대로. 바뀐 값이 없어도 "
                + "version은 1 오른다")
        void omittedFieldsKept() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            fx.assignLeader(adv, enroll("박지훈", Track.ENGINEERING));

            GroupDetailResponse renamed = service.update(adv.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("name", "ADV 새팀")));
            GroupDetailResponse moved = service.update(adv.getId(),
                    GroupCommandServiceTest.update(1L, Map.of("track", Track.VISUALIZATION)));

            assertThat(renamed.track()).isEqualTo(Track.ENGINEERING);
            assertThat(moved.name()).isEqualTo("ADV 새팀");
            assertThat(moved.track()).isEqualTo(Track.VISUALIZATION);
            assertThat(moved.version()).isEqualTo(2L);

            GroupDetailResponse unchanged = service.update(adv.getId(), GroupCommandServiceTest.update(2L, Map.of()));
            GroupDetailResponse same = service.update(adv.getId(),
                    GroupCommandServiceTest.update(3L, Map.of("name", "ADV 새팀", "track", Track.VISUALIZATION)));
            assertThat(unchanged.version()).isEqualTo(3L);
            assertThat(same.version()).isEqualTo(4L);
            assertThat(reload(adv).getVersion()).isEqualTo(4L);
        }

        @Test
        @DisplayName("TC-004 [예외] 일반 스터디에 track → 400, ADV 팀 track·name에 null → 400(null은 요청만으로 판정해 없는 그룹 "
                + "404보다 먼저)")
        void invalidTrack() {
            ActivityGroup study = fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "스터디");
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            GroupUpdateRequest nullTrack = GroupCommandServiceTest.update(0L, Map.of());
            ReflectionTestUtils.setField(nullTrack, "track", JsonNullable.of(null));
            GroupUpdateRequest nullName = GroupCommandServiceTest.update(0L, Map.of());
            ReflectionTestUtils.setField(nullName, "name", JsonNullable.of(null));

            assertError(() -> service.update(study.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("track", Track.ANALYSIS))), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.update(adv.getId(), nullTrack), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.update(adv.getId(), nullName), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.update(999_999L, nullTrack), ErrorCode.INVALID_INPUT_VALUE);
        }

        @Test
        @DisplayName("TC-005 [예외] 그룹 출석부에 공식 출결이 있으면 부문 변경은 409 GROUP_IN_USE(같은 이름 충돌보다 먼저), "
                + "이름만 바꾸거나 같은 부문을 보내면 허용")
        void trackInUse() {
            // 이름 중복은 부문 안에서만 보므로, 바꾸려는 부문(분석)에 같은 이름 그룹을 둔다.
            ActivityGroup analysis = fx.advTeam(season, "ADV 2팀");
            em.getEntityManager().createNativeQuery("UPDATE activity_group SET track = 'ANALYSIS' WHERE id = :id")
                    .setParameter("id", analysis.getId()).executeUpdate();
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            fx.assignLeader(adv, leader);
            officialRecord(adv, leader);

            assertError(() -> service.update(adv.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("track", Track.ANALYSIS))), ErrorCode.GROUP_IN_USE);
            assertError(() -> service.update(adv.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("name", "ADV 2팀", "track", Track.ANALYSIS))),
                    ErrorCode.GROUP_IN_USE);
            GroupDetailResponse renamed = service.update(adv.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("name", "ADV 새팀", "track", Track.ENGINEERING)));
            assertThat(renamed.name()).isEqualTo("ADV 새팀");
        }

        @Test
        @DisplayName("TC-006 [예외] 같은 반기·종류·기간·부문의 다른 살아 있는 그룹 이름 → 409 DUPLICATE_GROUP_NAME")
        void duplicateName() {
            fx.advTeam(season, "ADV 1팀");
            ActivityGroup second = fx.advTeam(season, "ADV 2팀");

            assertError(() -> service.update(second.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("name", "ADV 1팀"))), ErrorCode.DUPLICATE_GROUP_NAME);
        }

        @Test
        @DisplayName("TC-007 [예외] 요청 version이 현재 값과 다르면 409 OPTIMISTIC_LOCK_CONFLICT(일반 스터디 track 400보다 먼저)")
        void staleVersion() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            ActivityGroup study = fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "스터디");

            assertError(() -> service.update(adv.getId(), GroupCommandServiceTest.update(1L, Map.of("name", "새 이름"))),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            assertError(() -> service.update(study.getId(),
                    GroupCommandServiceTest.update(1L, Map.of("track", Track.ANALYSIS))),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }

        @Test
        @DisplayName("TC-008 [예외] 없는 그룹·삭제한 그룹, 반기 잠금을 기다리는 동안 반기가 지워진 그룹 → 404 GROUP_NOT_FOUND")
        void notFound() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");
            ActivityGroup other = fx.advTeam(season, "ADV 2팀");
            delete(adv.getId());

            for (Long id : List.of(999_999L, adv.getId())) {
                assertError(() -> service.update(id, GroupCommandServiceTest.update(0L, Map.of("name", "새 이름"))),
                        ErrorCode.GROUP_NOT_FOUND);
            }
            // 반기 삭제(ATT-83)가 먼저 커밋한 경우: 반기 잠금 읽기가 반기를 찾지 못한다.
            doThrow(new CustomException(ErrorCode.SEASON_NOT_FOUND)).when(seasonWriteGuard).lockForWrite(season.getId());
            assertError(() -> service.update(other.getId(), GroupCommandServiceTest.update(0L, Map.of("name", "새 이름"))),
                    ErrorCode.GROUP_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-009 멘멘 부문을 바꾸면 새 부문과 맞지 않는 기존 구성원이 있어도 허용한다")
        void menmenTrackChangeKeepsMembers() {
            MemberEnrollment leader = enroll("박지훈", Track.ANALYSIS);
            MemberEnrollment member = enroll("이서연", Track.ANALYSIS);
            Long id = service.create(season.getId(), menmen("멘멘 A", Track.ANALYSIS, leader.getId(), member.getId()))
                    .id();

            GroupDetailResponse moved = service.update(id,
                    GroupCommandServiceTest.update(0L, Map.of("track", Track.ENGINEERING)));

            assertThat(moved.track()).isEqualTo(Track.ENGINEERING);
            assertThat(moved.members()).extracting(GroupDetailResponse.Member::enrollmentId)
                    .containsExactly(leader.getId(), member.getId());
        }

        @Test
        @DisplayName("TC-017 [예외] track=ALL → 400 INVALID_INPUT_VALUE(없는 그룹 404·version 409보다 먼저). 그룹은 그대로다")
        void trackAll() {
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");

            assertError(() -> service.update(adv.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("track", Track.ALL))), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.update(adv.getId(),
                    GroupCommandServiceTest.update(5L, Map.of("track", Track.ALL))), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.update(999_999L,
                    GroupCommandServiceTest.update(0L, Map.of("track", Track.ALL))), ErrorCode.INVALID_INPUT_VALUE);

            ActivityGroup reloaded = reload(adv);
            assertThat(reloaded.getTrack()).isEqualTo(Track.ENGINEERING);
            assertThat(reloaded.getVersion()).isZero();
        }

        @Test
        @DisplayName("TC-016 [예외] 이름·부문을 바꿀 때도 이름 중복은 같은 부문 안에서만 본다. 다른 부문의 같은 이름으로는 바꿀 수 "
                + "있고, 같은 이름 그룹이 있는 부문으로 옮기거나 같은 부문에서 그 이름으로 바꾸면 409 DUPLICATE_GROUP_NAME")
        void duplicateNameByTrack() {
            fx.advTeam(season, "1팀");
            ActivityGroup second = fx.advTeam(season, "2팀");
            ActivityGroup third = fx.advTeam(season, "3팀");

            GroupDetailResponse moved = service.update(second.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("name", "1팀", "track", Track.ANALYSIS)));
            assertThat(moved.name()).isEqualTo("1팀");
            assertThat(moved.track()).isEqualTo(Track.ANALYSIS);

            assertError(() -> service.update(second.getId(),
                    GroupCommandServiceTest.update(1L, Map.of("track", Track.ENGINEERING))),
                    ErrorCode.DUPLICATE_GROUP_NAME);
            em.clear(); // 제약 위반으로 끝난 요청이 남긴 영속성 컨텍스트. 실제 요청은 롤백돼 남지 않는다.
            assertError(() -> service.update(third.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("name", "1팀"))), ErrorCode.DUPLICATE_GROUP_NAME);
        }

        @Test
        @DisplayName("TC-018 [예외] 공식 출결 없이 제출만 있어도(승인 대기·승인) 부문 변경은 409 GROUP_IN_USE, 이름 변경은 허용")
        void trackInUseBySubmission() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            for (AttendanceSubmission.Status status : AttendanceSubmission.Status.values()) {
                ActivityGroup adv = fx.advTeam(season, "ADV " + status);
                fx.assignLeader(adv, leader);
                fx.advSubmission(adv, schedule.week(1), status, leader);

                assertError(() -> service.update(adv.getId(),
                        GroupCommandServiceTest.update(0L, Map.of("track", Track.ANALYSIS))), ErrorCode.GROUP_IN_USE);
                assertThat(service.update(adv.getId(),
                        GroupCommandServiceTest.update(0L, Map.of("name", "새 " + status))).name())
                        .isEqualTo("새 " + status);
            }
        }

        @Test
        @DisplayName("TC-019 [예외] ADV 팀 부문을 바꾸면 구성원이 배정 규칙에 맞지 않게 될 때 409 DUPLICATE_GROUP_MEMBERSHIP: 병행 "
                + "회원의 두 팀이 둘 다 병행 부문이 되거나 둘 다 아니게 됨, 병행을 포기한 회원의 팀이 병행 부문이 됨. 규칙에 맞는 부문 "
                + "변경과 이름 변경은 된다. 삭제한 팀은 세지 않는다")
        void advTrackChangeKeepsTwoTeamRule() {
            String message = "이서연 회원은 이미 같은 종류의 다른 그룹에 속해 있습니다.";
            ActivityGroup own = fx.advTeam(season, "ADV 1팀", Track.ENGINEERING);
            ActivityGroup parallelTeam = fx.advTeam(season, "ADV 2팀", Track.ANALYSIS);
            MemberEnrollment member = enroll(season, "이서연", Track.ENGINEERING, Member.Status.ACTIVE, Track.ANALYSIS);
            fx.addMember(own, member);
            fx.addMember(parallelTeam, member);

            assertError(() -> service.update(own.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("track", Track.ANALYSIS))),
                    ErrorCode.DUPLICATE_GROUP_MEMBERSHIP, message);
            assertError(() -> service.update(parallelTeam.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("track", Track.VISUALIZATION))),
                    ErrorCode.DUPLICATE_GROUP_MEMBERSHIP, message);
            assertThat(service.update(own.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("track", Track.VISUALIZATION))).track())
                    .isEqualTo(Track.VISUALIZATION);
            assertThat(service.update(parallelTeam.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("name", "ADV 새팀"))).name()).isEqualTo("ADV 새팀");
            assertThat(reload(own).getTrack()).isEqualTo(Track.VISUALIZATION);
            assertThat(reload(parallelTeam).getTrack()).isEqualTo(Track.ANALYSIS);

            ActivityGroup single = fx.advTeam(season, "ADV 3팀", Track.ENGINEERING);
            MemberEnrollment quit = enroll(season, "이서연", Track.ENGINEERING, Member.Status.ACTIVE, Track.ANALYSIS);
            fx.addMember(single, quit);
            fx.quitParallel(quit, LocalDate.of(2026, 7, 20), MemberEnrollment.ParallelQuitType.GIVE_UP);
            assertError(() -> service.update(single.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("track", Track.ANALYSIS))),
                    ErrorCode.DUPLICATE_GROUP_MEMBERSHIP, message);

            markDeleted(parallelTeam);
            assertThat(service.update(own.getId(),
                    GroupCommandServiceTest.update(1L, Map.of("track", Track.ANALYSIS))).track())
                    .isEqualTo(Track.ANALYSIS);
        }
    }

    @Nested
    @DisplayName("ATT-28 그룹 삭제")
    class Delete {

        private Admin leaderAdmin;
        private MemberEnrollment leader;

        private ActivityGroup advWithLeader(String name) {
            ActivityGroup adv = fx.advTeam(season, name);
            fx.assignLeader(adv, leader);
            return adv;
        }

        @BeforeEach
        void leader() {
            Member member = fx.member("박지훈", null, 27, Track.ENGINEERING, Member.Status.ACTIVE);
            leaderAdmin = fx.admin(member);
            leader = fx.enroll(member, season, SeasonRole.ADV, null);
        }

        @Test
        @DisplayName("TC-001 ADV 팀을 삭제하면 행은 남고 deleted_at이 채워지며 version이 오른다")
        void delete() {
            ActivityGroup adv = advWithLeader("ADV 1팀");

            service.delete(adv.getId(), 0L);

            ActivityGroup deleted = reload(adv);
            assertThat(deleted.getDeletedAt()).isNotNull();
            assertThat(deleted.getVersion()).isEqualTo(1L);
        }

        @Test
        @DisplayName("TC-002 [예외] 종료(ARCHIVED) 반기의 그룹 → 409 SEASON_ARCHIVED(version 409보다 먼저)")
        void archived() {
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            ActivityGroup adv = fx.advTeam(archived, "ADV 1팀");

            assertError(() -> service.delete(adv.getId(), 0L), ErrorCode.SEASON_ARCHIVED);
            assertError(() -> service.delete(adv.getId(), 5L), ErrorCode.SEASON_ARCHIVED);
        }

        @Test
        @DisplayName("TC-003 [예외] 요청 version이 현재 값과 다르면 409 OPTIMISTIC_LOCK_CONFLICT(공식 출결 GROUP_IN_USE보다 먼저)")
        void staleVersion() {
            ActivityGroup adv = advWithLeader("ADV 1팀");
            officialRecord(adv, leader);

            assertError(() -> service.delete(adv.getId(), 1L), ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }

        @Test
        @DisplayName("TC-004 [예외] 그룹 출석부에 공식 출결이 있으면 409 GROUP_IN_USE(삭제 문구)")
        void inUse() {
            ActivityGroup adv = advWithLeader("ADV 1팀");
            officialRecord(adv, leader);

            assertThatThrownBy(() -> service.delete(adv.getId(), 0L))
                    .isInstanceOf(CustomException.class)
                    .satisfies(e -> {
                        assertThat(((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.GROUP_IN_USE);
                        assertThat(e.getMessage()).isEqualTo("이미 출결이 있어 삭제할 수 없습니다.");
                    });
        }

        @Test
        @DisplayName("TC-019 [예외] 스터디 회차 출석부에 공식 출결이 있으면 삭제와 멘멘 부문 변경이 409 GROUP_IN_USE. 회차만 있고 기록이 "
                + "없으면 삭제할 수 있다")
        void studyInUse() {
            ActivityGroup menmen = fx.menmen(schedule.period(SeasonPeriod.Type.VACATION), "멘멘 1조", Track.ANALYSIS);
            fx.assignLeader(menmen, leader);
            StudyRound round = fx.studyRound(menmen, 1, LocalDate.of(2026, 7, 9));
            fx.studyRecord(menmen, round, StudyRow.CHINBA, leader, AttendanceRecord.Status.PRESENT);
            ActivityGroup empty = fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "SQL 스터디");
            fx.assignLeader(empty, leader);
            fx.studyRound(empty, 1, LocalDate.of(2026, 7, 9));

            assertError(() -> service.delete(menmen.getId(), 0L), ErrorCode.GROUP_IN_USE);
            assertError(() -> service.update(menmen.getId(),
                    GroupCommandServiceTest.update(0L, Map.of("track", Track.ENGINEERING))), ErrorCode.GROUP_IN_USE);
            service.delete(empty.getId(), 0L);
            assertThat(reload(empty).getDeletedAt()).isNotNull();
        }

        @Test
        @DisplayName("TC-005 현재 그룹장을 해임하고 지정 이력 행은 남긴다")
        void revokesLeader() {
            ActivityGroup adv = advWithLeader("ADV 1팀");

            service.delete(adv.getId(), 0L);
            em.clear();

            List<AdminGroupLeader> rows = em.getEntityManager()
                    .createQuery("SELECT l FROM AdminGroupLeader l WHERE l.groupId = :id", AdminGroupLeader.class)
                    .setParameter("id", adv.getId()).getResultList();
            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.getEnrollmentId()).isEqualTo(leader.getId());
                assertThat(row.getRevokedAt()).isNotNull();
            });
        }

        @Test
        @DisplayName("TC-016 그룹장 회원의 HOST 전용 계정은 다른 시작 전·진행 중 담당 그룹이 없으면 soft delete하고 refresh token을 "
                + "지운다(#285)")
        void removesIdleHostAccount() {
            ActivityGroup adv = advWithLeader("ADV 1팀");
            accounts.refreshToken(leaderAdmin);

            service.delete(adv.getId(), 0L);

            assertThat(accounts.isDeleted(leaderAdmin.getId())).isTrue();
            assertThat(accounts.refreshTokenCount(leaderAdmin.getId())).isZero();
        }

        @Test
        @DisplayName("TC-017 그룹장 회원의 운영진 계정, 다른 시작 전·진행 중 담당 그룹이 있는 HOST 계정은 그대로 둔다(#285)")
        void keepsOperatorAndBusyHostAccounts() {
            Member a = fx.member("최유진", null, 27, Track.ENGINEERING, Member.Status.ACTIVE);
            Admin operator = accounts.operator(a, Admin.TeamName.운영지원팀);
            accounts.refreshToken(operator);
            ActivityGroup adv1 = fx.advTeam(season, "ADV 1팀");
            fx.assignLeader(adv1, fx.enroll(a, season, SeasonRole.ADV, null));
            ActivityGroup adv2 = advWithLeader("ADV 2팀");
            fx.assignLeader(fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "SQL 스터디"), leader);
            accounts.refreshToken(leaderAdmin);

            service.delete(adv1.getId(), 0L);
            service.delete(adv2.getId(), 0L);

            assertThat(accounts.isDeleted(operator.getId())).isFalse();
            assertThat(accounts.isDeleted(leaderAdmin.getId())).isFalse();
            assertThat(accounts.refreshTokenCount(operator.getId())).isOne();
            assertThat(accounts.refreshTokenCount(leaderAdmin.getId())).isOne();
        }

        @Test
        @DisplayName("TC-007 삭제한 그룹은 목록과 같은 유형 중복 소속 검사에서 빠진다")
        void excludedAfterDelete() {
            MemberEnrollment member = enroll("이서연", Track.ENGINEERING);
            Long first = service.create(season.getId(), adv("ADV 1팀", leader.getId(), member.getId())).id();

            service.delete(first, 0L);
            em.clear();

            assertThat(queryService.getGroups(season.getId(), new GroupQueryService.Filter(null, null, null)))
                    .isEmpty();
            assertThat(service.create(season.getId(), adv("ADV 2팀", leader.getId(), member.getId())).memberCount())
                    .isEqualTo(2);
        }

        @Test
        @DisplayName("TC-008 [예외] 이미 삭제한 그룹·없는 그룹, 반기 잠금을 기다리는 동안 반기가 지워진 그룹 → 404 GROUP_NOT_FOUND")
        void notFound() {
            ActivityGroup adv = advWithLeader("ADV 1팀");
            ActivityGroup other = advWithLeader("ADV 2팀");
            service.delete(adv.getId(), 0L);
            em.clear();

            assertError(() -> service.delete(adv.getId(), 1L), ErrorCode.GROUP_NOT_FOUND);
            assertError(() -> service.delete(999_999L, 0L), ErrorCode.GROUP_NOT_FOUND);
            // 반기 삭제(ATT-83)가 먼저 커밋한 경우: 반기 잠금 읽기가 반기를 찾지 못한다.
            doThrow(new CustomException(ErrorCode.SEASON_NOT_FOUND)).when(seasonWriteGuard).lockForWrite(season.getId());
            assertError(() -> service.delete(other.getId(), 0L), ErrorCode.GROUP_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-018 [예외] 승인 대기 제출이 있으면 409 GROUP_HAS_PENDING_SUBMISSIONS(공식 출결 GROUP_IN_USE보다 먼저), 승인한 "
                + "제출만 있으면 409 GROUP_IN_USE. 그룹은 그대로다")
        void submissions() {
            ActivityGroup pending = advWithLeader("ADV 1팀");
            officialRecord(pending, leader);
            fx.advSubmission(pending, schedule.week(2), AttendanceSubmission.Status.PENDING, leader);
            ActivityGroup confirmed = advWithLeader("ADV 2팀");
            fx.advSubmission(confirmed, schedule.week(2), AttendanceSubmission.Status.CONFIRMED, leader);

            assertThatThrownBy(() -> service.delete(pending.getId(), 0L))
                    .isInstanceOf(CustomException.class)
                    .satisfies(e -> {
                        assertThat(((CustomException) e).getErrorCode())
                                .isEqualTo(ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS);
                        assertThat(e.getMessage())
                                .isEqualTo(ErrorCode.GROUP_HAS_PENDING_SUBMISSIONS.getMessage());
                    });
            assertError(() -> service.delete(confirmed.getId(), 0L), ErrorCode.GROUP_IN_USE);
            assertThat(reload(pending).getDeletedAt()).isNull();
            assertThat(reload(confirmed).getDeletedAt()).isNull();
        }
    }

    @Nested
    @DisplayName("ATT-32 계획 회차 변경")
    class ChangePlannedSessions {

        private ActivityGroup study;

        @BeforeEach
        void createStudy() {
            study = fx.generalStudy(schedule.period(SeasonPeriod.Type.VACATION), "SQL 스터디");
        }

        private PlannedSessionsUpdateRequest request(int plannedSessions, long version) {
            PlannedSessionsUpdateRequest request = new PlannedSessionsUpdateRequest();
            ReflectionTestUtils.setField(request, "plannedSessions", plannedSessions);
            ReflectionTestUtils.setField(request, "version", version);
            return request;
        }

        @Test
        @DisplayName("TC-003 계획 회차를 바꾸면 저장하고 version이 1 오른다. 같은 값이어도 version이 오른다")
        void changes() {
            fx.studyRound(study, 3, null);

            PlannedSessionsResponse result = service.changePlannedSessions(study.getId(), request(30, 0L));
            assertThat(result).isEqualTo(new PlannedSessionsResponse(study.getId(), 30, SeasonPeriod.Type.VACATION, 7, 3,
                    7, 1L));
            assertThat(service.changePlannedSessions(study.getId(), request(30, 1L)).version()).isEqualTo(2L);
            assertThat(reload(study).getPlannedSessions()).isEqualTo(30);
        }

        @Test
        @DisplayName("TC-004 [예외] 회차 행이나 제출이 쓴 가장 큰 번호보다 작으면 409 PLANNED_SESSIONS_BELOW_ROUNDS, 같으면 된다. "
                + "기간 하한 미만은 400이 먼저다")
        void belowRounds() {
            MemberEnrollment member = enroll("박지훈", Track.ENGINEERING);
            fx.studyRound(study, 8, null);
            fx.studySubmission(study, schedule.week(1), 9, LocalDate.of(2026, 7, 7),
                    AttendanceSubmission.Status.PENDING, member);

            assertError(() -> service.changePlannedSessions(study.getId(), request(8, 0L)),
                    ErrorCode.PLANNED_SESSIONS_BELOW_ROUNDS);
            assertError(() -> service.changePlannedSessions(study.getId(), request(6, 0L)), ErrorCode.INVALID_INPUT_VALUE);
            assertThat(service.changePlannedSessions(study.getId(), request(9, 0L)).minAllowed()).isEqualTo(9);
        }

        @Test
        @DisplayName("TC-005 [예외] 기간 하한(방학 7·학기 10) 미만, 상한 100 초과, ADV 팀 → 400 INVALID_INPUT_VALUE")
        void invalid() {
            ActivityGroup semester = fx.generalStudy(schedule.period(SeasonPeriod.Type.SEMESTER), "통계 스터디");
            ActivityGroup adv = fx.advTeam(season, "ADV 1팀");

            assertError(() -> service.changePlannedSessions(study.getId(), request(6, 0L)), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.changePlannedSessions(semester.getId(), request(9, 0L)),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.changePlannedSessions(adv.getId(), request(10, 0L)), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.changePlannedSessions(study.getId(), request(101, 0L)),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertThat(service.changePlannedSessions(study.getId(), request(7, 0L)).plannedSessions()).isEqualTo(7);
            assertThat(service.changePlannedSessions(study.getId(), request(100, 1L)).plannedSessions()).isEqualTo(100);
        }

        @Test
        @DisplayName("TC-006 [예외] 없는 그룹 404, version 다름 409 OPTIMISTIC_LOCK_CONFLICT, 준비 반기 409 SEASON_NOT_ACTIVE, 종료 "
                + "반기 409 SEASON_ARCHIVED")
        void rejected() {
            assertError(() -> service.changePlannedSessions(999_999L, request(8, 0L)), ErrorCode.GROUP_NOT_FOUND);
            assertError(() -> service.changePlannedSessions(study.getId(), request(8, 1L)),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
            setSeasonStatus(ActivitySeason.Status.DRAFT);
            assertThatThrownBy(() -> service.changePlannedSessions(study.getId(), request(8, 0L)))
                    .hasMessage("진행 중인 반기에서만 바꿀 수 있습니다.")
                    .extracting("errorCode").isEqualTo(ErrorCode.SEASON_NOT_ACTIVE);
            setSeasonStatus(ActivitySeason.Status.ARCHIVED);
            assertError(() -> service.changePlannedSessions(study.getId(), request(8, 0L)), ErrorCode.SEASON_ARCHIVED);
        }

        private void setSeasonStatus(ActivitySeason.Status status) {
            em.flush();
            em.getEntityManager().createQuery("UPDATE ActivitySeason s SET s.status = :status WHERE s.id = :id")
                    .setParameter("status", status).setParameter("id", season.getId()).executeUpdate();
            em.clear();
        }
    }
}
