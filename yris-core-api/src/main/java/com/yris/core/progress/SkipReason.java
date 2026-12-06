package com.yris.core.progress;

/**
 * 동기화 병합에서 항목이 제외된 사유 (SD-12 · §5 {@code skipped[].reason}).
 *
 * <p><b>오류 카탈로그 슬러그를 그대로 쓴다</b>({@code anime-not-found}·{@code episode-not-found} — ARCH §5): 같은
 * 원인을 두고 선언 경로는 오류로, 병합 경로는 제외로 다룰 뿐이라 FE가 두 벌의 어휘를 익힐 이유가 없다. 값이 겹치는 것은 우연이 아니라 의도다.
 *
 * <p>그래도 {@code ErrorCode}를 재사용하지 않는 것은, 그 타입이 HTTP 상태를 함께 들고 있어 <b>제외 사유에 응답 코드가 딸려 오는 것처럼 읽히기</b>
 * 때문이다 — 무효 항목이 있어도 병합은 200이다.
 */
public enum SkipReason {
  ANIME_NOT_FOUND("anime-not-found"),
  EPISODE_NOT_FOUND("episode-not-found");

  private final String code;

  SkipReason(String code) {
    this.code = code;
  }

  /** API 경계 표기 — 오류 카탈로그 슬러그와 같은 문자열이다. */
  public String code() {
    return code;
  }
}
