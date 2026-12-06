package com.yris.core.guide.dto.api.external.response;

/**
 * 작품 헤더 메타 (ARCH §5.1 {@code anime}).
 *
 * <p>{@code title}은 서버가 번역 포인터를 요청 언어로 해소한 <b>문자열 하나</b>다(LD-14 — translation id·ko/en 묶음을 싣지 않는다).
 * {@code genreCode}는 코드값만이다 — 표시명은 FE 로컬라이제이션 번들이 푼다(D-43 · SD-12). 완결 여부 필드는 의도적으로 없다(PRD R-7).
 */
public record GuideAnimeResponse(
    long animeId, String title, String coverAssetUrl, Integer totalEpisodes, String genreCode) {}
