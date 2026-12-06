package com.yris.cowatch.common.usage;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 출처 판정 — 요청의 {@code Origin}으로 웹·확장을 가른다.
 *
 * <ol>
 *   <li>{@code chrome-extension://}로 시작하면 {@code extension}
 *   <li>웹 주소 목록과 정확히 같으면 {@code web}
 *   <li>그 밖·없음은 null
 * </ol>
 *
 * <p>웹 주소 목록은 CORS 허용 목록 중 {@code http://}·{@code https://}로 시작하고 {@code *}가 없는 항목이다 — {@code stub}
 * 프로파일의 {@code *}는 빠진다.
 */
public final class UsageClients {

  /** 웹 출처 — 실시간 연결 기반이 이 출처의 연결을 채팅 전용 연결로 적는다. */
  public static final String WEB = "web";

  static final String EXTENSION = "extension";

  /** 브라우저가 붙이는 요청 출처 종류 헤더. */
  public static final String SEC_FETCH_SITE_HEADER = "Sec-Fetch-Site";

  private static final String EXTENSION_SCHEME = "chrome-extension://";

  /**
   * 크롬은 확장 프로그램 페이지·서비스 워커가 보내는 GET에 {@code Origin}을 싣지 않고 {@code Sec-Fetch-Site: none}만 붙인다. 웹은 다른
   * 출처라 GET에도 {@code Origin}이 실린다.
   */
  private static final String SEC_FETCH_SITE_NONE = "none";

  private final Set<String> webOrigins;

  private UsageClients(Set<String> webOrigins) {
    this.webOrigins = webOrigins;
  }

  /**
   * @param allowedOrigins 설정 {@code yris.cors.allowed-origins}의 항목
   * @return 그 목록에서 웹 주소만 고른 판정기
   */
  public static UsageClients of(String[] allowedOrigins) {
    Set<String> web =
        allowedOrigins == null
            ? Set.of()
            : Arrays.stream(allowedOrigins)
                .map(String::strip)
                .filter(o -> o.startsWith("http://") || o.startsWith("https://"))
                .filter(o -> !o.contains("*"))
                .collect(Collectors.toUnmodifiableSet());
    return new UsageClients(web);
  }

  /**
   * @param origin 요청의 {@code Origin} 헤더 값
   * @return {@code web}·{@code extension}·null
   */
  public String classify(String origin) {
    return classify(origin, null);
  }

  /**
   * @param origin 요청의 {@code Origin} 헤더 값
   * @param secFetchSite 요청의 {@code Sec-Fetch-Site} 헤더 값
   * @return {@code web}·{@code extension}·null — {@code Origin}이 없고 {@code Sec-Fetch-Site}가 {@code
   *     none}이면 확장으로 본다
   */
  public String classify(String origin, String secFetchSite) {
    if (origin == null) {
      return SEC_FETCH_SITE_NONE.equals(secFetchSite) ? EXTENSION : null;
    }
    if (origin.startsWith(EXTENSION_SCHEME)) {
      return EXTENSION;
    }
    return webOrigins.contains(origin) ? WEB : null;
  }
}
