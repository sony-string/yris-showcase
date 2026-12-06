package com.yris.cowatch.tierlist.service;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 티어표 공유 미리보기 설정 — {@code yris.web-page.*}.
 *
 * @param baseUrl 웹 주소. 앱 HTML 틀({@code /index.html})·{@code og:url}·그림 주소·기본 그림 주소가 모두 여기서 나온다. 끝
 *     슬래시는 있어도 없어도 된다
 */
@Validated
@ConfigurationProperties("yris.web-page")
public record TierWebPageProperties(@NotBlank String baseUrl) {

  /** 끝 슬래시를 뗀 웹 주소. */
  String origin() {
    return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
  }
}
