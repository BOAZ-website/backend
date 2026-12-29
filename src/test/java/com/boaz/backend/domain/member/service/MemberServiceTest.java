package com.boaz.backend.domain.member.service;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminRepository;
import com.boaz.backend.domain.member.attendance.MemberAttendanceRelations;
import com.boaz.backend.domain.member.dto.request.MemberCompletionRequest;
import com.boaz.backend.domain.member.dto.request.MemberCreateRequest;
import com.boaz.backend.domain.member.dto.request.MemberUpdateRequest;
import com.boaz.backend.domain.member.dto.response.MemberCompletionResponse;
import com.boaz.backend.domain.member.dto.response.MemberDetailResponse;
import com.boaz.backend.domain.member.dto.response.MemberIdResponse;
import com.boaz.backend.domain.member.dto.response.MemberOptionResponse;
import com.boaz.backend.domain.member.dto.response.MemberPageResponse;
import com.boaz.backend.domain.member.dto.response.MemberVersionResponse;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.entity.Member.Status;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openapitools.jackson.nullable.JsonNullableModule;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MemberServiceTest {

    @InjectMocks MemberService memberService;

    @Mock MemberRepository memberRepository;
    @Mock AdminRepository adminRepository;
    @Mock MemberAttendanceRelations attendanceRelations;
    @Mock ScopeGuard scopeGuard;

    private static final Set<Permission> PERMISSIONS = Set.of(Permission.MEMBER_ALL_READ);

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .registerModule(new JavaTimeModule())
            .registerModule(new JsonNullableModule());

    private static <T> T read(String json, Class<T> type) {
        try {
            return MAPPER.readValue(json, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Member member(Long id, String name, Status status) {
        return member(id, name, 27, Track.ANALYSIS, status, null, null);
    }

    private static Member member(Long id, String name, int term, Track track, Status status,
                                 String suffix, LocalDate birthDate) {
        Member member = Member.builder()
                .name(name).term(term).track(track).status(status).nameSuffix(suffix).birthDate(birthDate)
                .build();
        ReflectionTestUtils.setField(member, "id", id);
        ReflectionTestUtils.setField(member, "version", 3L);
        return member;
    }

    private static Admin admin(Long id, Long memberId, Admin.Role role, Admin.TeamName team, boolean leader) {
        Admin admin = Admin.builder()
                .username("user" + id).password("ENC").role(role).name("이름").track(Track.ANALYSIS).term(27)
                .teamName(team).memberId(memberId).isLeader(leader)
                .build();
        ReflectionTestUtils.setField(admin, "id", id);
        return admin;
    }

    private static void assertError(Runnable call, ErrorCode errorCode) {
        assertThatThrownBy(call::run)
                .isInstanceOf(CustomException.class)
                .hasFieldOrPropertyWithValue("errorCode", errorCode);
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-01 동아리원 목록 조회")
    class GetMembers {

        @Test
        @DisplayName("TC-001 조건을 그대로 조회하고, 운영진 계정이면 team_name과 is_leader를 채우고 HOST이거나 계정이 없으면 null")
        void accountFields() {
            Member operator = member(1L, "가", Status.ACTIVE);
            Member host = member(2L, "나", Status.ACTIVE);
            Member none = member(3L, "다", Status.ACTIVE);
            when(memberRepository.findAllForList(Set.of(Status.ACTIVE), 27, Track.ANALYSIS))
                    .thenReturn(List.of(operator, host, none));
            when(adminRepository.findAllByMemberIdInAndDeletedAtIsNull(List.of(1L, 2L, 3L))).thenReturn(List.of(
                    admin(10L, 1L, Admin.Role.TEAM, Admin.TeamName.기획팀, true),
                    admin(11L, 2L, Admin.Role.HOST, Admin.TeamName.그룹리더, false)));
            when(attendanceRelations.currentParallelTracks(anyCollection())).thenReturn(Map.of());

            List<MemberDetailResponse> result =
                    memberService.getMembers(Set.of(Status.ACTIVE), 27, Track.ANALYSIS, PERMISSIONS);

            assertThat(result).extracting(MemberDetailResponse::getMemberId).containsExactly(1L, 2L, 3L);
            assertThat(result.get(0).getTeamName()).isEqualTo(Admin.TeamName.기획팀);
            assertThat(result.get(0).getIsLeader()).isTrue();
            assertThat(result.get(1).getTeamName()).isNull();
            assertThat(result.get(1).getIsLeader()).isNull();
            assertThat(result.get(2).getTeamName()).isNull();
            assertThat(result.get(2).getIsLeader()).isNull();
            verify(scopeGuard).checkMemberRead(PERMISSIONS, Set.of(Status.ACTIVE));
        }

        @Test
        @DisplayName("TC-002 display_name은 suffix가 없으면 이름, 있으면 구분자 없이 연결한다")
        void displayName() {
            Member withSuffix = member(1L, "김민수", 27, Track.ANALYSIS, Status.ACTIVE, "98", null);
            Member withoutSuffix = member(2L, "이보아즈", Status.ACTIVE);
            when(memberRepository.findAllForList(any(), any(), any())).thenReturn(List.of(withSuffix, withoutSuffix));
            when(attendanceRelations.currentParallelTracks(anyCollection())).thenReturn(Map.of());

            List<MemberDetailResponse> result = memberService.getMembers(Set.of(Status.ACTIVE), null, null, PERMISSIONS);

            assertThat(result).extracting(MemberDetailResponse::getDisplayName).containsExactly("김민수98", "이보아즈");
        }

        @Test
        @DisplayName("TC-003 병행 부문은 출결 쪽 현재 반기 등록 값을 넣고, 없으면 null")
        void parallelTrack() {
            when(memberRepository.findAllForList(any(), any(), any()))
                    .thenReturn(List.of(member(1L, "가", Status.ACTIVE), member(2L, "나", Status.ACTIVE)));
            when(attendanceRelations.currentParallelTracks(List.of(1L, 2L))).thenReturn(Map.of(1L, Track.ENGINEERING));

            List<MemberDetailResponse> result = memberService.getMembers(Set.of(Status.ACTIVE), null, null, PERMISSIONS);

            assertThat(result.get(0).getParallelTrack()).isEqualTo(Track.ENGINEERING);
            assertThat(result.get(1).getParallelTrack()).isNull();
        }

        @Test
        @DisplayName("TC-004 [예외] track=ALL → 400 INVALID_PARAMETER_TYPE")
        void trackAll() {
            assertError(() -> memberService.getMembers(Set.of(Status.ACTIVE), null, Track.ALL, PERMISSIONS),
                    ErrorCode.INVALID_PARAMETER_TYPE);
        }

        @Test
        @DisplayName("TC-005 [예외] status가 비어 있으면 400 MISSING_PARAMETER")
        void emptyStatus() {
            assertError(() -> memberService.getMembers(Set.of(), null, null, PERMISSIONS), ErrorCode.MISSING_PARAMETER);
        }

        @Test
        @DisplayName("TC-006 [예외] ScopeGuard가 거부하면 조회하지 않는다")
        void denied() {
            doThrow(new CustomException(ErrorCode.ACCESS_DENIED))
                    .when(scopeGuard).checkMemberRead(any(), anyCollection());

            assertError(() -> memberService.getMembers(Set.of(Status.COMPLETED), null, null, PERMISSIONS),
                    ErrorCode.ACCESS_DENIED);
            verify(memberRepository, never()).findAllForList(any(), any(), any());
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-07 동아리원 단건 조회")
    class GetMember {

        @Test
        @DisplayName("TC-001 대상 회원의 status로 권한을 판정하고 계정 필드를 채운다")
        void success() {
            when(memberRepository.findByIdAndDeletedAtIsNull(1L))
                    .thenReturn(Optional.of(member(1L, "가", Status.COMPLETED)));
            when(adminRepository.findByMemberIdAndDeletedAtIsNull(1L))
                    .thenReturn(Optional.of(admin(10L, 1L, Admin.Role.SUPER, Admin.TeamName.대표진, false)));
            when(attendanceRelations.currentParallelTracks(List.of(1L))).thenReturn(Map.of());

            MemberDetailResponse result = memberService.getMember(1L, PERMISSIONS);

            verify(scopeGuard).checkMemberRead(PERMISSIONS, Set.of(Status.COMPLETED));
            assertThat(result.getTeamName()).isEqualTo(Admin.TeamName.대표진);
            assertThat(result.getIsLeader()).isFalse();
        }

        @Test
        @DisplayName("TC-002 [예외] 없거나 삭제된 회원 → 404 MEMBER_NOT_FOUND")
        void notFound() {
            when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.empty());

            assertError(() -> memberService.getMember(1L, PERMISSIONS), ErrorCode.MEMBER_NOT_FOUND);
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-06 탈퇴, 미수료, 제명 동아리원 목록 조회")
    class GetWithdrawnMembers {

        @Test
        @DisplayName("TC-001 세 상태를 7개씩 page-1 번째 페이지로 조회한다")
        void pageRequest() {
            Member withdrawn = member(1L, "가", Status.WITHDRAWN);
            Pageable pageable = PageRequest.of(1, 7);
            when(memberRepository.findPageByStatuses(
                    Set.of(Status.WITHDRAWN, Status.NOT_COMPLETED, Status.EXPELLED), pageable))
                    .thenReturn(new PageImpl<>(List.of(withdrawn), pageable, 8));
            when(attendanceRelations.currentParallelTracks(List.of(1L))).thenReturn(Map.of());

            MemberPageResponse result = memberService.getWithdrawnMembers(2);

            assertThat(result.getCurrentPage()).isEqualTo(2);
            assertThat(result.getTotalPages()).isEqualTo(2);
            assertThat(result.getSize()).isEqualTo(7);
            assertThat(result.getCurrentSize()).isEqualTo(1);
            assertThat(result.getTotalSize()).isEqualTo(8);
            assertThat(result.isHasPrevious()).isTrue();
            assertThat(result.isHasNext()).isFalse();
            assertThat(result.getMembers()).hasSize(1);
        }

        @Test
        @DisplayName("TC-002 [예외] page가 1보다 작으면 400 INVALID_PAGINATION")
        void invalidPage() {
            assertError(() -> memberService.getWithdrawnMembers(0), ErrorCode.INVALID_PAGINATION);
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-05 운영진 계정 생성용 동아리원 목록 조회")
    class GetAccountOptions {

        @Test
        @DisplayName("TC-001 ACTIVE 회원만 조회하고, 운영진 계정 보유자는 빼고, HOST는 admin_id를 채운다")
        void options() {
            when(memberRepository.findAllByStatusesOrderByTerm(Set.of(Status.ACTIVE))).thenReturn(List.of(
                    member(1L, "운영진", Status.ACTIVE), member(2L, "호스트", Status.ACTIVE), member(3L, "없음", Status.ACTIVE)));
            when(adminRepository.findAllByMemberIdInAndDeletedAtIsNull(List.of(1L, 2L, 3L))).thenReturn(List.of(
                    admin(10L, 1L, Admin.Role.MASTER, Admin.TeamName.서비스운영팀, true),
                    admin(11L, 2L, Admin.Role.HOST, Admin.TeamName.그룹리더, false)));

            List<MemberOptionResponse> result = memberService.getAccountOptions();

            assertThat(result).extracting(MemberOptionResponse::getMemberId).containsExactly(2L, 3L);
            assertThat(result).extracting(MemberOptionResponse::getAdminId).containsExactly(11L, null);
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-02 동아리원 직접 등록")
    class CreateMember {

        private MemberCreateRequest request(String name, String birthDate) {
            String birth = birthDate == null ? "null" : "\"" + birthDate + "\"";
            return read("{\"name\":\"" + name + "\",\"term\":27,\"track\":\"ANALYSIS\",\"status\":\"COMPLETED\","
                    + "\"birth_date\":" + birth + "}", MemberCreateRequest.class);
        }

        private Member savedMember() {
            ArgumentCaptor<Member> captor = ArgumentCaptor.forClass(Member.class);
            verify(memberRepository).save(captor.capture());
            return captor.getValue();
        }

        private void stubSave() {
            when(memberRepository.save(any())).thenAnswer(invocation -> {
                Member m = invocation.getArgument(0);
                ReflectionTestUtils.setField(m, "id", 130L);
                return m;
            });
        }

        @Test
        @DisplayName("TC-001 동명이인이 없으면 suffix 없이 저장한다. 이름 앞뒤 공백을 지우고 source_user_id는 null")
        void noDuplicate() {
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "김보아즈")).thenReturn(List.of());
            stubSave();

            MemberIdResponse result = memberService.createMember(request("  김보아즈 ", null), PERMISSIONS);

            assertThat(result.memberId()).isEqualTo(130L);
            Member saved = savedMember();
            assertThat(saved.getName()).isEqualTo("김보아즈");
            assertThat(saved.getNameSuffix()).isNull();
            assertThat(saved.getSourceUserId()).isNull();
            assertThat(saved.getStatus()).isEqualTo(Status.COMPLETED);
            verify(scopeGuard).checkMemberWrite(PERMISSIONS, Set.of(Status.COMPLETED));
        }

        @Test
        @DisplayName("TC-002 동명이인이 있으면 신규와 suffix 없는 기존 회원에 출생연도 끝 두 자리를 붙인다")
        void duplicateAssignsSuffix() {
            Member existing = member(1L, "김보아즈", 27, Track.ANALYSIS, Status.ACTIVE, null, LocalDate.of(1998, 3, 15));
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "김보아즈")).thenReturn(List.of(existing));
            stubSave();

            memberService.createMember(request("김보아즈", "2003-01-01"), PERMISSIONS);

            assertThat(savedMember().getNameSuffix()).isEqualTo("03");
            assertThat(existing.getNameSuffix()).isEqualTo("98");
        }

        @Test
        @DisplayName("TC-003 기존 회원에 이미 있는 suffix는 다시 계산하지 않고 유지한다")
        void keepsExistingSuffix() {
            Member existing = member(1L, "김보아즈", 27, Track.ANALYSIS, Status.ACTIVE, "97", LocalDate.of(1998, 3, 15));
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "김보아즈")).thenReturn(List.of(existing));
            stubSave();

            memberService.createMember(request("김보아즈", "1998-05-05"), PERMISSIONS);

            assertThat(existing.getNameSuffix()).isEqualTo("97");
            assertThat(savedMember().getNameSuffix()).isEqualTo("98");
        }

        @Test
        @DisplayName("TC-004 [예외] 동명이인이 있는데 신규 회원의 생년월일이 없으면 409 MEMBER_NAME_CONFLICT")
        void newBirthDateMissing() {
            Member existing = member(1L, "김보아즈", 27, Track.ANALYSIS, Status.ACTIVE, null, LocalDate.of(1998, 3, 15));
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "김보아즈")).thenReturn(List.of(existing));

            assertError(() -> memberService.createMember(request("김보아즈", null), PERMISSIONS),
                    ErrorCode.MEMBER_NAME_CONFLICT);
            assertThat(existing.getNameSuffix()).isNull();
            verify(memberRepository, never()).save(any());
        }

        @Test
        @DisplayName("TC-005 [예외] suffix를 새로 붙일 기존 회원의 생년월일이 없으면 409 MEMBER_NAME_CONFLICT")
        void existingBirthDateMissing() {
            Member existing = member(1L, "김보아즈", 27, Track.ANALYSIS, Status.WITHDRAWN, null, null);
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "김보아즈")).thenReturn(List.of(existing));

            assertError(() -> memberService.createMember(request("김보아즈", "2003-01-01"), PERMISSIONS),
                    ErrorCode.MEMBER_NAME_CONFLICT);
            verify(memberRepository, never()).save(any());
        }

        @Test
        @DisplayName("TC-006 [예외] 출생연도 끝 두 자리가 겹치면 409 MEMBER_NAME_CONFLICT. 기존 회원 suffix는 바꾸지 않는다")
        void suffixCollision() {
            Member a = member(1L, "김보아즈", 27, Track.ANALYSIS, Status.ACTIVE, null, LocalDate.of(1999, 1, 1));
            Member b = member(2L, "김보아즈", 27, Track.ANALYSIS, Status.ACTIVE, "98", LocalDate.of(1998, 1, 1));
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "김보아즈")).thenReturn(List.of(a, b));

            assertError(() -> memberService.createMember(request("김보아즈", "1998-12-31"), PERMISSIONS),
                    ErrorCode.MEMBER_NAME_CONFLICT);
            assertThat(a.getNameSuffix()).isNull();
        }

        @Test
        @DisplayName("TC-007 [예외] track=ALL → 400 INVALID_INPUT_VALUE")
        void trackAll() {
            MemberCreateRequest request = read(
                    "{\"name\":\"김보아즈\",\"term\":27,\"track\":\"ALL\",\"status\":\"ACTIVE\"}", MemberCreateRequest.class);

            assertError(() -> memberService.createMember(request, PERMISSIONS), ErrorCode.INVALID_INPUT_VALUE);
        }

        @Test
        @DisplayName("TC-008 [예외] ScopeGuard가 거부하면 동명이인 조회와 저장을 하지 않는다")
        void denied() {
            doThrow(new CustomException(ErrorCode.ACCESS_DENIED))
                    .when(scopeGuard).checkMemberWrite(any(), anyCollection());

            assertError(() -> memberService.createMember(request("김보아즈", null), PERMISSIONS), ErrorCode.ACCESS_DENIED);
            verify(memberRepository, never()).findSameIdentityForUpdate(any(), any(), anyString());
            verify(memberRepository, never()).save(any());
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-03 동아리원 정보 수정")
    class UpdateMember {

        private MemberUpdateRequest request(String json) {
            return read(json, MemberUpdateRequest.class);
        }

        private Member locked(Member member) {
            when(memberRepository.findLiveByIdForUpdate(member.getId())).thenReturn(Optional.of(member));
            return member;
        }

        @Test
        @DisplayName("TC-001 [예외] version이 현재 값과 다르면 409 OPTIMISTIC_LOCK_CONFLICT")
        void versionMismatch() {
            locked(member(1L, "가", Status.ACTIVE));

            assertError(() -> memberService.updateMember(1L, request("{\"version\":2,\"phone\":\"010\"}"), PERMISSIONS),
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }

        @Test
        @DisplayName("TC-002 [예외] 없거나 삭제된 회원 → 404 MEMBER_NOT_FOUND")
        void notFound() {
            when(memberRepository.findLiveByIdForUpdate(1L)).thenReturn(Optional.empty());

            assertError(() -> memberService.updateMember(1L, request("{\"version\":3,\"phone\":\"010\"}"), PERMISSIONS),
                    ErrorCode.MEMBER_NOT_FOUND);
        }

        @Test
        @DisplayName("TC-003 보낸 값이 모두 현재 값과 같으면 저장하지 않고 요청한 version을 그대로 돌려준다")
        void noChange() {
            Member member = locked(member(1L, "가", Status.ACTIVE));
            member.updateProfile("010-1111-2222", null, null, null, null);

            MemberVersionResponse result = memberService.updateMember(1L,
                    request("{\"version\":3,\"name\":\"가\",\"status\":\"ACTIVE\",\"phone\":\"010-1111-2222\"}"), PERMISSIONS);

            assertThat(result.version()).isEqualTo(3L);
            verify(memberRepository, never()).flush();
            verify(adminRepository, never()).findLiveByMemberIdForUpdate(anyLong());
        }

        @Test
        @DisplayName("TC-004 [예외] ACTIVE 회원의 이름, 기수, 부문을 바꾸면 409 MEMBER_IDENTITY_LOCKED. 변경 전 status로 판정한다")
        void identityLocked() {
            locked(member(1L, "가", Status.ACTIVE));

            assertError(() -> memberService.updateMember(1L,
                            request("{\"version\":3,\"track\":\"ENGINEERING\",\"status\":\"WITHDRAWN\"}"), PERMISSIONS),
                    ErrorCode.MEMBER_IDENTITY_LOCKED);
        }

        @Test
        @DisplayName("TC-005 ACTIVE가 아닌 회원의 인적사항을 정정하면 활성 계정(HOST)의 이름, 기수, 부문 복사본도 고친다")
        void identityCorrectionUpdatesAdminCopy() {
            Member member = locked(member(1L, "가", Status.COMPLETED));
            Admin host = admin(10L, 1L, Admin.Role.HOST, Admin.TeamName.그룹리더, false);
            when(adminRepository.findLiveByMemberIdForUpdate(1L)).thenReturn(Optional.of(host));
            when(memberRepository.findSameIdentityForUpdate(26, Track.ENGINEERING, "나")).thenReturn(List.of(member));

            memberService.updateMember(1L,
                    request("{\"version\":3,\"name\":\" 나 \",\"term\":26,\"track\":\"ENGINEERING\"}"), PERMISSIONS);

            assertThat(member.getName()).isEqualTo("나");
            assertThat(member.getTerm()).isEqualTo(26);
            assertThat(member.getTrack()).isEqualTo(Track.ENGINEERING);
            assertThat(host.getName()).isEqualTo("나");
            assertThat(host.getTerm()).isEqualTo(26);
            assertThat(host.getTrack()).isEqualTo(Track.ENGINEERING);
            verify(memberRepository).flush();
        }

        @Test
        @DisplayName("TC-006 [예외] 수료나 미수료로 바꾸는데 활성 운영진 계정이 있으면 409 MEMBER_HAS_OPERATOR_ADMIN")
        void completedWithOperator() {
            locked(member(1L, "가", Status.ACTIVE));
            when(adminRepository.findLiveByMemberIdForUpdate(1L))
                    .thenReturn(Optional.of(admin(10L, 1L, Admin.Role.TEAM, Admin.TeamName.기획팀, false)));

            assertError(() -> memberService.updateMember(1L,
                            request("{\"version\":3,\"status\":\"NOT_COMPLETED\"}"), PERMISSIONS),
                    ErrorCode.MEMBER_HAS_OPERATOR_ADMIN);
        }

        @Test
        @DisplayName("TC-007 수료로 바꿀 때 HOST 계정은 막지 않는다")
        void completedWithHostAllowed() {
            Member member = locked(member(1L, "가", Status.ACTIVE));
            when(adminRepository.findLiveByMemberIdForUpdate(1L))
                    .thenReturn(Optional.of(admin(10L, 1L, Admin.Role.HOST, Admin.TeamName.그룹리더, false)));

            memberService.updateMember(1L, request("{\"version\":3,\"status\":\"COMPLETED\"}"), PERMISSIONS);

            assertThat(member.getStatus()).isEqualTo(Status.COMPLETED);
        }

        @Test
        @DisplayName("TC-008 [예외] 탈퇴나 제명으로 바꾸는데 활성 계정이 있으면 HOST여도 409 MEMBER_HAS_ACTIVE_ADMIN")
        void withdrawnWithAdmin() {
            locked(member(1L, "가", Status.COMPLETED));
            when(adminRepository.findLiveByMemberIdForUpdate(1L))
                    .thenReturn(Optional.of(admin(10L, 1L, Admin.Role.HOST, Admin.TeamName.그룹리더, false)));

            assertError(() -> memberService.updateMember(1L, request("{\"version\":3,\"status\":\"EXPELLED\"}"), PERMISSIONS),
                    ErrorCode.MEMBER_HAS_ACTIVE_ADMIN);
        }

        @Test
        @DisplayName("TC-009 [예외] 탈퇴나 제명 대상이 현재 그룹 리더면 계정보다 먼저 409 MEMBER_IS_GROUP_LEADER")
        void withdrawnLeader() {
            locked(member(1L, "가", Status.ACTIVE));
            lenient().when(adminRepository.findLiveByMemberIdForUpdate(1L))
                    .thenReturn(Optional.of(admin(10L, 1L, Admin.Role.HOST, Admin.TeamName.그룹리더, false)));
            when(attendanceRelations.isCurrentGroupLeader(1L)).thenReturn(true);

            assertError(() -> memberService.updateMember(1L, request("{\"version\":3,\"status\":\"WITHDRAWN\"}"), PERMISSIONS),
                    ErrorCode.MEMBER_IS_GROUP_LEADER);
        }

        @Test
        @DisplayName("TC-010 연락처만 고치면 운영진 계정이 있어도 상태 제한을 검사하지 않는다")
        void contactOnly() {
            Member member = locked(member(1L, "가", Status.ACTIVE));

            memberService.updateMember(1L, request("{\"version\":3,\"phone\":\"010-0000-0000\",\"email\":null}"), PERMISSIONS);

            assertThat(member.getPhone()).isEqualTo("010-0000-0000");
            verify(adminRepository, never()).findLiveByMemberIdForUpdate(anyLong());
        }

        @Test
        @DisplayName("TC-011 상태는 어느 방향으로든 바꿀 수 있다. 변경 전과 후 status로 권한을 판정한다")
        void anyDirection() {
            Member member = locked(member(1L, "가", Status.WITHDRAWN));

            memberService.updateMember(1L, request("{\"version\":3,\"status\":\"ACTIVE\"}"), PERMISSIONS);

            assertThat(member.getStatus()).isEqualTo(Status.ACTIVE);
            verify(scopeGuard).checkMemberWrite(PERMISSIONS, Set.of(Status.WITHDRAWN, Status.ACTIVE));
        }

        @Test
        @DisplayName("TC-012 suffix가 있는 회원의 생년월일을 정정하면 suffix도 정정한 연도로 바꾼다")
        void birthDateUpdatesSuffix() {
            Member member = locked(member(1L, "가", 27, Track.ANALYSIS, Status.ACTIVE, "98", LocalDate.of(1998, 1, 1)));
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "가")).thenReturn(List.of(member));

            memberService.updateMember(1L, request("{\"version\":3,\"birth_date\":\"1999-02-02\"}"), PERMISSIONS);

            assertThat(member.getNameSuffix()).isEqualTo("99");
        }

        @Test
        @DisplayName("TC-013 동명이인이 없으면 suffix가 있는 회원의 생년월일을 지워도 suffix는 유지한다")
        void birthDateRemovedKeepsSuffix() {
            Member member = locked(member(1L, "가", 27, Track.ANALYSIS, Status.ACTIVE, "98", LocalDate.of(1998, 1, 1)));
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "가")).thenReturn(List.of(member));

            memberService.updateMember(1L, request("{\"version\":3,\"birth_date\":null}"), PERMISSIONS);

            assertThat(member.getBirthDate()).isNull();
            assertThat(member.getNameSuffix()).isEqualTo("98");
        }

        @Test
        @DisplayName("TC-014 [예외] 동명이인이 있는데 생년월일을 지우면 409 MEMBER_NAME_CONFLICT")
        void birthDateRemovedWithDuplicate() {
            Member member = locked(member(1L, "가", 27, Track.ANALYSIS, Status.ACTIVE, "98", LocalDate.of(1998, 1, 1)));
            Member other = member(2L, "가", 27, Track.ANALYSIS, Status.COMPLETED, "99", LocalDate.of(1999, 1, 1));
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "가")).thenReturn(List.of(member, other));

            assertError(() -> memberService.updateMember(1L, request("{\"version\":3,\"birth_date\":null}"), PERMISSIONS),
                    ErrorCode.MEMBER_NAME_CONFLICT);
            assertThat(member.getBirthDate()).isEqualTo(LocalDate.of(1998, 1, 1));
        }

        @Test
        @DisplayName("TC-015 [예외] 인적사항 정정으로 동명이인이 생기면 수정 후 값으로 suffix를 정하고, 겹치면 409 MEMBER_NAME_CONFLICT")
        void identityCorrectionConflict() {
            locked(member(1L, "가", 27, Track.ANALYSIS, Status.COMPLETED, null, LocalDate.of(1998, 1, 1)));
            Member other = member(2L, "나", 27, Track.ANALYSIS, Status.COMPLETED, null, LocalDate.of(1998, 6, 6));
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "나")).thenReturn(List.of(other));

            assertError(() -> memberService.updateMember(1L, request("{\"version\":3,\"name\":\"나\"}"), PERMISSIONS),
                    ErrorCode.MEMBER_NAME_CONFLICT);
            assertThat(other.getNameSuffix()).isNull();
        }

        @Test
        @DisplayName("TC-016 [예외] version 말고 보낸 필드가 없으면 400 INVALID_INPUT_VALUE")
        void emptyRequest() {
            assertError(() -> memberService.updateMember(1L, request("{\"version\":3}"), PERMISSIONS),
                    ErrorCode.INVALID_INPUT_VALUE);
            verify(memberRepository, never()).findLiveByIdForUpdate(anyLong());
        }

        @Test
        @DisplayName("TC-017 [예외] 필수 항목(name, term, track, status)에 null, 공백 이름, track=ALL → 400 INVALID_INPUT_VALUE")
        void requiredFieldRules() {
            for (String json : List.of(
                    "{\"version\":3,\"name\":null}", "{\"version\":3,\"term\":null}",
                    "{\"version\":3,\"track\":null}", "{\"version\":3,\"status\":null}",
                    "{\"version\":3,\"name\":\"   \"}", "{\"version\":3,\"track\":\"ALL\"}")) {
                assertError(() -> memberService.updateMember(1L, request(json), PERMISSIONS), ErrorCode.INVALID_INPUT_VALUE);
            }
            verify(memberRepository, never()).findLiveByIdForUpdate(anyLong());
        }

        @Test
        @DisplayName("TC-031 인적사항 정정과 탈퇴를 함께 하면 대상 member → 동명이인 member → 현재 그룹장 조회 → admin 순서로 잠그고 읽는다")
        void lockOrderMemberBeforeLeaderBeforeAdmin() {
            Member member = locked(member(5L, "가", 27, Track.ANALYSIS, Status.COMPLETED, null, LocalDate.of(1998, 1, 1)));
            Member other = member(2L, "나", 27, Track.ANALYSIS, Status.COMPLETED, null, LocalDate.of(1999, 6, 6));
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "나")).thenReturn(List.of(other));
            when(adminRepository.findLiveByMemberIdForUpdate(5L)).thenReturn(Optional.empty());

            memberService.updateMember(5L, request("{\"version\":3,\"name\":\"나\",\"status\":\"WITHDRAWN\"}"),
                    PERMISSIONS);

            InOrder order = inOrder(memberRepository, attendanceRelations, adminRepository);
            order.verify(memberRepository).findLiveByIdForUpdate(5L);
            order.verify(memberRepository).findSameIdentityForUpdate(27, Track.ANALYSIS, "나");
            order.verify(attendanceRelations).isCurrentGroupLeader(5L);
            order.verify(adminRepository).findLiveByMemberIdForUpdate(5L);
            order.verify(memberRepository).flush();
            // member 잠금 앞이나 그룹장 조회 앞에 다른 일반 읽기가 끼어들지 않는다.
            verifyNoMoreInteractions(memberRepository, attendanceRelations, adminRepository);
            assertThat(member.getStatus()).isEqualTo(Status.WITHDRAWN);
            assertThat(member.getNameSuffix()).isEqualTo("98");
            assertThat(other.getNameSuffix()).isEqualTo("99");
        }

        @Test
        @DisplayName("TC-032 [예외] 생년월일 정정과 제명을 함께 하는데 현재 그룹장이면 동명이인 member까지 잠근 뒤 admin을 잠그지 않고 409 MEMBER_IS_GROUP_LEADER")
        void leaderRejectedBeforeAdminLock() {
            Member member = locked(member(1L, "가", 27, Track.ANALYSIS, Status.COMPLETED, "98", LocalDate.of(1998, 1, 1)));
            when(memberRepository.findSameIdentityForUpdate(27, Track.ANALYSIS, "가")).thenReturn(List.of(member));
            when(attendanceRelations.isCurrentGroupLeader(1L)).thenReturn(true);

            assertError(() -> memberService.updateMember(1L,
                            request("{\"version\":3,\"birth_date\":\"1999-02-02\",\"status\":\"EXPELLED\"}"), PERMISSIONS),
                    ErrorCode.MEMBER_IS_GROUP_LEADER);

            InOrder order = inOrder(memberRepository, attendanceRelations);
            order.verify(memberRepository).findLiveByIdForUpdate(1L);
            order.verify(memberRepository).findSameIdentityForUpdate(27, Track.ANALYSIS, "가");
            order.verify(attendanceRelations).isCurrentGroupLeader(1L);
            verifyNoMoreInteractions(memberRepository, attendanceRelations, adminRepository);
            assertThat(member.getBirthDate()).isEqualTo(LocalDate.of(1998, 1, 1));
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-04 동아리원 오등록 삭제")
    class DeleteMember {

        @Test
        @DisplayName("TC-001 참조가 없으면 대상 회원만 soft delete한다. 대상 status로 권한을 판정한다")
        void success() {
            Member member = member(1L, "가", Status.COMPLETED);
            when(memberRepository.findLiveByIdForUpdate(1L)).thenReturn(Optional.of(member));

            memberService.deleteMember(1L, PERMISSIONS);

            assertThat(member.isDeleted()).isTrue();
            verify(scopeGuard).checkMemberWrite(PERMISSIONS, Set.of(Status.COMPLETED));
        }

        @Test
        @DisplayName("TC-002 [예외] 계정이 참조하면(삭제된 계정 포함) 409 MEMBER_HAS_ADMIN_REFERENCES")
        void adminReference() {
            Member member = member(1L, "가", Status.ACTIVE);
            when(memberRepository.findLiveByIdForUpdate(1L)).thenReturn(Optional.of(member));
            when(adminRepository.existsByMemberId(1L)).thenReturn(true);

            assertError(() -> memberService.deleteMember(1L, PERMISSIONS), ErrorCode.MEMBER_HAS_ADMIN_REFERENCES);
            assertThat(member.isDeleted()).isFalse();
        }

        @Test
        @DisplayName("TC-003 [예외] 살아 있는 반기 등록이 있으면 409 MEMBER_HAS_ENROLLMENTS")
        void enrollment() {
            when(memberRepository.findLiveByIdForUpdate(1L)).thenReturn(Optional.of(member(1L, "가", Status.ACTIVE)));
            when(attendanceRelations.hasLiveEnrollment(1L)).thenReturn(true);

            assertError(() -> memberService.deleteMember(1L, PERMISSIONS), ErrorCode.MEMBER_HAS_ENROLLMENTS);
        }

        @Test
        @DisplayName("TC-004 [예외] 없거나 이미 삭제된 회원 → 404 MEMBER_NOT_FOUND")
        void notFound() {
            when(memberRepository.findLiveByIdForUpdate(1L)).thenReturn(Optional.empty());

            assertError(() -> memberService.deleteMember(1L, PERMISSIONS), ErrorCode.MEMBER_NOT_FOUND);
        }
    }

    // ──────────────────────────────────────────────
    @Nested
    @DisplayName("MEM-08 기수 일괄 수료 처리")
    class CompleteTerm {

        private MemberCompletionRequest request(int term) {
            return read("{\"term\":" + term + "}", MemberCompletionRequest.class);
        }

        @Test
        @DisplayName("TC-001 대상 전원을 COMPLETED로 바꾸고 처리 인원을 돌려준다. HOST 계정은 막지 않는다")
        void success() {
            Member a = member(1L, "가", Status.ACTIVE);
            Member b = member(2L, "나", Status.ACTIVE);
            when(memberRepository.findActiveByTermForUpdate(27)).thenReturn(List.of(a, b));
            when(adminRepository.findAllByMemberIdInAndDeletedAtIsNull(List.of(1L, 2L)))
                    .thenReturn(List.of(admin(10L, 2L, Admin.Role.HOST, Admin.TeamName.그룹리더, false)));

            MemberCompletionResponse result = memberService.completeTerm(request(27));

            assertThat(result.term()).isEqualTo(27);
            assertThat(result.completedCount()).isEqualTo(2);
            assertThat(a.getStatus()).isEqualTo(Status.COMPLETED);
            assertThat(b.getStatus()).isEqualTo(Status.COMPLETED);
        }

        @Test
        @DisplayName("TC-002 [예외] 대상이 없으면 409 MEMBER_NO_ACTIVE_IN_TERM")
        void noTarget() {
            when(memberRepository.findActiveByTermForUpdate(27)).thenReturn(List.of());

            assertError(() -> memberService.completeTerm(request(27)), ErrorCode.MEMBER_NO_ACTIVE_IN_TERM);
        }

        @Test
        @DisplayName("TC-003 [예외] 한 명이라도 활성 운영진 계정이 있으면 409 MEMBER_HAS_OPERATOR_ADMIN으로 전체를 거부한다")
        void operatorRejectsAll() {
            Member a = member(1L, "가", Status.ACTIVE);
            Member b = member(2L, "나", Status.ACTIVE);
            when(memberRepository.findActiveByTermForUpdate(27)).thenReturn(List.of(a, b));
            when(adminRepository.findAllByMemberIdInAndDeletedAtIsNull(List.of(1L, 2L)))
                    .thenReturn(List.of(admin(10L, 2L, Admin.Role.SUPER, Admin.TeamName.대표진, true)));

            assertError(() -> memberService.completeTerm(request(27)), ErrorCode.MEMBER_HAS_OPERATOR_ADMIN);
            assertThat(a.getStatus()).isEqualTo(Status.ACTIVE);
            assertThat(b.getStatus()).isEqualTo(Status.ACTIVE);
        }
    }
}
