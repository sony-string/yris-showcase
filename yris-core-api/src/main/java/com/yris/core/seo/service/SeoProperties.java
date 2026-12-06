package com.yris.core.seo.service;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.Instant;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 검색 노출 설정 — 가이드 페이지 첫 HTML의 틀과 sitemap 수정일의 바닥값.
 *
 * @param webTemplateUrl 앱 HTML 틀(웹의 {@code index.html}) 주소. 웹 배포가 이 파일을 바꾸므로 주소로 읽는다
 * @param templateTtl 읽은 틀을 메모리에 두는 시간. 웹을 배포하면 이 시간 안에 새 틀을 쓴다
 * @param contentEpoch sitemap 수정일의 바닥값 — 가이드 첫 HTML에 본문을 처음 실은 시각. 비면 게시 시각이 있는 주소에만 수정일을 단다
 */
@Validated
@ConfigurationProperties(prefix = "yris.seo")
public record SeoProperties(
    @NotBlank String webTemplateUrl, @NotNull Duration templateTtl, Instant contentEpoch) {}
