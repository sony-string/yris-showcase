package com.yris.admin.common.image;

/**
 * TMDB 이미지 CDN 주소 — 프로덕션 코드에서 이 주소를 조립하는 곳은 여기 하나다(SPEC-FDH-230-api 케이스 183).
 *
 * <p>서버는 이 주소를 부르지 않는다. 같이보기 배경 목록과 가이드 커버 포스터 목록이 주소만 만들어 내리고, 원본은 어드민 화면이 받아 자른다(ARCH-FDH-230
 * LD-11 · ARCH-FDH-135 §6 D-5).
 */
public final class TmdbImages {

  private static final String BASE = "https://image.tmdb.org/t/p/";

  private TmdbImages() {}

  /**
   * @param size TMDB 크기 단계({@code original}·{@code w300}·{@code w342} …)
   * @param filePath TMDB {@code file_path} — {@code /}로 시작한다
   */
  public static String url(String size, String filePath) {
    return BASE + size + filePath;
  }
}
