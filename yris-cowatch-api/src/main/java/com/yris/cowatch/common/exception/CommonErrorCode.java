package com.yris.cowatch.common.exception;

import org.springframework.http.HttpStatus;

/** 도메인에 속하지 않는 오류 — 전 엔드포인트 공통. */
public enum CommonErrorCode implements ErrorCode {

  /** 요청 형식 위반(필수 필드 누락·값 형식 오류). 형식은 맞지만 값으로 처리할 수 없는 의미 위반은 도메인의 422다. */
  INVALID_REQUEST("invalid-request", HttpStatus.BAD_REQUEST, "요청 형식이 올바르지 않습니다"),

  /** 토큰 없음·무효·만료. */
  UNAUTHENTICATED("unauthenticated", HttpStatus.UNAUTHORIZED, "인증이 필요합니다"),

  /** 방문자 번호 헤더({@code X-Yris-Visitor-Id})가 꼭 필요한 요청·접속에 없거나 8-4-4-4-12 UUID가 아님. */
  VISITOR_ID_REQUIRED("visitor-id-required", HttpStatus.BAD_REQUEST, "방문자 번호가 필요합니다"),
  /**
   * 회원만 쓰는 기능을 비회원 토큰으로 불렀음 — 방 만들기·차단. 비회원도 쓰는 기능(입장·채팅·신고·설정)에는 나지 않는다.
   *
   * <p>401과 가르는 이유: 토큰은 유효하다. 화면은 이 코드를 보고 토큰을 갱신하지 않고 로그인 안내를 띄운다.
   */
  MEMBER_REQUIRED("member-required", HttpStatus.FORBIDDEN, "회원만 쓸 수 있습니다"),

  /** 고쳐지지 않는 서버 오류 — 실시간 구독 처리의 스크립트·SQL·코드 오류를 그 세션에 알릴 때 쓴다. HTTP 500 응답 본문은 이 값을 싣지 않는다. */
  INTERNAL_ERROR("internal-error", HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다"),

  /** 이 서버가 동시에 처리하는 HTTP 요청이 상한에 닿음. 모든 REST 경로에 해당하고, 클라이언트는 다른 5xx처럼 다룬다. */
  SERVER_BUSY("server-busy", HttpStatus.SERVICE_UNAVAILABLE, "요청이 많아 잠시 처리할 수 없습니다");

  private final String slug;
  private final HttpStatus status;
  private final String title;

  CommonErrorCode(String slug, HttpStatus status, String title) {
    this.slug = slug;
    this.status = status;
    this.title = title;
  }

  @Override
  public String slug() {
    return slug;
  }

  @Override
  public HttpStatus status() {
    return status;
  }

  @Override
  public String title() {
    return title;
  }
}
