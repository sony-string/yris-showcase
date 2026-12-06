package com.yris.core.common.exception;

import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * {@link ResourceNotFoundException} → 404 ProblemDetail.
 *
 * <p>{@code ResponseEntityExceptionHandler}를 상속하지 않는다 — Spring이 이미 등록한 ProblemDetail 핸들러(요청 검증 400
 * 등)와 겹치면 어느 쪽이 이기는지가 등록 순서에 좌우된다. 이 어드바이스는 자기 예외 하나만 맡는다.
 *
 * <p>순서를 명시하는 이유는 {@link UnhandledExceptionHandler}(캐치올 · 꼴찌 고정)와의 관계다 — 무선언이면 캐치올과 동률이라 404가 500으로
 * 둔갑할 수 있다.
 *
 * <p>{@code type} URI 체계는 전역 🔴 동결(OpenAPI 에러 카탈로그)이라 코드 체계를 발명하지 않고 RFC 9457 Spring 내장 기본형만 쓴다.
 */
@RestControllerAdvice
@Order(0)
public class ResourceNotFoundHandler {

  @ExceptionHandler(ResourceNotFoundException.class)
  ProblemDetail handleResourceNotFound(ResourceNotFoundException exception) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
  }
}
