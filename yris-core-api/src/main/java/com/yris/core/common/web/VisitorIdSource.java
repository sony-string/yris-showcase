package com.yris.core.common.web;

import java.util.Locale;

/**
 * {@link VisitorIdFilter}가 방문자 번호를 어디서 얻었는가.
 *
 * <p>쿠키를 유지하지 않는 봇은 요청마다 새 번호를 받는다. 그래서 이용 통계는 쿠키·헤더로 돌아온 번호만 사람으로 센다 — 출처가 그 판별의 재료다.
 */
public enum VisitorIdSource {
  /** 유효한 방문자 번호 쿠키. */
  COOKIE,
  /** 쿠키가 없거나 틀리고, 유효한 방문자 번호 요청 헤더. */
  HEADER,
  /** 둘 다 없거나 틀려 서버가 새로 만든 번호. */
  NEW;

  /** 사건 줄에 싣는 표기(소문자). */
  public String code() {
    return name().toLowerCase(Locale.ROOT);
  }
}
