package com.yris.core.banner.dto.api.external.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 메인 배너 칸의 기기. 필수이고 기본값으로 흡수하지 않는다(누락·그 밖 값은 400).
 *
 * <p>언어권은 쿼리로 받지 않는다 — 사이트 언어와 무관하게 브라우저 언어({@code Accept-Language})로 컨트롤러가 정한다.
 *
 * <p>{@code @Pattern}은 {@code null}을 통과시키므로 {@code @NotBlank}를 함께 둔다.
 *
 * @param device {@code pc|mobile} — 웹이 UA로 정한 값. 화면 폭과 무관하다.
 */
public record MainBannerRequest(
    @NotBlank @Pattern(regexp = "pc|mobile", message = "지원하지 않는 기기 종류다") String device) {}
