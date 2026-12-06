package com.yris.core.inquiry.controller.external;

import lombok.Getter;

/**
 * 사람에게 보이지 않는 칸에 값이 실려 왔다 — 봇이다.
 *
 * <p>공통 오류 타입({@code YrisException}) 계열이 아닌 것은 의도다. 그 계열은 전역 어드바이스가 오류 응답으로 바꾸는데, 이 요청에 나갈 것은 오류가
 * 아니라 <b>접수된 것처럼 보이는 200</b> 이다.
 */
@Getter
public class HoneypotTrippedException extends RuntimeException {

  private final String categorySlug;
  private final String path;

  public HoneypotTrippedException(String categorySlug, String path) {
    super("허니팟에 값이 실렸습니다: category=%s, path=%s".formatted(categorySlug, path));
    this.categorySlug = categorySlug;
    this.path = path;
  }
}
