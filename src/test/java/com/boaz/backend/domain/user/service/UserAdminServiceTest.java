package com.boaz.backend.domain.user.service;

import com.boaz.backend.domain.recruitment.entity.Applicant;
import com.boaz.backend.domain.recruitment.entity.EvaluationDecision;
import com.boaz.backend.domain.recruitment.entity.Recruitment;
import com.boaz.backend.domain.recruitment.repository.ApplicantRepository;
import com.boaz.backend.domain.user.dto.response.PromoteUsersResponse;
import com.boaz.backend.domain.user.entity.User;
import com.boaz.backend.domain.user.repository.UserRepository;
import com.boaz.backend.global.common.enums.MemberType;
import com.boaz.backend.global.common.enums.MilitaryStatus;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("USER-ADMIN-01 합격자 승격 서비스 단위 테스트")
class UserAdminServiceTest {

    @InjectMocks
    UserAdminService userAdminService;

    @Mock UserRepository userRepository;
    @Mock ApplicantRepository applicantRepository;
    @Mock TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        // TransactionTemplate.execute(callback) → 콜백을 실제로 실행하도록 스텁
        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
    }

    private User outsider(Long id) {
        User u = User.builder()
                .provider("kakao").providerId("p" + id)
                .nickname("nick").memberType(MemberType.OUTSIDER)
                .build();
        ReflectionTestUtils.setField(u, "id", id);
        return u;
    }

    private User member(Long id) {
        User u = User.builder()
                .provider("kakao").providerId("p" + id)
                .nickname("nick").memberType(MemberType.MEMBER)
                .build();
        ReflectionTestUtils.setField(u, "id", id);
        return u;
    }

    /** 최종 합격(PASS) 지원서 — 승격 성공 케이스의 기본 픽스처. */
    private Applicant submittedApplicant(int term) {
        return submittedApplicant(term, EvaluationDecision.PASS);
    }

    private Applicant submittedApplicant(int term, EvaluationDecision finalDecision) {
        Recruitment r = Recruitment.create(term,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1), "[]", null);
        Applicant a = Applicant.builder()
                .recruitment(r)
                .status(Applicant.ApplicantStatus.SUBMITTED)
                .track(Track.ENGINEERING)
                .name("홍길동").email("hong@example.com").phone("01012345678")
                .university("한국대").major("컴공")
                .minorDoubleMajor("[\"경영학\"]").lastSemester(6)
                .militaryStatus(MilitaryStatus.COMPLETED_OR_EXEMPT)
                .birthDate(LocalDate.of(2000, 3, 15))
                .graduationDate("2026-02").gradSchoolPlan(false)
                .build();
        a.updateFinalDecision(finalDecision);
        return a;
    }

    @Test
    @DisplayName("TC-001 전체 성공 → failedUserIds 빈 배열")
    void allSuccess() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(outsider(1L)));
        when(userRepository.findById(2L)).thenReturn(Optional.of(outsider(2L)));
        when(userRepository.findById(3L)).thenReturn(Optional.of(outsider(3L)));
        when(applicantRepository.findLatestByUserIdAndStatus(anyLong(), eq(Applicant.ApplicantStatus.SUBMITTED)))
                .thenReturn(Optional.of(submittedApplicant(27)));

        PromoteUsersResponse res = userAdminService.bulkPromote(List.of(1L, 2L, 3L));

        assertThat(res.getFailedUserIds()).isEmpty();
    }

    @Test
    @DisplayName("TC-002 일부 실패(USER_NOT_FOUND) → skip 후 failedUserIds 포함")
    void partialFailUserNotFound() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(outsider(1L)));
        when(userRepository.findById(999L)).thenReturn(Optional.empty());
        when(userRepository.findById(2L)).thenReturn(Optional.of(outsider(2L)));
        when(applicantRepository.findLatestByUserIdAndStatus(anyLong(), eq(Applicant.ApplicantStatus.SUBMITTED)))
                .thenReturn(Optional.of(submittedApplicant(27)));

        PromoteUsersResponse res = userAdminService.bulkPromote(List.of(1L, 999L, 2L));

        assertThat(res.getFailedUserIds()).hasSize(1);
        assertThat(res.getFailedUserIds().get(0).getUserId()).isEqualTo(999L);
        assertThat(res.getFailedUserIds().get(0).getErrorCode()).isEqualTo("USER_NOT_FOUND");
    }

    @Test
    @DisplayName("TC-003 일부 실패(APPLICATION_NOT_FOUND) → skip")
    void partialFailApplicationNotFound() {
        when(userRepository.findById(5L)).thenReturn(Optional.of(outsider(5L)));
        when(applicantRepository.findLatestByUserIdAndStatus(5L, Applicant.ApplicantStatus.SUBMITTED))
                .thenReturn(Optional.empty());

        PromoteUsersResponse res = userAdminService.bulkPromote(List.of(5L));

        assertThat(res.getFailedUserIds()).hasSize(1);
        assertThat(res.getFailedUserIds().get(0).getUserId()).isEqualTo(5L);
        assertThat(res.getFailedUserIds().get(0).getErrorCode()).isEqualTo("APPLICATION_NOT_FOUND");
    }

    @Test
    @DisplayName("TC-004 이미 MEMBER → skip + ALREADY_MEMBER")
    void alreadyMember() {
        when(userRepository.findById(10L)).thenReturn(Optional.of(member(10L)));

        PromoteUsersResponse res = userAdminService.bulkPromote(List.of(10L));

        assertThat(res.getFailedUserIds()).hasSize(1);
        assertThat(res.getFailedUserIds().get(0).getUserId()).isEqualTo(10L);
        assertThat(res.getFailedUserIds().get(0).getErrorCode()).isEqualTo("ALREADY_MEMBER");
        // 이미 MEMBER 면 지원서 조회 단계에 도달하지 않음
        verify(applicantRepository, never()).findLatestByUserIdAndStatus(anyLong(), any());
    }

    @Test
    @DisplayName("TC-005 승격 시 user 필드 복사 검증")
    void promoteCopiesFields() {
        User user = outsider(1L);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(applicantRepository.findLatestByUserIdAndStatus(1L, Applicant.ApplicantStatus.SUBMITTED))
                .thenReturn(Optional.of(submittedApplicant(27)));

        userAdminService.bulkPromote(List.of(1L));

        assertThat(user.getMemberType()).isEqualTo(MemberType.MEMBER);
        assertThat(user.getName()).isEqualTo("홍길동");
        assertThat(user.getEmail()).isEqualTo("hong@example.com");
        assertThat(user.getPhone()).isEqualTo("01012345678");
        assertThat(user.getUniversity()).isEqualTo("한국대");
        assertThat(user.getMajor()).isEqualTo("컴공");
        assertThat(user.getMinorDoubleMajor()).isEqualTo("[\"경영학\"]");
        assertThat(user.getLastSemester()).isEqualTo(6);
        assertThat(user.getMilitaryStatus()).isEqualTo(MilitaryStatus.COMPLETED_OR_EXEMPT);
        assertThat(user.getBirthDate()).isEqualTo(LocalDate.of(2000, 3, 15));
        assertThat(user.getGraduationDate()).isEqualTo("2026-02");
        assertThat(user.getGradSchoolPlan()).isFalse();
        assertThat(user.getTrack()).isEqualTo(Track.ENGINEERING);
        assertThat(user.getTerm()).isEqualTo(27);
    }

    @Test
    @DisplayName("TC-006 여러 명 일부 실패 혼합 → 성공한 건만 처리")
    void mixedResult() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(outsider(1L)));
        when(userRepository.findById(2L)).thenReturn(Optional.empty());          // USER_NOT_FOUND
        when(userRepository.findById(3L)).thenReturn(Optional.of(member(3L)));   // ALREADY_MEMBER
        when(applicantRepository.findLatestByUserIdAndStatus(1L, Applicant.ApplicantStatus.SUBMITTED))
                .thenReturn(Optional.of(submittedApplicant(27)));

        PromoteUsersResponse res = userAdminService.bulkPromote(List.of(1L, 2L, 3L));

        assertThat(res.getFailedUserIds()).hasSize(2);
        assertThat(res.getFailedUserIds()).extracting(PromoteUsersResponse.FailedUserInfo::getUserId)
                .containsExactly(2L, 3L);
        assertThat(res.getFailedUserIds()).extracting(PromoteUsersResponse.FailedUserInfo::getErrorCode)
                .containsExactly("USER_NOT_FOUND", "ALREADY_MEMBER");
    }

    @Test
    @DisplayName("TC-007 DB/서버 오류(RuntimeException) → 즉시 중단, 이후 userId 미처리")
    void runtimeExceptionAborts() {
        when(userRepository.findById(1L)).thenThrow(new RuntimeException("DB error"));

        assertThatThrownBy(() -> userAdminService.bulkPromote(List.of(1L, 2L)))
                .isInstanceOf(RuntimeException.class);

        verify(userRepository, never()).findById(2L);
    }

    // ── 승격 대상 검증 — 최종 합격(PASS)자만. 권한 매핑이 아니라 추가 비즈니스 무결성 검증이다 ──

    @Test
    @DisplayName("TC-008 finalDecision=PASS → 승격 성공, MEMBER 전환")
    void passPromoted() {
        User user = outsider(1L);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(applicantRepository.findLatestByUserIdAndStatus(1L, Applicant.ApplicantStatus.SUBMITTED))
                .thenReturn(Optional.of(submittedApplicant(27, EvaluationDecision.PASS)));

        PromoteUsersResponse res = userAdminService.bulkPromote(List.of(1L));

        assertThat(res.getFailedUserIds()).isEmpty();
        assertThat(user.getMemberType()).isEqualTo(MemberType.MEMBER);
    }

    @Test
    @DisplayName("TC-009 finalDecision=FAIL → APPLICANT_NOT_PASSED, MEMBER 로 바뀌지 않음")
    void failRejected() {
        User user = outsider(1L);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(applicantRepository.findLatestByUserIdAndStatus(1L, Applicant.ApplicantStatus.SUBMITTED))
                .thenReturn(Optional.of(submittedApplicant(27, EvaluationDecision.FAIL)));

        PromoteUsersResponse res = userAdminService.bulkPromote(List.of(1L));

        assertThat(res.getFailedUserIds()).singleElement().satisfies(f -> {
            assertThat(f.getUserId()).isEqualTo(1L);
            assertThat(f.getErrorCode()).isEqualTo("APPLICANT_NOT_PASSED");
        });
        assertThat(user.getMemberType()).isEqualTo(MemberType.OUTSIDER);
        assertThat(user.getName()).isNull();   // 개인정보 복사도 일어나지 않음
    }

    @Test
    @DisplayName("TC-010 finalDecision=PENDING → APPLICANT_NOT_PASSED, MEMBER 로 바뀌지 않음")
    void pendingRejected() {
        User user = outsider(1L);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(applicantRepository.findLatestByUserIdAndStatus(1L, Applicant.ApplicantStatus.SUBMITTED))
                .thenReturn(Optional.of(submittedApplicant(27, EvaluationDecision.PENDING)));

        PromoteUsersResponse res = userAdminService.bulkPromote(List.of(1L));

        assertThat(res.getFailedUserIds()).singleElement()
                .satisfies(f -> assertThat(f.getErrorCode()).isEqualTo("APPLICANT_NOT_PASSED"));
        assertThat(user.getMemberType()).isEqualTo(MemberType.OUTSIDER);
    }

    @Test
    @DisplayName("TC-011 PASS + FAIL 혼합 → 사용자 단위 처리: PASS 는 승격, FAIL 은 실패 목록 (전체 롤백 아님)")
    void mixedPassAndFail() {
        User passUser = outsider(1L);
        User failUser = outsider(2L);
        when(userRepository.findById(1L)).thenReturn(Optional.of(passUser));
        when(userRepository.findById(2L)).thenReturn(Optional.of(failUser));
        when(applicantRepository.findLatestByUserIdAndStatus(1L, Applicant.ApplicantStatus.SUBMITTED))
                .thenReturn(Optional.of(submittedApplicant(27, EvaluationDecision.PASS)));
        when(applicantRepository.findLatestByUserIdAndStatus(2L, Applicant.ApplicantStatus.SUBMITTED))
                .thenReturn(Optional.of(submittedApplicant(27, EvaluationDecision.FAIL)));

        PromoteUsersResponse res = userAdminService.bulkPromote(List.of(1L, 2L));

        assertThat(res.getFailedUserIds()).extracting(PromoteUsersResponse.FailedUserInfo::getUserId)
                .containsExactly(2L);
        assertThat(passUser.getMemberType()).isEqualTo(MemberType.MEMBER);
        assertThat(failUser.getMemberType()).isEqualTo(MemberType.OUTSIDER);
    }
}
