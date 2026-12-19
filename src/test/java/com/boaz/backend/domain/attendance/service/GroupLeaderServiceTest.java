package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.admin.entity.AdminGroupLeader;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.dto.request.GroupLeaderChangeRequest;
import com.boaz.backend.domain.attendance.dto.response.GroupLeaderChangeResponse;
import com.boaz.backend.domain.attendance.dto.response.GroupResponse;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository;
import com.boaz.backend.domain.attendance.repository.MemberEnrollmentRepository.EnrollmentKey;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;

/** 그룹장 교체(ATT-31). 실제 MySQL에서 {@code uk_current_group_leader}와 함께 확인한다. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, GroupLeaderService.class, GroupWriteGuard.class, SeasonWriteGuard.class,
        MutableClock.Config.class})
@ActiveProfiles("test")
@DisplayName("ATT-31 그룹장 교체")
class GroupLeaderServiceTest extends TestcontainersBase {

    @Autowired TestEntityManager em;
    @Autowired GroupLeaderService service;
    @MockitoSpyBean AdminGroupLeaderRepository leaderRepository;
    @MockitoSpyBean MemberEnrollmentRepository enrollmentRepository;

    private AttendanceFixtures fx;
    private ActivitySeason season;
    private ActivityGroup group;
    private MemberEnrollment current;
    private AdminGroupLeader currentLeader;

    @BeforeEach
    void setUp() {
        fx = new AttendanceFixtures(em);
        season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        group = fx.advTeam(season, "ADV 1팀");
        current = enroll(season, "최유진", Member.Status.ACTIVE);
        currentLeader = fx.assignLeader(group, current);
    }

    private MemberEnrollment enroll(ActivitySeason target, String name, Member.Status status) {
        return fx.enroll(fx.member(name, null, 27, Track.ENGINEERING, status), target, SeasonRole.ADV, null);
    }

    private static GroupLeaderChangeRequest request(Long enrollmentId, Long version) {
        GroupLeaderChangeRequest request = new GroupLeaderChangeRequest();
        ReflectionTestUtils.setField(request, "enrollmentId", enrollmentId);
        ReflectionTestUtils.setField(request, "version", version);
        return request;
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOf(CustomException.class)
                .extracting(e -> ((CustomException) e).getErrorCode()).isEqualTo(code);
    }

    /** 이 그룹의 현재 그룹장 등록 id들. DB에서 다시 읽는다. */
    private List<Long> currentLeaders() {
        em.clear();
        return em.getEntityManager().createQuery("SELECT l.enrollmentId FROM AdminGroupLeader l"
                + " WHERE l.groupId = :groupId AND l.revokedAt IS NULL", Long.class)
                .setParameter("groupId", group.getId()).getResultList();
    }

    private Long versionOf(ActivityGroup target) {
        em.clear();
        return em.find(ActivityGroup.class, target.getId()).getVersion();
    }

    @Test
    @DisplayName("TC-001 교체하면 이전 행은 해임 시각만 채워 남고, 새 그룹장 행이 생기고, version이 1 오르고, 응답에 새·이전 "
            + "그룹장이 있다")
    void change() {
        MemberEnrollment next = enroll(season, "김민수", Member.Status.ACTIVE);

        GroupLeaderChangeResponse response = service.change(group.getId(), request(next.getId(), 0L));

        assertThat(response.groupId()).isEqualTo(group.getId());
        assertThat(response.leader()).isEqualTo(
                new GroupResponse.Leader(next.getId(), next.getMemberId(), "김민수", null));
        assertThat(response.previousLeader()).isEqualTo(
                new GroupResponse.Leader(current.getId(), current.getMemberId(), "최유진", null));
        assertThat(response.changed()).isTrue();
        assertThat(response.version()).isEqualTo(1L);
        assertThat(currentLeaders()).containsExactly(next.getId());
        AdminGroupLeader revoked = em.find(AdminGroupLeader.class, currentLeader.getId());
        assertThat(revoked.getRevokedAt()).isNotNull();
        assertThat(revoked.getEnrollmentId()).isEqualTo(current.getId());
        assertThat(versionOf(group)).isEqualTo(1L);
    }

    @Test
    @DisplayName("TC-002 [예외] 없는 그룹·삭제한 그룹 → 404 GROUP_NOT_FOUND")
    void groupNotFound() {
        MemberEnrollment next = enroll(season, "김민수", Member.Status.ACTIVE);
        assertError(() -> service.change(999_999L, request(next.getId(), 0L)), ErrorCode.GROUP_NOT_FOUND);

        em.clear();
        em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = :now WHERE id = :id")
                .setParameter("now", LocalDateTime.now()).setParameter("id", group.getId()).executeUpdate();
        em.clear();
        assertError(() -> service.change(group.getId(), request(next.getId(), 0L)), ErrorCode.GROUP_NOT_FOUND);
    }

    @Test
    @DisplayName("TC-003 [예외] 없는 등록·취소한 등록·삭제된 회원의 등록·잠글 때 사라진 등록 → 404 ENROLLMENT_NOT_FOUND"
            + "(version 409 뒤, 탈퇴 409 앞)")
    void enrollmentNotFound() {
        MemberEnrollment cancelled = enroll(season, "김민수", Member.Status.WITHDRAWN);
        fx.cancel(cancelled);
        MemberEnrollment deletedMember = enroll(season, "이서연", Member.Status.ACTIVE);
        em.getEntityManager().createNativeQuery("UPDATE member SET deleted_at = :now WHERE id = :id")
                .setParameter("now", LocalDateTime.now()).setParameter("id", deletedMember.getMemberId())
                .executeUpdate();
        em.clear();

        assertError(() -> service.change(group.getId(), request(999_999L, 0L)), ErrorCode.ENROLLMENT_NOT_FOUND);
        assertError(() -> service.change(group.getId(), request(cancelled.getId(), 0L)),
                ErrorCode.ENROLLMENT_NOT_FOUND);
        assertError(() -> service.change(group.getId(), request(deletedMember.getId(), 0L)),
                ErrorCode.ENROLLMENT_NOT_FOUND);
        assertError(() -> service.change(group.getId(), request(999_999L, 3L)), ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        assertThat(currentLeaders()).containsExactly(current.getId());

        // 잠금 전 읽기에서 본 등록이 잠글 때 없으면(다른 준비 반기 삭제 ATT-83) 404다.
        Long liveMemberId = enroll(season, "정하늘", Member.Status.ACTIVE).getMemberId();
        EnrollmentKey gone = new EnrollmentKey() {
            public Long getId() { return 888_888L; }
            public Long getActivitySeasonId() { return season.getId(); }
            public Long getMemberId() { return liveMemberId; }
        };
        doReturn(List.of(gone)).when(enrollmentRepository).findKeysByIdIn(List.of(888_888L));
        assertError(() -> service.change(group.getId(), request(888_888L, 0L)), ErrorCode.ENROLLMENT_NOT_FOUND);
    }

    @Test
    @DisplayName("TC-004 [예외] 다른 반기의 등록 → 400 ENROLLMENT_SEASON_MISMATCH(취소 404 뒤, 탈퇴 409 앞)")
    void seasonMismatch() {
        ActivitySeason other = fx.season(2026, ActivitySeason.Half.H1, ActivitySeason.Status.ACTIVE);
        MemberEnrollment elsewhere = enroll(other, "김민수", Member.Status.ACTIVE);
        MemberEnrollment withdrawnElsewhere = enroll(other, "이서연", Member.Status.WITHDRAWN);
        MemberEnrollment cancelledElsewhere = enroll(other, "박지훈", Member.Status.ACTIVE);
        fx.cancel(cancelledElsewhere);

        assertError(() -> service.change(group.getId(), request(cancelledElsewhere.getId(), 0L)),
                ErrorCode.ENROLLMENT_NOT_FOUND);

        assertError(() -> service.change(group.getId(), request(elsewhere.getId(), 0L)),
                ErrorCode.ENROLLMENT_SEASON_MISMATCH);
        assertError(() -> service.change(group.getId(), request(withdrawnElsewhere.getId(), 0L)),
                ErrorCode.ENROLLMENT_SEASON_MISMATCH);
    }

    @Test
    @DisplayName("TC-005 [예외] 탈퇴 회원 → 409 MEMBER_WITHDRAWN. 이전 그룹장과 version은 그대로다")
    void withdrawn() {
        MemberEnrollment next = enroll(season, "김민수", Member.Status.WITHDRAWN);

        assertError(() -> service.change(group.getId(), request(next.getId(), 0L)), ErrorCode.MEMBER_WITHDRAWN);

        assertThat(currentLeaders()).containsExactly(current.getId());
        assertThat(em.find(AdminGroupLeader.class, currentLeader.getId()).getRevokedAt()).isNull();
        assertThat(versionOf(group)).isZero();
    }

    @Test
    @DisplayName("TC-006 [예외] 제명 회원 → 409 MEMBER_EXPELLED. 수료 회원은 그룹장이 될 수 있다")
    void expelled() {
        MemberEnrollment expelled = enroll(season, "김민수", Member.Status.EXPELLED);
        MemberEnrollment completed = enroll(season, "이서연", Member.Status.COMPLETED);

        assertError(() -> service.change(group.getId(), request(expelled.getId(), 0L)), ErrorCode.MEMBER_EXPELLED);
        assertThat(service.change(group.getId(), request(completed.getId(), 0L)).changed()).isTrue();
    }

    @Test
    @DisplayName("TC-007 [예외] 종료(ARCHIVED) 반기의 그룹 → 409 SEASON_ARCHIVED(version 409보다 먼저). 준비(DRAFT) 반기는 "
            + "교체할 수 있다")
    void archived() {
        ActivitySeason archived = fx.season(2025, ActivitySeason.Half.H1, ActivitySeason.Status.ARCHIVED);
        ActivityGroup old = fx.advTeam(archived, "ADV 1팀");
        fx.assignLeader(old, enroll(archived, "최유진", Member.Status.ACTIVE));
        MemberEnrollment next = enroll(archived, "김민수", Member.Status.ACTIVE);
        ActivitySeason draft = fx.season(2027, ActivitySeason.Half.H1, ActivitySeason.Status.DRAFT);
        ActivityGroup planned = fx.advTeam(draft, "ADV 1팀");
        fx.assignLeader(planned, enroll(draft, "박지훈", Member.Status.ACTIVE));
        MemberEnrollment draftNext = enroll(draft, "정하늘", Member.Status.ACTIVE);

        assertError(() -> service.change(old.getId(), request(next.getId(), 0L)), ErrorCode.SEASON_ARCHIVED);
        assertError(() -> service.change(old.getId(), request(next.getId(), 5L)), ErrorCode.SEASON_ARCHIVED);
        assertThat(service.change(planned.getId(), request(draftNext.getId(), 0L)).changed()).isTrue();
    }

    @Test
    @DisplayName("TC-008 현재 그룹장과 같은 등록 → 200 changed=false, previous_leader null, version 그대로. 그 회원이 "
            + "탈퇴했어도 같다. version이 다르면 409가 먼저다")
    void sameLeader() {
        em.getEntityManager().createNativeQuery("UPDATE member SET status = 'WITHDRAWN' WHERE id = :id")
                .setParameter("id", current.getMemberId()).executeUpdate();
        em.clear();

        GroupLeaderChangeResponse response = service.change(group.getId(), request(current.getId(), 0L));

        assertThat(response.changed()).isFalse();
        assertThat(response.leader().enrollmentId()).isEqualTo(current.getId());
        assertThat(response.previousLeader()).isNull();
        assertThat(response.previousLeaderAccountRemoved()).isFalse();
        assertThat(response.version()).isZero();
        assertThat(versionOf(group)).isZero();
        assertThat(currentLeaders()).containsExactly(current.getId());
        assertError(() -> service.change(group.getId(), request(current.getId(), 1L)),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    @Test
    @DisplayName("TC-009 이전 그룹장에게 관리자 계정이 있어도 정리하지 않고 previous_leader_account_removed=false다(#285가 "
            + "정리를 연결)")
    void accountNotRemoved() {
        Long adminId = fx.admin(em.find(Member.class, current.getMemberId())).getId();
        MemberEnrollment next = enroll(season, "김민수", Member.Status.ACTIVE);

        GroupLeaderChangeResponse response = service.change(group.getId(), request(next.getId(), 0L));

        assertThat(response.previousLeaderAccountRemoved()).isFalse();
        em.clear();
        assertThat(em.getEntityManager().createNativeQuery("SELECT deleted_at FROM admin WHERE id = :id")
                .setParameter("id", adminId).getSingleResult()).isNull();
    }

    @Test
    @DisplayName("TC-010 [예외] version이 다르면 409 OPTIMISTIC_LOCK_CONFLICT이고 아무것도 바꾸지 않는다")
    void versionMismatch() {
        MemberEnrollment next = enroll(season, "김민수", Member.Status.ACTIVE);

        assertError(() -> service.change(group.getId(), request(next.getId(), 1L)),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

        assertThat(currentLeaders()).containsExactly(current.getId());
        assertThat(versionOf(group)).isZero();
    }

    @Test
    @DisplayName("TC-011 [예외] 새 그룹장 행이 uk_current_group_leader를 어기면 409 OPTIMISTIC_LOCK_CONFLICT로 바꾼다(해임 "
            + "UPDATE를 먼저 내보내지 않아 실제 제약 위반을 낸다)")
    void uniqueViolation() {
        MemberEnrollment next = enroll(season, "김민수", Member.Status.ACTIVE);
        doNothing().when(leaderRepository).flush();

        assertError(() -> service.change(group.getId(), request(next.getId(), 0L)),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }
}
