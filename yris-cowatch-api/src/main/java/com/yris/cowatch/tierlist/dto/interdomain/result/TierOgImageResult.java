package com.yris.cowatch.tierlist.dto.interdomain.result;

/**
 * 미리보기 그림 조회 결과 — 그린 PNG 또는 옮겨 갈 주소 중 하나.
 *
 * @param png 그린 그림. 옮겨 갈 때는 {@code null}
 * @param location 지금 판 주소나 기본 그림 주소. 그렸을 때는 {@code null}
 */
public record TierOgImageResult(byte[] png, String location) {

  public static TierOgImageResult drawn(byte[] png) {
    return new TierOgImageResult(png, null);
  }

  public static TierOgImageResult redirect(String location) {
    return new TierOgImageResult(null, location);
  }
}
