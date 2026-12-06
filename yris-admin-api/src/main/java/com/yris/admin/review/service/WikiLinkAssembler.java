package com.yris.admin.review.service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 근거의 위키 주소 — 등록 설정의 위키 진입점에서 호스트를 얻어 회차 페이지·추출 당시 판의 주소를 만든다.
 *
 * <p>호스트는 파이프라인이 수집 때 쓰는 규칙과 같게 벗긴다 — 스킴(슬래시 둘 앞)·사용자 정보를 걷고, {@code / ? # :}에서 자르고, 소문자로 접는다. 등록
 * 함수는 호스트만 받지만 그 표면이 서기 전에 들어간 행이 전체 주소를 담고 있을 수 있다. 규칙이 갈리면 화면이 연 링크가 파이프라인이 읽은 위키와 다른 곳을 가리킨다.
 */
final class WikiLinkAssembler {

  private static final Pattern SCHEME = Pattern.compile("^[a-z][a-z0-9+.-]*://");

  private static final Pattern USER_INFO = Pattern.compile("^[^@/]*@");

  /** 쓸 수 있는 개정 번호 — 양의 정수. 수집이 번호를 모를 때 남기는 {@code r0}·빈 값은 링크 재료가 아니다. */
  private static final Pattern REVISION = Pattern.compile("^[1-9][0-9]*$");

  private WikiLinkAssembler() {}

  /**
   * 위키 진입점에서 호스트.
   *
   * @return 얻지 못하면 {@code null}
   */
  static String normalize(String wikiEntrypoint) {
    if (wikiEntrypoint == null) {
      return null;
    }
    String host = wikiEntrypoint.trim().toLowerCase(Locale.ROOT);
    host = SCHEME.matcher(host).replaceFirst("");
    host = USER_INFO.matcher(host).replaceFirst("");
    for (String cut : new String[] {"/", "?", "#", ":"}) {
      int index = host.indexOf(cut);
      if (index >= 0) {
        host = host.substring(0, index);
      }
    }
    return host.isEmpty() ? null : host;
  }

  /** 회차 페이지의 지금 주소 — 호스트가 없으면 {@code null}. */
  static String currentUrl(String host, String pageTitle) {
    if (host == null || pageTitle == null || pageTitle.isBlank()) {
      return null;
    }
    return "https://%s/wiki/%s".formatted(host, encodeTitle(pageTitle));
  }

  /** 추출 당시 판의 주소 — 호스트가 있고 개정 번호가 양의 정수일 때만. */
  static String recordedUrl(String host, String revision) {
    if (host == null || revision == null || !REVISION.matcher(revision).matches()) {
      return null;
    }
    return "https://%s/index.php?oldid=%s".formatted(host, revision);
  }

  /** 제목 — 공백은 밑줄, 나머지는 UTF-8 퍼센트 인코딩하되 경로 구분 {@code /}와 이름공간 {@code :}은 그대로 둔다. */
  private static String encodeTitle(String pageTitle) {
    return URLEncoder.encode(pageTitle.replace(' ', '_'), StandardCharsets.UTF_8)
        .replace("%2F", "/")
        .replace("%3A", ":");
  }
}
