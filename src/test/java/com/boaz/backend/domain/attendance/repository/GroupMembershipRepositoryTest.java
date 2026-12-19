package com.boaz.backend.domain.attendance.repository;

import com.boaz.backend.domain.attendance.AttendanceFixtures;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment;
import com.boaz.backend.domain.attendance.entity.MemberEnrollment.SeasonRole;
import com.boaz.backend.domain.attendance.entity.SeasonPeriod;
import com.boaz.backend.domain.attendance.repository.GroupMembershipRepository.MembershipOwner;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
class GroupMembershipRepositoryTest extends TestcontainersBase {

    @Autowired GroupMembershipRepository repository;
    @Autowired TestEntityManager em;

    @Test
    @DisplayName("ATT-29 TC-011 같은 유형 소속 조회는 살아 있는 같은 유형 그룹 소속만 등록 id 오름차순으로 돌려준다(삭제 그룹, "
            + "다른 유형 제외)")
    void findSameKind() {
        AttendanceFixtures fx = new AttendanceFixtures(em);
        ActivitySeason season = fx.season(2026, ActivitySeason.Half.H2, ActivitySeason.Status.ACTIVE);
        AttendanceFixtures.Schedule schedule = fx.schedule(season, LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 30),
                LocalDate.of(2026, 8, 31), LocalDate.of(2026, 12, 20));
        SeasonPeriod vacation = schedule.period(SeasonPeriod.Type.VACATION);
        ActivityGroup live = fx.advTeam(season, "ADV 1팀");
        ActivityGroup deleted = fx.advTeam(season, "ADV 2팀");
        ActivityGroup menmen = fx.menmen(vacation, "멘멘 A", Track.ENGINEERING);
        ActivityGroup study = fx.generalStudy(vacation, "스터디 A");
        MemberEnrollment second = fx.enroll(fx.member("이서연", "B", 27, Track.ENGINEERING, Member.Status.ACTIVE),
                season, SeasonRole.ADV, null);
        MemberEnrollment first = fx.enroll(fx.member("박지훈", null, 27, Track.ENGINEERING, Member.Status.ACTIVE),
                season, SeasonRole.ADV, null);
        MemberEnrollment onlyDeleted = fx.enroll(fx.member("최유진", null, 27, Track.ENGINEERING,
                Member.Status.ACTIVE), season, SeasonRole.ADV, null);
        fx.addMember(live, second);
        fx.addMember(live, first);
        fx.addMember(deleted, onlyDeleted);
        fx.addMember(menmen, onlyDeleted);
        fx.addMember(study, onlyDeleted);
        em.getEntityManager().createNativeQuery("UPDATE activity_group SET deleted_at = :now WHERE id = :id")
                .setParameter("now", LocalDateTime.now()).setParameter("id", deleted.getId()).executeUpdate();
        List<Long> ids = List.of(first.getId(), second.getId(), onlyDeleted.getId());

        List<MembershipOwner> advOwners = repository.findSameKind(ids, ActivityGroup.Kind.ADV_TEAM);
        List<MembershipOwner> menmenOwners = repository.findSameKind(ids, ActivityGroup.Kind.MENMEN);

        assertThat(advOwners).extracting(MembershipOwner::getEnrollmentId)
                .containsExactly(Math.min(first.getId(), second.getId()), Math.max(first.getId(), second.getId()));
        assertThat(advOwners).extracting(MembershipOwner::displayName).contains("이서연B", "박지훈");
        assertThat(menmenOwners).extracting(MembershipOwner::getEnrollmentId).containsExactly(onlyDeleted.getId());
    }
}
