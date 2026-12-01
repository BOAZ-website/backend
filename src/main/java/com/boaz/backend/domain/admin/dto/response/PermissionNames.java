package com.boaz.backend.domain.admin.dto.response;

import com.boaz.backend.global.security.authz.Permission;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/** 권한 목록 응답은 모두 {@link Permission} 선언 순서다. 권한 수정 화면이 이 순서대로 표시한다. */
final class PermissionNames {

    private PermissionNames() {
    }

    static List<String> inDeclarationOrder(Collection<Permission> permissions) {
        return permissions.stream()
                .sorted(Comparator.naturalOrder())
                .map(Permission::name)
                .toList();
    }
}
