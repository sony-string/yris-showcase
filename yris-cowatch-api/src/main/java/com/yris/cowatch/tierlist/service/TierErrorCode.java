package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 티어표 REST가 내는 오류 슬러그. 형식 위반({@code invalid-request})·방문자 번호 없음·회원 토큰 무효는 공통 슬러그를 쓴다.
 *
 * <p>{@code title}은 개발자용 영문 한 줄이다. 사용자 문구는 클라이언트가 슬러그로 고른다.
 */
public enum TierErrorCode implements ErrorCode {
  INVALID_CURSOR("invalid-cursor", HttpStatus.BAD_REQUEST, "Malformed cursor"),
  INVALID_PARENT(
      "invalid-parent", HttpStatus.BAD_REQUEST, "Parent must be a live top-level comment"),
  NOT_BOARD_OWNER("not-board-owner", HttpStatus.FORBIDDEN, "Only the owner can change the board"),
  NOT_COMMENT_AUTHOR(
      "not-comment-author", HttpStatus.FORBIDDEN, "Only the author can delete the comment"),
  WRONG_PASSWORD("wrong-password", HttpStatus.FORBIDDEN, "Password does not match"),
  BOARD_NOT_FOUND("tier-board-not-found", HttpStatus.NOT_FOUND, "Tier board not found"),
  COMMENT_NOT_FOUND("tier-comment-not-found", HttpStatus.NOT_FOUND, "Tier comment not found"),
  RATE_LIMITED("rate-limited", HttpStatus.TOO_MANY_REQUESTS, "Rate limited"),
  WEB_PAGE_UNAVAILABLE(
      "web-page-unavailable", HttpStatus.SERVICE_UNAVAILABLE, "App HTML template unavailable");

  private final String slug;
  private final HttpStatus status;
  private final String title;

  TierErrorCode(String slug, HttpStatus status, String title) {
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
