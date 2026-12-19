package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.request.GroupCreateRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupDetailResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.GroupType;
import com.boaz.backend.domain.attendance.entity.ActivityGroup.StudyKind;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 그룹 생성(ATT-26). 실제 MySQL에 반기·기간·회원·등록을 저장해 확인한다. 동시 요청은 {@code GroupConcurrencyTest}가 본다. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, GroupCommandService.class, GroupLeaderService.class, GroupAssembler.class,
        SeasonWriteGuard.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("그룹 생성")
class GroupCommandServiceTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired GroupCommandService service;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private AttendanceFixtures.Schedule schedule;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        schedule = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 30),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 20));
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

    private static GroupCreateRequest adv(String name, Long leader, Long... members) {
        return request(GroupType.ADV_TEAM, null, null, Track.ENGINEERING, name, null, leader, members);
    }

    private GroupCreateRequest general(String name, Long leader, Long... members) {
        return request(GroupType.STUDY, StudyKind.GENERAL, vacation(), null, name, 12, leader, members);
    }

    private GroupCreateRequest menmen(String name, Track track, Long leader, Long... members) {
        return request(GroupType.STUDY, StudyKind.MENMEN, vacation(), track, name, 7, leader, members);
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOf(CustomException.class)
                .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(code);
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
                    .containsExactly(member.getId());
            assertThat(advTeam.memberCount()).isEqualTo(1);
            assertThat(mm.studyKind()).isEqualTo(StudyKind.MENMEN);
            assertThat(mm.track()).isEqualTo(Track.ENGINEERING);
            assertThat(mm.plannedSessions()).isEqualTo(7);
            assertThat(mm.memberCount()).isEqualTo(2);
            assertThat(study.name()).isEqualTo("SQL 심화 스터디");
            assertThat(study.track()).isNull();
            assertThat(study.periodType()).isEqualTo(SeasonPeriod.Type.VACATION);
            assertThat(study.activityFirstWeek().weekNo()).isEqualTo(1);
            assertThat(count("group_membership", advTeam.id())).isEqualTo(1);
            assertThat(count("group_membership", mm.id())).isEqualTo(2);
            assertThat(count("admin_group_leader", study.id())).isEqualTo(1);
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
                        null, "스터디", 12, leader.getId(), member.getId())), ErrorCode.INVALID_INPUT_VALUE);
            }
        }

        @Test
        @DisplayName("TC-004 [예외] 요청만으로 판정하는 400(종류 조합·track 필수/금지·STUDY planned_sessions 누락)은 없는 반기여도 "
                + "404보다 먼저 나고, 기간을 읽어야 판정하는 400(다른 반기 기간·학기 멘멘)은 반기 404·409 뒤에 난다")
        void requestOnlyBadRequestBeforeNotFound() {
            Long missing = 999_999L;
            List<GroupCreateRequest> bad = List.of(
                    request(GroupType.ADV_TEAM, StudyKind.GENERAL, null, Track.ENGINEERING, "a", null, 1L),
                    request(GroupType.STUDY, null, 1L, null, "b", 12, 1L, 2L),
                    request(GroupType.ADV_TEAM, null, 1L, Track.ENGINEERING, "c", null, 1L),
                    request(GroupType.ADV_TEAM, null, null, Track.ENGINEERING, "d", 7, 1L),
                    request(GroupType.ADV_TEAM, null, null, null, "e", null, 1L),
                    request(GroupType.STUDY, StudyKind.MENMEN, 1L, null, "f", 7, 1L, 2L),
                    request(GroupType.STUDY, StudyKind.GENERAL, 1L, Track.ANALYSIS, "g", 12, 1L, 2L),
                    request(GroupType.STUDY, StudyKind.GENERAL, 1L, null, "h", null, 1L, 2L),
                    request(GroupType.STUDY, StudyKind.GENERAL, null, null, "i", 12, 1L, 2L));

            for (GroupCreateRequest request : bad) {
                assertError(() -> service.create(missing, request), ErrorCode.INVALID_INPUT_VALUE);
            }
            assertError(() -> service.create(missing, adv("ADV", 1L)), ErrorCode.SEASON_NOT_FOUND);

            assertError(() -> service.create(missing, request(GroupType.STUDY, StudyKind.GENERAL, vacation(), null,
                    "다른 반기 기간", 12, 1L, 2L)), ErrorCode.SEASON_NOT_FOUND);
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            assertError(() -> service.create(archived.getId(), request(GroupType.STUDY, StudyKind.MENMEN, semester(),
                    Track.ENGINEERING, "학기 멘멘", 10, 1L, 2L)), ErrorCode.SEASON_ARCHIVED);
        }

        @Test
        @DisplayName("TC-005 [예외] 학기 기간 멘멘 → 400 INVALID_INPUT_VALUE")
        void semesterMenmen() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment member = enroll("이서연", Track.ENGINEERING);

            assertError(() -> service.create(season.getId(), request(GroupType.STUDY, StudyKind.MENMEN, semester(),
                    Track.ENGINEERING, "멘멘", 10, leader.getId(), member.getId())), ErrorCode.INVALID_INPUT_VALUE);
        }

        @Test
        @DisplayName("TC-006 [예외] 멘멘 구성원의 본래·병행 부문이 모두 그룹 부문과 다르면 400 MEMBER_TRACK_MISMATCH, 병행 부문이 "
                + "같으면 허용")
        void menmenTrack() {
            MemberEnrollment leader = enroll("박지훈", Track.ANALYSIS);
            MemberEnrollment other = enroll("이서연", Track.ANALYSIS);
            MemberEnrollment parallel = enroll(season, "정하늘", Track.ANALYSIS, Member.Status.ACTIVE,
                    Track.ENGINEERING);

            assertError(() -> service.create(season.getId(),
                    menmen("멘멘 A", Track.ENGINEERING, leader.getId(), other.getId())), ErrorCode.MEMBER_TRACK_MISMATCH);
            assertThat(service.create(season.getId(), menmen("멘멘 B", Track.ENGINEERING, leader.getId(),
                    parallel.getId())).memberCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("TC-007 [예외] planned_sessions가 기간 하한(방학 7·학기 10) 미만이면 400, 하한이면 통과")
        void plannedSessionsLowerBound() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment member = enroll("이서연", Track.ENGINEERING);
            Long l = leader.getId();
            Long m = member.getId();

            assertError(() -> service.create(season.getId(), request(GroupType.STUDY, StudyKind.GENERAL, vacation(),
                    null, "방학", 6, l, m)), ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.create(season.getId(), request(GroupType.STUDY, StudyKind.GENERAL, semester(),
                    null, "학기", 9, l, m)), ErrorCode.INVALID_INPUT_VALUE);
            assertThat(service.create(season.getId(), request(GroupType.STUDY, StudyKind.GENERAL, vacation(), null,
                    "방학", 7, l, m)).plannedSessions()).isEqualTo(7);
            assertThat(service.create(season.getId(), request(GroupType.STUDY, StudyKind.GENERAL, semester(), null,
                    "학기", 10, l, m)).plannedSessions()).isEqualTo(10);
        }

        @Test
        @DisplayName("TC-008 [예외] 스터디 인원이 그룹장 포함 1명이면 반기 조회 전에 400, 그룹장+1명은 허용")
        void studyHeadcount() {
            MemberEnrollment leader = enroll("박지훈", Track.ENGINEERING);
            MemberEnrollment member = enroll("이서연", Track.ENGINEERING);

            assertError(() -> service.create(999_999L, general("혼자", leader.getId(), leader.getId())),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertError(() -> service.create(999_999L, general("혼자", leader.getId())),
                    ErrorCode.INVALID_INPUT_VALUE);
            assertThat(service.create(season.getId(), general("둘", leader.getId(), member.getId())).memberCount())
                    .isEqualTo(1);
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
            Long first = service.create(season.getId(), adv("ADV 1팀", leader.getId())).id();

            assertError(() -> service.create(season.getId(), adv("ADV 1팀", leader.getId())),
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
                    season, SeasonRole.BASE, null);
            MemberEnrollment later = enroll("최유진", Track.ENGINEERING);
            Long first = service.create(season.getId(), adv("ADV 1팀", leader.getId(), member.getId())).id();
            service.create(season.getId(), adv("ADV 3팀", leader.getId(), later.getId()));

            assertThatThrownBy(() -> service.create(season.getId(),
                    adv("ADV 2팀", leader.getId(), later.getId(), member.getId())))
                    .isInstanceOf(CustomException.class)
                    .satisfies(e -> {
                        assertThat(((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
                        assertThat(e.getMessage()).isEqualTo("김민수98 회원은 이미 같은 종류의 다른 그룹에 속해 있습니다.");
                    });
            service.create(season.getId(), general("스터디 A", leader.getId(), member.getId()));
            assertThat(service.create(season.getId(), general("스터디 B", leader.getId(), member.getId())).memberCount())
                    .isEqualTo(1);
            delete(first);
            assertThat(service.create(season.getId(), adv("ADV 2팀", leader.getId(), member.getId())).memberCount())
                    .isEqualTo(1);

            // 멘멘: 일반 스터디 소속(스터디 A·B)은 멘멘 생성을 막지 않고, 다른 멘멘 소속은 막는다.
            service.create(season.getId(), menmen("멘멘 A", Track.ENGINEERING, leader.getId(), member.getId()));
            assertError(() -> service.create(season.getId(),
                    menmen("멘멘 B", Track.ENGINEERING, leader.getId(), member.getId())),
                    ErrorCode.DUPLICATE_GROUP_MEMBERSHIP);
            assertThat(service.create(season.getId(), general("스터디 C", leader.getId(), member.getId())).memberCount())
                    .isEqualTo(1);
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
    }
}
