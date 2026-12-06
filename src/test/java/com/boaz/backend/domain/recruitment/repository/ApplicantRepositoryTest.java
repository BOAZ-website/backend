package com.boaz.backend.domain.recruitment.repository;

import com.boaz.backend.domain.recruitment.entity.Applicant;
import com.boaz.backend.domain.recruitment.entity.EvaluationDecision;
import com.boaz.backend.domain.recruitment.entity.Recruitment;
import com.boaz.backend.domain.user.entity.User;
import com.boaz.backend.global.common.enums.MemberType;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.config.JpaConfig;
import com.boaz.backend.support.TestcontainersBase;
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

import jakarta.persistence.PersistenceException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
class ApplicantRepositoryTest extends TestcontainersBase {

    @Autowired ApplicantRepository applicantRepository;
    @Autowired TestEntityManager em;

    private Recruitment persistRecruitment(int term) {
        LocalDateTime now = LocalDateTime.now();
        Recruitment r = Recruitment.create(term, now.minusDays(1), now.plusDays(1), "{}", null);
        return em.persistFlushFind(r);
    }

    private User persistUser(String providerId) {
        User u = User.builder()
                .provider("kakao").providerId(providerId)
                .nickname("nick-" + providerId).memberType(MemberType.OUTSIDER)
                .build();
        return em.persistFlushFind(u);
    }

    private Applicant persistApplicant(Recruitment r, User u, Track track,
                                       Applicant.ApplicantStatus status, LocalDateTime submittedAt) {
        Applicant a = Applicant.builder()
                .recruitment(r).user(u).status(status).track(track)
                .name("name").email("a@example.com").phone("01012345678")
                .build();
        if (submittedAt != null) {
            ReflectionTestUtils.setField(a, "submittedAt", submittedAt);
        }
        return em.persistFlushFind(a);
    }

    @Nested
    @DisplayName("findByRecruitmentIdAndUserId")
    class FindByRecruitmentIdAndUserId {

        @Test
        @DisplayName("TC-001 (recruitmentId, userId) 조합 일치 시 반환, 불일치 시 empty")
        void match() {
            Recruitment r = persistRecruitment(27);
            User u = persistUser("p1");
            persistApplicant(r, u, Track.ENGINEERING, Applicant.ApplicantStatus.DRAFT, null);

            assertThat(applicantRepository.findByRecruitmentIdAndUserId(r.getId(), u.getId())).isPresent();
            assertThat(applicantRepository.findByRecruitmentIdAndUserId(r.getId(), 999L)).isEmpty();
        }
    }

    @Nested
    @DisplayName("findSubmittedByRecruitmentIdAndTrackAndDecision")
    class FindSubmittedByTrack {

        @Test
        @DisplayName("TC-002 decision=null → 지정 트랙 SUBMITTED 전체, submitted_at 오름차순, user JOIN FETCH")
        void submittedOrdered() {
            Recruitment r = persistRecruitment(27);
            LocalDateTime base = LocalDateTime.now();

            // ENGINEERING SUBMITTED 2건 (삽입 순서와 submittedAt 순서를 반대로)
            persistApplicant(r, persistUser("eng-late"), Track.ENGINEERING,
                    Applicant.ApplicantStatus.SUBMITTED, base.plusHours(2));
            persistApplicant(r, persistUser("eng-early"), Track.ENGINEERING,
                    Applicant.ApplicantStatus.SUBMITTED, base.plusHours(1));
            // 다른 트랙 / DRAFT 는 제외돼야 함
            persistApplicant(r, persistUser("ana"), Track.ANALYSIS,
                    Applicant.ApplicantStatus.SUBMITTED, base.plusHours(1));
            persistApplicant(r, persistUser("eng-draft"), Track.ENGINEERING,
                    Applicant.ApplicantStatus.DRAFT, null);
            em.clear();

            List<Applicant> result = applicantRepository
                    .findSubmittedByRecruitmentIdAndTrackAndDecision(
                            r.getId(), Track.ENGINEERING, Applicant.ApplicantStatus.SUBMITTED, null);

            assertThat(result).hasSize(2);
            assertThat(result.get(0).getSubmittedAt()).isBefore(result.get(1).getSubmittedAt());
            // JOIN FETCH 로 user 가 즉시 로딩되어 접근 가능해야 함
            assertThat(result.get(0).getUser().getId()).isNotNull();
        }

        @Test
        @DisplayName("TC-003 decision=PASS → 해당 트랙의 final_decision=PASS 지원자만 반환")
        void filterByPassDecision() {
            Recruitment r = persistRecruitment(27);
            LocalDateTime base = LocalDateTime.now();

            Applicant pass = persistApplicant(r, persistUser("eng-pass"), Track.ENGINEERING,
                    Applicant.ApplicantStatus.SUBMITTED, base.plusHours(1));
            pass.updateFinalDecision(EvaluationDecision.PASS);
            Applicant fail = persistApplicant(r, persistUser("eng-fail"), Track.ENGINEERING,
                    Applicant.ApplicantStatus.SUBMITTED, base.plusHours(2));
            fail.updateFinalDecision(EvaluationDecision.FAIL);
            em.flush();
            em.clear();

            List<Applicant> passResult = applicantRepository
                    .findSubmittedByRecruitmentIdAndTrackAndDecision(
                            r.getId(), Track.ENGINEERING, Applicant.ApplicantStatus.SUBMITTED,
                            EvaluationDecision.PASS);
            List<Applicant> failResult = applicantRepository
                    .findSubmittedByRecruitmentIdAndTrackAndDecision(
                            r.getId(), Track.ENGINEERING, Applicant.ApplicantStatus.SUBMITTED,
                            EvaluationDecision.FAIL);

            assertThat(passResult).hasSize(1);
            assertThat(passResult.get(0).getFinalDecision()).isEqualTo(EvaluationDecision.PASS);
            assertThat(failResult).hasSize(1);
            assertThat(failResult.get(0).getFinalDecision()).isEqualTo(EvaluationDecision.FAIL);
        }
    }

    @Nested
    @DisplayName("existsByRecruitmentId / deleteByRecruitmentId")
    class ExistsAndDelete {

        @Test
        @DisplayName("TC-004 공고 연관 지원자 존재 여부 및 공고 단위 삭제")
        void existsAndDelete() {
            Recruitment r = persistRecruitment(27);
            persistApplicant(r, persistUser("p1"), Track.ENGINEERING, Applicant.ApplicantStatus.DRAFT, null);

            assertThat(applicantRepository.existsByRecruitmentId(r.getId())).isTrue();

            applicantRepository.deleteByRecruitmentId(r.getId());
            em.flush();
            em.clear();

            assertThat(applicantRepository.existsByRecruitmentId(r.getId())).isFalse();
        }
    }

    @Nested
    @DisplayName("findLatestByUserIdAndStatus")
    class FindLatestByUserIdAndStatus {

        @Test
        @DisplayName("TC-005 userId + status 로 조회 (recruitment JOIN FETCH)")
        void byUserAndStatus() {
            Recruitment r = persistRecruitment(27);
            User u = persistUser("p1");
            persistApplicant(r, u, Track.ENGINEERING, Applicant.ApplicantStatus.SUBMITTED, LocalDateTime.now());
            em.clear();

            Optional<Applicant> found = applicantRepository.findLatestByUserIdAndStatus(
                    u.getId(), Applicant.ApplicantStatus.SUBMITTED);

            assertThat(found).isPresent();
            assertThat(found.get().getRecruitment().getTerm()).isEqualTo(27);
            assertThat(applicantRepository.findLatestByUserIdAndStatus(
                    u.getId(), Applicant.ApplicantStatus.DRAFT)).isEmpty();
        }

        @Test
        @DisplayName("TC-006 여러 기수에 SUBMITTED 지원서가 있으면 가장 최근 기수 1건 반환 (#278)")
        void latestTermWins() {
            Recruitment older = persistRecruitment(26);
            Recruitment newer = persistRecruitment(27);
            User u = persistUser("p1");
            persistApplicant(newer, u, Track.ENGINEERING, Applicant.ApplicantStatus.SUBMITTED, LocalDateTime.now());
            persistApplicant(older, u, Track.ANALYSIS, Applicant.ApplicantStatus.SUBMITTED, LocalDateTime.now().minusMonths(6));
            em.clear();

            Optional<Applicant> found = applicantRepository.findLatestByUserIdAndStatus(
                    u.getId(), Applicant.ApplicantStatus.SUBMITTED);

            assertThat(found).isPresent();
            assertThat(found.get().getRecruitment().getTerm()).isEqualTo(27);
        }
    }

    // ──────────────────────────────────────────────
    // 지원서는 공고마다 사용자당 1개 (#278, uk_applicants_user_recruitment)
    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("UNIQUE (user_id, recruitment_id)")
    class UniquePerRecruitment {

        @Test
        @DisplayName("TC-007 같은 사용자가 다른 공고에 지원서를 각각 저장할 수 있음")
        void sameUserDifferentRecruitments() {
            Recruitment older = persistRecruitment(26);
            Recruitment newer = persistRecruitment(27);
            User u = persistUser("p1");

            persistApplicant(older, u, Track.ENGINEERING, Applicant.ApplicantStatus.SUBMITTED, LocalDateTime.now().minusMonths(6));
            persistApplicant(newer, u, Track.ENGINEERING, Applicant.ApplicantStatus.DRAFT, null);

            assertThat(applicantRepository.findByRecruitmentIdAndUserId(older.getId(), u.getId())).isPresent();
            assertThat(applicantRepository.findByRecruitmentIdAndUserId(newer.getId(), u.getId())).isPresent();
        }

        @Test
        @DisplayName("TC-008 같은 사용자가 같은 공고에 지원서 2건 저장 → 제약 위반")
        void sameUserSameRecruitmentRejected() {
            Recruitment r = persistRecruitment(27);
            User u = persistUser("p1");
            persistApplicant(r, u, Track.ENGINEERING, Applicant.ApplicantStatus.SUBMITTED, LocalDateTime.now());

            assertThatThrownBy(() -> persistApplicant(r, u, Track.ANALYSIS, Applicant.ApplicantStatus.DRAFT, null))
                    .isInstanceOf(PersistenceException.class);
        }
    }
}
