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
import com.boaz.backend.domain.member.dto.response.MemberResponse;
import com.boaz.backend.domain.member.dto.response.MemberVersionResponse;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.domain.member.entity.Member.Status;
import com.boaz.backend.domain.member.repository.MemberRepository;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;
import com.boaz.backend.global.security.authz.ScopeGuard;
import lombok.RequiredArgsConstructor;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * member를 먼저 잠그고 admin은 그다음에 읽는다(출결관리 설계요약 v0.8 5장의 전역 잠금 순서, {@code SeasonWriteGuard}
 * 참고). 회원 수정은 대상 member → 같은 기수·부문·이름의 member(id 오름차순) → 현재 그룹장 조회(잠금 없음) → admin
 * 순서다. 그룹장 조회를 잠금 없이 해도 되는 것은 member 잠금 뒤의 첫 일반 읽기이기 때문이므로, member 잠금 앞에 일반
 * 읽기를 두지 않는다.
 *
 * <p>대상의 기수·부문·이름은 대상을 잠근 뒤에야 알 수 있어서 대상을 동명이인보다 먼저 잠근다. 대상보다 id가 작은
 * 동명이인이 있으면 같은 이름 그룹을 잠그는 다른 요청(회원 등록, 반기 명단 추가 등)과 교착될 수 있다. InnoDB가 한쪽을
 * 되돌리고 진 요청은 409 {@code CONCURRENT_REQUEST_CONFLICT}로 전체 롤백된다. 대상을 미리 일반 읽기로 읽으면 위 전제가
 * 깨지므로 이 순서를 유지한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemberService {

    static final int WITHDRAWN_PAGE_SIZE = 7;

    static final Set<Status> WITHDRAWN_STATUSES = EnumSet.of(Status.WITHDRAWN, Status.NOT_COMPLETED, Status.EXPELLED);

    private final MemberRepository memberRepository;
    private final AdminRepository adminRepository;
    private final MemberAttendanceRelations attendanceRelations;
    private final ScopeGuard scopeGuard;

    public List<MemberDetailResponse> getMembers(Set<Status> statuses, Integer term, Track track,
                                                 Set<Permission> permissions) {
        if (statuses == null || statuses.isEmpty()) {
            throw new CustomException(ErrorCode.MISSING_PARAMETER);
        }
        if (track == Track.ALL) {
            throw new CustomException(ErrorCode.INVALID_PARAMETER_TYPE);
        }
        scopeGuard.checkMemberRead(permissions, statuses);

        List<Member> members = memberRepository.findAllForList(statuses, term, track);
        List<Long> ids = members.stream().map(Member::getId).toList();
        Map<Long, Admin> liveAdmins = liveAdminsByMemberId(ids);
        Map<Long, Track> parallelTracks = attendanceRelations.currentParallelTracks(ids);
        return members.stream()
                .map(m -> MemberDetailResponse.of(m, parallelTracks.get(m.getId()), liveAdmins.get(m.getId())))
                .toList();
    }

    public MemberDetailResponse getMember(Long memberId, Set<Permission> permissions) {
        Member member = memberRepository.findByIdAndDeletedAtIsNull(memberId)
                .orElseThrow(() -> new CustomException(ErrorCode.MEMBER_NOT_FOUND));
        scopeGuard.checkMemberRead(permissions, Set.of(member.getStatus()));

        Admin liveAdmin = adminRepository.findByMemberIdAndDeletedAtIsNull(memberId).orElse(null);
        Track parallelTrack = attendanceRelations.currentParallelTracks(List.of(memberId)).get(memberId);
        return MemberDetailResponse.of(member, parallelTrack, liveAdmin);
    }

    public MemberPageResponse getWithdrawnMembers(int page) {
        if (page < 1) {
            throw new CustomException(ErrorCode.INVALID_PAGINATION);
        }
        Page<Member> result = memberRepository.findPageByStatuses(
                WITHDRAWN_STATUSES, PageRequest.of(page - 1, WITHDRAWN_PAGE_SIZE));
        List<Long> ids = result.getContent().stream().map(Member::getId).toList();
        Map<Long, Track> parallelTracks = attendanceRelations.currentParallelTracks(ids);
        List<MemberResponse> members = result.getContent().stream()
                .map(m -> MemberResponse.of(m, parallelTracks.get(m.getId())))
                .toList();
        return MemberPageResponse.of(result, members);
    }

    public List<MemberOptionResponse> getAccountOptions() {
        List<Member> members = memberRepository.findAllByStatusesOrderByTerm(Set.of(Status.ACTIVE));
        Map<Long, Admin> liveAdmins = liveAdminsByMemberId(members.stream().map(Member::getId).toList());
        return members.stream()
                .filter(m -> {
                    Admin admin = liveAdmins.get(m.getId());
                    return admin == null || !admin.isOperator();
                })
                .map(m -> {
                    Admin host = liveAdmins.get(m.getId());
                    return MemberOptionResponse.of(m, host == null ? null : host.getId());
                })
                .toList();
    }

    @Transactional
    public MemberIdResponse createMember(MemberCreateRequest request, Set<Permission> permissions) {
        if (request.getTrack() == Track.ALL) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        scopeGuard.checkMemberWrite(permissions, Set.of(request.getStatus()));

        String name = request.getName().trim();
        List<Member> sameIdentity = memberRepository.findSameIdentityForUpdate(request.getTerm(), request.getTrack(), name);
        String nameSuffix = resolveNameSuffix(null, request.getBirthDate(), false, sameIdentity);

        Member member = memberRepository.save(Member.builder()
                .name(name).term(request.getTerm()).track(request.getTrack()).nameSuffix(nameSuffix)
                .phone(request.getPhone()).email(request.getEmail()).birthDate(request.getBirthDate())
                .university(request.getUniversity()).major(request.getMajor())
                .sourceUserId(null).status(request.getStatus())
                .build());
        return new MemberIdResponse(member.getId());
    }

    @Transactional
    public MemberVersionResponse updateMember(Long memberId, MemberUpdateRequest request, Set<Permission> permissions) {
        validateUpdateRequest(request);

        Member member = memberRepository.findLiveByIdForUpdate(memberId)
                .orElseThrow(() -> new CustomException(ErrorCode.MEMBER_NOT_FOUND));
        Status before = member.getStatus();
        Status after = valueOr(request.getStatus(), before);
        scopeGuard.checkMemberWrite(permissions, EnumSet.of(before, after));

        if (!member.getVersion().equals(request.getVersion())) {
            throw new CustomException(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }

        String name = request.getName().isPresent() ? request.getName().get().trim() : member.getName();
        Integer term = valueOr(request.getTerm(), member.getTerm());
        Track track = valueOr(request.getTrack(), member.getTrack());
        String phone = valueOr(request.getPhone(), member.getPhone());
        String email = valueOr(request.getEmail(), member.getEmail());
        LocalDate birthDate = valueOr(request.getBirthDate(), member.getBirthDate());
        String university = valueOr(request.getUniversity(), member.getUniversity());
        String major = valueOr(request.getMajor(), member.getMajor());

        boolean identityChanged = !name.equals(member.getName()) || !term.equals(member.getTerm())
                || track != member.getTrack();
        boolean statusChanged = after != before;
        boolean birthDateChanged = !Objects.equals(birthDate, member.getBirthDate());
        boolean profileChanged = birthDateChanged
                || !Objects.equals(phone, member.getPhone()) || !Objects.equals(email, member.getEmail())
                || !Objects.equals(university, member.getUniversity()) || !Objects.equals(major, member.getMajor());

        if (!identityChanged && !statusChanged && !profileChanged) {
            return new MemberVersionResponse(member.getId(), member.getVersion());
        }
        if (identityChanged && before == Status.ACTIVE) {
            throw new CustomException(ErrorCode.MEMBER_IDENTITY_LOCKED);
        }
        // 잠금 순서: member → 현재 그룹장 조회(잠금 없음) → admin. member를 admin보다 먼저 잠근다(클래스 설명 참고).
        List<Member> sameIdentityOthers = List.of();
        if (identityChanged || birthDateChanged) {
            // 대상은 위에서 이미 잠갔다. 같은 기수·부문·이름의 member를 id 오름차순으로 admin보다 먼저 잠근다.
            sameIdentityOthers = memberRepository.findSameIdentityForUpdate(term, track, name).stream()
                    .filter(m -> !m.getId().equals(memberId))
                    .toList();
        }
        if (statusChanged && (after == Status.WITHDRAWN || after == Status.EXPELLED)
                && attendanceRelations.isCurrentGroupLeader(memberId)) {
            // member 잠금 뒤 첫 일반 읽기다. 그룹장을 지정하는 쪽도 member를 먼저 잠그므로 동시에 커밋된 지정을 놓치지 않는다.
            throw new CustomException(ErrorCode.MEMBER_IS_GROUP_LEADER);
        }
        Admin liveAdmin = null;
        if (statusChanged || identityChanged) {
            // 인적사항을 복사하는 동안 계정 삭제(ADMIN-05)가 끼어들어 deleted_at이 되돌아가지 않게 잠근다.
            liveAdmin = adminRepository.findLiveByMemberIdForUpdate(memberId).orElse(null);
        }
        if (statusChanged) {
            checkAccountRestriction(after, liveAdmin);
        }

        String nameSuffix = member.getNameSuffix();
        if (identityChanged || birthDateChanged) {
            nameSuffix = resolveNameSuffix(member.getNameSuffix(), birthDate, birthDateChanged, sameIdentityOthers);
        }

        member.correctIdentity(name, term, track);
        member.changeStatus(after);
        member.updateProfile(phone, email, birthDate, university, major);
        member.assignNameSuffix(nameSuffix);
        if (identityChanged && liveAdmin != null) {
            // admin에 복사해 둔 인적사항도 고친다. 대상이 ACTIVE가 아니므로 이 계정은 HOST다.
            liveAdmin.copyIdentity(name, track, term);
        }
        memberRepository.flush();
        return new MemberVersionResponse(member.getId(), member.getVersion());
    }

    private void validateUpdateRequest(MemberUpdateRequest request) {
        if (request.hasNoChangeField()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (isPresentNull(request.getName()) || isPresentNull(request.getTerm())
                || isPresentNull(request.getTrack()) || isPresentNull(request.getStatus())) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (request.getName().isPresent() && request.getName().get().isBlank()) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
        if (request.getTrack().isPresent() && request.getTrack().get() == Track.ALL) {
            throw new CustomException(ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    /** 상태 변경 제한 중 계정 조건. 현재 그룹장 조건은 admin을 잠그기 전에 {@link #updateMember}에서 먼저 본다. */
    private void checkAccountRestriction(Status after, Admin liveAdmin) {
        switch (after) {
            case COMPLETED, NOT_COMPLETED -> {
                if (liveAdmin != null && liveAdmin.isOperator()) {
                    throw new CustomException(ErrorCode.MEMBER_HAS_OPERATOR_ADMIN);
                }
            }
            case WITHDRAWN, EXPELLED -> {
                if (liveAdmin != null) {
                    throw new CustomException(ErrorCode.MEMBER_HAS_ACTIVE_ADMIN);
                }
            }
            case ACTIVE -> {
            }
        }
    }

    /** 다른 회원의 name_suffix는 그대로 둔다. */
    @Transactional
    public void deleteMember(Long memberId, Set<Permission> permissions) {
        Member member = memberRepository.findLiveByIdForUpdate(memberId)
                .orElseThrow(() -> new CustomException(ErrorCode.MEMBER_NOT_FOUND));
        scopeGuard.checkMemberWrite(permissions, Set.of(member.getStatus()));

        if (attendanceRelations.hasLiveEnrollment(memberId)) {
            throw new CustomException(ErrorCode.MEMBER_HAS_ENROLLMENTS);
        }
        if (adminRepository.existsByMemberId(memberId)) {
            throw new CustomException(ErrorCode.MEMBER_HAS_ADMIN_REFERENCES);
        }
        member.softDelete();
    }

    @Transactional
    public MemberCompletionResponse completeTerm(MemberCompletionRequest request) {
        List<Member> targets = memberRepository.findActiveByTermForUpdate(request.getTerm());
        if (targets.isEmpty()) {
            throw new CustomException(ErrorCode.MEMBER_NO_ACTIVE_IN_TERM);
        }
        boolean hasOperator = adminRepository
                .findAllByMemberIdInAndDeletedAtIsNull(targets.stream().map(Member::getId).toList())
                .stream().anyMatch(Admin::isOperator);
        if (hasOperator) {
            throw new CustomException(ErrorCode.MEMBER_HAS_OPERATOR_ADMIN);
        }
        targets.forEach(m -> m.changeStatus(Status.COMPLETED));
        return new MemberCompletionResponse(request.getTerm(), targets.size());
    }

    /**
     * 대상의 name_suffix를 정하고, suffix가 없던 동명이인에게도 생년월일로 부여한다.
     * 동명이인이 없으면 기존 suffix를 유지하되, 생년월일을 고쳤으면 고친 연도로 바꾸고 지웠으면 그대로 둔다.
     *
     * @param others 대상을 뺀 같은 기수, 부문, 이름의 회원. 잠근 상태로 넘긴다
     */
    private String resolveNameSuffix(String currentSuffix, LocalDate birthDate, boolean birthDateChanged,
                                     List<Member> others) {
        if (others.isEmpty()) {
            if (currentSuffix != null && birthDateChanged && birthDate != null) {
                return suffixOf(birthDate);
            }
            return currentSuffix;
        }

        String targetSuffix = (birthDateChanged || currentSuffix == null) ? suffixOf(birthDate) : currentSuffix;
        if (targetSuffix == null) {
            throw new CustomException(ErrorCode.MEMBER_NAME_CONFLICT);
        }
        Set<String> seen = new HashSet<>();
        seen.add(targetSuffix);
        Map<Member, String> toAssign = new LinkedHashMap<>();
        for (Member other : others) {
            String suffix = other.getNameSuffix();
            if (suffix == null) {
                suffix = suffixOf(other.getBirthDate());
                if (suffix == null) {
                    throw new CustomException(ErrorCode.MEMBER_NAME_CONFLICT);
                }
                toAssign.put(other, suffix);
            }
            if (!seen.add(suffix)) {
                throw new CustomException(ErrorCode.MEMBER_NAME_CONFLICT);
            }
        }
        toAssign.forEach(Member::assignNameSuffix);
        return targetSuffix;
    }

    static String suffixOf(LocalDate birthDate) {
        return birthDate == null ? null : String.format("%02d", birthDate.getYear() % 100);
    }

    private Map<Long, Admin> liveAdminsByMemberId(Collection<Long> memberIds) {
        if (memberIds.isEmpty()) {
            return Map.of();
        }
        return adminRepository.findAllByMemberIdInAndDeletedAtIsNull(memberIds).stream()
                .collect(Collectors.toMap(Admin::getMemberId, Function.identity()));
    }

    private static <T> T valueOr(JsonNullable<T> field, T current) {
        return field.isPresent() ? field.get() : current;
    }

    private static boolean isPresentNull(JsonNullable<?> field) {
        return field.isPresent() && field.get() == null;
    }
}
