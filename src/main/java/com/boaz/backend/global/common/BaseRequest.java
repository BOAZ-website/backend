package com.boaz.backend.global.common;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/**
 * 상속한 요청 DTO는 본문에 DTO에 없는 필드가 오면 400 {@code INVALID_INPUT_VALUE}를 낸다.
 *
 * <p>중첩 객체 필드의 클래스도 이 클래스를 상속해야 그 안까지 검사한다. record는 클래스를 상속할 수 없으므로
 * 일반 클래스로 만든다.
 */
public abstract class BaseRequest {

    @JsonAnySetter
    protected void rejectUnknownField(String name, Object value) {
        throw new UnknownFieldException(name);
    }

    public static class UnknownFieldException extends RuntimeException {

        private final String fieldName;

        public UnknownFieldException(String fieldName) {
            super("요청 DTO에 없는 필드: " + fieldName);
            this.fieldName = fieldName;
        }

        public String getFieldName() {
            return fieldName;
        }
    }
}
