package com.boaz.backend.global.exception;

import com.boaz.backend.global.common.ApiResponse;
import com.boaz.backend.global.common.BaseRequest;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MissingRequestCookieException;
import org.springframework.web.ErrorResponse;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    public static final String UPLOAD_SIZE_EXCEEDED_MESSAGE = "파일 크기는 5MB를 초과할 수 없습니다.";

    @ExceptionHandler(CustomException.class)
    public ResponseEntity<ApiResponse<Object>> handleCustomException(CustomException e) {
        ErrorCode errorCode = e.getErrorCode();
        log.warn("CustomException: {}", e.getMessage());
        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(
                        errorCode.getHttpStatus().value(),
                        errorCode.getCode(),
                        e.getMessage(),
                        e.getData()
                ));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidationException(MethodArgumentNotValidException e) {
        FieldError fieldError = e.getBindingResult().getFieldError();
        String message = fieldError != null ? fieldError.getDefaultMessage() : "입력값이 올바르지 않습니다.";
        log.warn("ValidationException: field={}", fieldError != null ? fieldError.getField() : null);
        return ResponseEntity
                .badRequest()
                .body(ApiResponse.error(400, ErrorCode.INVALID_INPUT_VALUE.getCode(), message));
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingPart(MissingServletRequestPartException e) {
        log.warn("MissingPartException: {}", e.getRequestPartName());
        return ResponseEntity
                .badRequest()
                .body(ApiResponse.error(
                        400,
                        ErrorCode.MISSING_PARAMETER.getCode(),
                        ErrorCode.MISSING_PARAMETER.getMessage()
                ));
    }

    /**
     * 업로드 한도({@code spring.servlet.multipart.max-file-size}·{@code max-request-size}) 초과. 파일 하나가 넘든
     * 요청 전체가 넘든 요청을 읽는 단계에서 이 예외가 난다. 서비스의 파일 크기 검사와 같은 400 {@code FILE_SIZE_EXCEEDED}로 응답한다.
     *
     * <p>이 예외는 {@code ErrorResponse}라서 이 핸들러가 없으면 아래 {@code Exception} 핸들러가 413으로 응답한다.
     *
     * <p>기본 메시지는 이미지 전용이라 사진·PDF 모두에 맞는 문구로 바꾼다. 5MB는 {@code max-file-size} 설정값이다.
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleMaxUploadSizeExceeded(MaxUploadSizeExceededException e) {
        ErrorCode errorCode = ErrorCode.FILE_SIZE_EXCEEDED;
        // 원인 예외 메시지에는 한도 값만 있지만 다른 핸들러와 맞춰 예외 종류만 남긴다.
        log.warn("MaxUploadSizeExceededException: cause={}",
                e.getMostSpecificCause().getClass().getSimpleName());
        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(
                        errorCode.getHttpStatus().value(),
                        errorCode.getCode(),
                        UPLOAD_SIZE_EXCEEDED_MESSAGE
                ));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParameter(MissingServletRequestParameterException e) {
        log.warn("MissingParameterException: {}", e.getParameterName());
        return ResponseEntity
                .badRequest()
                .body(ApiResponse.error(
                        400,
                        ErrorCode.MISSING_PARAMETER.getCode(),
                        ErrorCode.MISSING_PARAMETER.getMessage()
                ));
    }
    
    @ExceptionHandler(MissingRequestCookieException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingCookie(MissingRequestCookieException e) {
        log.warn("MissingCookieException: {}", e.getCookieName());
        return ResponseEntity
                .status(ErrorCode.TOKEN_NOT_FOUND.getHttpStatus())
                .body(ApiResponse.error(
                        ErrorCode.TOKEN_NOT_FOUND.getHttpStatus().value(), 
                        ErrorCode.TOKEN_NOT_FOUND.getCode(), 
                        ErrorCode.TOKEN_NOT_FOUND.getMessage()
                ));
    }


    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleHttpMessageNotReadable(HttpMessageNotReadableException e) {
        String message = ErrorCode.INVALID_INPUT_VALUE.getMessage();
        
        if (e.getCause() instanceof InvalidFormatException ife) {
                if (!ife.getPath().isEmpty()) {
                String fieldName = ife.getPath().get(0).getFieldName();
                message = String.format("'%s' 필드의 값이 유효하지 않습니다. (입력값: %s)", 
                                        fieldName, ife.getValue());
                }
        } else if (e.getMostSpecificCause() instanceof BaseRequest.UnknownFieldException ufe) {
            message = String.format("'%s'는 요청에 없는 필드입니다.", ufe.getFieldName());
        }

        // 예외 메시지에 입력값이 들어 있어 남기지 않는다. 필드 이름과 원인 예외 종류만 남긴다.
        log.warn("HttpMessageNotReadableException: field={}, cause={}",
                resolveFieldName(e), e.getMostSpecificCause().getClass().getSimpleName());
        
        return ResponseEntity
                .badRequest()
                .body(ApiResponse.error(
                        400, 
                        ErrorCode.INVALID_INPUT_VALUE.getCode(), 
                        message
                ));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        
        String paramName = e.getName();
        String message = String.format("파라미터 '%s'의 값이 올바르지 않습니다.", paramName);
        
        // 예외 메시지에 입력값이 들어 있어 예외 객체는 남기지 않는다.
        log.warn("TypeMismatchException: parameter={}", paramName);
        return ResponseEntity
                .badRequest()
                .body(ApiResponse.error(
                        400,
                        ErrorCode.INVALID_PARAMETER_TYPE.getCode(),
                        message
                ));
    }


    /**
     * 2층({@code @PreAuthorize}) 거부. Spring Security 6의 {@code AuthorizationDeniedException}이
     * {@link AccessDeniedException}의 하위라 둘 다 여기로 온다.
     *
     * <p><b>이 핸들러가 없으면 아래 {@code Exception} 핸들러가 먼저 잡아 500이 나간다.</b> 필터체인에서
     * 거부되는 1층과 달리 2층 거부는 핸들러 호출 시점에 던져져 {@code DispatcherServlet} 안에서 끝나므로,
     * {@code SecurityConfig}의 {@code accessDeniedHandler}까지 가지 못한다. 응답 형태는 그쪽과 맞춘다.
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleAccessDenied(AccessDeniedException e) {
        ErrorCode errorCode = ErrorCode.ACCESS_DENIED;
        log.warn("AccessDeniedException: {}", e.getMessage());
        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(
                        errorCode.getHttpStatus().value(),
                        errorCode.getCode(),
                        errorCode.getMessage()
                ));
    }

    /**
     * 잠금을 기다리다 교착 상태(MySQL 1213)나 잠금 대기 시간 초과(1205)로 끝난 경우다. 예: 같은 기수·부문·이름의 회원을
     * 동시에 등록하면 두 요청이 같은 빈 범위에 갭 잠금을 걸고 서로의 INSERT를 막아 한쪽이 교착 상태로 끝난다.
     *
     * <p>진 쪽 트랜잭션은 롤백되어 남은 변경이 없고, 다시 보내면 먼저 끝난 요청의 결과를 보고 처리된다. 서버 오류가 아니라
     * 동시에 들어온 다른 요청과 겹친 것이므로 409로 응답하고 스택 트레이스 없이 WARN으로 남긴다.
     */
    @ExceptionHandler(PessimisticLockingFailureException.class)
    public ResponseEntity<ApiResponse<Void>> handlePessimisticLockingFailure(PessimisticLockingFailureException e) {
        ErrorCode errorCode = ErrorCode.CONCURRENT_REQUEST_CONFLICT;
        // SQL 문은 바인딩 전 형태라 입력값이 없지만, 원인을 구분하는 데는 예외 종류와 DB 메시지면 충분하다.
        log.warn("PessimisticLockingFailureException: type={}, cause={}",
                e.getClass().getSimpleName(), e.getMostSpecificCause().getMessage());
        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(
                        errorCode.getHttpStatus().value(),
                        errorCode.getCode(),
                        errorCode.getMessage()
                ));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleException(Exception e) {
        if (e instanceof ErrorResponse errorResponse) {
            return handleErrorResponse(e, errorResponse);
        }
        log.error("UnhandledException: ", e);
        ErrorCode errorCode = ErrorCode.INTERNAL_SERVER_ERROR;
        return ResponseEntity
                .internalServerError()
                .body(ApiResponse.error(
                        errorCode.getHttpStatus().value(),
                        errorCode.getCode(),
                        errorCode.getMessage()
                ));
    }

    /**
     * Spring이 상태 코드를 붙여 던지는 예외(404 {@code NoResourceFoundException}, 405, 415 등)는 그 상태 코드로 응답한다.
     * 탐색 봇 요청이 500·ERROR로 집계되지 않게 하려는 것이다. 위에 따로 처리기가 있는 예외(400 계열)는 여기로 오지 않는다.
     * 예외 메시지에는 요청 경로·입력값이 들어갈 수 있어 남기지 않는다.
     */
    private ResponseEntity<ApiResponse<Void>> handleErrorResponse(Exception e, ErrorResponse errorResponse) {
        HttpStatusCode statusCode = errorResponse.getStatusCode();
        if (statusCode.is5xxServerError()) {
            log.error("{}: status={}", e.getClass().getSimpleName(), statusCode.value(), e);
        } else {
            log.warn("{}: status={}", e.getClass().getSimpleName(), statusCode.value());
        }
        HttpStatus status = HttpStatus.resolve(statusCode.value());
        String code = status != null ? status.name() : String.valueOf(statusCode.value());
        String message = status != null ? status.getReasonPhrase() : code;
        return ResponseEntity
                .status(statusCode)
                .headers(errorResponse.getHeaders())
                .body(ApiResponse.error(statusCode.value(), code, message));
    }

    private static String resolveFieldName(HttpMessageNotReadableException e) {
        if (e.getCause() instanceof JsonMappingException jme && !jme.getPath().isEmpty()) {
            return jme.getPath().get(0).getFieldName();
        }
        return null;
    }
}
