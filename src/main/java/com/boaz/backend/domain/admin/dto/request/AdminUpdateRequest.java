package com.boaz.backend.domain.admin.dto.request;

import com.boaz.backend.domain.admin.entity.Admin;
import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import org.openapitools.jackson.nullable.JsonNullable;

/**
 * 두 필드 모두 필수 항목이라 생략하면 유지하고, 명시적 null은 서비스가 400으로 거부한다.
 * 하나 이상 보내야 하고, 팀이 실제로 바뀌면 {@code is_leader}도 함께 보내야 한다.
 */
@Getter
public class AdminUpdateRequest extends BaseRequest {

    @JsonDeserialize(using = AdminRequestValueDeserializer.class)
    @Schema(description = "운영진 팀. 그룹리더 불가. 생략하면 유지. 본인 계정은 바꿀 수 없음", example = "운영지원팀",
            allowableValues = {"대표진", "차기대표진", "디자인팀", "자료연구팀", "운영지원팀", "기획팀", "대외협력팀", "서비스운영팀"})
    private JsonNullable<Admin.TeamName> teamName = JsonNullable.undefined();

    @JsonDeserialize(using = AdminRequestValueDeserializer.class)
    @Schema(description = "운영진 팀장 여부. 생략하면 유지. 팀을 실제로 바꿀 때는 함께 보내야 함. 본인 계정은 바꿀 수 없음",
            example = "false")
    private JsonNullable<Boolean> isLeader = JsonNullable.undefined();
}
