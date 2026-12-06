package com.yris.cowatch.common.exception;

import java.io.Serial;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;

/**
 * 도메인 예외의 공통 베이스.
 *
 * <p>도메인 서비스·엔티티는 이 클래스를 상속한 예외를 던지고, HTTP 상태·응답 본문 매핑은 {@link GlobalExceptionHandler} 한 곳이 맡는다
 * ({@code yris-docs/context/backend/conventions.md} 예외 처리). 그 advice는 이 베이스만 참조하고 도메인 예외를 하나하나 알지
 * 않는다.
 *
 * <p>확장 필드(예: {@code retryAfterMs}·{@code currentHostVersion})와 응답 헤더(예: {@code Retry-After})는 예외가
 * 들고 온다 — 컨트롤러가 오류 응답을 손수 조립하면 매핑이 advice 밖으로 샌다.
 */
public abstract class YrisException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  private final transient ErrorCode errorCode;

  /**
   * @param errorCode 오류 종류
   * @param detail ProblemDetail {@code detail} — 고정 문구, 입력값·내부 원인을 싣지 않는다. 없으면 null
   */
  protected YrisException(ErrorCode errorCode, String detail) {
    super(detail);
    this.errorCode = errorCode;
  }

  public ErrorCode errorCode() {
    return errorCode;
  }

  /** ProblemDetail에 덧붙일 확장 속성. 기본은 없음 — 필요한 예외가 재정의한다. */
  public Map<String, Object> extensions() {
    return Map.of();
  }

  /** 오류 응답에 함께 실을 헤더. 기본은 없음 — 필요한 예외가 재정의한다. */
  public HttpHeaders responseHeaders() {
    return HttpHeaders.EMPTY;
  }

  /** 이 예외의 본문 — 오류 종류의 본문에 확장 속성을 얹는다. */
  public ProblemDetail toProblemDetail() {
    ProblemDetail problem = errorCode.toProblemDetail(getMessage());
    extensions().forEach(problem::setProperty);
    return problem;
  }
}
