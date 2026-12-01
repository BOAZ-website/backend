package com.boaz.backend.domain.admin.dto.request;

import com.boaz.backend.domain.admin.entity.AdminPermissionOverride;
import com.boaz.backend.global.common.BaseRequest;
import com.boaz.backend.global.security.authz.Permission;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

import java.util.List;

/** 커스텀 설정 전체. 빠진 기존 항목은 지우고, 빈 배열은 커스텀 설정을 모두 지운다. */
@Getter
public class AdminPermissionUpdateRequest extends BaseRequest {

    @NotNull(message = "overrides는 필수입니다.")
    @Valid
    @Schema(description = "커스텀 설정 전체. 빈 배열 허용")
    private List<@NotNull(message = "overrides에 null 항목을 넣을 수 없습니다.") Item> overrides;

    @Getter
    public static class Item extends BaseRequest {

        @NotNull(message = "permission은 필수입니다.")
        @JsonDeserialize(using = AdminRequestValueDeserializer.class)
        @Schema(description = "권한 이름. _OWN_GROUP_ 권한과 중복 값은 보낼 수 없음", example = "CONTENT_WRITE")
        private Permission permission;

        @NotNull(message = "effect는 필수입니다.")
        @JsonDeserialize(using = AdminRequestValueDeserializer.class)
        @Schema(description = "GRANT(추가) 또는 REVOKE(회수)", example = "GRANT")
        private AdminPermissionOverride.Effect effect;
    }
}
