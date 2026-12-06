package com.yris.core.seo.dto.interdomain.result;

import com.yris.core.common.Language;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 검색엔진에 알릴 사용자 웹 화면 — 싣는 순서 그대로다.
 *
 * @param pages 화면마다 한 항목
 */
public record SitemapResult(List<Page> pages) {

  /**
   * @param url 쿼리 없는 절대 주소. 언어별 주소({@code ?lang=})는 붙이지 않는다 — 이 주소가 그대로 언어를 정하지 않는 대표 주소이고, 언어판은
   *     XML을 쓰는 쪽이 이 주소에서 만든다
   * @param lastModified 언어별 수정일. 없는 언어는 수정일을 달지 않는다
   */
  public record Page(String url, Map<Language, Instant> lastModified) {

    /** 수정일을 달지 않는 화면. */
    public static Page withoutLastModified(String url) {
      return new Page(url, Map.of());
    }
  }

  /** 주소만 — 수정일이 없는 화면들. */
  public List<String> pageUrls() {
    return pages.stream().map(Page::url).toList();
  }
}
