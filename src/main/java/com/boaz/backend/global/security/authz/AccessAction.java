package com.boaz.backend.global.security.authz;

/**
 * 객체 단위 인가({@link ScopeGuard})에 넘기는 동작. 같은 대상이라도 조회와 쓰기에 필요한 permission이 다르다.
 * 담당 그룹 판정({@link ScopeGuard#checkGroupEntry})과 제출 검토 판정({@link ScopeGuard#checkSubmissionReview})이 쓴다.
 * 삭제는 기능 단위 인가({@code @PreAuthorize})에서 따로 막으므로 값이 없다.
 */
public enum AccessAction {
    READ,
    WRITE
}
