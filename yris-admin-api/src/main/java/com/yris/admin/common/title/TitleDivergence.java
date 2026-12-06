package com.yris.admin.common.title;

/**
 * 작품 영어 제목 갈림 판정 — 파이프라인 수집값과 운영 DB 값이 <strong>둘 다 있고 서로 다를 때만</strong> 갈림이다.
 *
 * <p>판정이 한 곳에 있는 이유: 작품 관리 표시 정보와 「작품·회차 메타」 탭 요약이 같은 갈림을 보여 준다. 두 화면이 규칙을 따로 들면 같은 작품에 한 화면만 배지가
 * 뜬다.
 *
 * <p>한쪽이 비면 갈림이 아니다 — 잡 전 작품(수집값 없음)과 제목을 아직 넣지 않은 작품(운영 DB 없음)은 «다르다»가 아니라 «아직 없다»다. 앞뒤 공백만 다른 값도
 * 같은 값으로 본다.
 */
public final class TitleDivergence {

  private TitleDivergence() {}

  public static boolean diverged(String collected, String serving) {
    String left = trimToNull(collected);
    String right = trimToNull(serving);
    return left != null && right != null && !left.equals(right);
  }

  private static String trimToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.strip();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
