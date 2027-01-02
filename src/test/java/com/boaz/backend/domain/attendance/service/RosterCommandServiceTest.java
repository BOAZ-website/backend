package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentCreateRequest;
import com.boaz.backend.domain.attendance.dto.request.EnrollmentUpdateRequest;
import com.boaz.backend.domain.attendance.dto.response.EnrollmentCreateResponse;
import com.boaz.backend.domain.attendance.dto.response.RosterResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.AttendanceRecord;
import com.boaz.backend.domain.attendance.entity.AttendanceSession;
import com.boaz.backend.domain.attendance.entity.AttendanceSubmission;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.ParallelQuitType;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.entity.SeasonWeek;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.support.MutableClock;
import com.boaz.backend.support.TestcontainersBase;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/** 반기 명단 쓰기(ATT-19·21·22). 실제 MySQL에 저장해 확인한다. 동시 요청은 {@code RosterConcurrencyTest}가 본다. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, RosterCommandService.class, RosterAssembler.class, SeasonWriteGuard.class,
        ParallelEligibilityPolicy.class, ParallelAbsenceCalculator.class, SeasonQueryService.class, MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("반기 명단 쓰기")
class RosterCommandServiceTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired RosterCommandService service;
    @Autowired MutableClock clock;

    private AttendanceFixtures fx;
    private ActivitySeason season;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        clock.setToday(LocalDate.of(2026, 7, 29));
    }

    private Member member(String name, Track track, Member.Status status) {
        return fx.member(name, null, 27, track, status);
    }

    private MemberEnrollment reload(Long enrollmentId) {
        em.clear();
        return em.find(MemberEnrollment.class, enrollmentId);
    }

    private long countEnrollments() {
        em.clear();
        return em.getEntityManager()
                .createQuery("SELECT COUNT(e) FROM MemberEnrollment e WHERE e.activitySeasonId = :s", Long.class)
                .setParameter("s", season.getId()).getSingleResult();
    }

    private static EnrollmentCreateRequest.Item item(Long memberId, SeasonRole role) {
        return item(memberId, role, null, null, null);
    }

    private static EnrollmentCreateRequest.Item item(Long memberId, SeasonRole role, Boolean menmenJoined,
                                                     Track parallelTrack, String note) {
        EnrollmentCreateRequest.Item item = new EnrollmentCreateRequest.Item();
        ReflectionTestUtils.setField(item, "memberId", memberId);
        ReflectionTestUtils.setField(item, "seasonRole", role);
        ReflectionTestUtils.setField(item, "menmenJoined", menmenJoined);
        ReflectionTestUtils.setField(item, "parallelTrack", parallelTrack);
        ReflectionTestUtils.setField(item, "note", note);
        return item;
    }

    private static EnrollmentCreateRequest create(EnrollmentCreateRequest.Item... items) {
        EnrollmentCreateRequest request = new EnrollmentCreateRequest();
        ReflectionTestUtils.setField(request, "enrollments", Arrays.asList(items));
        return request;
    }

    private static Map<String, List<Long>> memberIds(Long... ids) {
        return Map.of("member_ids", List.of(ids));
    }

    @Nested
    @DisplayName("ATT-19 반기 명단 추가")
    class Add {

        @Test
        @DisplayName("TC-001 새 회원을 등록한다. 응답은 요청 순서, menmen_joined 생략은 true, version 0, is_rejoined=false")
        void addNew() {
            Member yujin = member("최유진", Track.ENGINEERING, Member.Status.COMPLETED);
            Member jihun = member("박지훈", Track.ANALYSIS, Member.Status.ACTIVE);

            EnrollmentCreateResponse response = service.addEnrollments(season.getId(), create(
                    item(jihun.getId(), SeasonRole.ADV, false, Track.ENGINEERING, "병행"),
                    item(yujin.getId(), SeasonRole.COMPLETED)));

            assertThat(response.enrollments())
                    .extracting(i -> i.enrollment().memberId(), i -> i.enrollment().seasonRole(),
                            i -> i.enrollment().menmenJoined(), i -> i.enrollment().parallelTrack(),
                            i -> i.enrollment().isParallelCompleted(), i -> i.enrollment().note(),
                            i -> i.enrollment().version(), EnrollmentCreateResponse.Item::isRejoined)
                    .containsExactly(
                            tuple(jihun.getId(), SeasonRole.ADV, false, Track.ENGINEERING, false, "병행", 0L, false),
                            tuple(yujin.getId(), SeasonRole.COMPLETED, true, null, null, null, 0L, false));
            assertThat(response.enrollments().get(0).enrollment())
                    .extracting(RosterResponse.Enrollment::baseSessionPresented, RosterResponse.Enrollment::isOnLeave,
                            RosterResponse.Enrollment::parallelQuitOn, RosterResponse.Enrollment::parallelQuitType,
                            RosterResponse.Enrollment::parallelQuitReason)
                    .containsExactly(false, false, null, null, null);
            assertThat(response.enrollments().get(1).enrollment())
                    .extracting(RosterResponse.Enrollment::name, RosterResponse.Enrollment::memberStatus,
                            RosterResponse.Enrollment::groups, RosterResponse.Enrollment::isCancelled)
                    .containsExactly("최유진", Member.Status.COMPLETED, List.of(), false);
            assertThat(countEnrollments()).isEqualTo(2);
        }

        @Test
        @DisplayName("TC-002 취소한 등록이 있으면 같은 행을 되살려 요청 값으로 덮어쓴다. 발표·휴동·병행 포기 정보는 비운다. version +1, "
                + "is_rejoined=true")
        void rejoin() {
            Member jihun = member("박지훈", Track.ANALYSIS, Member.Status.ACTIVE);
            MemberEnrollment old = fx.enroll(jihun, season, SeasonRole.BASE, Track.VISUALIZATION);
            MemberEnrollment managed = em.find(MemberEnrollment.class, old.getId());
            managed.changeActivity(true, true, LocalDate.of(2026, 8, 3), ParallelQuitType.GIVE_UP,
                    "취업으로 참여가 어려움");
            fx.cancel(old);
            long cancelledVersion = reload(old.getId()).getVersion();

            EnrollmentCreateResponse response = service.addEnrollments(season.getId(),
                    create(item(jihun.getId(), SeasonRole.COMPLETED, null, null, "다시 참여")));

            EnrollmentCreateResponse.Item result = response.enrollments().get(0);
            assertThat(result.isRejoined()).isTrue();
            assertThat(result.enrollment().enrollmentId()).isEqualTo(old.getId());
            assertThat(result.enrollment().version()).isEqualTo(cancelledVersion + 1);
            MemberEnrollment saved = reload(old.getId());
            assertThat(saved.getDeletedAt()).isNull();
            assertThat(saved)
                    .extracting(MemberEnrollment::getSeasonRole, MemberEnrollment::getMenmenJoined,
                            MemberEnrollment::getParallelTrack, MemberEnrollment::getNote)
                    .containsExactly(SeasonRole.COMPLETED, true, null, "다시 참여");
            assertThat(saved)
                    .extracting(MemberEnrollment::getBaseSessionPresented, MemberEnrollment::getIsOnLeave,
                            MemberEnrollment::getParallelQuitOn, MemberEnrollment::getParallelQuitType,
                            MemberEnrollment::getParallelQuitReason)
                    .containsExactly(false, false, null, null, null);
            assertThat(countEnrollments()).isEqualTo(1);
        }

        @Test
        @DisplayName("TC-003 수료·미수료 회원도 등록할 수 있고 DRAFT 반기에도 등록할 수 있다")
        void statusesAndDraft() {
            ActivitySeason draft = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            Member completed = member("수료", Track.ANALYSIS, Member.Status.COMPLETED);
            Member notCompleted = member("미수료", Track.ANALYSIS, Member.Status.NOT_COMPLETED);

            EnrollmentCreateResponse response = service.addEnrollments(draft.getId(), create(
                    item(completed.getId(), SeasonRole.COMPLETED), item(notCompleted.getId(), SeasonRole.COMPLETED)));

            assertThat(response.enrollments()).hasSize(2);
        }

        @Test
        @DisplayName("TC-004 [예외] 같은 member_id가 두 번 → 400 INVALID_INPUT_VALUE")
        void duplicateInRequest() {
            Member jihun = member("박지훈", Track.ANALYSIS, Member.Status.ACTIVE);

            assertThatThrownBy(() -> service.addEnrollments(season.getId(), create(
                    item(jihun.getId(), SeasonRole.BASE), item(jihun.getId(), SeasonRole.ADV))))
                    .extracting(e -> ((CustomException) e).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        }

        @Test
        @DisplayName("TC-005 [예외] 없거나 삭제된 회원 → 404 MEMBER_NOT_FOUND, data.member_ids에 걸린 id 오름차순. 아무도 등록하지 않는다")
        void memberNotFound() {
            Member ok = member("정상", Track.ANALYSIS, Member.Status.ACTIVE);
            Member deleted = member("삭제", Track.ANALYSIS, Member.Status.ACTIVE);
            em.getEntityManager().createNativeQuery("UPDATE member SET deleted_at = NOW(6) WHERE id = " + deleted.getId())
                    .executeUpdate();
            em.clear();
            long missing = deleted.getId() + 1000;

            assertThatThrownBy(() -> service.addEnrollments(season.getId(), create(
                    item(missing, SeasonRole.BASE), item(ok.getId(), SeasonRole.BASE),
                    item(deleted.getId(), SeasonRole.BASE))))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MEMBER_NOT_FOUND);
                        assertThat(e.getData()).isEqualTo(memberIds(deleted.getId(), missing));
                    });
            assertThat(countEnrollments()).isZero();
        }

        @Test
        @DisplayName("TC-006 [예외] 회원 검사 순서: MEMBER_NOT_FOUND → MEMBER_WITHDRAWN → MEMBER_EXPELLED → DUPLICATE_ENROLLMENT")
        void checkOrder() {
            Member withdrawn = member("탈퇴", Track.ANALYSIS, Member.Status.WITHDRAWN);
            Member expelled = member("제명", Track.ANALYSIS, Member.Status.EXPELLED);
            Member enrolled = member("등록됨", Track.ANALYSIS, Member.Status.ACTIVE);
            fx.enroll(enrolled, season, SeasonRole.BASE, null);
            long missing = enrolled.getId() + 1000;

            assertThatThrownBy(() -> service.addEnrollments(season.getId(), create(item(enrolled.getId(),
                    SeasonRole.BASE), item(expelled.getId(), SeasonRole.BASE), item(withdrawn.getId(),
                    SeasonRole.BASE), item(missing, SeasonRole.BASE))))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MEMBER_NOT_FOUND);
                        assertThat(e.getData()).isEqualTo(memberIds(missing));
                    });
            assertThatThrownBy(() -> service.addEnrollments(season.getId(), create(item(enrolled.getId(),
                    SeasonRole.BASE), item(expelled.getId(), SeasonRole.BASE), item(withdrawn.getId(),
                    SeasonRole.BASE))))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MEMBER_WITHDRAWN);
                        assertThat(e.getData()).isEqualTo(memberIds(withdrawn.getId()));
                    });
            assertThatThrownBy(() -> service.addEnrollments(season.getId(), create(item(enrolled.getId(),
                    SeasonRole.BASE), item(expelled.getId(), SeasonRole.BASE))))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MEMBER_EXPELLED);
                        assertThat(e.getData()).isEqualTo(memberIds(expelled.getId()));
                    });
        }

        @Test
        @DisplayName("TC-007 [예외] 살아 있는 등록이 있음 → 409 DUPLICATE_ENROLLMENT, data.member_ids. 다른 회원도 등록하지 않는다")
        void duplicateEnrollment() {
            Member enrolled = member("등록됨", Track.ANALYSIS, Member.Status.ACTIVE);
            Member fresh = member("새 회원", Track.ANALYSIS, Member.Status.ACTIVE);
            fx.enroll(enrolled, season, SeasonRole.BASE, null);

            assertThatThrownBy(() -> service.addEnrollments(season.getId(), create(
                    item(fresh.getId(), SeasonRole.BASE), item(enrolled.getId(), SeasonRole.BASE))))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DUPLICATE_ENROLLMENT);
                        assertThat(e.getData()).isEqualTo(memberIds(enrolled.getId()));
                    });
            assertThat(countEnrollments()).isEqualTo(1);
        }

        @Test
        @DisplayName("TC-008 [예외] COMPLETED에 parallel_track, 본래 부문과 같은 parallel_track, ALL → 400 INVALID_INPUT_VALUE")
        void parallelTrack() {
            Member jihun = member("박지훈", Track.ANALYSIS, Member.Status.ACTIVE);

            for (EnrollmentCreateRequest.Item invalid : List.of(
                    item(jihun.getId(), SeasonRole.COMPLETED, null, Track.ENGINEERING, null),
                    item(jihun.getId(), SeasonRole.BASE, null, Track.ANALYSIS, null),
                    item(jihun.getId(), SeasonRole.ADV, null, Track.ALL, null))) {
                assertThatThrownBy(() -> service.addEnrollments(season.getId(), create(invalid)))
                        .extracting(e -> ((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            }
            assertThat(countEnrollments()).isZero();
        }

        @Test
        @DisplayName("TC-009 [예외] ARCHIVED 반기 → 409 SEASON_ARCHIVED, 없는 반기 → 404 SEASON_NOT_FOUND")
        void season() {
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            Member jihun = member("박지훈", Track.ANALYSIS, Member.Status.ACTIVE);

            assertThatThrownBy(() -> service.addEnrollments(archived.getId(),
                    create(item(jihun.getId(), SeasonRole.BASE))))
                    .extracting(e -> ((CustomException) e).getErrorCode())
                    .isEqualTo(ErrorCode.SEASON_ARCHIVED);
            assertThatThrownBy(() -> service.addEnrollments(archived.getId() + 1000,
                    create(item(jihun.getId(), SeasonRole.BASE))))
                    .extracting(e -> ((CustomException) e).getErrorCode())
                    .isEqualTo(ErrorCode.SEASON_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("ATT-21 반기 등록 수정")
    class Update {

        private Member jihun;
        private MemberEnrollment enrollment;

        @BeforeEach
        void enrolled() {
            jihun = member("박지훈", Track.ANALYSIS, Member.Status.ACTIVE);
            enrollment = fx.enroll(jihun, season, SeasonRole.BASE, Track.ENGINEERING);
        }

        private EnrollmentUpdateRequest update(long version) {
            EnrollmentUpdateRequest request = new EnrollmentUpdateRequest();
            ReflectionTestUtils.setField(request, "version", version);
            return request;
        }

        private ErrorCode errorOf(EnrollmentUpdateRequest request) {
            try {
                service.updateEnrollment(enrollment.getId(), request);
                return null;
            } catch (CustomException e) {
                return e.getErrorCode();
            }
        }

        @Test
        @DisplayName("TC-001 보낸 필드만 바꾸고 생략한 필드는 유지한다. version +1")
        void partialUpdate() {
            EnrollmentUpdateRequest request = update(0);
            ReflectionTestUtils.setField(request, "note", JsonNullable.of("스터디장으로만 참여"));

            RosterResponse.Enrollment response = service.updateEnrollment(enrollment.getId(), request);

            assertThat(response)
                    .extracting(RosterResponse.Enrollment::seasonRole, RosterResponse.Enrollment::menmenJoined,
                            RosterResponse.Enrollment::parallelTrack, RosterResponse.Enrollment::note,
                            RosterResponse.Enrollment::version, RosterResponse.Enrollment::isCancelled)
                    .containsExactly(SeasonRole.BASE, true, Track.ENGINEERING, "스터디장으로만 참여", 1L, false);
            assertThat(reload(enrollment.getId()).getVersion()).isEqualTo(1L);
        }

        @Test
        @DisplayName("TC-002 parallel_track·note에 null을 보내면 지운다. 기록이 없으면 구분을 바꿀 수 있다")
        void clearAndChangeRole() {
            EnrollmentUpdateRequest request = update(0);
            ReflectionTestUtils.setField(request, "seasonRole", JsonNullable.of(SeasonRole.COMPLETED));
            ReflectionTestUtils.setField(request, "menmenJoined", JsonNullable.of(false));
            ReflectionTestUtils.setField(request, "parallelTrack", JsonNullable.of(null));
            ReflectionTestUtils.setField(request, "note", JsonNullable.of(null));

            service.updateEnrollment(enrollment.getId(), request);

            assertThat(reload(enrollment.getId()))
                    .extracting(MemberEnrollment::getSeasonRole, MemberEnrollment::getMenmenJoined,
                            MemberEnrollment::getParallelTrack, MemberEnrollment::getNote)
                    .containsExactly(SeasonRole.COMPLETED, false, null, null);
        }

        @Test
        @DisplayName("TC-003 [예외] version이 현재 값과 다름 → 409 OPTIMISTIC_LOCK_CONFLICT")
        void versionMismatch() {
            assertThat(errorOf(update(1))).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }

        @Test
        @DisplayName("TC-004 [예외] 없거나 취소된 등록 → 404 ENROLLMENT_NOT_FOUND")
        void notFound() {
            assertThatThrownBy(() -> service.updateEnrollment(enrollment.getId() + 1000, update(0)))
                    .extracting(e -> ((CustomException) e).getErrorCode())
                    .isEqualTo(ErrorCode.ENROLLMENT_NOT_FOUND);
            fx.cancel(enrollment);
            assertThat(errorOf(update(1))).isEqualTo(ErrorCode.ENROLLMENT_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-005 [예외] ARCHIVED 반기의 등록 → 409 SEASON_ARCHIVED")
        void archived() {
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            enrollment = fx.enroll(member("과거", Track.ANALYSIS, Member.Status.COMPLETED), archived,
                    SeasonRole.BASE, null);

            assertThat(errorOf(update(0))).isEqualTo(ErrorCode.SEASON_ARCHIVED);
        }

        @Test
        @DisplayName("TC-006 [예외] season_role·menmen_joined에 null → 400 INVALID_INPUT_VALUE")
        void explicitNull() {
            EnrollmentUpdateRequest role = update(0);
            ReflectionTestUtils.setField(role, "seasonRole", JsonNullable.of(null));
            EnrollmentUpdateRequest menmen = update(0);
            ReflectionTestUtils.setField(menmen, "menmenJoined", JsonNullable.of(null));

            assertThat(errorOf(role)).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            assertThat(errorOf(menmen)).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        }

        @Test
        @DisplayName("TC-007 [예외] 출결 기록이 있으면 구분 변경 → 409 ENROLLMENT_IN_USE. 구분을 그대로 두는 수정은 된다")
        void inUse() {
            AttendanceRecord record = fx.record(season, enrollment);
            assertThat(record.getEnrollmentId()).isEqualTo(enrollment.getId());

            EnrollmentUpdateRequest changeRole = update(0);
            ReflectionTestUtils.setField(changeRole, "seasonRole", JsonNullable.of(SeasonRole.ADV));
            assertThatThrownBy(() -> service.updateEnrollment(enrollment.getId(), changeRole))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
                        assertThat(e.getMessage()).isEqualTo("출결 기록이나 그룹 소속이 있어 바꿀 수 없습니다.");
                    });

            EnrollmentUpdateRequest sameRole = update(0);
            ReflectionTestUtils.setField(sameRole, "seasonRole", JsonNullable.of(SeasonRole.BASE));
            ReflectionTestUtils.setField(sameRole, "note", JsonNullable.of("비고"));
            assertThat(errorOf(sameRole)).isNull();
        }

        @Test
        @DisplayName("TC-008 [예외] 본래 부문과 같은 parallel_track, parallel_track을 남긴 채 COMPLETED로 변경 → 400")
        void parallelTrack() {
            EnrollmentUpdateRequest sameTrack = update(0);
            ReflectionTestUtils.setField(sameTrack, "parallelTrack", JsonNullable.of(Track.ANALYSIS));
            EnrollmentUpdateRequest completed = update(0);
            ReflectionTestUtils.setField(completed, "seasonRole", JsonNullable.of(SeasonRole.COMPLETED));

            assertThat(errorOf(sameTrack)).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            assertThat(errorOf(completed)).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        }

        private EnrollmentUpdateRequest role(SeasonRole role) {
            EnrollmentUpdateRequest request = update(0);
            ReflectionTestUtils.setField(request, "seasonRole", JsonNullable.of(role));
            return request;
        }

        @Test
        @DisplayName("TC-012 [예외] ADV 팀 소속이 있으면 구분을 ADV 아닌 값으로 바꿀 수 없다 → 409 ENROLLMENT_IN_USE(기본 메시지). "
                + "삭제한 팀 소속은 막지 않고, 구분을 바꾸지 않는 수정은 이미 ADV가 아닌 구성원이어도 된다")
        void advTeamMembership() {
            MemberEnrollment adv = fx.enroll(member("김민수", Track.ENGINEERING, Member.Status.ACTIVE), season,
                    SeasonRole.ADV, null);
            MemberEnrollment base = fx.enroll(member("최도윤", Track.ENGINEERING, Member.Status.ACTIVE), season,
                    SeasonRole.BASE, null);
            ActivityGroup team = fx.advTeam(season, "ADV 1팀");
            fx.addMember(team, adv);
            fx.addMember(team, base);
            ActivityGroup deleted = fx.advTeam(season, "ADV 2팀");
            fx.addMember(deleted, enrollment);
            em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = NOW() WHERE id = :id")
                    .setParameter("id", deleted.getId()).executeUpdate();
            em.clear();

            for (SeasonRole target : List.of(SeasonRole.BASE, SeasonRole.COMPLETED)) {
                EnrollmentUpdateRequest request = role(target);
                assertThatThrownBy(() -> service.updateEnrollment(adv.getId(), request))
                        .isInstanceOfSatisfying(CustomException.class, e -> {
                            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
                            assertThat(e.getMessage()).isEqualTo("출결 기록이나 그룹 소속이 있어 바꿀 수 없습니다.");
                        });
            }
            EnrollmentUpdateRequest note = role(SeasonRole.ADV);
            ReflectionTestUtils.setField(note, "note", JsonNullable.of("비고"));
            assertThat(service.updateEnrollment(adv.getId(), note).note()).isEqualTo("비고");
            EnrollmentUpdateRequest baseNote = update(0);
            ReflectionTestUtils.setField(baseNote, "note", JsonNullable.of("비고"));
            assertThat(service.updateEnrollment(base.getId(), baseNote).seasonRole()).isEqualTo(SeasonRole.BASE);
            EnrollmentUpdateRequest inDeletedTeam = role(SeasonRole.COMPLETED);
            ReflectionTestUtils.setField(inDeletedTeam, "parallelTrack", JsonNullable.of(null));
            assertThat(service.updateEnrollment(enrollment.getId(), inDeletedTeam).seasonRole())
                    .isEqualTo(SeasonRole.COMPLETED);
        }

        @Test
        @DisplayName("TC-013 [예외] 멘멘 소속이 있으면 menmen_joined를 false로 바꿀 수 없다 → 409 ENROLLMENT_IN_USE. 멘멘 소속이 "
                + "없거나 일반 스터디 소속뿐이면 바꿀 수 있다. 이미 false인 멘멘 구성원의 다른 필드 수정은 된다")
        void menmenMembership() {
            ActivityGroup menmen = fx.menmen(fx.period(season, SeasonPeriod.Type.VACATION), "멘멘 A", Track.ANALYSIS);
            MemberEnrollment joined = fx.enroll(member("이서연", Track.ANALYSIS, Member.Status.ACTIVE), season,
                    SeasonRole.BASE, null);
            MemberEnrollment notJoined = fx.enroll(member("한지우", Track.ANALYSIS, Member.Status.ACTIVE), season,
                    SeasonRole.COMPLETED, null);
            fx.addMember(menmen, joined);
            fx.addMember(menmen, notJoined);
            fx.addMember(fx.generalStudy(fx.period(season, SeasonPeriod.Type.SEMESTER), "일반 스터디"), enrollment);
            EnrollmentUpdateRequest leave = update(0);
            ReflectionTestUtils.setField(leave, "menmenJoined", JsonNullable.of(false));

            assertThatThrownBy(() -> service.updateEnrollment(joined.getId(), leave))
                    .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
            assertThat(errorOf(leave)).isNull();
            EnrollmentUpdateRequest note = update(0);
            ReflectionTestUtils.setField(note, "note", JsonNullable.of("비고"));
            assertThat(service.updateEnrollment(notJoined.getId(), note).menmenJoined()).isFalse();
        }

        @Test
        @DisplayName("TC-014 parallel_track은 BASE 기록이 있어도 바꿀 수 있다(명세에 제한 없음)")
        void parallelTrackWithRecord() {
            fx.record(season, enrollment);
            EnrollmentUpdateRequest request = update(0);
            ReflectionTestUtils.setField(request, "parallelTrack", JsonNullable.of(Track.VISUALIZATION));

            assertThat(service.updateEnrollment(enrollment.getId(), request).parallelTrack())
                    .isEqualTo(Track.VISUALIZATION);
        }

        private EnrollmentUpdateRequest parallel(Track track) {
            EnrollmentUpdateRequest request = update(0);
            ReflectionTestUtils.setField(request, "parallelTrack", JsonNullable.of(track));
            return request;
        }

        @Test
        @DisplayName("TC-018 [예외] 출결 기록 없이 제출 항목만 있어도 구분 변경 → 409 ENROLLMENT_IN_USE(제출 상태와 관계없음)")
        void inUseBySubmission() {
            SeasonWeek week = fx.week(fx.period(season, SeasonPeriod.Type.VACATION), 1);
            fx.advSubmission(fx.advTeam(season, "ADV 1팀"), week, AttendanceSubmission.Status.CONFIRMED, enrollment);

            assertThat(errorOf(role(SeasonRole.ADV))).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        }

        @Test
        @DisplayName("TC-019 [예외] 병행 부문의 출결 기록이 있으면 병행 부문을 바꾸거나 지울 수 없다 → 409 ENROLLMENT_IN_USE. 같은 "
                + "값을 보내는 수정은 되고, 본래 부문 기록만 있으면 지울 수 있다")
        void parallelTrackInUse() {
            SeasonWeek week = fx.week(fx.period(season, SeasonPeriod.Type.VACATION), 1);
            baseRecord(week, Track.ANALYSIS, enrollment);
            MemberEnrollment other = fx.enroll(member("최유진", Track.ANALYSIS, Member.Status.ACTIVE), season,
                    SeasonRole.BASE, Track.ENGINEERING);
            baseRecord(week, Track.ENGINEERING, other);

            assertThatThrownBy(() -> service.updateEnrollment(other.getId(), parallel(null)))
                    .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
            assertThatThrownBy(() -> service.updateEnrollment(other.getId(), parallel(Track.VISUALIZATION)))
                    .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
            assertThat(service.updateEnrollment(other.getId(), parallel(Track.ENGINEERING)).parallelTrack())
                    .isEqualTo(Track.ENGINEERING);
            assertThat(service.updateEnrollment(enrollment.getId(), parallel(null)).parallelTrack()).isNull();
        }

        @Test
        @DisplayName("TC-020 [예외] 병행 부문의 ADV 팀 기록, 부문 기록, 팀 제출 항목이 있어도 병행 부문을 지울 수 없다 → 409 ENROLLMENT_IN_USE. "
                + "본래 부문의 것만 있으면 지울 수 있다")
        void parallelTrackInUseByAdvTeam() {
            SeasonWeek week = fx.week(fx.period(season, SeasonPeriod.Type.VACATION), 1);
            ActivityGroup own = fx.advTeam(season, "ADV 1팀", Track.ANALYSIS);
            ActivityGroup parallelTeam = fx.advTeam(season, "ADV 1팀", Track.ENGINEERING);
            MemberEnrollment recorded = fx.enroll(member("최유진", Track.ANALYSIS, Member.Status.ACTIVE), season,
                    SeasonRole.ADV, Track.ENGINEERING);
            MemberEnrollment submitted = fx.enroll(member("정하늘", Track.ANALYSIS, Member.Status.ACTIVE), season,
                    SeasonRole.ADV, Track.ENGINEERING);
            MemberEnrollment trackRecorded = fx.enroll(member("이도현", Track.ANALYSIS, Member.Status.ACTIVE), season,
                    SeasonRole.ADV, Track.ENGINEERING);
            fx.advRecord(own, week, enrollment, AttendanceRecord.Status.PRESENT);
            fx.advTrackRecord(Track.ANALYSIS, week, enrollment, AttendanceRecord.Status.PRESENT);
            fx.advTrackRecord(Track.ENGINEERING, week, trackRecorded, AttendanceRecord.Status.PRESENT);
            fx.advSubmission(own, week, AttendanceSubmission.Status.PENDING, enrollment);
            fx.advRecord(parallelTeam, week, recorded, AttendanceRecord.Status.PRESENT);
            fx.advSubmission(parallelTeam, week, AttendanceSubmission.Status.PENDING, submitted);

            for (MemberEnrollment blocked : List.of(recorded, trackRecorded, submitted)) {
                assertThatThrownBy(() -> service.updateEnrollment(blocked.getId(), parallel(null)))
                        .extracting(e -> ((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
            }
            assertThat(service.updateEnrollment(enrollment.getId(), parallel(null)).parallelTrack()).isNull();
        }

        // ── 발표·휴동·병행 포기 ───────────────────────────────────────

        /** 이 반기의 기간: 방학 2026-07-06~08-30, 학기 2026-08-31~12-20. */
        private void seasonPeriods() {
            fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 30),
                    LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 20));
        }

        private EnrollmentUpdateRequest fields(long version, Object... nameValues) {
            EnrollmentUpdateRequest request = update(version);
            for (int i = 0; i < nameValues.length; i += 2) {
                ReflectionTestUtils.setField(request, (String) nameValues[i], JsonNullable.of(nameValues[i + 1]));
            }
            return request;
        }

        @Test
        @DisplayName("TC-021 base_session_presented는 ADV만 true로 바꾸고 false로 되돌린다. [예외] null, 수정 뒤 ADV가 아닌데 true → 400")
        void baseSessionPresented() {
            MemberEnrollment adv = fx.enroll(member("김민수", Track.ENGINEERING, Member.Status.ACTIVE), season,
                    SeasonRole.ADV, null);

            assertThat(service.updateEnrollment(adv.getId(), fields(0, "baseSessionPresented", true))
                    .baseSessionPresented()).isTrue();
            assertThat(reload(adv.getId()).getBaseSessionPresented()).isTrue();
            assertThatThrownBy(() -> service.updateEnrollment(adv.getId(), fields(1, "seasonRole", SeasonRole.BASE)))
                    .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            assertThat(service.updateEnrollment(adv.getId(), fields(1, "seasonRole", SeasonRole.BASE,
                    "baseSessionPresented", false)).baseSessionPresented()).isFalse();

            assertThat(errorOf(fields(0, "baseSessionPresented", true))).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            assertThat(errorOf(fields(0, "baseSessionPresented", null))).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        }

        @Test
        @DisplayName("TC-022 is_on_leave를 true로 바꾸고 false로 되돌린다. 회원 상태와 소속은 그대로다. "
                + "[예외] null, 수정 뒤 COMPLETED인데 true → 400")
        void isOnLeave() {
            seasonPeriods();
            ActivityGroup study = fx.generalStudy(em.getEntityManager().createQuery(
                    "SELECT p FROM SeasonPeriod p WHERE p.periodType = 'VACATION'", SeasonPeriod.class)
                    .getSingleResult(), "일반 스터디");
            fx.addMember(study, enrollment);

            assertThat(errorOf(fields(0, "isOnLeave", null))).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            RosterResponse.Enrollment response = service.updateEnrollment(enrollment.getId(),
                    fields(0, "isOnLeave", true));
            assertThat(response.isOnLeave()).isTrue();
            assertThat(response.memberStatus()).isEqualTo(Member.Status.ACTIVE);
            assertThat(response.groups()).hasSize(1);

            assertThat(errorOf(fields(1, "seasonRole", SeasonRole.COMPLETED, "parallelTrack", null)))
                    .isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            assertThat(errorOf(fields(1, "seasonRole", SeasonRole.COMPLETED, "parallelTrack", null, "isOnLeave", false)))
                    .isNull();
            assertThat(reload(enrollment.getId()).getIsOnLeave()).isFalse();
        }

        @Test
        @DisplayName("TC-023 병행 포기 세 값을 모두 넣으면 저장하고(사유 앞뒤 공백은 뺌) parallel_track은 남는다. 모두 null이면 지운다. "
                + "일부만 고치는 수정도 된다")
        void parallelQuit() {
            seasonPeriods();

            RosterResponse.Enrollment response = service.updateEnrollment(enrollment.getId(),
                    fields(0, "parallelQuitOn", LocalDate.of(2026, 9, 14), "parallelQuitType", ParallelQuitType.GIVE_UP,
                            "parallelQuitReason", " 취업으로 참여가 어려움 "));

            assertThat(response).extracting(RosterResponse.Enrollment::parallelTrack,
                            RosterResponse.Enrollment::parallelQuitOn, RosterResponse.Enrollment::parallelQuitType,
                            RosterResponse.Enrollment::parallelQuitReason)
                    .containsExactly(Track.ENGINEERING, LocalDate.of(2026, 9, 14), ParallelQuitType.GIVE_UP,
                            "취업으로 참여가 어려움");
            assertThat(service.updateEnrollment(enrollment.getId(), fields(1, "parallelQuitType",
                    ParallelQuitType.FORCE_MAJEURE)).parallelQuitReason()).isEqualTo("취업으로 참여가 어려움");
            assertThat(errorOf(fields(2, "parallelQuitOn", null, "parallelQuitType", null, "parallelQuitReason", null)))
                    .isNull();
            assertThat(reload(enrollment.getId())).extracting(MemberEnrollment::getParallelQuitOn,
                            MemberEnrollment::getParallelQuitType, MemberEnrollment::getParallelQuitReason,
                            MemberEnrollment::getParallelTrack)
                    .containsExactly(null, null, null, Track.ENGINEERING);
        }

        @Test
        @DisplayName("TC-024 [예외] 병행 포기 정보 일부만 있음, 병행 부문 없음, 기간 밖, 사유 형식 오류(글자·숫자 5자 미만, 200자 초과, "
                + "공백) → 400")
        void invalidParallelQuit() {
            seasonPeriods();
            LocalDate on = LocalDate.of(2026, 9, 14);
            String reason = "취업으로 참여가 어려움";

            for (EnrollmentUpdateRequest request : List.of(
                    fields(0, "parallelQuitOn", on),
                    fields(0, "parallelQuitOn", on, "parallelQuitType", ParallelQuitType.GIVE_UP),
                    fields(0, "parallelQuitType", ParallelQuitType.GIVE_UP, "parallelQuitReason", reason),
                    fields(0, "parallelQuitOn", on, "parallelQuitReason", reason),
                    quit(LocalDate.of(2026, 7, 5), reason), quit(LocalDate.of(2026, 12, 21), reason),
                    quit(on, "취업!!! 🙂 함"), quit(on, "가".repeat(201)), quit(on, " "),
                    fields(0, "parallelTrack", null, "parallelQuitOn", on, "parallelQuitType",
                            ParallelQuitType.GIVE_UP, "parallelQuitReason", reason))) {
                assertThat(errorOf(request)).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            }
            assertThat(errorOf(quit(on, "가".repeat(200)))).isNull();
            assertThat(errorOf(fields(1, "parallelTrack", null))).as("포기 정보를 남긴 채 병행 부문만 지움")
                    .isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
        }

        @Test
        @DisplayName("TC-025 [예외] ADV 두 팀에 속하면 기록이 없어도 병행 부문을 바꾸거나 지울 수 없다 → 409 ENROLLMENT_IN_USE. 같은 값을 "
                + "보내는 수정과 포기 정보 입력은 되고, 한 팀만 남으면(삭제한 팀은 세지 않음) 지울 수 있다")
        void parallelTrackInTwoTeams() {
            seasonPeriods();
            MemberEnrollment adv = fx.enroll(member("최유진", Track.ANALYSIS, Member.Status.ACTIVE), season,
                    SeasonRole.ADV, Track.ENGINEERING);
            fx.addMember(fx.advTeam(season, "ADV 1팀", Track.ANALYSIS), adv);
            ActivityGroup parallelTeam = fx.advTeam(season, "ADV 1팀", Track.ENGINEERING);
            fx.addMember(parallelTeam, adv);

            for (Track target : Arrays.asList(null, Track.VISUALIZATION)) {
                assertThatThrownBy(() -> service.updateEnrollment(adv.getId(), parallel(target)))
                        .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
            }
            assertThat(service.updateEnrollment(adv.getId(), fields(0, "parallelTrack", Track.ENGINEERING,
                    "parallelQuitOn", LocalDate.of(2026, 9, 14), "parallelQuitType", ParallelQuitType.GIVE_UP,
                    "parallelQuitReason", "취업으로 참여가 어려움")).parallelQuitType()).isEqualTo(ParallelQuitType.GIVE_UP);

            em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = NOW() WHERE id = :id")
                    .setParameter("id", parallelTeam.getId()).executeUpdate();
            em.clear();
            assertThat(service.updateEnrollment(adv.getId(), fields(1, "parallelTrack", null, "parallelQuitOn", null,
                    "parallelQuitType", null, "parallelQuitReason", null)).parallelTrack()).isNull();
        }

        private EnrollmentUpdateRequest quit(LocalDate on, String reason) {
            return fields(0, "parallelQuitOn", on, "parallelQuitType", ParallelQuitType.GIVE_UP,
                    "parallelQuitReason", reason);
        }

        private void baseRecord(SeasonWeek week, Track track, MemberEnrollment target) {
            AttendanceSession session = em.persistFlushFind(
                    AttendanceSession.base(season.getId(), week.getId(), track, week.getStartDate()));
            em.persistFlushFind(AttendanceRecord.builder()
                    .sessionId(session.getId()).enrollmentId(target.getId())
                    .status(AttendanceRecord.Status.PRESENT).source(AttendanceRecord.Source.DIRECT)
                    .build());
        }
    }

    /** 이번 반기는 26-2, 이전 반기는 26-1(진행 중)과 25-2(종료)다. */
    @Nested
    @DisplayName("ATT-19·21 재병행 금지")
    class ParallelNotAllowed {

        private ActivitySeason previous;
        private AttendanceFixtures.Schedule weeks;

        @BeforeEach
        void previousSeason() {
            previous = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ACTIVE);
            weeks = fx.schedule(previous, LocalDate.of(2026, 1, 5), LocalDate.of(2026, 3, 1),
                    LocalDate.of(2026, 3, 2), LocalDate.of(2026, 6, 21));
        }

        private Member analyst(String name) {
            return member(name, Track.ANALYSIS, Member.Status.ACTIVE);
        }

        /** 이전 반기에 엔지니어링을 병행하며 {@code absences}주 연속 결석한 BASE 등록. */
        private MemberEnrollment absent(Member member, ActivitySeason target, AttendanceFixtures.Schedule schedule,
                                        int absences) {
            MemberEnrollment enrollment = fx.enroll(member, target, SeasonRole.BASE, Track.ENGINEERING);
            for (int weekNo = 2; weekNo < 2 + absences; weekNo++) {
                SeasonWeek week = schedule.week(weekNo);
                fx.baseRecord(Track.ENGINEERING, week, week.getStartDate(), enrollment,
                        AttendanceRecord.Status.UNEXCUSED_ABSENCE);
            }
            return enrollment;
        }

        private ErrorCode addError(Member member, Track parallelTrack) {
            try {
                service.addEnrollments(season.getId(), create(
                        item(member.getId(), SeasonRole.ADV, null, parallelTrack, null)));
                return null;
            } catch (CustomException e) {
                return e.getErrorCode();
            }
        }

        @Test
        @DisplayName("ATT-19 TC-016 [예외] 이전 반기에 병행을 포기(GIVE_UP. 종료 반기 포함)했거나 연속 4주 결석한 회원에게 병행 부문을 "
                + "보내면 409 PARALLEL_NOT_ALLOWED, data.member_ids에 걸린 회원을 모두 오름차순으로 담는다. 아무도 등록하지 않는다")
        void addBlocked() {
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H2, ActivitySeason.Status.ARCHIVED);
            Member quit = analyst("포기");
            Member absent = analyst("결석");
            Member ok = analyst("정상");
            fx.quitParallel(fx.enroll(quit, archived, SeasonRole.BASE, Track.ENGINEERING), LocalDate.of(2025, 9, 1),
                    ParallelQuitType.GIVE_UP);
            absent(absent, previous, weeks, 4);
            absent(ok, previous, weeks, 3);
            long before = countEnrollments();

            assertThatThrownBy(() -> service.addEnrollments(season.getId(), create(
                    item(absent.getId(), SeasonRole.ADV, null, Track.VISUALIZATION, null),
                    item(ok.getId(), SeasonRole.ADV, null, Track.ENGINEERING, null),
                    item(quit.getId(), SeasonRole.ADV, null, Track.ENGINEERING, null))))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARALLEL_NOT_ALLOWED);
                        assertThat(e.getMessage()).isEqualTo("병행 감점을 받은 회원은 다시 병행할 수 없습니다.");
                        assertThat(e.getData()).isEqualTo(memberIds(quit.getId(), absent.getId()));
                    });
            assertThat(countEnrollments()).isEqualTo(before);
            assertThat(addError(quit, null)).as("병행 부문 없이는 등록한다").isNull();
            assertThat(addError(ok, Track.ENGINEERING)).as("연속 3주는 조건에 못 미친다").isNull();
        }

        @Test
        @DisplayName("ATT-19 TC-017 막지 않는 경우: 불가항력 포기(FORCE_MAJEURE, 결석 조건에 해당해도), 취소한 등록, 이번보다 뒤 반기의 "
                + "포기. 종료 반기의 결석 초과는 고정본이 없어 아직 보지 않는다")
        void addAllowed() {
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H2, ActivitySeason.Status.ARCHIVED);
            AttendanceFixtures.Schedule archivedWeeks = fx.schedule(archived, LocalDate.of(2025, 7, 7),
                    LocalDate.of(2025, 8, 31), LocalDate.of(2025, 9, 1), LocalDate.of(2025, 12, 21));
            ActivitySeason next = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
            Member forced = analyst("불가항력");
            Member cancelled = analyst("취소");
            Member later = analyst("다음반기");
            Member archivedAbsent = analyst("종료반기결석");
            fx.quitParallel(absent(forced, previous, weeks, 6), LocalDate.of(2026, 6, 1),
                    ParallelQuitType.FORCE_MAJEURE);
            MemberEnrollment gaveUp = fx.enroll(cancelled, previous, SeasonRole.BASE, Track.ENGINEERING);
            fx.quitParallel(gaveUp, LocalDate.of(2026, 3, 2), ParallelQuitType.GIVE_UP);
            fx.cancel(gaveUp);
            fx.quitParallel(fx.enroll(later, next, SeasonRole.ADV, Track.ENGINEERING), LocalDate.of(2027, 3, 2),
                    ParallelQuitType.GIVE_UP);
            absent(archivedAbsent, archived, archivedWeeks, 6);

            for (Member member : List.of(forced, cancelled, later, archivedAbsent)) {
                assertThat(addError(member, Track.ENGINEERING)).as(member.getName()).isNull();
            }
        }

        /** {@code target} 반기의 ADV 병행 팀(엔지니어링)에 배정됐고, 1주차부터인 리더 입력 구간에 제출이 하나도 없는 ADV 등록. */
        private MemberEnrollment missingSubmissions(Member member, ActivitySeason target) {
            em.getEntityManager()
                    .createQuery("UPDATE ActivitySeason s SET s.advLeaderEntryFromWeekNo = 1 WHERE s.id = :id")
                    .setParameter("id", target.getId()).executeUpdate();
            MemberEnrollment enrollment = fx.enroll(member, target, SeasonRole.ADV, Track.ENGINEERING);
            fx.addMember(fx.advTeam(target, "ADV 병행팀", Track.ENGINEERING), enrollment);
            return enrollment;
        }

        @Test
        @DisplayName("ATT-19 TC-019 이전 반기가 준비 중(DRAFT)이면 마감 뒤 미제출 결석을 세지 않아 병행 등록을 막지 않는다. 같은 "
                + "조건에서 진행 중(ACTIVE)이면 409 PARALLEL_NOT_ALLOWED. 병행 포기(GIVE_UP)는 DRAFT 반기여도 막는다")
        void draftSeasonAbsencesNotCounted() {
            ActivitySeason draft = fx.season(2025, ActivitySeason.Half.H2, ActivitySeason.Status.DRAFT);
            // ADV 시작일(2025-07-06)이 든 주부터 주차를 둔다.
            fx.schedule(draft, LocalDate.of(2025, 6, 30), LocalDate.of(2025, 8, 31), LocalDate.of(2025, 9, 1),
                    LocalDate.of(2025, 12, 21));
            Member draftAbsent = analyst("준비반기미제출");
            Member activeAbsent = analyst("진행반기미제출");
            Member draftQuit = analyst("준비반기포기");
            missingSubmissions(draftAbsent, draft);
            missingSubmissions(activeAbsent, previous);
            fx.quitParallel(fx.enroll(draftQuit, draft, SeasonRole.BASE, Track.ENGINEERING), LocalDate.of(2025, 9, 1),
                    ParallelQuitType.GIVE_UP);
            em.flush();
            em.clear();

            assertThat(addError(draftAbsent, Track.ENGINEERING)).isNull();
            assertThat(addError(activeAbsent, Track.ENGINEERING)).isEqualTo(ErrorCode.PARALLEL_NOT_ALLOWED);
            assertThat(addError(draftQuit, Track.ENGINEERING)).isEqualTo(ErrorCode.PARALLEL_NOT_ALLOWED);
        }

        @Test
        @DisplayName("ATT-19 TC-018 [예외] 판정 순서: DUPLICATE_ENROLLMENT → 병행 부문 400 → PARALLEL_NOT_ALLOWED. 취소한 등록의 "
                + "재참여도 막는다")
        void addOrder() {
            Member quit = analyst("포기");
            fx.quitParallel(fx.enroll(quit, previous, SeasonRole.BASE, Track.ENGINEERING), LocalDate.of(2026, 3, 2),
                    ParallelQuitType.GIVE_UP);

            assertThat(addError(quit, Track.ANALYSIS)).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            MemberEnrollment current = fx.enroll(quit, season, SeasonRole.ADV, null);
            assertThat(addError(quit, Track.ENGINEERING)).isEqualTo(ErrorCode.DUPLICATE_ENROLLMENT);
            fx.cancel(current);
            assertThat(addError(quit, Track.ENGINEERING)).isEqualTo(ErrorCode.PARALLEL_NOT_ALLOWED);
        }

        private ErrorCode updateError(MemberEnrollment target, Track parallelTrack) {
            EnrollmentUpdateRequest request = new EnrollmentUpdateRequest();
            ReflectionTestUtils.setField(request, "version", 0L);
            ReflectionTestUtils.setField(request, "parallelTrack", JsonNullable.of(parallelTrack));
            try {
                service.updateEnrollment(target.getId(), request);
                return null;
            } catch (CustomException e) {
                return e.getErrorCode();
            }
        }

        @Test
        @DisplayName("ATT-21 TC-027 [예외] 이전 반기에 병행 감점을 받은 회원의 병행 부문을 새로 넣거나 바꾸면 409 PARALLEL_NOT_ALLOWED. "
                + "같은 값을 보내거나 지우는 수정은 된다. 값 오류 400과 ENROLLMENT_IN_USE가 먼저다")
        void updateBlocked() {
            Member none = analyst("병행없음");
            Member parallel = analyst("병행중");
            Member inUse = analyst("기록있음");
            for (Member member : List.of(none, parallel)) {
                absent(member, previous, weeks, 4);
            }
            fx.quitParallel(fx.enroll(inUse, previous, SeasonRole.BASE, Track.ENGINEERING), LocalDate.of(2026, 3, 2),
                    ParallelQuitType.GIVE_UP);
            MemberEnrollment noneNow = fx.enroll(none, season, SeasonRole.ADV, null);
            MemberEnrollment parallelNow = fx.enroll(parallel, season, SeasonRole.ADV, Track.ENGINEERING);
            MemberEnrollment inUseNow = fx.enroll(inUse, season, SeasonRole.ADV, Track.ENGINEERING);
            SeasonWeek week = fx.week(fx.period(season, SeasonPeriod.Type.VACATION), 1);
            fx.advRecord(fx.advTeam(season, "ADV 1팀", Track.ENGINEERING), week, inUseNow,
                    AttendanceRecord.Status.PRESENT);

            assertThat(updateError(noneNow, Track.ENGINEERING)).isEqualTo(ErrorCode.PARALLEL_NOT_ALLOWED);
            assertThat(updateError(noneNow, Track.ANALYSIS)).isEqualTo(ErrorCode.INVALID_INPUT_VALUE);
            assertThat(updateError(parallelNow, Track.VISUALIZATION)).isEqualTo(ErrorCode.PARALLEL_NOT_ALLOWED);
            assertThat(updateError(inUseNow, Track.VISUALIZATION)).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
            assertThat(updateError(inUseNow, Track.ENGINEERING)).isNull();
            assertThat(updateError(parallelNow, null)).isNull();
        }

        @Test
        @DisplayName("ATT-21 TC-028 이번 반기에 병행을 포기한 기록은 재병행 금지에 걸리지 않는다. 포기 정보를 지우며 부문을 바꿀 수 있다")
        void currentSeasonQuit() {
            MemberEnrollment current = fx.enroll(analyst("이번반기포기"), season, SeasonRole.ADV, Track.ENGINEERING);
            fx.quitParallel(current, LocalDate.of(2026, 9, 14), ParallelQuitType.GIVE_UP);
            EnrollmentUpdateRequest request = new EnrollmentUpdateRequest();
            ReflectionTestUtils.setField(request, "version", 1L);
            ReflectionTestUtils.setField(request, "parallelTrack", JsonNullable.of(Track.VISUALIZATION));
            for (String field : List.of("parallelQuitOn", "parallelQuitType", "parallelQuitReason")) {
                ReflectionTestUtils.setField(request, field, JsonNullable.of(null));
            }

            assertThat(service.updateEnrollment(current.getId(), request).parallelTrack())
                    .isEqualTo(Track.VISUALIZATION);
        }
    }

    @Nested
    @DisplayName("ATT-22 반기 등록 취소")
    class Cancel {

        private MemberEnrollment enrollment;

        @BeforeEach
        void enrolled() {
            enrollment = fx.enroll(member("윤가람", Track.ANALYSIS, Member.Status.ACTIVE), season,
                    SeasonRole.BASE, null);
        }

        private ErrorCode errorOf(long version) {
            try {
                service.cancelEnrollment(enrollment.getId(), version);
                return null;
            } catch (CustomException e) {
                return e.getErrorCode();
            }
        }

        @Test
        @DisplayName("TC-001 취소하면 행은 남기고 deleted_at을 오늘 시각으로 채운다. version +1")
        void cancel() {
            service.cancelEnrollment(enrollment.getId(), 0L);

            MemberEnrollment saved = reload(enrollment.getId());
            assertThat(saved.getDeletedAt()).isEqualTo(LocalDate.of(2026, 7, 29).atTime(12, 0));
            assertThat(saved.getVersion()).isEqualTo(1L);
        }

        @Test
        @DisplayName("TC-002 [예외] version이 현재 값과 다름 → 409 OPTIMISTIC_LOCK_CONFLICT")
        void versionMismatch() {
            assertThat(errorOf(3L)).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }

        @Test
        @DisplayName("TC-003 [예외] 없거나 이미 취소된 등록 → 404 ENROLLMENT_NOT_FOUND")
        void notFound() {
            fx.cancel(enrollment);

            assertThat(errorOf(1L)).isEqualTo(ErrorCode.ENROLLMENT_NOT_FOUND);
            assertThatThrownBy(() -> service.cancelEnrollment(enrollment.getId() + 1000, 0L))
                    .extracting(e -> ((CustomException) e).getErrorCode())
                    .isEqualTo(ErrorCode.ENROLLMENT_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-004 [예외] 출결 기록이 있음 → 409 ENROLLMENT_IN_USE, 취소용 메시지")
        void recordInUse() {
            fx.record(season, enrollment);

            assertThatThrownBy(() -> service.cancelEnrollment(enrollment.getId(), 0L))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
                        assertThat(e.getMessage()).isEqualTo("출결 기록이나 그룹장 이력이 있어 취소할 수 없습니다.");
                    });
        }

        @Test
        @DisplayName("TC-005 [예외] 과거 그룹장 이력만 있어도 → 409 ENROLLMENT_IN_USE")
        void leaderHistory() {
            MemberEnrollment next = fx.enroll(member("다음 그룹장", Track.ANALYSIS, Member.Status.ACTIVE), season,
                    SeasonRole.ADV, null);
            fx.changeLeader(fx.assignLeader(fx.advTeam(season, "ADV A"), enrollment), next);

            assertThat(errorOf(0L)).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
        }

        private long membershipsOf(MemberEnrollment target) {
            return em.getEntityManager().createQuery("SELECT COUNT(gm) FROM GroupMembership gm"
                    + " WHERE gm.enrollmentId = :id", Long.class).setParameter("id", target.getId()).getSingleResult();
        }

        @Test
        @DisplayName("TC-012 취소하면 그 등록의 소속(삭제한 그룹 소속 포함)을 모두 지운다. 다른 등록의 소속은 남는다")
        void deletesMemberships() {
            MemberEnrollment other = fx.enroll(member("박지훈", Track.ANALYSIS, Member.Status.ACTIVE), season,
                    SeasonRole.ADV, null);
            ActivityGroup team = fx.advTeam(season, "ADV 1팀");
            fx.addMember(team, enrollment);
            fx.addMember(team, other);
            fx.addMember(fx.generalStudy(fx.period(season, SeasonPeriod.Type.SEMESTER), "일반 스터디"), enrollment);

            service.cancelEnrollment(enrollment.getId(), 0L);

            em.clear();
            assertThat(membershipsOf(enrollment)).isZero();
            assertThat(membershipsOf(other)).isEqualTo(1L);
            assertThat(reload(enrollment.getId()).isCancelled()).isTrue();
        }

        @Test
        @DisplayName("TC-013 [예외] 그룹장 이력이 있으면 소속이 있어도 409 ENROLLMENT_IN_USE, 취소용 메시지(그룹장 확인이 소속 삭제 "
                + "뒤에 있어도 막는다)")
        void leaderWithMembership() {
            ActivityGroup team = fx.advTeam(season, "ADV 1팀");
            fx.assignLeader(team, enrollment);
            fx.addMember(fx.advTeam(season, "ADV 2팀"), enrollment);

            assertThatThrownBy(() -> service.cancelEnrollment(enrollment.getId(), 0L))
                    .isInstanceOfSatisfying(CustomException.class, e -> {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
                        assertThat(e.getMessage()).isEqualTo("출결 기록이나 그룹장 이력이 있어 취소할 수 없습니다.");
                    });
        }

        @Test
        @DisplayName("TC-006 [예외] ARCHIVED 반기의 등록 → 409 SEASON_ARCHIVED")
        void archived() {
            ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
            enrollment = fx.enroll(member("과거", Track.ANALYSIS, Member.Status.COMPLETED), archived,
                    SeasonRole.BASE, null);

            assertThat(errorOf(0L)).isEqualTo(ErrorCode.SEASON_ARCHIVED);
        }

        @Test
        @DisplayName("TC-007 취소한 등록은 ATT-19로 다시 등록하면 같은 행을 쓴다")
        void rejoinAfterCancel() {
            service.cancelEnrollment(enrollment.getId(), 0L);
            em.clear();

            EnrollmentCreateResponse response = service.addEnrollments(season.getId(), create(
                    item(enrollment.getMemberId(), SeasonRole.BASE)));

            assertThat(response.enrollments().get(0).enrollment().enrollmentId()).isEqualTo(enrollment.getId());
            assertThat(response.enrollments().get(0).isRejoined()).isTrue();
        }

        @Test
        @DisplayName("TC-017 [예외] 출결 기록 없이 제출 항목만 있어도 취소 → 409 ENROLLMENT_IN_USE. 등록은 그대로다")
        void inUseBySubmission() {
            MemberEnrollment target = fx.enroll(member("정하늘", Track.ENGINEERING, Member.Status.ACTIVE), season,
                    SeasonRole.ADV, null);
            SeasonWeek week = fx.week(fx.period(season, SeasonPeriod.Type.VACATION), 1);
            fx.advSubmission(fx.advTeam(season, "ADV 1팀"), week, AttendanceSubmission.Status.PENDING, target);

            assertThatThrownBy(() -> service.cancelEnrollment(target.getId(), 0L))
                    .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(ErrorCode.ENROLLMENT_IN_USE);
            assertThat(reload(target.getId()).getDeletedAt()).isNull();
        }
    }
}
