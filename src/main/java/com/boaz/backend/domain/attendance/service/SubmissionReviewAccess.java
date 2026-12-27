package com.boaz.backend.domain.attendance.service;

import com.boaz.backend.domain.attendance.entity.ActivityGroup;
import com.boaz.backend.global.exception.CustomException;
import com.boaz.backend.global.exception.ErrorCode;
import com.boaz.backend.global.security.authz.Permission;

import java.util.Set;

/**
 * 운영진의 제출 확인(ATT-44·45)·승인(ATT-46) 3층 판정. 2층은 ADV·스터디 출결 권한(조회는 READ, 승인은 WRITE) 중 하나만 보고, 여기서 실제 제출 그룹의 종류에 맞는 권한을
 * 본다.
 *
 * <p>제출 공통 판정({@code ScopeGuard#checkSubmissionReview})은 #285에서 만든다. 그 판정이 생기면 호출하는 쪽을 그쪽으로 옮긴다.
 */
final class SubmissionReviewAccess {

    private SubmissionReviewAccess() {
    }

    /** ADV 팀이면 {@code ATTENDANCE_ADV_READ}, 스터디면 {@code ATTENDANCE_STUDY_READ}. 없으면 403. */
    static void checkRead(Set<Permission> permissions, ActivityGroup.GroupType groupType) {
        check(permissions, groupType == ActivityGroup.GroupType.ADV_TEAM
                ? Permission.ATTENDANCE_ADV_READ : Permission.ATTENDANCE_STUDY_READ);
    }

    /** 승인(ATT-46). ADV 팀이면 {@code ATTENDANCE_ADV_WRITE}, 스터디면 {@code ATTENDANCE_STUDY_WRITE}. 없으면 403. */
    static void checkWrite(Set<Permission> permissions, ActivityGroup.GroupType groupType) {
        check(permissions, groupType == ActivityGroup.GroupType.ADV_TEAM
                ? Permission.ATTENDANCE_ADV_WRITE : Permission.ATTENDANCE_STUDY_WRITE);
    }

    private static void check(Set<Permission> permissions, Permission required) {
        if (!permissions.contains(required)) {
            throw new CustomException(ErrorCode.ACCESS_DENIED);
        }
    }
}
