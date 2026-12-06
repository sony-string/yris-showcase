package com.yris.admin.crossdb.cowatch.entity;

/**
 * 같이보기 OTT — 링크·OTT 작품·상태 행의 {@code provider} 칸 값(SPEC-FDH-409-admin §5.1, ARCH-FDH-409 §4).
 *
 * <p>DB 값은 이름 그대로 대문자다({@code cowatch_ott_title_provider_check} 등). 선언 순서가 응답 순서다 — 넷플릭스 → TVING →
 * 쿠팡플레이(cowatch-extension#66).
 */
public enum Provider {
  NETFLIX,
  TVING,
  COUPANG_PLAY
}
