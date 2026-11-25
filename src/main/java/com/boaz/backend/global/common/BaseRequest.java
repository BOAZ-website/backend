package com.boaz.backend.global.common;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/**
 * 요청 DTO의 공통 부모 클래스. 상속한 DTO는 요청 본문에 DTO에 없는 필드가 오면 400 {@code INVALID_INPUT_VALUE}를 낸다.
 *
 * <p>Jackson은 DTO에 없는 필드를 만나면 {@link JsonAnySetter} 메서드를 호출한다. 여기서 예외를 던지면
 * {@code HttpMessageNotReadableException}이 되어 {@code GlobalExceptionHandler}가 400으로 처리한다.
 *
 * <p>요청 DTO 안에 다른 객체를 필드로 두면 그 객체의 클래스도 이 클래스를 상속해야 그 안의 필드까지 검사한다.
 * record는 클래스를 상속할 수 없으므로 일반 클래스로 만든다.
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
