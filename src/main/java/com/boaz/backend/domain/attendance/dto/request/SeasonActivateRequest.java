package com.boaz.backend.domain.attendance.dto.request;

import com.boaz.backend.global.common.BaseRequest;

/**
 * 반기 활성화(ATT-05)는 본문을 받지 않는다. 필드가 하나도 없는 DTO라, 본문에 필드를 보내면 DTO에 없는 필드로 400이다.
 */
public class SeasonActivateRequest extends BaseRequest {
}
