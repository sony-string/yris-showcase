package com.yris.core.common.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 마지막 안전망 — 아무도 안 잡은 예외를 RFC 9457 ProblemDetail 500으로 접는다.
 *
 * <p>이게 없으면 처리 예외(DB 불가 등)가 Spring 기본 에러 바디(<code>timestamp·status·error</code> JSON)로 나가 실패 응답 형식이
 * 두 벌이 된다 — 성공·실패를 한 형식으로 받는 FE 계약(ARCH §5)이 5xx에서만 깨진다.
 *
 * <p><strong>순서 규약</strong>: 이 어드바이스는 {@code Exception}을 잡는 캐치올이라 반드시 꼴찌여야 한다({@code
 * LOWEST_PRECEDENCE}). 자기 예외 하나만 맡는 어드바이스({@link ResourceNotFoundHandler})는 명시 순서로 이보다 앞에 선다 — 순서가
 * 무선언이면 캐치올과 동률이 되어 어느 쪽이 이기는지 등록 순서에 좌우된다.
 *
 * <p>{@link ErrorResponse} 계열(요청 검증 400 등 — 자기 상태·본문을 이미 들고 있는 MVC 예외)은 그대로 통과시킨다. 캐치올이 그것까지 500으로
 * 접으면 클라이언트 잘못이 서버 잘못으로 둔갑한다.
 *
 * <p>{@code detail}을 싣지 않는다 — 예외 메시지에는 SQL·내부 경로가 실려 올 수 있고, 5xx의 원인 조사는 응답이 아니라 서버 로그 몫이다. {@code
 * type} URI 체계는 전역 🔴 동결이라 발명하지 않는다.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class UnhandledExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(UnhandledExceptionHandler.class);

  @ExceptionHandler(Exception.class)
  ResponseEntity<ProblemDetail> handleUnhandled(Exception exception) {
    if (exception instanceof ErrorResponse errorResponse) {
      // 검증 400 등은 예외가 이미 완성된 ProblemDetail을 들고 있다 — 상태·본문을 보존해 내보낸다.
      return ResponseEntity.status(errorResponse.getStatusCode()).body(errorResponse.getBody());
    }
    LOG.error("처리되지 않은 예외를 500 ProblemDetail로 접는다.", exception);
    return ResponseEntity.internalServerError()
        .body(ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR));
  }
}
