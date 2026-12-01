package com.toady.web.app.announcement.controller;

import com.toady.web.core.constants.ResultCode;
import com.toady.web.core.response.ResData;
import com.toady.web.core.security.ApiSecurityError;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * 분양 공고 API 예외를 공통 응답 본문과 HTTP 상태 코드로 변환합니다.
 * 컨트롤러·서비스가 던진 예외를 여기서 받아 ResData 모양의 JSON으로 바꾼다. 그래서 서비스는 예외만 던지면 된다.
 * 공고 원문 첨부(document 패키지) 컨트롤러도 같은 패키지 아래라 여기서 처리된다.
 */
// @RestControllerAdvice: 여러 컨트롤러의 예외를 한곳에서 처리한다. 반환값은 JSON 본문이 된다.
// basePackages로 이 패키지 컨트롤러에만 적용한다.
@RestControllerAdvice(basePackages = "com.toady.web.app.announcement")
// @Slf4j(Lombok): log 변수(로거)를 만들어 준다.
@Slf4j
public class AnnouncementApiExceptionHandler {
    static final String INVALID_MESSAGE = "요청 값이 유효하지 않습니다.";

    // @ExceptionHandler: 지정한 예외가 나면 이 메서드가 응답을 만든다.
    // 공고·댓글이 없을 때 → 404.
    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ResData<?>> notFound(EntityNotFoundException exception) {
        log.warn("분양 API 요청 대상 없음: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ResData.of(null, "NOT_FOUND", exception.getMessage()));
    }

    // 잘못된 유형 경로, 날짜 범위, 커서 조건 같은 값 오류 → 400.
    // TOADY 코드가 직접 던진 예외의 문구만 화면에 보여 주고, 라이브러리가 던진 예외는 공통 문구로 바꾼다.
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ResData<?>> invalidType(IllegalArgumentException exception) {
        log.warn("분양 API 요청 값 오류: {}", exception.getMessage());
        String message =
                thrownByApp(exception) && exception.getMessage() != null ? exception.getMessage() : INVALID_MESSAGE;
        return ResponseEntity.badRequest().body(ResData.of(null, ResultCode.VALID_ERROR.getCode(), message));
    }

    /** 예외를 만든 곳(스택 맨 위)이 TOADY 코드인지 본다. 라이브러리 내부 문구가 그대로 나가지 않게 하기 위해서다. */
    static boolean thrownByApp(Throwable exception) {
        StackTraceElement[] trace = exception.getStackTrace();
        return trace.length > 0 && trace[0].getClassName().startsWith("com.toady.web.");
    }

    // 남의 댓글 수정, 쓰기 정지, 숨긴 공고에 쓰기 → 403. 서비스가 정한 안내 문구는 그대로 보여 준다.
    // @Secured에 로그인 없이 온 요청(AuthorizationDeniedException)은 401로 바꿔 웹이 로그인을 안내하게 한다.
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ResData<?>> accessDenied(AccessDeniedException exception) {
        if (exception instanceof AuthorizationDeniedException && ApiSecurityError.anonymous()) {
            log.warn("분양 API 로그인 필요");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ResData.of(
                            null, ApiSecurityError.AUTH_REQUIRED_CODE, ApiSecurityError.AUTH_REQUIRED_MESSAGE));
        }
        log.warn("분양 API 접근 거부");
        String message = exception instanceof AuthorizationDeniedException
                ? ApiSecurityError.FORBIDDEN_MESSAGE
                : exception.getMessage();
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ResData.of(null, "FORBIDDEN", message));
    }

    // 지원하지 않는 Content-Type → 415.
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ResData<?>> unsupportedMediaType(HttpMediaTypeNotSupportedException exception) {
        log.warn("분양 API 지원하지 않는 요청 형식: {}", exception.getContentType());
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(ResData.of(null, ResultCode.VALID_ERROR.getCode(), "지원하지 않는 요청 형식이에요."));
    }

    // 댓글 내용(content) 검증 실패는 고칠 수 있게 글자 수를 알려 준다. 그 밖의 필드는 공통 문구로 처리한다.
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ResData<?>> invalidBody(MethodArgumentNotValidException exception) {
        if (exception.getBindingResult().getFieldError("content") != null) {
            log.warn("분양 API 댓글 내용 검증 실패");
            return ResponseEntity.badRequest()
                    .body(ResData.of(null, ResultCode.VALID_ERROR.getCode(), "이야기는 1~4,000자로 써 주세요."));
        }
        return invalidRequest(exception);
    }

    // 파라미터 타입 오류·본문 해석 실패·필수 파라미터·헤더 누락·@Validated 검증 실패 → 400.
    // 내부 사정이 드러나지 않게 메시지는 하나로 통일한다.
    @ExceptionHandler({
        MethodArgumentTypeMismatchException.class,
        HttpMessageNotReadableException.class,
        ServletRequestBindingException.class,
        ConstraintViolationException.class,
        HandlerMethodValidationException.class
    })
    public ResponseEntity<ResData<?>> invalidRequest(Exception exception) {
        log.warn("분양 API 요청 검증 실패: {}", exception.getClass().getSimpleName());
        return ResponseEntity.badRequest().body(ResData.of(null, ResultCode.VALID_ERROR.getCode(), INVALID_MESSAGE));
    }

    // 그 밖의 예상 못 한 오류 → 500. 원인은 로그에만 남긴다.
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ResData<?>> unexpected(Exception exception) {
        log.error("분양 API 처리 중 예상하지 못한 오류", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ResData.of(null, ResultCode.SYSTEM_ERROR.getCode(), ResultCode.SYSTEM_ERROR.getMessage()));
    }
}
