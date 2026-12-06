package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 동기화가 내는 오류 슬러그(SPEC §3.4) — 조회 REST의 {@code sync-unavailable} 하나다. 방 접근 거절({@code
 * room-ended}·{@code room-not-found} 등)은 방 도메인 슬러그 그대로이고, 방장 보고는 어떤 결과도 오류 큐로 보내지 않는다(LD-5). 문구는
 * 고정이고 입력값을 싣지 않는다.
 */
public enum SyncErrorCode implements ErrorCode {

  /** Redis·DB 실패, 시간 초과, 예상 못 한 예외. */
  UNAVAILABLE("sync-unavailable", HttpStatus.SERVICE_UNAVAILABLE, "잠시 뒤 다시 시도해 주세요");

  private final String slug;
  private final HttpStatus status;
  private final String title;

  SyncErrorCode(String slug, HttpStatus status, String title) {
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
