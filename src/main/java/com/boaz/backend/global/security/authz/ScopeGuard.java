package com.boaz.backend.global.security.authz;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository;
import com.boaz.backend.domain.admin.repository.AdminGroupLeaderRepository.CurrentGroupLeader;
import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.domain.attendance.entity.ActivitySeason;
import com.boaz.backend.domain.attendance.service.SeasonSchedule;
import com.boaz.backend.domain.member.entity.Member;
import com.boaz.backend.global.common.enums.Track;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Objects;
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
 * <p>주체의 권한은 {@code AdminUserDetails}가 이미 계산한 집합을 받는다. 여기서 다시 계산하면 같은 오버라이드 조회가
 * 한 번 더 나간다. 대상 계정과 role은 서비스가 DB에서 읽은, 삭제되지 않은 계정의 값을 받는다.
 *
 * <p>판정 축은 넷이다. 설계문서(HOST 설계 6절)는 2층을 "기능 단위 인가", 3층을 "객체 단위 인가"라고 부른다.
 * <ul>
 *   <li>축 ① 부문 — {@link #checkTrack}</li>
 *   <li>축 ② 담당 그룹 — {@link #checkGroupEntry}(HOST 출결 입력), 제출이 속한 그룹 종류 —
 *       {@link #checkSubmissionReview}(제출 검토). 이 축만 DB를 읽는다(현재 그룹장 조회 1회)</li>
 *   <li>축 ③ 본인과 대상 계정의 role — {@link #checkAccountRead}, {@link #checkPasswordWrite},
 *       {@link #checkOperatorTeamWrite}, {@link #checkPermissionWrite}</li>
 *   <li>축 ④ 대상 회원 상태: {@link #checkMemberRead}, {@link #checkMemberWrite}</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class ScopeGuard {

    private final AdminGroupLeaderRepository leaderRepository;

    /**
     * 축 ① 부문 — 서류 평가.
     *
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
     */
    public void checkOperatorTeamWrite(Admin.Role targetRole) {
        if (targetRole == Admin.Role.MASTER || targetRole == Admin.Role.HOST) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
    }

    /**
     * 계정별 커스텀 권한 저장(ADMIN-12). 다른 사람의 SUPER·TEAM 계정만 바꿀 수 있다. 본인 계정과 MASTER·HOST 계정은
     * 빈 목록으로 초기화하는 요청도 거부한다.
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

    /**
     * 축 ② 담당 그룹 — HOST 출결 입력(ATT-67~71의 그룹 조회·제출). 서비스가 그룹·반기를 읽고 그룹·주차 검증(그룹 종류,
     * 반기·기간 안 주차 등 누가 호출해도 같은 검증)을 한 뒤 부른다. 쓰기(제출)는 잠그기 전 사전 검사에서도 부르고,
     * {@code GroupWriteGuard}로 반기 S → 그룹 X를 잠근 뒤 잠근 값으로 다시 부른다(ADV 제출
     * {@code AdvLeaderSubmissionWriter}). 주차를 읽기 전에는 1~3단계만 보는 {@link #checkGroupLeader}를 쓴다. 반기를 잠글 때
     * ({@code SeasonWriteGuard#lockForWrite}) 나는 ARCHIVED 반기의 409 {@code SEASON_ARCHIVED}를 그대로 알릴지 403으로
     * 바꿀지는 부르는 쪽이 정한다(ADV 제출은 다른 팀이 있는지 알리지 않도록 403). 여기까지 온 ARCHIVED 반기는 3단계의 403이
     * 된다. 판정 순서와 실패 응답:
     * <ol>
     *   <li>그룹 종류·동작의 담당 그룹 permission({@code ATTENDANCE_*_ENTRY_OWN_GROUP_*})이 없으면 403</li>
     *   <li>요청 계정의 회원이 이 그룹의 현재 그룹장이 아니면 403(해임된 그룹장, 다른 그룹 그룹장 포함)</li>
     *   <li>그룹이 삭제됐거나 반기가 ACTIVE가 아니면 403</li>
     *   <li>(쓰기, ADV 팀만) 리더 입력 시작 주차 전이면 409 {@code LEADER_ENTRY_NOT_OPEN}</li>
     * </ol>
     *
     * <p>명세(ATT-67~71)를 따라 설계 5.3과 다르게 정했다(#285 오너 결정 2026-12-24).
     * <ul>
     *   <li>모든 그룹 permission으로 통과시키는 단계가 없다. 리더 경로는 HOST 전용이고 운영진은 운영진 화면(ATT-41·42·48·50)을
     *       쓴다. 운영진이 그룹장을 겸하면 리더십 파생으로 담당 그룹 permission을 받아 자기 그룹만 통과한다.</li>
     *   <li>그룹 조건은 반기 ACTIVE다. 스터디 운영 기간이 끝나도 반기가 ACTIVE면 제출할 수 있다(ATT-70·71, 출결 담당 결정
     *       2026-12-19). 유효 권한의 리더십 파생({@link EffectivePermissions})과 같은 기준이다.</li>
     *   <li>주차 마감은 막지 않는다. 마감 뒤 제출은 지각 제출로 표시한다(ATT-69·71, 2026-12-09). {@code WEEK_CLOSED}는 없다.</li>
     *   <li>미래 주차(409 {@code WEEK_NOT_STARTED})·휴강 주차 판정은 제출 서비스가 한다.</li>
     * </ul>
     *
     * <p>ADV 리더 입력 시작 주차는 반기 {@code adv_leader_entry_from_week_no}(ADV 활동 주차 번호)다. 번호가 없거나, 주차의 ADV
     * 활동 주차 번호가 그보다 작거나, ADV 1주차 전 주차면 막는다. 휴강 주차는 바로 앞 ADV 활동 주차 번호로 판정한다
     * ({@link SeasonSchedule#isAdvLeaderEntryOpen}, ATT-08·68·69와 같은 기준).
     *
     * @param group    서비스가 읽은 대상 그룹
     * @param season   그 그룹의 반기
     * @param schedule ADV 팀 쓰기에서만 쓴다. 그 반기의 주차 계산. 그 밖에는 null이어도 된다
     * @param weekNo   ADV 팀 쓰기에서만 쓴다. 제출 주차의 공통 주차 번호({@code season_week.week_no})
     */
    public void checkGroupEntry(Admin admin, Set<Permission> permissions, ActivityGroup group, ActivitySeason season,
                                AccessAction action, SeasonSchedule schedule, Integer weekNo) {
        checkGroupLeader(admin, permissions, group, season, action);
        if (action == AccessAction.WRITE && group.getGroupType() == ActivityGroup.GroupType.ADV_TEAM) {
            if (schedule == null || weekNo == null) {
                throw new IllegalArgumentException("ADV 쓰기에는 주차 계산과 주차 번호가 필요함: group=" + group.getId());
            }
            if (!schedule.isAdvLeaderEntryOpen(weekNo, season.getAdvLeaderEntryFromWeekNo())) {
                throw new CustomException(ErrorCode.LEADER_ENTRY_NOT_OPEN);
            }
        }
    }

    /**
     * {@link #checkGroupEntry}의 1~3단계(담당 그룹 permission, 현재 그룹장, 그룹 삭제 안 됨·반기 ACTIVE)만 본다. 주차를 읽기
     * 전에 403을 먼저 가려야 하는 쓰기(ATT-69: 다른 팀이 있는지 알려 주지 않도록 404 {@code WEEK_NOT_FOUND}보다 403이 먼저)가
     * 부르고, 주차를 읽은 뒤 {@link #checkGroupEntry}로 리더 입력 시작 주차까지 본다.
     */
    public void checkGroupLeader(Admin admin, Set<Permission> permissions, ActivityGroup group, ActivitySeason season,
                                 AccessAction action) {
        if (!Objects.equals(group.getActivitySeasonId(), season.getId())) {
            throw new IllegalArgumentException("그룹의 반기가 아님: group=" + group.getId() + ", season=" + season.getId());
        }
        if (!permissions.contains(ownGroupPermission(group.getGroupType(), action))) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
        if (!isCurrentLeader(admin, group.getId())) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
        if (group.isDeleted() || season.getStatus() != ActivitySeason.Status.ACTIVE) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
    }

    /**
     * 축 ② 제출이 속한 그룹 종류 — 제출 상세 조회·증빙 URL(READ, ATT-44·45), 승인(WRITE, ATT-46). 2층은 ADV·스터디 권한 중
     * 하나만 있어도 통과시키므로, 오버라이드로 한쪽 권한만 가진 계정이 다른 종류의 제출을 다루지 못하게 여기서 다시 본다.
     * 담당 그룹 permission은 보지 않는다. 서비스가 반기 공유 잠금 뒤 제출과 그룹을 읽고 부른다.
     *
     * @param groupType 서비스가 DB에서 읽은 제출 그룹의 종류. 요청값이 아니다
     */
    public void checkSubmissionReview(Set<Permission> permissions, ActivityGroup.GroupType groupType,
                                      AccessAction action) {
        if (!permissions.contains(reviewPermission(groupType, action))) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
    }

    private boolean isCurrentLeader(Admin admin, Long groupId) {
        return admin.getMemberId() != null && leaderRepository.findCurrentLeader(groupId)
                .map(CurrentGroupLeader::getMemberId)
                .filter(admin.getMemberId()::equals)
                .isPresent();
    }

    private static Permission ownGroupPermission(ActivityGroup.GroupType type, AccessAction action) {
        return switch (type) {
            case ADV_TEAM -> action == AccessAction.READ
                    ? Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_READ : Permission.ATTENDANCE_ADV_ENTRY_OWN_GROUP_WRITE;
            case STUDY -> action == AccessAction.READ
                    ? Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_READ : Permission.ATTENDANCE_STUDY_ENTRY_OWN_GROUP_WRITE;
        };
    }

    private static Permission reviewPermission(ActivityGroup.GroupType type, AccessAction action) {
        return switch (type) {
            case ADV_TEAM -> action == AccessAction.READ ? Permission.ATTENDANCE_ADV_READ : Permission.ATTENDANCE_ADV_WRITE;
            case STUDY -> action == AccessAction.READ ? Permission.ATTENDANCE_STUDY_READ : Permission.ATTENDANCE_STUDY_WRITE;
        };
    }
}
