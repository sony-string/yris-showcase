package com.yris.core.seo.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * sitemap 목차가 가리키는 파일 — 싣는 순서 그대로다.
 *
 * @param sitemaps 파일마다 한 항목
 */
public record SitemapIndexResult(List<Sitemap> sitemaps) {

  /**
   * @param url 사용자 웹 주소 아래의 절대 주소. 네이버 서치어드바이저는 등록한 사이트와 같은 도메인의 sitemap만 받으므로 API 주소를 쓰지 않는다
   * @param lastModified 그 파일 안 주소들의 가장 늦은 수정일. 없으면 달지 않는다
   */
  public record Sitemap(String url, Instant lastModified) {}

  /** 주소만. */
  public List<String> sitemapUrls() {
    return sitemaps.stream().map(Sitemap::url).toList();
  }
}
