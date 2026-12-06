package com.yris.core.common.exception;

import java.io.Serial;
import java.util.Map;
import lombok.Getter;
import org.springframework.http.HttpHeaders;

/**
 * 도메인 예외의 공통 베이스.
 *
 * <p>도메인 서비스·엔티티는 이 클래스를 상속한 예외를 던지고, HTTP 상태·응답 바디 매핑은 단일 {@code @RestControllerAdvice}가
 * 전담한다(backend/conventions.md 예외 처리). advice는 이 베이스만 참조하며 도메인별 개별 예외를 직접 참조하지 않는다.
 *
 * <p>{@link #extensions()}는 ProblemDetail 확장 속성이 되는 자리다 — 재동의·가입 미달 응답의 {@code
 * pendingPolicies}(SPEC §3)가 이 경로로 실린다.
 */
@Getter
public abstract class YrisException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  private final transient ErrorCode errorCode;

  protected YrisException(ErrorCode errorCode, String detail) {
    super(detail);
    this.errorCode = errorCode;
  }

  /** ProblemDetail에 덧붙일 확장 속성. 기본은 없음 — 필요한 예외가 재정의한다. */
  public Map<String, Object> extensions() {
    return Map.of();
  }

  /**
   * 오류 응답에 함께 실을 헤더. 기본은 없음 — 필요한 예외가 재정의한다.
   *
   * <p>있는 이유: 재동의 미달 응답(403 {@code reconsent-required})은 <b>본문뿐 아니라 재동의 티켓 쿠키까지</b> 실어야 FE가 모달을 띄우고
   * 제출할 수 있다(SPEC §2 세션 갱신 게이트). 컨트롤러가 오류 응답을 손수 조립하면 ProblemDetail 매핑이 advice 밖으로 새므로, 상태·바디 매핑이 한
   * 곳(advice)에 남도록 헤더를 예외가 들고 온다.
   */
  public HttpHeaders responseHeaders() {
    return HttpHeaders.EMPTY;
  }
}
