package com.yris.cowatch.common.exception;

import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * 오류 종류 — ProblemDetail {@code type} 슬러그·HTTP 상태·{@code title}.
 *
 * <p>슬러그 카탈로그는 도메인마다 따로 둔다(같이보기 공통 인터페이스 계약 오류 슬러그 절 — 방·동기화·채팅이 각자 같은 형식으로 더한다). {@code common}은
 * 도메인 패키지를 참조할 수 없으므로 카탈로그를 enum 하나로 모으지 않고 이 인터페이스로 받는다.
 */
public interface ErrorCode {

  /**
   * ProblemDetail {@code type}에 그대로 싣는 슬러그(URI가 아니다 — {@code yris-docs/context/backend/api.md}).
   */
  String slug();

  HttpStatus status();

  /** 고정 문구. 입력값을 싣지 않는다. */
  String title();

  /**
   * 이 오류의 본문. REST 응답과 STOMP 오류 통지가 같은 형식을 쓴다.
   *
   * @param detail 고정 문구 — 입력값·내부 원인을 싣지 않는다. 없으면 null
   */
  default ProblemDetail toProblemDetail(String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status(), detail);
    problem.setType(URI.create(slug()));
    problem.setTitle(title());
    return problem;
  }
}
