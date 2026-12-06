package com.yris.cowatch.block.service;

import com.yris.cowatch.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 차단이 내는 오류 슬러그 — 채팅 담당 슬러그라 {@code chat-} 접두를 쓴다(같이보기 공통 인터페이스 계약 7절).
 *
 * <p>{@code title}은 개발자용 영문 한 줄이다. 사용자 문구는 클라이언트가 슬러그로 고른다.
 */
public enum BlockErrorCode implements ErrorCode {
  SELF("chat-block-self", HttpStatus.BAD_REQUEST, "Cannot block yourself"),
  LIST_FULL("chat-block-list-full", HttpStatus.CONFLICT, "Block list is full");

  private final String slug;
  private final HttpStatus status;
  private final String title;

  BlockErrorCode(String slug, HttpStatus status, String title) {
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
