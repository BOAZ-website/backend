package com.boaz.backend.global.security.authz;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Set;

/**
 * 3층 — 대상을 봐야만 갈리는 범위 판정. 2층({@code @PreAuthorize})은 permission 보유 여부만 보고 DB를
 * 조회하지 않으며, "누구를/무엇을" 대상으로 하느냐는 전부 여기로 모인다.
 *
 * <p><b>분기를 서비스 본문에 쓰지 않는다.</b> "전체 권한이면 통과"라는 규칙이 호출부마다 반복되지 않도록 한다.
 * 서비스는 {@code check*}를 부르기만 한다.
 *
 * <p><b>넓은 permission을 먼저 본다.</b> 순서가 뒤집히면 전체 권한자가 "본인 부문 아님"으로 거부된다.
 *
 * <p><b>권한을 다시 계산하지 않고 받는다.</b> 유효 권한은 매 요청 {@code AdminUserDetailsService}가
 * 이미 계산해 {@code AdminUserDetails}에 담아 두므로, 여기서 {@code EffectivePermissions}를 또 부르면
 * 같은 오버라이드 조회가 한 번 더 나간다. 같은 요청 안에서 주체의 권한이 바뀌는 경로도 없다 —
 * 오버라이드 삭제는 <b>대상</b> 계정에 대해, 그것도 이 판정을 통과한 뒤에 일어난다.
 *
 * <p>인자는 {@code AdminUserDetails}가 아니라 {@code Set<Permission>}이다. 3층 판정에 필요한 것은
 * 권한 집합뿐이고, 이 클래스가 Spring Security의 principal 타입을 알 이유가 없다.
 *
 * <p>판정 축은 넷인데 이 클래스가 갖는 것은 셋이다.
 * <ul>
 *   <li>축 ① 부문 — {@link #checkTrack}</li>
 *   <li>축 ② 담당 그룹 — <b>이번 범위 밖.</b> {@code admin_group_leader ⋈ activity_group}으로 그룹 타입까지
 *       확인하고 주차 경과 조건이 딸리는 판정인데, 출결 도메인과 {@code activity_group}이 아직 없어 호출부가
 *       없다 </li>
 *   <li>축 ③ 본인과 대상 계정의 role — {@link #checkAccountRead}, {@link #checkPasswordWrite},
 *       {@link #checkOperatorTeamWrite}, {@link #checkPermissionWrite}</li>
 *   <li>축 ④ 대상 회원 상태: {@link #checkMemberRead}, {@link #checkMemberWrite}</li>
 * </ul>
 */
@Component
public class ScopeGuard {

    /**
     * 축 ① 부문 — 서류 평가. 전 부문 권한자는 대상 부문과 무관하게 통과하고, 그렇지 않으면 본인 부문만 통과한다.
     *
     * @param permissions 주체의 유효 권한. {@code AdminUserDetails.getPermissions()}를 그대로 넘긴다
     * @param targetTrack 평가 대상 지원자의 부문
     */
    public void checkTrack(Admin admin, Set<Permission> permissions, Track targetTrack) {
        if (permissions.contains(Permission.EVALUATION_ALL_TRACK_WRITE)) {
            return;
        }
        if (admin.getTrack() != targetTrack) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
    }

    /**
     * 축 ③ 본인 — 계정 단건 조회(ADMIN-03). 2층에서 {@code ADMIN_ACCOUNT_READ}·{@code HOST_ACCOUNT_READ}·
     * {@code ADMIN_ACCOUNT_SELF_READ} 중 하나로 통과시킨 뒤, 서비스가 읽은 대상 계정의 role로 판정한다.
     * 운영진을 겸하는 그룹 리더는 role이 운영진이라 {@code ADMIN_ACCOUNT_READ}가 필요하다.
     * {@code GET /accounts/me}에는 붙이지 않는다. 주체 자신을 돌려주는 엔드포인트라 대상 판정이 없다.
     *
     * @param permissions 주체의 유효 권한. {@code AdminUserDetails.getPermissions()}를 그대로 넘긴다
     * @param target      삭제되지 않은 대상 계정. 서비스가 DB에서 읽은 값이다
     */
    public void checkAccountRead(Admin admin, Set<Permission> permissions, Admin target) {
        if (admin.getId().equals(target.getId()) && permissions.contains(Permission.ADMIN_ACCOUNT_SELF_READ)) {
            return;
        }
        Permission required = target.isOperator() ? Permission.ADMIN_ACCOUNT_READ : Permission.HOST_ACCOUNT_READ;
        if (!permissions.contains(required)) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
    }

    /**
     * 비밀번호 변경·초기화(ADMIN-06). 2층에서 {@code ADMIN_ACCOUNT_WRITE}·{@code HOST_ACCOUNT_WRITE}·
     * {@code ADMIN_ACCOUNT_SELF_WRITE} 중 하나로 통과시킨 뒤, 가진 권한 중 하나라도 대상을 허용하면 통과한다.
     * {@code HOST_ACCOUNT_WRITE}는 role이 HOST인 계정만 허용한다. 운영진을 겸하는 그룹 리더의 계정은 운영진이다.
     *
     * @param permissions 주체의 유효 권한. {@code AdminUserDetails.getPermissions()}를 그대로 넘긴다
     * @param target      삭제되지 않은 대상 계정. 서비스가 DB에서 읽은 값이다
     */
    public void checkPasswordWrite(Admin admin, Set<Permission> permissions, Admin target) {
        if (permissions.contains(Permission.ADMIN_ACCOUNT_WRITE)) {
            return;
        }
        if (permissions.contains(Permission.HOST_ACCOUNT_WRITE) && target.getRole() == Admin.Role.HOST) {
            return;
        }
        if (permissions.contains(Permission.ADMIN_ACCOUNT_SELF_WRITE) && admin.getId().equals(target.getId())) {
            return;
        }
        throw new CustomException(ErrorCode.ACCESS_DENIED);
    }

    /**
     * 운영진 팀·팀장 여부 수정(ADMIN-04)의 대상 role. MASTER 이관은 SQL로만 하고, HOST 계정의 운영진 전환은
     * ADMIN-02에서 하므로 둘 다 거부한다. 본인 계정 판정은 에러 코드가 달라서({@code CANNOT_MODIFY_OWN_ROLE})
     * 서비스가 따로 한다.
     *
     * @param targetRole 삭제되지 않은 대상 계정의 role. 서비스가 DB에서 읽은 값이다
     */
    public void checkOperatorTeamWrite(Admin.Role targetRole) {
        if (targetRole == Admin.Role.MASTER || targetRole == Admin.Role.HOST) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
    }

    /**
     * 계정별 커스텀 권한 저장(ADMIN-12). 다른 사람의 SUPER·TEAM 계정만 바꿀 수 있다. 본인 계정과 MASTER·HOST 계정은
     * 빈 목록으로 초기화하는 요청도 거부한다.
     *
     * @param target 삭제되지 않은 대상 계정. 서비스가 DB에서 읽은 값이다
     */
    public void checkPermissionWrite(Admin admin, Admin target) {
        if (admin.getId().equals(target.getId()) || !target.isPermissionCustomizable()) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
    }

    /**
     * 축 ④ 동아리원 조회.
     *
     * @param statuses 목록 조회는 요청한 status들, 단건 조회는 대상 회원의 status 하나
     */
    public void checkMemberRead(Set<Permission> permissions, Collection<Member.Status> statuses) {
        if (permissions.contains(Permission.MEMBER_ALL_READ)) {
            return;
        }
        boolean activeOnly = statuses.stream().allMatch(status -> status == Member.Status.ACTIVE);
        if (!activeOnly || !permissions.contains(Permission.MEMBER_ACTIVE_READ)) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
    }

    /**
     * 축 ④ 동아리원 등록, 수정, 삭제. 조회와 달리 전체 기수 관리 권한이 활동 기수 관리 권한을 포함하지 않는다.
     *
     * @param statuses 등록은 요청 status, 수정은 변경 전과 후 status, 삭제는 대상 status
     */
    public void checkMemberWrite(Set<Permission> permissions, Collection<Member.Status> statuses) {
        boolean touchesActive = statuses.stream().anyMatch(status -> status == Member.Status.ACTIVE);
        Permission required = touchesActive ? Permission.MEMBER_ACTIVE_WRITE : Permission.MEMBER_ALL_WRITE;
        if (!permissions.contains(required)) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
    }
}
