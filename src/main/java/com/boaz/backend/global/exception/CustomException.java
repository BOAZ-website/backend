package com.boaz.backend.global.exception;

import lombok.Getter;

/**
 * 에러 코드로 실패 응답을 만드는 예외. 응답 메시지는 {@link #getMessage()}, 응답 {@code data}는 {@link #getData()}다.
 *
 * <p>대부분은 {@code new CustomException(errorCode)}로 에러 코드의 기본 메시지와 {@code data: null}을 돌려준다.
 * 같은 에러 코드를 API마다 다른 메시지로 돌려줄 때는 {@link #withMessage}, 실패 응답에 값을 담을 때는 {@link #withData}를 쓴다.
 */
@Getter
public class CustomException extends RuntimeException {

    private final ErrorCode errorCode;

    /** 실패 응답의 {@code data}. 없으면 null이다. */
    private final transient Object data;

    public CustomException(ErrorCode errorCode) {
        this(errorCode, errorCode.getMessage(), null);
    }

    private CustomException(ErrorCode errorCode, String message, Object data) {
        super(message);
        this.errorCode = errorCode;
        this.data = data;
    }

    /** 에러 코드는 그대로 두고 응답 메시지만 바꾼다. 예: {@code SEASON_NOT_DRAFT}의 수정·활성화 메시지. */
    public static CustomException withMessage(ErrorCode errorCode, String message) {
        return new CustomException(errorCode, message, null);
    }

    /** 실패 응답 {@code data}에 값을 담는다. 메시지는 에러 코드의 기본 메시지다. */
    public static CustomException withData(ErrorCode errorCode, Object data) {
        return new CustomException(errorCode, errorCode.getMessage(), data);
    }
}
