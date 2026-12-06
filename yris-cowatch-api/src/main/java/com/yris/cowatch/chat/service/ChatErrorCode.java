package com.yris.cowatch.chat.service;

import com.yris.cowatch.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 채팅이 내는 오류 슬러그.
 *
 * <p>{@code title}은 개발자용 영문 한 줄이다. 사용자 문구는 클라이언트가 슬러그로 고른다. {@code detail}에는 내부 원인(시간 초과·충돌 등)을 싣지
 * 않는다 — 원인은 로그에만 남긴다.
 */
public enum ChatErrorCode implements ErrorCode {
  INVALID_REQUEST("chat-invalid-request", HttpStatus.BAD_REQUEST, "Malformed chat request"),
  EMPTY("chat-empty", HttpStatus.BAD_REQUEST, "Message has no visible characters"),
  TOO_LONG("chat-too-long", HttpStatus.BAD_REQUEST, "Message exceeds 200 code points"),
  RATE_LIMITED("chat-rate-limited", HttpStatus.TOO_MANY_REQUESTS, "Chat rate limited"),
  UNAVAILABLE(
      "chat-unavailable", HttpStatus.SERVICE_UNAVAILABLE, "Chat is temporarily unavailable");

  private final String slug;
  private final HttpStatus status;
  private final String title;

  ChatErrorCode(String slug, HttpStatus status, String title) {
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
