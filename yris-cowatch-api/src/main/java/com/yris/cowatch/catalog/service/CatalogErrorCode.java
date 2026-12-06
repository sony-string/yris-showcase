package com.yris.cowatch.catalog.service;

import com.yris.cowatch.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 작품 조회가 내는 오류 슬러그.
 *
 * <p>{@code title}은 입력값 없는 한국어 고정 문구다. 비공개·삭제 작품도 없는 작품과 같은 슬러그로 답한다 — 조회 쪽에서 셋은 모두 「같이볼 수 없는
 * 작품」이다.
 */
public enum CatalogErrorCode implements ErrorCode {
  COWATCH_TITLE_NOT_FOUND("cowatch-title-not-found", HttpStatus.NOT_FOUND, "같이보기 작품을 찾을 수 없습니다");

  private final String slug;
  private final HttpStatus status;
  private final String title;

  CatalogErrorCode(String slug, HttpStatus status, String title) {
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
